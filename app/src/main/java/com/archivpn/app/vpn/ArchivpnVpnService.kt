package com.archivpn.app.vpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import com.archivpn.app.MainActivity
import com.archivpn.app.data.ProfileStore
import com.archivpn.app.data.Stats
import com.archivpn.app.tunnel.Tunnel
import hev.htproxy.TProxyService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File

enum class VpnState { IDLE, CONNECTING, CONNECTED, ERROR }

object VpnStatus {
    val state = MutableStateFlow(VpnState.IDLE)
    val message = MutableStateFlow("")
}

class ArchivpnVpnService : VpnService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var tun: ParcelFileDescriptor? = null
    private var tunnel: Tunnel? = null
    private var statsJob: Job? = null
    private var starting: Job? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> { teardown("Déconnecté", VpnState.IDLE); stopSelf() }
            ACTION_START -> {
                val id = intent.getStringExtra(EXTRA_PROFILE) ?: return START_NOT_STICKY
                foreground("Connexion…")
                starting?.cancel()
                starting = scope.launch { connect(id) }
            }
        }
        return START_NOT_STICKY
    }

    private fun connect(profileId: String) {
        VpnStatus.state.value = VpnState.CONNECTING; VpnStatus.message.value = ""
        try {
            val profile = ProfileStore.get(profileId) ?: error("Profil introuvable")
            val t = Tunnel.create(this, profile); tunnel = t
            t.start()                                   // 1) vrai tunnel (SSH / Xray) => SOCKS5 local
            val fd = Builder()                          // 2) interface TUN
                .setSession("Archivpn").setMtu(1500)
                .addAddress("198.18.0.1", 32).addRoute("0.0.0.0", 0)
                .addAddress("fd00:a:1::1", 128).addRoute("::", 0)   // IPv6 capturé (puis bloqué) : pas de fuite
                .addDnsServer("198.18.0.2")             // mapdns de hev : le DNS est résolu côté serveur
                .also { runCatching { it.addDisallowedApplication(packageName) } }  // évite la boucle
                .establish() ?: error("Permission VPN refusée")
            tun = fd
            val cfg = File(filesDir, "hev.yml")         // 3) tun2socks
            cfg.writeText(
                """
                tunnel:
                  mtu: 1500
                socks5:
                  port: ${Tunnel.SOCKS_PORT}
                  address: 127.0.0.1
                  udp: 'tcp'
                mapdns:
                  address: 198.18.0.2
                  port: 53
                  network: 100.64.0.0
                  netmask: 255.192.0.0
                  cache-size: 10000
                """.trimIndent()
            )
            TProxyService.TProxyStartService(cfg.absolutePath, fd.fd)
            Stats.startSession()
            startStats()
            VpnStatus.state.value = VpnState.CONNECTED
            foreground("Connecté : ${profile.name}")
        } catch (e: Throwable) {
            teardown(e.message ?: e.javaClass.simpleName, VpnState.ERROR)
            stopSelf()
        }
    }

    private fun startStats() {
        statsJob?.cancel()
        statsJob = scope.launch {
            var lu = 0L; var ld = 0L; var first = true
            while (isActive) {
                delay(1000)
                val s = runCatching { TProxyService.TProxyGetStats() }.getOrNull() ?: continue
                if (s.size < 4) continue
                val up = s[1]; val down = s[3]          // [txPkts, txBytes, rxPkts, rxBytes]
                if (first) { lu = up; ld = down; first = false }
                Stats.add(up - lu, down - ld); lu = up; ld = down
            }
        }
    }

    private fun teardown(msg: String, st: VpnState) {
        statsJob?.cancel()
        runCatching { TProxyService.TProxyStopService() }
        runCatching { tun?.close() }; tun = null
        runCatching { tunnel?.stop() }; tunnel = null
        com.archivpn.app.share.ShareProxy.stop()
        VpnStatus.message.value = msg; VpnStatus.state.value = st
        if (Build.VERSION.SDK_INT >= 33) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }

    override fun onRevoke() { teardown("VPN révoqué", VpnState.IDLE); stopSelf() }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    private fun foreground(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("vpn", "Archivpn", NotificationManager.IMPORTANCE_LOW))
        val pi = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "vpn").setContentTitle("Archivpn").setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock).setContentIntent(pi).setOngoing(true).build()
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
            else startForeground(1, n)
        } catch (_: Exception) { /* le service VPN reste actif même sans notification */ }
    }

    companion object {
        const val ACTION_START = "com.archivpn.START"
        const val ACTION_STOP = "com.archivpn.STOP"
        const val EXTRA_PROFILE = "profile_id"
    }
}
