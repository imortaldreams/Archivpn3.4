package com.archivpn.app.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow

/** Profils locaux + profils distants (cache hors-ligne), tous stockés chiffrés. */
object ProfileStore {
    private val p get() = AppInstance.secure

    private fun read(key: String): List<Profile> {
        val raw = p.getString(key, null) ?: return emptyList()
        return runCatching {
            val a = JSONArray(raw)
            (0 until a.length()).map { Profile.fromJson(a.getJSONObject(it)) }
        }.getOrDefault(emptyList())
    }

    private fun write(key: String, list: List<Profile>) {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        p.edit().putString(key, a.toString()).apply()
    }

    fun local() = read("local")
    fun remote() = read("remote")
    fun all() = local() + remote()
    fun get(id: String) = all().firstOrNull { it.id == id }

    fun upsertLocal(pr: Profile) {
        val l = local().toMutableList()
        val i = l.indexOfFirst { it.id == pr.id }
        if (i >= 0) l[i] = pr else l.add(pr)
        write("local", l)
    }

    fun deleteLocal(id: String) = write("local", local().filterNot { it.id == id })
    fun saveRemote(list: List<Profile>) = write("remote", list.map { it.copy(remote = true, locked = true) })

    var selectedId: String?
        get() = p.getString("selected", null)
        set(v) { p.edit().putString("selected", v).apply() }
}

/** Compteurs de consommation (session / aujourd'hui / total) + débit instantané. */
object Stats {
    data class Snapshot(
        val speedUp: Long = 0, val speedDown: Long = 0,
        val sessionUp: Long = 0, val sessionDown: Long = 0,
        val todayUp: Long = 0, val todayDown: Long = 0,
        val totalUp: Long = 0, val totalDown: Long = 0
    )

    val live = MutableStateFlow(Snapshot())
    private lateinit var sp: SharedPreferences
    private var sessUp = 0L
    private var sessDown = 0L

    fun init(c: Context) { sp = c.getSharedPreferences("traffic", Context.MODE_PRIVATE); publish(0, 0) }

    private fun day() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun startSession() { sessUp = 0; sessDown = 0; publish(0, 0) }

    @Synchronized
    fun add(up: Long, down: Long, intervalMs: Long = 1000) {
        if (up < 0 || down < 0) return
        if (sp.getString("day", "") != day()) sp.edit().putString("day", day()).putLong("tu", 0).putLong("td", 0).apply()
        sp.edit()
            .putLong("tu", sp.getLong("tu", 0) + up).putLong("td", sp.getLong("td", 0) + down)
            .putLong("Tu", sp.getLong("Tu", 0) + up).putLong("Td", sp.getLong("Td", 0) + down).apply()
        sessUp += up; sessDown += down
        publish(up * 1000 / intervalMs, down * 1000 / intervalMs)
    }

    fun reset() {
        sp.edit().clear().apply(); sessUp = 0; sessDown = 0; publish(0, 0)
    }

    private fun publish(su: Long, sd: Long) {
        live.value = Snapshot(
            su, sd, sessUp, sessDown,
            sp.getLong("tu", 0), sp.getLong("td", 0), sp.getLong("Tu", 0), sp.getLong("Td", 0)
        )
    }

    fun fmtBytes(b: Long): String = when {
        b >= 1L shl 30 -> "%.2f GB".format(b / 1073741824.0)
        b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
        else -> "%.0f KB".format(b / 1024.0)
    }

    fun fmtSpeed(bps: Long): String =
        if (bps >= 1 shl 20) "%.2f MB/s".format(bps / 1048576.0) else "%.1f KB/s".format(bps / 1024.0)
}
