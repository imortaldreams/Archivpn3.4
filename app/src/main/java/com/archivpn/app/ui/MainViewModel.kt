package com.archivpn.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.archivpn.app.crypto.ConfigCodec
import com.archivpn.app.data.AppInstance
import com.archivpn.app.data.Profile
import com.archivpn.app.data.ProfileStore
import com.archivpn.app.remote.RemoteApi
import com.archivpn.app.remote.RemoteServer
import com.archivpn.app.remote.RemoteState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainViewModel(app: Application) : AndroidViewModel(app) {
    val profiles = MutableStateFlow(ProfileStore.all())
    val selectedId = MutableStateFlow(ProfileStore.selectedId)
    val remoteState = MutableStateFlow(RemoteState())
    val msg = MutableStateFlow<String?>(null)
    val instanceId = MutableStateFlow(AppInstance.id())
    val adminUnlocked = MutableStateFlow(false)
    val adminLogged = MutableStateFlow(false)
    val servers = MutableStateFlow<List<RemoteServer>>(emptyList())
    val exportText = MutableStateFlow("")
    var pendingExport = ""

    init { sync() }

    fun reload() { profiles.value = ProfileStore.all() }

    fun select(id: String) { ProfileStore.selectedId = id; selectedId.value = id }

    fun selected(): Profile? = profiles.value.firstOrNull { it.id == selectedId.value }
        ?: profiles.value.firstOrNull()

    fun isDisabled(p: Profile) = remoteState.value.disabledProtocols.contains(p.protocol.name)

    fun sync() = viewModelScope.launch(Dispatchers.IO) {
        if (!RemoteApi.configured) return@launch
        try { remoteState.value = RemoteApi.fetchState(); RemoteApi.syncServers(); reload() }
        catch (e: Exception) { msg.value = "Hors-ligne : cache local utilisé" }
    }

    fun save(p: Profile) { ProfileStore.upsertLocal(p); reload() }
    fun delete(id: String) { ProfileStore.deleteLocal(id); reload() }

    fun importText(t: String) {
        try {
            val list = ConfigCodec.import(t, AppInstance.id())
            list.forEach { ProfileStore.upsertLocal(it) }; reload()
            msg.value = "${list.size} configuration(s) importée(s)"
        } catch (e: ConfigCodec.ConfigException) { msg.value = e.message }
    }

    fun unlockAdmin(pin: String): String? {
        val err = AppInstance.verifyPin(pin)
        if (err == null) adminUnlocked.value = true
        return err
    }

    fun createPin(pin: String) { AppInstance.setPin(pin); adminUnlocked.value = true }

    fun adminLogin(email: String, pass: String) = viewModelScope.launch(Dispatchers.IO) {
        try { RemoteApi.signIn(email, pass); adminLogged.value = true; refreshServers() }
        catch (e: Exception) { msg.value = "Connexion admin échouée : ${e.message}" }
    }

    fun refreshServers() = viewModelScope.launch(Dispatchers.IO) {
        try { servers.value = RemoteApi.listServers() } catch (e: Exception) { msg.value = e.message }
    }

    fun generate(selected: List<Profile>, target: String, locked: Boolean, days: Int = 0) {
        exportText.value = if (selected.isEmpty()) "" else ConfigCodec.export(selected, target.ifBlank { null }, locked, days)
    }

    fun publish(p: Profile, target: String, locked: Boolean, days: Int = 0) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val cfg = ConfigCodec.export(listOf(p), target.ifBlank { null }, locked, days)
            RemoteApi.upsertServer(p.id, p.name, cfg, target.ifBlank { null })
            msg.value = "Serveur publié"; refreshServers()
        } catch (e: Exception) { msg.value = "Échec publication : ${e.message}" }
    }

    fun toggleServer(s: RemoteServer) = viewModelScope.launch(Dispatchers.IO) {
        try { RemoteApi.setEnabled(s.id, !s.enabled); refreshServers() } catch (e: Exception) { msg.value = e.message }
    }

    fun deleteServer(s: RemoteServer) = viewModelScope.launch(Dispatchers.IO) {
        try { RemoteApi.deleteServer(s.id); refreshServers() } catch (e: Exception) { msg.value = e.message }
    }

    fun publishState(s: RemoteState) = viewModelScope.launch(Dispatchers.IO) {
        try { RemoteApi.publishState(s); remoteState.value = s; msg.value = "État publié" } catch (e: Exception) { msg.value = e.message }
    }

    fun regenerateId() { instanceId.value = AppInstance.regenerateId() }
}
