@file:OptIn(ExperimentalMaterial3Api::class)

package com.archivpn.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.archivpn.app.data.AppSettings
import com.archivpn.app.data.Profile
import com.archivpn.app.data.Protocol
import com.archivpn.app.remote.RemoteApi
import com.archivpn.app.remote.RemoteState
import com.archivpn.app.share.ShareProxy
import com.archivpn.app.tunnel.ServerPing
import com.archivpn.app.vpn.VpnState
import com.archivpn.app.vpn.VpnStatus
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private fun clip(c: Context, text: String) {
    (c.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("archivpn", text))
}

private data class TabSpec(val label: String, val icon: ImageVector)

// ------------------------------------------------------------------ NAVIGATION
@Composable
fun AppRoot(vm: MainViewModel, onConnect: () -> Unit, onDisconnect: () -> Unit,
            onPickFile: () -> Unit, onSaveFile: (String) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val snack = remember { SnackbarHostState() }
    val msg by vm.msg.collectAsState()
    LaunchedEffect(msg) { msg?.let { snack.showSnackbar(it); vm.msg.value = null } }
    val tabs = listOf(
        TabSpec("Connect", Icons.Default.PowerSettingsNew),
        TabSpec("Serveurs", Icons.Default.Dns),
        TabSpec("Partage", Icons.Default.Wifi),
        TabSpec("Journal", Icons.Default.Description),
        TabSpec("Contact", Icons.Default.Chat),
        TabSpec("Profil", Icons.Default.AdminPanelSettings)
    )
    Scaffold(
        containerColor = Bg,
        snackbarHost = { SnackbarHost(snack) { d -> Snackbar(d, containerColor = Raised, contentColor = Ivory, actionColor = Gold) } },
        bottomBar = {
            NavigationBar(
                containerColor = CardBg,
                tonalElevation = 0.dp,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(26.dp))
                    .border(1.dp, Hairline, RoundedCornerShape(26.dp))
            ) {
                tabs.forEachIndexed { i, t ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i },
                        icon = { Icon(t.icon, t.label) },
                        label = { Text(t.label, fontSize = 10.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Gold, selectedTextColor = Gold, indicatorColor = Gold.copy(alpha = 0.18f),
                            unselectedIconColor = Muted, unselectedTextColor = Muted
                        )
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Crossfade(targetState = tab, animationSpec = tween(180), label = "tab") { t ->
                when (t) {
                    0 -> HomeScreen(vm, onConnect, onDisconnect)
                    1 -> ProfilesScreen(vm, onPickFile)
                    2 -> ShareScreen()   // Journal puis Contact juste en dessous
                    3 -> LogsPage()
                    4 -> ContactScreen()
                    else -> AccountScreen(vm, onSaveFile)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ PROFILS
private fun protocolIcon(p: Protocol): ImageVector = when (p) {
    Protocol.HTTP_PAYLOAD -> Icons.Default.Language
    Protocol.SNI_TLS -> Icons.Default.Lock
    Protocol.DNS_TUNNEL -> Icons.Default.Dns
    Protocol.V2RAY -> Icons.Default.Bolt
    Protocol.SSH_PAYLOAD -> Icons.Default.Terminal
}

@Composable
fun ProfilesScreen(vm: MainViewModel, onPickFile: () -> Unit) {
    val profiles by vm.profiles.collectAsState()
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Profile?>(null) }
    val scope = rememberCoroutineScope()
    val pings = remember { mutableStateMapOf<String, Long>() }   // -1 = injoignable, -2 = non applicable
    fun testAll() {
        scope.launch {
            profiles.forEach { pr ->
                launch { pings[pr.id] = if (ServerPing.supports(pr)) (ServerPing.ping(pr) ?: -1L) else -2L }
            }
        }
    }
    LaunchedEffect(profiles.size) { testAll() }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ScreenHeader("Profils", "Vos serveurs et configurations")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = { editing = Profile(name = "Nouveau") }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Ajouter")
            }
            OutlinedButton(onClick = onPickFile, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.FolderOpen, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Fichier")
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                vm.importText(cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty())
            }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Coller")
            }
            OutlinedButton(onClick = { testAll() }, modifier = Modifier.weight(1f)) {
                Icon(Icons.Default.NetworkCheck, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Tester")
            }
        }
        if (profiles.isEmpty()) {
            Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Default.Dns, null, tint = Muted, modifier = Modifier.size(40.dp))
                Spacer(Modifier.height(12.dp))
                Text("Aucun profil pour l'instant", style = MaterialTheme.typography.titleMedium, color = Ivory)
                Text(
                    "Ajoutez un serveur ou importez la configuration envoyée par l'administrateur.",
                    style = MaterialTheme.typography.bodyMedium, color = Muted,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        } else {
            NeonCard {
                profiles.forEachIndexed { i, p ->
                    if (i > 0) HairlineDivider()
                    ProfileRow(p, pings[p.id], onEdit = { editing = p }, onDelete = { vm.delete(p.id) })
                }
            }
        }
    }
    editing?.let { p -> ProfileDialog(p, onDismiss = { editing = null }, onSave = { vm.save(it); editing = null }) }
}

@Composable
private fun ProfileRow(p: Profile, ms: Long?, onEdit: () -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Raised), contentAlignment = Alignment.Center) {
            Icon(protocolIcon(p.protocol), null, tint = Gold, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, color = Ivory)
                if (p.locked) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.Lock, "Verrouillé", tint = Muted, modifier = Modifier.size(14.dp))
                }
            }
            Text(p.protocol.label, style = MaterialTheme.typography.bodySmall, color = Muted)
            val dot = when { ms == null -> Muted; ms == -2L -> Muted; ms < 0L -> Red; ms < 400L -> Green; else -> Gold }
            val txt = when { ms == null -> "test en cours…"; ms == -2L -> "test non applicable"; ms < 0L -> "injoignable"; else -> "$ms ms" }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Spacer(Modifier.width(6.dp))
                Text(txt, style = MaterialTheme.typography.bodySmall, color = dot)
            }
            if (p.expiresAt > 0L)
                Text(
                    if (p.isExpired()) "Expirée" else "Valable jusqu'au " + SimpleDateFormat("dd/MM/yyyy", Locale.getDefault()).format(Date(p.expiresAt)),
                    style = MaterialTheme.typography.bodySmall, color = if (p.isExpired()) Red else Gold
                )
            Text(
                if (p.locked) "Paramètres masqués par l'administrateur" else "${p.host}:${p.port}",
                style = MaterialTheme.typography.bodySmall, color = Muted
            )
        }
        if (!p.locked) IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "Modifier", tint = Muted) }
        if (!p.remote) IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "Supprimer", tint = Red) }
    }
}

@Composable
fun ProfileDialog(init: Profile, onDismiss: () -> Unit, onSave: (Profile) -> Unit) {
    var p by remember { mutableStateOf(init) }
    var menu by remember { mutableStateOf(false) }
    fun f(label: String, v: String, set: (String) -> Unit, pw: Boolean = false) = @Composable {
        OutlinedTextField(v, set, label = { Text(label) }, singleLine = !label.contains("JSON") && !label.contains("Payload"),
            modifier = Modifier.fillMaxWidth(),
            visualTransformation = if (pw) androidx.compose.ui.text.input.PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None)
    }
    AlertDialog(onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = { onSave(p) }) { Text("Enregistrer") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
        title = { Text("Profil") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                f("Nom", p.name, { p = p.copy(name = it) })()
                Box { OutlinedButton(onClick = { menu = true }) { Text(p.protocol.label) }
                    DropdownMenu(menu, { menu = false }) { Protocol.values().forEach { pr ->
                        DropdownMenuItem(text = { Text(pr.label) }, onClick = { p = p.copy(protocol = pr); menu = false }) } } }
                if (p.protocol == Protocol.V2RAY) {
                    f("Config Xray JSON (outbound ou config complète)", p.v2json, { p = p.copy(v2json = it) })()
                } else {
                    f("Hôte SSH", p.host, { p = p.copy(host = it) })()
                    f("Port", p.port.toString(), { p = p.copy(port = it.toIntOrNull() ?: 0) })()
                    f("Utilisateur", p.user, { p = p.copy(user = it) })()
                    f("Mot de passe", p.pass, { p = p.copy(pass = it) }, true)()
                    if (p.protocol == Protocol.SNI_TLS) f("SNI", p.sni, { p = p.copy(sni = it) })()
                    if (p.protocol == Protocol.HTTP_PAYLOAD || p.protocol == Protocol.SSH_PAYLOAD) {
                        f("Proxy distant (hôte, optionnel)", p.proxyHost, { p = p.copy(proxyHost = it) })()
                        f("Proxy port", p.proxyPort.toString(), { p = p.copy(proxyPort = it.toIntOrNull() ?: 0) })()
                    }
                    if (p.protocol != Protocol.DNS_TUNNEL)
                        f("Payload ([host_port] [crlf] …)", p.payload, { p = p.copy(payload = it) })()
                    if (p.protocol == Protocol.DNS_TUNNEL) {
                        f("Domaine NS du tunnel", p.dnsDomain, { p = p.copy(dnsDomain = it) })()
                        f("Clé publique dnstt", p.dnsPubKey, { p = p.copy(dnsPubKey = it) })()
                        f("Résolveur (IP:53 ou https://… DoH)", p.dnsResolver, { p = p.copy(dnsResolver = it) })()
                    }
                }
            }
        })
}

// ------------------------------------------------------------------ PARTAGE
@Composable
fun ShareScreen() {
    val st by ShareProxy.state.collectAsState()
    val vpn by VpnStatus.state.collectAsState()
    val ctx = LocalContext.current
    var port by remember { mutableStateOf("8080") }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ScreenHeader("Partage", "Prêtez votre connexion VPN à vos autres appareils")
        NeonCard {
            listOf(
                "Activez le point d'accès Wi-Fi d'Android.",
                "Démarrez le partage ci-dessous.",
                "Sur l'autre appareil, réglez le proxy HTTP sur l'adresse affichée."
            ).forEachIndexed { i, step ->
                Row(verticalAlignment = Alignment.Top) {
                    Box(Modifier.size(24.dp).border(1.dp, Gold, CircleShape), contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = Gold, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(12.dp))
                    Text(step, style = MaterialTheme.typography.bodyMedium, color = Ivory)
                }
            }
        }
        NeonCard {
            OutlinedTextField(
                port, { port = it.filter(Char::isDigit) }, label = { Text("Port d'écoute") },
                singleLine = true, enabled = !st.active, modifier = Modifier.fillMaxWidth()
            )
            Button(
                enabled = vpn == VpnState.CONNECTED || st.active, modifier = Modifier.fillMaxWidth(),
                onClick = { if (st.active) ShareProxy.stop() else ShareProxy.start(port.toIntOrNull() ?: 8080) }
            ) { Text(if (st.active) "Arrêter le partage" else "Démarrer le partage") }
            if (vpn != VpnState.CONNECTED && !st.active)
                Text("Connectez d'abord le VPN.", style = MaterialTheme.typography.bodySmall, color = Gold)
        }
        NeonCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (st.active) Green else Muted))
                Spacer(Modifier.width(8.dp))
                Text(if (st.active) "Partage actif" else "Partage inactif", style = MaterialTheme.typography.titleMedium, color = Ivory)
            }
            if (st.active) {
                Text("${st.ip}:${st.port}", fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Gold)
                Text("${st.clients} appareil(s) connecté(s), ${st.requests} requêtes relayées", style = MaterialTheme.typography.bodySmall, color = Muted)
                TextButton(onClick = { clip(ctx, "${st.ip}:${st.port}") }) { Text("Copier l'adresse") }
            }
            if (st.error.isNotBlank()) Text(st.error, color = Red, style = MaterialTheme.typography.bodySmall)
        }
    }
}

// ------------------------------------------------------------------ COMPTE / ADMIN
@Composable
fun AccountScreen(vm: MainViewModel, onSaveFile: (String) -> Unit) {
    val ctx = LocalContext.current
    val id by vm.instanceId.collectAsState()
    val unlocked by vm.adminUnlocked.collectAsState()
    var pinDialog by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        ScreenHeader("Compte", "Votre installation et vos réglages")
        NeonCard {
            SectionTitle("Identifiant de cette installation")
            Text(id, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Ivory)
            Text("Communiquez-le à l'administrateur pour recevoir une configuration réservée à cet appareil.", style = MaterialTheme.typography.bodySmall, color = Muted)
            TextButton(onClick = { clip(ctx, id); vm.msg.value = "Identifiant copié" }) {
                Icon(Icons.Default.ContentCopy, null, Modifier.size(16.dp)); Spacer(Modifier.width(8.dp)); Text("Copier l'identifiant")
            }
        }
        SettingsCard()
        if (!unlocked) OutlinedButton(onClick = { pinDialog = true }, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Default.AdminPanelSettings, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Accès administrateur")
        }
        else AdminPanel(vm, onSaveFile)
    }
    if (pinDialog) PinDialog(vm) { pinDialog = false }
}

@Composable
fun PinDialog(vm: MainViewModel, onClose: () -> Unit) {
    val has = remember { com.archivpn.app.data.AppInstance.hasPin() }
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf<String?>(null) }
    AlertDialog(onDismissRequest = onClose,
        title = { Text(if (has) "PIN administrateur" else "Créer un PIN admin (6+ chiffres)") },
        text = { Column {
            OutlinedTextField(pin, { pin = it.filter(Char::isDigit) }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword))
            err?.let { Text(it, color = Red) } } },
        confirmButton = { TextButton(onClick = {
            if (has) { err = vm.unlockAdmin(pin); if (err == null) onClose() }
            else if (pin.length >= 6) { vm.createPin(pin); onClose() } else err = "6 chiffres minimum"
        }) { Text("Valider") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } })
}

@Composable
fun AdminPanel(vm: MainViewModel, onSaveFile: (String) -> Unit) {
    val ctx = LocalContext.current
    val profiles by vm.profiles.collectAsState()
    val logged by vm.adminLogged.collectAsState()
    val servers by vm.servers.collectAsState()
    val export by vm.exportText.collectAsState()
    var target by remember { mutableStateOf("") }
    var lock by remember { mutableStateOf(true) }
    var days by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var email by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var maint by remember { mutableStateOf(false) }
    var banner by remember { mutableStateOf("") }
    var disabled by remember { mutableStateOf("") }

    NeonCard {
        SectionTitle("Générateur de configuration chiffrée")
        profiles.filter { !it.remote && !it.locked }.forEach { p ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(p.id in chosen, { chosen = if (it) chosen + p.id else chosen - p.id }); Text(p.name)
            }
        }
        OutlinedTextField(target, { target = it }, label = { Text("AppInstanceID cible (vide = tout appareil)") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(days, { days = it.filter(Char::isDigit) }, label = { Text("Validité en jours (vide = illimitée)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(lock, { lock = it }); Text("Masquer / verrouiller (isLocked)") }
        Button(onClick = { vm.generate(profiles.filter { it.id in chosen }, target, lock, days.toIntOrNull() ?: 0) }) { Text("Générer") }
        if (export.isNotBlank()) {
            Text(export.take(80) + "…", fontSize = 11.sp, color = Muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clip(ctx, export); vm.msg.value = "Copié" }) { Text("Copier") }
                OutlinedButton(onClick = { onSaveFile(export) }) { Text(".archivpn") }
            }
            qr(export)?.let { Image(it.asImageBitmap(), "QR", Modifier.size(220.dp).background(Color.White)) }
                ?: Text("Trop long pour un QR : utilisez le fichier ou le presse-papiers.", fontSize = 12.sp, color = Muted)
        }
    }

    NeonCard {
        SectionTitle("Serveur distant (Supabase)")
        if (!RemoteApi.configured) Text("SUPABASE_URL / SUPABASE_ANON_KEY non configurés (voir README).", color = Muted)
        else if (!logged) {
            OutlinedTextField(email, { email = it }, label = { Text("Email admin") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(pass, { pass = it }, label = { Text("Mot de passe") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            Button(onClick = { vm.adminLogin(email, pass) }) { Text("Connexion") }
        } else {
            Text("Publier les profils cochés (cible/verrou ci-dessus) :", fontSize = 12.sp, color = Muted)
            Button(onClick = { profiles.filter { it.id in chosen }.forEach { vm.publish(it, target, lock, days.toIntOrNull() ?: 0) } }) { Text("Publier") }
            servers.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text(s.name); Text(if (s.target == null) "tous appareils" else "ciblé", fontSize = 11.sp, color = Muted) }
                    Switch(s.enabled, { vm.toggleServer(s) })
                    IconButton(onClick = { vm.deleteServer(s) }) { Icon(Icons.Default.Delete, "Supprimer", tint = Red) }
                }
            }
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) { Switch(maint, { maint = it }); Spacer(Modifier.width(8.dp)); Text("Mode maintenance") }
            OutlinedTextField(banner, { banner = it }, label = { Text("Message / annonce") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(disabled, { disabled = it }, label = { Text("Protocoles désactivés (ex: V2RAY,DNS_TUNNEL)") }, modifier = Modifier.fillMaxWidth())
            Button(onClick = { vm.publishState(RemoteState(maint, banner, disabled.split(",").map { it.trim() }.filter { it.isNotEmpty() })) }) { Text("Publier l'état") }
        }
    }
    OutlinedButton(onClick = { vm.regenerateId() }, modifier = Modifier.fillMaxWidth()) { Text("Régénérer l'ID d'installation") }
}

// ------------------------------------------------------------------ RÉGLAGES
@Composable
private fun SettingRow(icon: ImageVector, title: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = Gold, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = Ivory)
            Text(desc, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        Switch(checked, onChange)
    }
}

@Composable
fun SettingsCard() {
    var auto by remember { mutableStateOf(AppSettings.autoReconnect) }
    var kill by remember { mutableStateOf(AppSettings.killSwitch) }
    var mode by remember { mutableStateOf(AppSettings.splitMode) }
    var count by remember { mutableStateOf(AppSettings.splitApps.size) }
    var picker by remember { mutableStateOf(false) }
    NeonCard {
        SectionTitle("Réglages de connexion")
        SettingRow(Icons.Default.Autorenew, "Reconnexion automatique", "Relance le tunnel si la connexion tombe ou si le réseau change.", auto) {
            auto = it; AppSettings.autoReconnect = it
        }
        HairlineDivider()
        SettingRow(Icons.Default.Security, "Kill switch", "Bloque tout internet si le VPN tombe, jusqu'à la reconnexion.", kill) {
            kill = it; AppSettings.killSwitch = it
        }
        HairlineDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Apps, null, tint = Gold, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text("Applications dans le VPN", style = MaterialTheme.typography.titleSmall, color = Ivory)
                Text("Choisissez quelles applis passent par le tunnel.", style = MaterialTheme.typography.bodySmall, color = Muted)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Toutes" to 0, "Seulement" to 1, "Sauf" to 2).forEach { (l, m) ->
                FilterChip(selected = mode == m, onClick = { mode = m; AppSettings.splitMode = m }, label = { Text(l) })
            }
        }
        if (mode != 0) {
            Text(
                if (mode == 1) "Seules les applis choisies passent par le VPN." else "Toutes les applis passent par le VPN, sauf celles choisies.",
                style = MaterialTheme.typography.bodySmall, color = Muted
            )
            OutlinedButton(onClick = { picker = true }) { Text("Choisir les applications ($count)") }
        }
        Text("Les changements s'appliquent à la prochaine connexion.", style = MaterialTheme.typography.bodySmall, color = Muted)
    }
    if (picker) AppPickerDialog { picker = false; count = AppSettings.splitApps.size }
}

@Composable
fun AppPickerDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val apps = remember {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(i, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .distinctBy { it.first }
            .filter { it.first != ctx.packageName }
            .sortedBy { it.second.lowercase() }
    }
    var chosen by remember { mutableStateOf(AppSettings.splitApps) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Applications") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(apps) { (pkg, label) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(pkg in chosen, { chosen = if (it) chosen + pkg else chosen - pkg })
                        Text(label)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { AppSettings.splitApps = chosen; onClose() }) { Text("Valider") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Annuler") } }
    )
}

private fun qr(text: String): Bitmap? = try {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 600, 600)
    Bitmap.createBitmap(600, 600, Bitmap.Config.RGB_565).also { b ->
        for (x in 0 until 600) for (y in 0 until 600) b.setPixel(x, y, if (m[x, y]) AColor.BLACK else AColor.WHITE)
    }
} catch (_: Exception) { null }
