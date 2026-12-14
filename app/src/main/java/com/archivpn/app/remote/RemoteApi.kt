package com.archivpn.app.remote

import com.archivpn.app.BuildConfig
import com.archivpn.app.crypto.ConfigCodec
import com.archivpn.app.data.AppInstance
import com.archivpn.app.data.Profile
import com.archivpn.app.data.ProfileStore
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RemoteState(val maintenance: Boolean = false, val message: String = "", val disabledProtocols: List<String> = emptyList())
data class RemoteServer(val id: String, val name: String, val enabled: Boolean, val target: String?)

/**
 * Backend Supabase (REST/PostgREST). Les serveurs sont stockés sous forme de configs .archivpn chiffrées
 * (colonne `config`), jamais en clair. Écriture réservée au compte admin (JWT + RLS, voir README).
 */
object RemoteApi {
    @Volatile var token: String? = null
    val configured get() = BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()

    private fun call(method: String, path: String, body: String? = null, prefer: String? = null): String {
        val c = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + path).openConnection() as HttpURLConnection
        c.requestMethod = method; c.connectTimeout = 10000; c.readTimeout = 15000
        c.setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
        c.setRequestProperty("Authorization", "Bearer ${token ?: BuildConfig.SUPABASE_ANON_KEY}")
        c.setRequestProperty("Content-Type", "application/json")
        prefer?.let { c.setRequestProperty("Prefer", it) }
        if (body != null) { c.doOutput = true; c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val txt = (if (code in 200..299) c.inputStream else c.errorStream)?.bufferedReader()?.readText().orEmpty()
        if (code !in 200..299) throw java.io.IOException("HTTP $code $txt")
        return txt
    }

    fun signIn(email: String, password: String) {
        val r = call("POST", "/auth/v1/token?grant_type=password",
            JSONObject().put("email", email).put("password", password).toString())
        token = JSONObject(r).getString("access_token")
    }

    fun fetchState(): RemoteState {
        val a = JSONArray(call("GET", "/rest/v1/app_state?select=*&id=eq.1"))
        if (a.length() == 0) return RemoteState()
        val o = a.getJSONObject(0)
        return RemoteState(o.optBoolean("maintenance"), o.optString("message"),
            o.optString("disabled_protocols").split(",").map { it.trim() }.filter { it.isNotEmpty() })
    }

    fun publishState(s: RemoteState) {
        call("POST", "/rest/v1/app_state", JSONObject().put("id", 1).put("maintenance", s.maintenance)
            .put("message", s.message).put("disabled_protocols", s.disabledProtocols.joinToString(",")).toString(),
            "resolution=merge-duplicates")
    }

    /** Synchronise les serveurs actifs visibles par cet appareil et met en cache (hors-ligne). */
    fun syncServers(): List<Profile> {
        val me = AppInstance.id()
        val q = "/rest/v1/servers?select=*&enabled=eq.true&or=" +
            URLEncoder.encode("(target_instance.is.null,target_instance.eq.$me)", "UTF-8")
        val a = JSONArray(call("GET", q))
        val out = ArrayList<Profile>()
        for (i in 0 until a.length()) {
            val o = a.getJSONObject(i)
            val ps = ConfigCodec.importOrNull(o.getString("config"), me) ?: continue
            ps.forEachIndexed { k, p ->
                out.add(p.copy(id = o.getString("id") + "#" + k, name = o.optString("name").ifBlank { p.name },
                    remote = true, locked = true))
            }
        }
        ProfileStore.saveRemote(out)
        return out
    }

    // ---- Admin (nécessite signIn) ----
    fun listServers(): List<RemoteServer> {
        val a = JSONArray(call("GET", "/rest/v1/servers?select=id,name,enabled,target_instance&order=name"))
        return (0 until a.length()).map { val o = a.getJSONObject(it)
            RemoteServer(o.getString("id"), o.optString("name"), o.optBoolean("enabled"),
                if (o.isNull("target_instance")) null else o.getString("target_instance")) }
    }

    fun upsertServer(id: String, name: String, config: String, target: String?, enabled: Boolean = true) {
        val o = JSONObject().put("id", id).put("name", name).put("config", config).put("enabled", enabled)
            .put("target_instance", target?.ifBlank { null } ?: JSONObject.NULL)
        call("POST", "/rest/v1/servers", o.toString(), "resolution=merge-duplicates")
    }

    fun setEnabled(id: String, enabled: Boolean) {
        call("PATCH", "/rest/v1/servers?id=eq.${URLEncoder.encode(id, "UTF-8")}", JSONObject().put("enabled", enabled).toString())
    }

    fun deleteServer(id: String) { call("DELETE", "/rest/v1/servers?id=eq.${URLEncoder.encode(id, "UTF-8")}") }
}
