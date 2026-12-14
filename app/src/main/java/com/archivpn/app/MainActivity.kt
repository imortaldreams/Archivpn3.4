package com.archivpn.app

import android.Manifest
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import com.archivpn.app.ui.AppRoot
import com.archivpn.app.ui.ArchivpnTheme
import com.archivpn.app.ui.MainViewModel
import com.archivpn.app.vpn.ArchiVpnService

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()

    private val vpnPerm = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == RESULT_OK) startVpn()
    }
    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    private val picker = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        uri?.let { runCatching { contentResolver.openInputStream(it)!!.bufferedReader().readText() }
            .onSuccess { t -> vm.importText(t) }.onFailure { vm.msg.value = "Lecture du fichier impossible" } }
    }
    private val saver = registerForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        uri?.let { contentResolver.openOutputStream(it)?.use { o -> o.write(vm.pendingExport.toByteArray()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Empêche captures d'écran / enregistrement des paramètres sensibles
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        if (Build.VERSION.SDK_INT >= 33) notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            ArchivpnTheme {
                AppRoot(vm,
                    onConnect = { connect() }, onDisconnect = { stopVpn() },
                    onPickFile = { picker.launch("*/*") },
                    onSaveFile = { text -> vm.pendingExport = text; saver.launch("config.archivpn") })
            }
        }
    }

    private fun connect() {
        val p = vm.selected() ?: run { vm.msg.value = "Aucun profil sélectionné"; return }
        if (vm.remoteState.value.maintenance) { vm.msg.value = vm.remoteState.value.message.ifBlank { "Maintenance en cours" }; return }
        if (p.isExpired()) { vm.msg.value = "Cette configuration a expiré. Contactez l'administrateur."; return }
        if (vm.isDisabled(p)) { vm.msg.value = "Ce protocole est désactivé par l'administrateur"; return }
        val i = VpnService.prepare(this)
        if (i != null) vpnPerm.launch(i) else startVpn()
    }

    private fun startVpn() {
        val p = vm.selected() ?: return
        ContextCompat.startForegroundService(this, Intent(this, ArchiVpnService::class.java)
            .setAction(ArchiVpnService.ACTION_START).putExtra(ArchiVpnService.EXTRA_PROFILE, p.id))
    }

    private fun stopVpn() {
        startService(Intent(this, ArchiVpnService::class.java).setAction(ArchiVpnService.ACTION_STOP))
    }
}
