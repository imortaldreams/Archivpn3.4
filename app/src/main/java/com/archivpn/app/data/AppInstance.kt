package com.archivpn.app.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** ID unique d'installation + stockage chiffré (Android Keystore) + PIN admin local. */
object AppInstance {
    private lateinit var prefs: SharedPreferences
    val secure: SharedPreferences get() = prefs

    fun init(ctx: Context) {
        val key = MasterKey.Builder(ctx).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
        prefs = EncryptedSharedPreferences.create(
            ctx, "archivpn_secure", key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    fun id(): String = prefs.getString("instance_id", null)
        ?: UUID.randomUUID().toString().also { prefs.edit().putString("instance_id", it).apply() }

    /** Réservé à l'admin (écran protégé par PIN). */
    fun regenerateId(): String =
        UUID.randomUUID().toString().also { prefs.edit().putString("instance_id", it).apply() }

    // ---- PIN admin local (haché PBKDF2, jamais en clair) ----
    fun hasPin() = prefs.contains("pin_hash")

    fun setPin(pin: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit().putString("pin_salt", hex(salt)).putString("pin_hash", hex(hash(pin, salt))).apply()
    }

    /** Retourne null si OK, sinon un message d'erreur (avec verrouillage temporaire anti brute-force). */
    fun verifyPin(pin: String): String? {
        val now = System.currentTimeMillis()
        val until = prefs.getLong("pin_lock_until", 0)
        if (now < until) return "Trop d'essais. Réessayez dans ${(until - now) / 1000 + 1}s."
        val salt = unhex(prefs.getString("pin_salt", "") ?: "")
        val ok = hex(hash(pin, salt)) == prefs.getString("pin_hash", "")
        if (ok) { prefs.edit().putInt("pin_fail", 0).apply(); return null }
        val fails = prefs.getInt("pin_fail", 0) + 1
        val e = prefs.edit().putInt("pin_fail", fails)
        if (fails >= 5) { e.putLong("pin_lock_until", now + 60_000).putInt("pin_fail", 0) }
        e.apply()
        return "PIN incorrect."
    }

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(pin.toCharArray(), salt, 150_000, 256)).encoded

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16) }
}
