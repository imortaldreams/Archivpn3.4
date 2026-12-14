package com.archivpn.app.data

/** Réglages de l'utilisateur (stockés chiffrés avec le reste). */
object AppSettings {
    private val sp get() = AppInstance.secure

    /** Se reconnecter tout seul quand le tunnel tombe ou que le réseau change. */
    var autoReconnect: Boolean
        get() = sp.getBoolean("set_auto_reconnect", true)
        set(v) { sp.edit().putBoolean("set_auto_reconnect", v).apply() }

    /** Bloque tout le trafic si le VPN tombe (l'interface VPN reste active sans tunnel derrière). */
    var killSwitch: Boolean
        get() = sp.getBoolean("set_kill_switch", false)
        set(v) { sp.edit().putBoolean("set_kill_switch", v).apply() }

    /** 0 = toutes les applis, 1 = seulement les applis choisies, 2 = toutes sauf les applis choisies. */
    var splitMode: Int
        get() = sp.getInt("set_split_mode", 0)
        set(v) { sp.edit().putInt("set_split_mode", v).apply() }

    var splitApps: Set<String>
        get() = sp.getStringSet("set_split_apps", emptySet())?.toSet() ?: emptySet()
        set(v) { sp.edit().putStringSet("set_split_apps", v.toSet()).apply() }
}
