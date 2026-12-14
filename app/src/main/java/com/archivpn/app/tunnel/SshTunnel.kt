package com.archivpn.app.tunnel

import android.content.Context
import android.util.Log
import com.archivpn.app.data.Profile
import com.archivpn.app.data.Protocol
import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import java.io.InputStream
import java.io.OutputStream
import java.io.PushbackInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * Transport -> [proxy HTTP éventuel] -> [TLS/SNI éventuel] -> [payload multi-requêtes] -> SSH -> SOCKS5 local (direct-tcpip).
 *  - SSH_PAYLOAD : TCP direct vers host:port, payload optionnel
 *  - HTTP_PAYLOAD: connexion au proxy distant (proxyHost:proxyPort), payload ([host_port]=host:port SSH)
 *  - SNI_TLS     : TLS avec SNI personnalisé (certificat non vérifié : domaines "fronting"), puis SSH
 *  - DNS_TUNNEL  : lance dnstt-client (libdnstt.so) -> 127.0.0.1:7000, SSH par-dessus
 *
 * Payload : chaque requête (séparée par une ligne vide) est envoyée l'une après l'autre.
 * Toutes les réponses HTTP (200, 301, 302, 101, ...) sont acceptées et ignorées ; seule la
 * couche SSH décide ensuite si la connexion est bonne.
 *
 * Correctif : certains serveurs "leurre" (CDN/edge) annoncent un Content-Length sur leur
 * réponse 301/302/403 puis basculent immédiatement en relais TCP brut : les octets qui
 * suivent ne sont pas un corps HTML, ce sont déjà les premiers octets de la bannière SSH.
 * Avant de sauter `Content-Length` octets, on vérifie donc (par un peek non consommant)
 * si ce qui suit commence par "SSH-" ; si oui, on arrête immédiatement de sauter.
 */
class SshTunnel(private val ctx: Context, private val p: Profile) : Tunnel {
    private var session: Session? = null
    private var server: SocksServer? = null
    private var dnstt: Process? = null
    private var tin: InputStream? = null
    private var tout: OutputStream? = null

    override fun start() {
        if (p.protocol == Protocol.DNS_TUNNEL) startDnstt()
        val sock = openTransport()
        val jsch = JSch()
        val s = jsch.getSession(p.user, p.host.ifBlank { "localhost" }, p.port)
        s.setPassword(p.pass)
        s.setConfig("StrictHostKeyChecking", "no")   // voir README : épingler l'empreinte en production
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.setSocketFactory(object : com.jcraft.jsch.SocketFactory {
            override fun createSocket(h: String?, port: Int): Socket = sock
            override fun getInputStream(so: Socket?): InputStream = tin!!
            override fun getOutputStream(so: Socket?): OutputStream = tout!!
        })
        s.setServerAliveInterval(10000)
        s.setServerAliveCountMax(2)
        s.connect(20000)
        session = s
        server = SocksServer("127.0.0.1", Tunnel.SOCKS_PORT) { h, port ->
            val ch = s.openChannel("direct-tcpip") as ChannelDirectTCPIP
            ch.setHost(h); ch.setPort(port); ch.setOrgIPAddress("127.0.0.1"); ch.setOrgPort(0)
            val i = ch.inputStream; val o = ch.outputStream
            ch.connect(10000)
            Conn(i, o) { ch.disconnect() }
        }.also { it.start() }
    }

    private fun startDnstt() {
        val bin = ctx.applicationInfo.nativeLibraryDir + "/libdnstt.so"
        require(java.io.File(bin).exists()) { "libdnstt.so absent (voir README / workflow)" }
        val r = p.dnsResolver.trim().ifBlank { "8.8.8.8:53" }
        val mode = when {
            r.startsWith("https://") -> listOf("-doh", r)
            r.endsWith(":853") -> listOf("-dot", r)
            else -> listOf("-udp", if (r.contains(":")) r else "$r:53")
        }
        val cmd = listOf(bin) + mode + listOf("-pubkey", p.dnsPubKey.trim(), p.dnsDomain.trim(), "127.0.0.1:$DNSTT_PORT")
        dnstt = ProcessBuilder(cmd).redirectErrorStream(true).start()
        check(Tunnel.waitPort(DNSTT_PORT)) { "dnstt-client n'a pas démarré" }
    }

    private fun openTransport(): Socket {
        val (h, port) = when {
            p.protocol == Protocol.DNS_TUNNEL -> "127.0.0.1" to DNSTT_PORT
            p.proxyHost.isNotBlank() -> p.proxyHost to p.proxyPort
            else -> p.host to p.port
        }
        var s = Socket()
        s.tcpNoDelay = true
        s.connect(InetSocketAddress(h, port), 15000)
        if (p.protocol == Protocol.SNI_TLS) {
            val trustAll = object : X509TrustManager {
                override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
                override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }
            val sc = SSLContext.getInstance("TLS"); sc.init(null, arrayOf<TrustManager>(trustAll), null)
            val sni = p.sni.ifBlank { p.host }
            val ssl = sc.socketFactory.createSocket(s, sni, port, true) as SSLSocket   // SNI = sni
            ssl.startHandshake()
            s = ssl
        }
        val pin = PushbackInputStream(s.getInputStream(), 16384)
        val out = s.getOutputStream()
        if (p.payload.isNotBlank()) {
            val full = Payload.build(p.payload, p.host, p.port)
            // une requête = un bloc terminé par une ligne vide
            val requests = full.split("\r\n\r\n")
                .map { it.trim('\r', '\n') }
                .filter { it.isNotEmpty() }
                .map { it + "\r\n\r\n" }

            for ((i, req) in requests.withIndex()) {
                val last = i == requests.lastIndex
                // Le relais peut deja avoir bascule en tunnel brut apres la reponse precedente
                // (observe : NPV Tunnel ne reçoit parfois que 2 reponses HTTP sur 3 avant la
                // banniere SSH). Envoyer quand meme la requete suivante pollue le flux SSH deja
                // ouvert avec des octets superflus -> le serveur distant coupe la connexion
                // ("connection is closed by foreign host"). On verifie donc d'abord, sans
                // consommer, si la banniere SSH a deja commence a arriver.
                if (i > 0 && peekAlreadySsh(pin, s)) {
                    note("Bascule SSH detectee avant la requete ${i + 1}/${requests.size} : envoi du payload arrete")
                    break
                }
                out.write(req.toByteArray(Charsets.ISO_8859_1)); out.flush()
                s.soTimeout = if (last) 10000 else 3000
                val r = readPayloadResponse(pin)
                note(
                    when (r) {
                        null -> "Requete ${i + 1}/${requests.size}: pas de reponse (on continue)"
                        -1 -> "Requete ${i + 1}/${requests.size}: banniere SSH recue"
                        0 -> "Requete ${i + 1}/${requests.size}: donnees non HTTP (transmises au SSH)"
                        else -> "Requete ${i + 1}/${requests.size}: reponse HTTP $r (acceptee)"
                    }
                )
                // Arret immediat des que la bascule est confirmee : bannière SSH brute (-1),
                // donnees non HTTP (0), ou reponse HTTP 101 "Switching Protocols" (succes
                // explicite) -> on n'envoie PLUS aucune requete suivante, meme s'il en restait
                // dans la sequence configuree. C'etait le bug : une bonne reponse (101) sur une
                // requete non finale n'arretait pas la boucle et polluait le flux SSH deja ouvert.
                if (r == -1 || r == 0 || r == 101) break
            }
            s.soTimeout = 0
        }
        tin = pin; tout = out
        return s
    }

    /**
     * Regarde (sans consommer) si une bannière SSH a déjà commencé à arriver, avec un court
     * délai d'attente : le relais peut avoir bascule en tunnel brut sans attendre la requête
     * suivante. Ne bloque pas longtemps si rien n'est encore là (cas normal).
     */
    private fun peekAlreadySsh(pin: PushbackInputStream, s: Socket): Boolean {
        val prevTimeout = s.soTimeout
        return try {
            s.soTimeout = 400
            val buf = ByteArray(4)
            val n = pin.read(buf, 0, 4)
            if (n <= 0) return false
            pin.unread(buf, 0, n)
            n >= 4 && String(buf, 0, 4, Charsets.ISO_8859_1) == "SSH-"
        } catch (_: SocketTimeoutException) {
            false
        } finally {
            s.soTimeout = prevTimeout
        }
    }

    /**
     * Lit une réponse HTTP sans jamais échouer sur le code.
     * Retourne : null = rien reçu, -1 = bannière SSH, 0 = autres données (remises au flux),
     * sinon le code HTTP. Les octets qui appartiennent au SSH sont toujours remis dans le flux.
     */
    private fun readPayloadResponse(pin: PushbackInputStream): Int? {
        val sb = StringBuilder()
        try {
            while (sb.length < 32768) {
                val b = pin.read()
                if (b < 0) break
                sb.append(b.toChar())
                if (sb.length == 5) {
                    if (sb.startsWith("SSH-")) {
                        pin.unread(sb.toString().toByteArray(Charsets.ISO_8859_1)); return -1
                    }
                    if (!sb.startsWith("HTTP/")) {
                        pin.unread(sb.toString().toByteArray(Charsets.ISO_8859_1)); return 0
                    }
                }
                if (sb.endsWith("\r\n\r\n")) break
            }
        } catch (_: SocketTimeoutException) {
            if (sb.isEmpty()) return null
        }
        if (sb.isEmpty()) return null
        val head = sb.toString()
        val status = head.lineSequence().firstOrNull()
            ?.split(" ")?.getOrNull(1)?.toIntOrNull() ?: return null

        // Saute le corps éventuel d'une réponse 301/302/200 (jamais pour un 101).
        // Certains serveurs "leurre" annoncent un Content-Length puis basculent aussitôt
        // en relais TCP brut : ce qui suit peut déjà être la bannière SSH. On vérifie donc
        // (sans consommer) avant chaque octet sauté, et on s'arrête dès qu'on la détecte.
        if (status != 101) {
            var left = Regex("(?i)content-length:\\s*(\\d+)").find(head)
                ?.groupValues?.get(1)?.toIntOrNull() ?: 0
            try {
                while (left > 0) {
                    val peek = ByteArray(4)
                    val n = pin.read(peek)
                    if (n <= 0) break
                    pin.unread(peek, 0, n)
                    if (n >= 4 && String(peek, 0, 4, Charsets.ISO_8859_1) == "SSH-") {
                        note("Corps annonce ($left octets restants) ignore : banniere SSH detectee avant")
                        break
                    }
                    val b = pin.read()
                    if (b < 0) break
                    left--
                }
            } catch (_: SocketTimeoutException) {}
        }
        return status
    }

    private fun note(msg: String) { Log.i("Archivpn", msg); com.archivpn.app.data.AppLog.add(msg) }

    override fun isAlive(): Boolean = session?.isConnected == true

    override fun stop() {
        runCatching { server?.stop() }; runCatching { session?.disconnect() }; runCatching { dnstt?.destroy() }
        server = null; session = null; dnstt = null
    }

    companion object { const val DNSTT_PORT = 7000 }
}
