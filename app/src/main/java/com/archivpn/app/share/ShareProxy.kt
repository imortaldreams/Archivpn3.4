package com.archivpn.app.share

import com.archivpn.app.tunnel.Tunnel
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.InputStream
import java.net.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

data class ShareState(val active: Boolean = false, val ip: String = "", val port: Int = 8080,
                      val clients: Int = 0, val requests: Long = 0, val error: String = "")

/**
 * Proxy HTTP/HTTPS (CONNECT) sur 0.0.0.0:port. Les autres appareils (hotspot Wi-Fi) le configurent comme proxy ;
 * chaque requête sort par le SOCKS5 local du tunnel actif.
 */
object ShareProxy {
    val state = MutableStateFlow(ShareState())
    private var ss: ServerSocket? = null
    private var pool = Executors.newCachedThreadPool()
    private val seen = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var count = 0L

    fun localIp(): String {
        val ifs = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
        val pref = ifs.sortedByDescending { n -> listOf("ap", "wlan", "swlan").any { n.name.startsWith(it) } }
        for (n in pref) for (a in n.inetAddresses) if (a is Inet4Address && a.isSiteLocalAddress) return a.hostAddress ?: ""
        return "inconnue"
    }

    fun start(port: Int) {
        stop()
        try {
            pool = Executors.newCachedThreadPool(); seen.clear(); count = 0
            val s = ServerSocket(); s.reuseAddress = true; s.bind(InetSocketAddress("0.0.0.0", port)); ss = s
            state.value = ShareState(true, localIp(), port)
            pool.execute { while (true) { try { val c = s.accept(); pool.execute { handle(c) } } catch (_: Exception) { break } } }
        } catch (e: Exception) { state.value = ShareState(error = e.message ?: "Erreur") }
    }

    fun stop() { runCatching { ss?.close() }; runCatching { pool.shutdownNow() }; ss = null; state.value = ShareState(port = state.value.port) }

    private fun upstream(h: String, p: Int): Socket =
        Socket(Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", Tunnel.SOCKS_PORT))).also {
            it.connect(InetSocketAddress.createUnresolved(h, p), 15000)
        }

    private fun readLine(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) { val b = i.read(); if (b < 0) return if (sb.isEmpty()) null else sb.toString(); if (b == 10) break; if (b != 13) sb.append(b.toChar()) }
        return sb.toString()
    }

    private fun handle(c: Socket) {
        var up: Socket? = null
        try {
            seen.add(c.inetAddress.hostAddress ?: "?"); count++
            state.value = state.value.copy(clients = seen.size, requests = count)
            val i = c.getInputStream(); val o = c.getOutputStream()
            val first = readLine(i) ?: return
            val parts = first.split(" ")
            if (parts.size < 3) return
            val headers = ArrayList<String>()
            while (true) { val l = readLine(i) ?: break; if (l.isEmpty()) break; headers.add(l) }
            if (parts[0].equals("CONNECT", true)) {
                val hp = parts[1].split(":"); up = upstream(hp[0], hp.getOrNull(1)?.toInt() ?: 443)
                o.write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray()); o.flush()
            } else {
                val url = URL(parts[1]); val port = if (url.port > 0) url.port else 80
                up = upstream(url.host, port)
                val path = (url.file.ifEmpty { "/" })
                val out = up.getOutputStream()
                out.write("${parts[0]} $path ${parts[2]}\r\n".toByteArray())
                headers.filterNot { it.startsWith("Proxy-", true) }.forEach { out.write("$it\r\n".toByteArray()) }
                out.write("\r\n".toByteArray()); out.flush()
            }
            val u = up
            pool.execute { runCatching { i.copyTo(u.getOutputStream()) }; runCatching { u.close() }; runCatching { c.close() } }
            runCatching { u.getInputStream().copyTo(o) }
        } catch (_: Exception) {
        } finally { runCatching { up?.close() }; runCatching { c.close() } }
    }
}
