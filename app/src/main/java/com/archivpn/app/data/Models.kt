package com.archivpn.app.data

import org.json.JSONObject
import java.util.UUID

enum class Protocol(val label: String) {
    HTTP_PAYLOAD("HTTP Payload"),
    SNI_TLS("SNI / TLS"),
    DNS_TUNNEL("DNS Tunnel"),
    V2RAY("V2Ray / Xray"),
    SSH_PAYLOAD("SSH + Payload")
}

data class Profile(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    val protocol: Protocol = Protocol.SSH_PAYLOAD,
    val host: String = "", val port: Int = 22,
    val sni: String = "", val payload: String = "",
    val proxyHost: String = "", val proxyPort: Int = 0,
    val user: String = "", val pass: String = "",
    val v2json: String = "",
    val dnsDomain: String = "", val dnsPubKey: String = "", val dnsResolver: String = "",
    val locked: Boolean = false,
    val remote: Boolean = false,
    val expiresAt: Long = 0L          // 0 = illimitée, sinon date d'expiration (epoch ms)
) {
    fun isExpired(now: Long = System.currentTimeMillis()): Boolean = expiresAt > 0L && now > expiresAt

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id); put("name", name); put("protocol", protocol.name)
        put("host", host); put("port", port); put("sni", sni); put("payload", payload)
        put("proxyHost", proxyHost); put("proxyPort", proxyPort)
        put("user", user); put("pass", pass); put("v2json", v2json)
        put("dnsDomain", dnsDomain); put("dnsPubKey", dnsPubKey); put("dnsResolver", dnsResolver)
        put("locked", locked); put("remote", remote); put("expiresAt", expiresAt)
    }

    companion object {
        fun fromJson(o: JSONObject) = Profile(
            id = o.optString("id").ifBlank { UUID.randomUUID().toString() },
            name = o.optString("name"),
            protocol = runCatching { Protocol.valueOf(o.optString("protocol")) }
                .getOrDefault(Protocol.SSH_PAYLOAD),
            host = o.optString("host"), port = o.optInt("port", 22),
            sni = o.optString("sni"), payload = o.optString("payload"),
            proxyHost = o.optString("proxyHost"), proxyPort = o.optInt("proxyPort", 0),
            user = o.optString("user"), pass = o.optString("pass"), v2json = o.optString("v2json"),
            dnsDomain = o.optString("dnsDomain"), dnsPubKey = o.optString("dnsPubKey"),
            dnsResolver = o.optString("dnsResolver"),
            locked = o.optBoolean("locked", false), remote = o.optBoolean("remote", false),
            expiresAt = o.optLong("expiresAt", 0L)
        )
    }
}
