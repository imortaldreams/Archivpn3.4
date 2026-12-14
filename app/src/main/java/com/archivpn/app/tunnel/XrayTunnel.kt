package com.archivpn.app.tunnel

import android.content.Context
import com.archivpn.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Lance xray-core (libxray.so, injecté par le workflow) avec inbound SOCKS5 127.0.0.1:10808. */
class XrayTunnel(private val ctx: Context, private val p: Profile) : Tunnel {
    private var proc: Process? = null

    override fun start() {
        val bin = ctx.applicationInfo.nativeLibraryDir + "/libxray.so"
        require(File(bin).exists()) { "libxray.so absent (voir README / workflow)" }
        val cfg = File(ctx.filesDir, "xray.json").apply { writeText(buildConfig().toString()) }
        proc = ProcessBuilder(bin, "run", "-c", cfg.absolutePath)
            .redirectErrorStream(true)
            .apply { environment()["XRAY_LOCATION_ASSET"] = ctx.filesDir.absolutePath }
            .start()
        check(Tunnel.waitPort(Tunnel.SOCKS_PORT)) { "xray n'a pas démarré (config JSON invalide ?)" }
    }

    private fun buildConfig(): JSONObject {
        val src = JSONObject(p.v2json)
        val root = if (src.has("outbounds")) src
        else JSONObject().put("outbounds", JSONArray().put(src))   // un seul outbound collé
        root.put("inbounds", JSONArray().put(JSONObject()
            .put("tag", "socks-in").put("listen", "127.0.0.1").put("port", Tunnel.SOCKS_PORT)
            .put("protocol", "socks")
            .put("settings", JSONObject().put("udp", true).put("auth", "noauth"))
            .put("sniffing", JSONObject().put("enabled", true)
                .put("destOverride", JSONArray().put("http").put("tls")))))
        root.remove("dns"); root.remove("routing")
        return root
    }

    override fun isAlive(): Boolean = proc?.isAlive == true

    override fun stop() { runCatching { proc?.destroy() }; proc = null }
}
