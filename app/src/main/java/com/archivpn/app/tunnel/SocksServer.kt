package com.archivpn.app.tunnel

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class Conn(val input: InputStream, val output: OutputStream, val close: () -> Unit)
fun interface Upstream { fun open(host: String, port: Int): Conn }

/** Serveur SOCKS5 (CONNECT) local ; chaque connexion est relayée par [upstream] (ex. canal SSH direct-tcpip). */
class SocksServer(private val bind: String, private val port: Int, private val upstream: Upstream) {
    private var ss: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    @Volatile private var running = false

    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(InetAddress.getByName(bind), port))
        ss = s; running = true
        pool.execute {
            while (running) {
                try { val c = s.accept(); pool.execute { handle(c) } } catch (_: Exception) { break }
            }
        }
    }

    fun stop() { running = false; runCatching { ss?.close() }; pool.shutdownNow() }

    private fun reply(o: OutputStream, code: Int) {
        o.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0)); o.flush()
    }

    private fun pipe(a: InputStream, b: OutputStream) {
        val buf = ByteArray(16384)
        while (true) { val n = a.read(buf); if (n < 0) break; b.write(buf, 0, n); b.flush() }
    }

    private fun handle(c: Socket) {
        var conn: Conn? = null
        try {
            c.tcpNoDelay = true
            val i = DataInputStream(c.getInputStream()); val o = c.getOutputStream()
            if (i.readUnsignedByte() != 5) return
            val n = i.readUnsignedByte(); i.readFully(ByteArray(n))
            o.write(byteArrayOf(5, 0)); o.flush()
            i.readUnsignedByte()
            val cmd = i.readUnsignedByte(); i.readUnsignedByte()
            val host = when (i.readUnsignedByte()) {
                1 -> ByteArray(4).also { i.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                3 -> ByteArray(i.readUnsignedByte()).also { i.readFully(it) }.let { String(it) }
                4 -> ByteArray(16).also { i.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
                else -> { reply(o, 8); return }
            } ?: return
            val port = i.readUnsignedShort()
            if (cmd != 1) { reply(o, 7); return }
            conn = try { upstream.open(host, port) } catch (e: Exception) { reply(o, 5); return }
            reply(o, 0)
            val cn = conn
            pool.execute {
                runCatching { pipe(c.getInputStream(), cn.output) }
                runCatching { cn.close() }; runCatching { c.close() }
            }
            runCatching { pipe(cn.input, o) }
        } catch (_: Exception) {
        } finally {
            runCatching { conn?.close?.invoke() }; runCatching { c.close() }
        }
    }
}
