package com.archivpn.app.tunnel

import android.content.Context
import com.archivpn.app.data.Profile
import com.archivpn.app.data.Protocol
import java.net.InetSocketAddress
import java.net.Socket

/** Un tunnel expose un proxy SOCKS5 local (127.0.0.1:SOCKS_PORT) ; tun2socks (hev) y envoie le trafic du VPN. */
interface Tunnel {
    fun start()
    fun stop()
    /** Faux quand la connexion sous-jacente est tombée (sert à la reconnexion automatique). */
    fun isAlive(): Boolean = true
    companion object {
        const val SOCKS_PORT = 10808
        fun create(ctx: Context, p: Profile): Tunnel = when (p.protocol) {
            Protocol.V2RAY -> XrayTunnel(ctx, p)
            else -> SshTunnel(ctx, p)   // HTTP payload, SSH payload, SNI/TLS et DNS tunnel = SSH sur transport différent
        }

        fun waitPort(port: Int, timeoutMs: Long = 8000): Boolean {
            val end = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < end) {
                try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300); return true } }
                catch (_: Exception) { Thread.sleep(200) }
            }
            return false
        }
    }
}

object Payload {
    /** Substitue [host_port], [host], [port], [crlf], [cr], [lf], [protocol] et les séquences littérales \r \n. */
    fun build(tpl: String, host: String, port: Int): String = tpl
        .replace("[host_port]", "$host:$port").replace("[host]", host).replace("[port]", port.toString())
        .replace("[protocol]", "HTTP/1.1").replace("[crlf]", "\r\n").replace("[cr]", "\r").replace("[lf]", "\n")
        .replace("\\r", "\r").replace("\\n", "\n")
}
