package com.archivpn.app

import android.app.ActivityManager
import android.app.Application
import android.os.Build
import com.archivpn.app.data.AppInstance
import com.archivpn.app.data.AppLog
import com.archivpn.app.data.Stats

class ArchivpnApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            AppLog.add("CRASH (" + t.name + "): " + android.util.Log.getStackTraceString(e).take(1800))
            prev?.uncaughtException(t, e)
        }
        AppInstance.init(this)
        Stats.init(this)
        logLastExitIfCrash()
        AppLog.add("ARCHIVPN demarre [build-2026-12-14-02] (Android API " + Build.VERSION.SDK_INT + ")")
    }

    /**
     * Capture les arrets de process precedents (crashs natifs inclus, ex: libhev-socks5-tunnel.so)
     * invisibles au handler Kotlin/Java ci-dessus. Aucun filtre par type de raison : tout est
     * logge brut pour diagnostic, meme si le code "reason" ne correspond pas a un crash classique.
     */
    private fun logLastExitIfCrash() {
        if (Build.VERSION.SDK_INT < 30) {
            AppLog.add("Diagnostic crash natif indisponible (Android < 11)")
            return
        }
        try {
            val am = getSystemService(ActivityManager::class.java)
            val prefs = getSharedPreferences("archivpn_crash", MODE_PRIVATE)
            val lastSeen = prefs.getLong("last_ts", 0L)
            var newest = lastSeen
            val reasons = am.getHistoricalProcessExitReasons(packageName, 0, 10)
            AppLog.add("Diagnostic: " + reasons.size + " raison(s) d'arret connues, lastSeen=" + lastSeen)
            for (r in reasons) {
                if (r.timestamp > newest) newest = r.timestamp
                if (r.timestamp <= lastSeen) continue
                AppLog.add("=== Arret precedent: reason=" + r.reason + " status=" + r.status + " desc=" + r.description + " ===")
                runCatching {
                    r.traceInputStream?.bufferedReader()?.use { br ->
                        br.readText().lineSequence().take(60).forEach { AppLog.add(it) }
                    }
                }
            }
            if (newest > lastSeen) prefs.edit().putLong("last_ts", newest).apply()
        } catch (e: Throwable) {
            AppLog.add("Diagnostic crash natif: " + e.javaClass.simpleName + " " + e.message)
        }
    }
}
