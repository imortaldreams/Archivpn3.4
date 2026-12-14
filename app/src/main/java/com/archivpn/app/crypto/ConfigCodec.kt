package com.archivpn.app.crypto

import android.util.Base64
import com.archivpn.app.BuildConfig
import com.archivpn.app.data.Profile
import org.json.JSONArray
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Format .archivpn :  ARCHIVPN1.<b64url(header JSON)>.<b64url(salt16 | iv12 | AES-256-GCM(payload))>
 *  - header = {"v":1,"t":"<targetAppInstanceId ou vide>"}  (en clair pour pouvoir refuser proprement)
 *  - clé = PBKDF2-HMAC-SHA256(CONFIG_SECRET + "|" + target, salt, 120k)
 *  - le header est authentifié (AAD) : modifier "t" casse le déchiffrement (tag GCM).
 */
object ConfigCodec {
    class ConfigException(msg: String) : Exception(msg)

    private const val PREFIX = "ARCHIVPN1"
    private val rnd = SecureRandom()

    private fun key(target: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec((BuildConfig.CONFIG_SECRET + "|" + target).toCharArray(), salt, 120_000, 256)
        return SecretKeySpec(SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded, "AES")
    }

    private fun b64(b: ByteArray) = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    private fun unb64(s: String) = Base64.decode(s, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    fun export(profiles: List<Profile>, targetId: String?, locked: Boolean, days: Int = 0): String {
        val exp = if (days > 0) System.currentTimeMillis() + days * 86_400_000L else 0L
        val target = targetId?.trim().orEmpty()
        val arr = JSONArray(); profiles.forEach { arr.put(it.copy(locked = locked || it.locked, remote = false, expiresAt = if (exp > 0L) exp else it.expiresAt).toJson()) }
        val body = JSONObject().put("created", System.currentTimeMillis()).put("profiles", arr).toString().toByteArray()
        val header = JSONObject().put("v", 1).put("t", target).toString().toByteArray()
        val salt = ByteArray(16).also { rnd.nextBytes(it) }
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key(target, salt), GCMParameterSpec(128, iv))
        c.updateAAD(header)
        return "$PREFIX.${b64(header)}.${b64(salt + iv + c.doFinal(body))}"
    }

    /** @throws ConfigException avec un message explicite pour l'utilisateur */
    fun import(text: String, myId: String): List<Profile> {
        val parts = text.trim().split(".")
        if (parts.size != 3 || parts[0] != PREFIX) throw ConfigException("Fichier .archivpn invalide.")
        try {
            val headerBytes = unb64(parts[1])
            val target = JSONObject(String(headerBytes)).optString("t")
            if (target.isNotEmpty() && target != myId)
                throw ConfigException("Cette configuration est liée à un autre appareil. Importation refusée.")
            val blob = unb64(parts[2])
            val salt = blob.copyOfRange(0, 16); val iv = blob.copyOfRange(16, 28)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key(target, salt), GCMParameterSpec(128, iv))
            c.updateAAD(headerBytes)
            val body = JSONObject(String(c.doFinal(blob, 28, blob.size - 28)))
            val a = body.getJSONArray("profiles")
            val all = (0 until a.length()).map {
                // nouvel id local pour éviter les collisions
                Profile.fromJson(a.getJSONObject(it)).copy(id = java.util.UUID.randomUUID().toString(), remote = false)
            }
            val valid = all.filterNot { it.isExpired() }
            if (all.isNotEmpty() && valid.isEmpty()) throw ConfigException("Cette configuration a expiré.")
            return valid
        } catch (e: ConfigException) { throw e }
        catch (e: GeneralSecurityException) { throw ConfigException("Configuration altérée ou clé incompatible.") }
        catch (e: Exception) { throw ConfigException("Fichier .archivpn illisible.") }
    }

    /** Pour la synchro distante : décode en tolérant un autre ciblage (retourne null). */
    fun importOrNull(text: String, myId: String): List<Profile>? = try { import(text, myId) } catch (_: ConfigException) { null }
}
