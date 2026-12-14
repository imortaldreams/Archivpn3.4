package com.archivpn.app.tunnel

import com.archivpn.app.data.Profile
import com.archivpn.app.data.Protocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.InetSocketAddress
import java.net.Socket

object ServerPing {
    /** Les profils V2Ray et DNS Tunnel n'ont pas d'hôte TCP simple à tester. */
    fun supports(p: Profile): Boolean =
        p.protocol != Protocol.V2RAY && p.protocol != Protocol.DNS_TUNNEL && p.host.isNotBlank()

    /** Temps de connexion TCP en ms, ou null si le serveur est injoignable. */
    suspend fun ping(p: Profile, timeoutMs: Int = 4000): Long? = withContext(Dispatchers.IO) {
        val h = if (p.proxyHost.isNotBlank()) p.proxyHost else p.host
        val port = if (p.proxyHost.isNotBlank() && p.proxyPort > 0) p.proxyPort else p.port
        try {
            val t = System.nanoTime()
            Socket().use { it.connect(InetSocketAddress(h, port), timeoutMs) }
            (System.nanoTime() - t) / 1_000_000
        } catch (e: Exception) {
            null
        }
    }
}
