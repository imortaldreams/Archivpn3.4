package com.archivpn.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.archivpn.app.MainActivity
import com.archivpn.app.data.AppLog
import com.archivpn.app.data.AppSettings
import com.archivpn.app.data.ProfileStore
import com.archivpn.app.data.Stats
import com.archivpn.app.tunnel.Tunnel
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

/** Vrai quand le kill switch bloque le trafic (VPN tombé, interface VPN conservée sans tunnel). */
object KillSwitchState {
    val blocking = MutableStateFlow(false)
}

/** Heure (epoch ms) du début de la session VPN, 0 si non connecté. Sert au chronomètre de l'accueil. */
object SessionInfo {
    val since = MutableStateFlow(0L)
}

/**
 * Service VPN d'Archivpn :
 *  - tentatives multiples à la connexion
 *  - reconnexion automatique (coupure du tunnel ou changement de réseau)
 *  - kill switch (l'interface VPN reste active pendant la reconnexion : rien ne sort en clair)
 *  - split tunneling (choix des applis)
 *  - notification persistante avec débit et bouton Déconnecter
 * VpnState, VpnStatus et FatalConfigException sont définis dans ArchivpnVpnService.kt.
 */
class ArchiVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var tunnel: Tunnel? = null
    private var statsJob: Job? = null
    private var starting: Job? = null
    private var watchdog: Job? = null
    private var tproxyStarted = false
    private var profileId: String? = null
    private var profileName = ""
    private var connectedAt = 0L
    private var userStopped = false
    private var netCb: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        runCatching {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("vpn", "ARCHIVPN", NotificationManager.IMPORTANCE_LOW))
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AppLog.add("Service VPN: action=" + intent?.action)
        when (intent?.action) {
            ACTION_STOP -> {
                userStopped = true
                starting?.cancel()
                teardown("Deconnecte", VpnState.IDLE)
                stopSelf()
            }
            ACTION_START -> {
                val id = intent.getStringExtra(EXTRA_PROFILE) ?: return START_NOT_STICKY
                userStopped = false
                profileId = id
                foreground("Connexion...")
                registerNetwork()
                startWatchdog()
                starting?.cancel()
                val keep = tun != null && tproxyStarted && AppSettings.killSwitch
                starting = scope.launch { connectWithRetries(id, keep) }
            }
        }
        return START_NOT_STICKY
    }

    private fun describe(e: Throwable): String {
        val cause = e.cause?.let { " / cause: " + it.javaClass.simpleName + ": " + it.message } ?: ""
        return e.javaClass.simpleName + ": " + e.message + cause
    }

    private suspend fun connectWithRetries(id: String, keepInfra: Boolean) {
        VpnStatus.state.value = VpnState.CONNECTING
        var lastError = ""
        var tried = 0
        for (attempt in 1..MAX_ATTEMPTS) {
            currentCoroutineContext().ensureActive()
            tried = attempt
            VpnStatus.message.value = "Tentative " + attempt + "/" + MAX_ATTEMPTS + "..."
            AppLog.add("=== Tentative " + attempt + "/" + MAX_ATTEMPTS + " ===")
            try {
                connectOnce(id, keepInfra)
                AppLog.add("CONNECTE (tentative " + attempt + "/" + MAX_ATTEMPTS + ")")
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: FatalConfigException) {
                lastError = describe(e)
                AppLog.add("Erreur de configuration, inutile de reessayer: " + lastError)
                cleanupAttempt(keepInfra)
                break
            } catch (e: Throwable) {
                lastError = describe(e)
                AppLog.add("Echec tentative " + attempt + "/" + MAX_ATTEMPTS + ": " + lastError)
                cleanupAttempt(keepInfra)
                if (attempt < MAX_ATTEMPTS) {
                    AppLog.add("Nouvelle tentative dans 2 s...")
                    delay(2000)
                }
            }
        }
        val finalMsg = "Echec apres " + tried + " tentative(s) : " + lastError
        AppLog.add("ECHEC FINAL. " + finalMsg)
        if (keepInfra && tun != null && !userStopped) {
            // Kill switch : on garde l'interface VPN sans tunnel => le trafic reste bloque
            KillSwitchState.blocking.value = true
            VpnStatus.message.value = finalMsg + " (kill switch : internet bloque)"
            VpnStatus.state.value = VpnState.ERROR
            AppLog.add("Kill switch actif : trafic bloque. Utilisez Debloquer internet pour quitter.")
            foreground("Kill switch : internet bloque")
        } else {
            teardown(finalMsg, VpnState.ERROR)
            stopSelf()
        }
    }

    private fun connectOnce(profileId: String, keepInfra: Boolean) {
        val profile = ProfileStore.get(profileId) ?: throw FatalConfigException("Profil introuvable")
        if (profile.isExpired()) throw FatalConfigException("Configuration expiree")
        profileName = profile.name
        AppLog.add("Profil: " + profile.name + " (" + profile.protocol.label + ")")
        val reuse = keepInfra && tun != null && tproxyStarted
        if (!reuse) {
            val libs = File(applicationInfo.nativeLibraryDir).list()?.sorted()?.joinToString(", ") ?: "?"
            AppLog.add("Libs natives: " + libs)
            if (!libs.contains("hev-socks5-tunnel"))
                throw FatalConfigException("libhev-socks5-tunnel.so absente de l'APK (tun2socks non compile)")
        }

        AppLog.add("Etape 1/3: ouverture du tunnel " + profile.protocol.label)
        val t = Tunnel.create(this, profile)
        tunnel = t
        t.start()
        AppLog.add("Etape 1/3 OK: SOCKS5 pret sur 127.0.0.1:" + Tunnel.SOCKS_PORT)

        if (reuse) {
            AppLog.add("Kill switch: interface VPN conservee, seul le tunnel a ete relance")
        } else {
            AppLog.add("Etape 2/3: creation de l'interface VPN")
            val b = Builder()
                .setSession("ARCHIVPN").setMtu(1500)
                .addAddress(TUN_IPV4, 32).addRoute("0.0.0.0", 0)
                .addAddress(TUN_IPV6, 128).addRoute("::", 0)
                // DNS reel et joignable via le tunnel (pas d'IP fictive sans serveur en face)
                .addDnsServer("1.1.1.1")
                .addDnsServer("8.8.8.8")
            applySplit(b)
            val fd = b.establish() ?: throw IllegalStateException("Permission VPN refusee")
            tun = fd
            AppLog.add("Etape 2/3 OK: interface TUN etablie (fd=" + fd.fd + ")")

            // Config reelle attendue par hev-socks5-tunnel (verifiee contre le main.yml officiel
            // du projet : impl/conf/main.yml). "name", "multi-queue" et "icmp" sont presents
            // (non commentes) dans l'exemple de reference -> ce parseur C attend ces cles et
            // appelle abort() (SIGABRT, "reason=5 status=6" vu dans le diagnostic de crash)
            // s'il ne les trouve pas ou si une valeur d'enum ne correspond a rien de connu.
            // "udp: 'tcp'" n'est pas une valeur documentee : seule 'udp' l'est -> corrige.
            val cfg = File(filesDir, "hev.yml")
            cfg.writeText(
                """
                tunnel:
                  name: tun0
                  mtu: 1500
                  multi-queue: false
                  ipv4: $TUN_IPV4
                  ipv6: '$TUN_IPV6'
                  icmp: 'off'
                socks5:
                  port: ${Tunnel.SOCKS_PORT}
                  address: 127.0.0.1
                  udp: 'udp'
                """.trimIndent()
            )
            AppLog.add("Etape 3/3: demarrage de tun2socks (config: " + cfg.readText().replace("\n", " | ") + ")")
            TProxyService.TProxyStartService(cfg.absolutePath, fd.fd)
            AppLog.add("Etape 3/3: appel natif revenu (thread de travail lance)")
            tproxyStarted = true
            AppLog.add("Etape 3/3 OK: tun2socks demarre")
            Stats.startSession()
            startStats()
        }

        connectedAt = System.currentTimeMillis()
        KillSwitchState.blocking.value = false
        if (SessionInfo.since.value == 0L) SessionInfo.since.value = System.currentTimeMillis()
        VpnStatus.message.value = ""
        VpnStatus.state.value = VpnState.CONNECTED
        foreground("Connecte : " + profile.name)
    }

    /** Split tunneling : choix des applis qui passent (ou non) par le VPN. */
    private fun applySplit(b: Builder) {
        val mode = AppSettings.splitMode
        val apps = AppSettings.splitApps.filter { it != packageName }
        if (mode == 1 && apps.isNotEmpty()) {
            var n = 0
            for (pkg in apps) {
                try { b.addAllowedApplication(pkg); n++ } catch (e: Exception) { /* appli absente */ }
            }
            AppLog.add("Split tunneling: " + n + " appli(s) passent par le VPN, les autres sortent directement")
            if (n > 0) return
        }
        if (mode == 2) {
            var n = 0
            for (pkg in apps) {
                try { b.addDisallowedApplication(pkg); n++ } catch (e: Exception) { /* appli absente */ }
            }
            AppLog.add("Split tunneling: " + n + " appli(s) exclues du VPN")
        }
        try { b.addDisallowedApplication(packageName) } catch (e: Exception) { /* deja exclue */ }
    }

    // ------------------------------------------------------------ surveillance / reconnexion
    private fun startWatchdog() {
        if (watchdog?.isActive == true) return
        watchdog = scope.launch {
            while (isActive) {
                delay(3000)
                if (VpnStatus.state.value != VpnState.CONNECTED) continue
                if (tunnel?.isAlive() == false) handleDrop("tunnel interrompu")
            }
        }
    }

    private fun registerNetwork() {
        if (netCb != null) return
        try {
            val cm = getSystemService(ConnectivityManager::class.java)
            val req = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (VpnStatus.state.value != VpnState.CONNECTED) return
                    if (System.currentTimeMillis() - connectedAt < 6000) return
                    AppLog.add("Reseau disponible ou change: verification du tunnel")
                    scope.launch {
                        delay(2500)
                        if (VpnStatus.state.value == VpnState.CONNECTED && tunnel?.isAlive() != true)
                            handleDrop("changement de reseau")
                    }
                }

                override fun onLost(network: Network) {
                    AppLog.add("Reseau perdu")
                }
            }
            cm.registerNetworkCallback(req, cb)
            netCb = cb
        } catch (e: Exception) {
            AppLog.add("Surveillance reseau indisponible: " + e.javaClass.simpleName)
        }
    }

    private fun unregisterNetwork() {
        val cb = netCb ?: return
        try { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(cb) } catch (e: Exception) { /* deja retire */ }
        netCb = null
    }

    private fun handleDrop(reason: String) {
        if (userStopped || starting?.isActive == true) return
        val id = profileId ?: return
        AppLog.add("Connexion perdue: " + reason)
        val ks = AppSettings.killSwitch && tun != null && tproxyStarted
        if (AppSettings.autoReconnect) {
            AppLog.add(if (ks) "Reconnexion automatique (kill switch: trafic bloque pendant ce temps)" else "Reconnexion automatique")
            cleanupAttempt(ks)
            VpnStatus.state.value = VpnState.CONNECTING
            VpnStatus.message.value = "Reconnexion..."
            foreground("Reconnexion...")
            starting = scope.launch { connectWithRetries(id, ks) }
        } else if (ks) {
            cleanupAttempt(true)
            KillSwitchState.blocking.value = true
            VpnStatus.message.value = "Connexion perdue (kill switch : internet bloque)"
            VpnStatus.state.value = VpnState.ERROR
            foreground("Kill switch : internet bloque")
        } else {
            teardown("Connexion perdue", VpnState.ERROR)
            stopSelf()
        }
    }

    private fun startStats() {
        statsJob?.cancel()
        statsJob = scope.launch {
            var lu = 0L; var ld = 0L; var first = true; var tick = 0
            while (isActive) {
                delay(1000)
                val s = runCatching { TProxyService.TProxyGetStats() }.getOrNull() ?: continue
                if (s.size < 4) continue
                val up = s[1]; val down = s[3]
                if (first) { lu = up; ld = down; first = false }
                Stats.add(up - lu, down - ld); lu = up; ld = down
                tick++
                if (tick % 2 == 0 && VpnStatus.state.value == VpnState.CONNECTED) {
                    val sp = Stats.live.value
                    updateNotification("Connecte : " + profileName + "   ▲ " + Stats.fmtSpeed(sp.speedUp) + "  ▼ " + Stats.fmtSpeed(sp.speedDown))
                }
            }
        }
    }

    private fun cleanupAttempt(keepInfra: Boolean = false) {
        runCatching { tunnel?.stop() }; tunnel = null
        if (keepInfra && tun != null && tproxyStarted) return
        statsJob?.cancel()
        if (tproxyStarted) {
            runCatching { TProxyService.TProxyStopService() }
            tproxyStarted = false
        }
        runCatching { tun?.close() }; tun = null
    }

    private fun teardown(msg: String, st: VpnState) {
        AppLog.add("Arret: " + msg)
        watchdog?.cancel()
        unregisterNetwork()
        cleanupAttempt(false)
        KillSwitchState.blocking.value = false
        SessionInfo.since.value = 0L
        com.archivpn.app.share.ShareProxy.stop()
        VpnStatus.message.value = msg
        VpnStatus.state.value = st
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    override fun onRevoke() {
        userStopped = true
        teardown("VPN revoque", VpnState.IDLE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterNetwork()
        scope.cancel()
        super.onDestroy()
    }

    // ------------------------------------------------------------ notification
    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ArchiVpnService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "Deconnecter", stop
        ).build()
        return Notification.Builder(this, "vpn").setContentTitle("ARCHIVPN").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock).setContentIntent(open).setOngoing(true)
            .addAction(action).build()
    }

    private fun foreground(text: String) {
        try {
            val n = buildNotification(text)
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NOTIF_ID, n)
        } catch (e: Exception) {
            AppLog.add("Notification: " + e.javaClass.simpleName + " " + e.message)
        }
    }

    private fun updateNotification(text: String) {
        try { getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text)) }
        catch (e: Exception) { /* notification refusee : sans importance */ }
    }

    companion object {
        const val ACTION_START = "com.archivpn.START"
        const val ACTION_STOP = "com.archivpn.STOP"
        const val EXTRA_PROFILE = "profile_id"
        const val MAX_ATTEMPTS = 10
        private const val NOTIF_ID = 1
        private const val TUN_IPV4 = "198.18.0.1"
        private const val TUN_IPV6 = "fd00:a:1::1"
    }
}
