package com.archivpn.app.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.archivpn.app.data.Stats
import com.archivpn.app.vpn.KillSwitchState
import com.archivpn.app.vpn.SessionInfo
import com.archivpn.app.vpn.VpnState
import com.archivpn.app.vpn.VpnStatus
import kotlinx.coroutines.delay

private fun fmtDuration(totalSec: Long): String {
    val s: Long = if (totalSec < 0L) 0L else totalSec
    return "%02d:%02d:%02d".format(s / 3600, (s % 3600) / 60, s % 60)
}

@Composable
fun HomeScreen(vm: MainViewModel, onConnect: () -> Unit, onDisconnect: () -> Unit) {
    val state by VpnStatus.state.collectAsState()
    val message by VpnStatus.message.collectAsState()
    val s by Stats.live.collectAsState()
    val profiles by vm.profiles.collectAsState()
    val sel by vm.selectedId.collectAsState()
    val rs by vm.remoteState.collectAsState()
    val blocking by KillSwitchState.blocking.collectAsState()
    val since by SessionInfo.since.collectAsState()

    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state) {
        while (state == VpnState.CONNECTED) { now = System.currentTimeMillis(); delay(1000) }
    }
    val down = remember { mutableStateListOf<Float>() }
    val up = remember { mutableStateListOf<Float>() }
    LaunchedEffect(Unit) {
        Stats.live.collect { snap ->
            down.add(snap.speedDown.toFloat()); up.add(snap.speedUp.toFloat())
            if (down.size > 40) down.removeAt(0)
            if (up.size > 40) up.removeAt(0)
        }
    }

    val busy = state == VpnState.CONNECTING || state == VpnState.CONNECTED
    val selId = sel ?: profiles.firstOrNull()?.id
    val selName = profiles.firstOrNull { it.id == selId }?.name ?: ""
    val word: String
    val tone: Color
    when (state) {
        VpnState.CONNECTED -> { word = "CONNECTÉ !"; tone = Green }
        VpnState.CONNECTING -> { word = "OUVERTURE DU TUYAU…"; tone = Gold }
        VpnState.ERROR -> { word = "ÉCHEC DE CONNEXION"; tone = Red }
        else -> { word = "TOUCHEZ POUR CONNECTER"; tone = Ivory }
    }

    Column(
        Modifier.fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Gold.copy(alpha = 0.06f), Sky.copy(alpha = 0.04f), Bg),
                    endY = 900f
                )
            )
            .verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Shield, null, tint = Gold, modifier = Modifier.size(26.dp))
            Spacer(Modifier.width(10.dp))
            Text("ARCHIVPN", style = MaterialTheme.typography.headlineSmall, color = Ivory)
        }

        if (rs.maintenance || rs.message.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Raised).padding(14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(if (rs.maintenance) Icons.Default.Build else Icons.Default.Info, null, tint = Gold, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(12.dp))
                Text(
                    if (rs.maintenance) "Maintenance en cours : ${rs.message}" else rs.message,
                    style = MaterialTheme.typography.bodyMedium, color = Ivory
                )
            }
        }

        // ---------- l'orbe : le seul élément spectaculaire de l'application
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            PowerOrb(state) { if (state == VpnState.IDLE || state == VpnState.ERROR) onConnect() else onDisconnect() }
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.Plumbing, null,
                    tint = if (state == VpnState.CONNECTED) Green else Muted,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    "TUYAU SÉCURISÉ",
                    fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp,
                    color = if (state == VpnState.CONNECTED) Green else Muted
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(word, style = MaterialTheme.typography.headlineMedium, color = tone, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(4.dp))
            when (state) {
                VpnState.CONNECTED -> {
                    Text(fmtDuration(if (since > 0L) (now - since) / 1000L else 0L), fontSize = 20.sp, fontWeight = FontWeight.Medium, color = Ivory)
                    Text(selName, style = MaterialTheme.typography.bodyMedium, color = Muted)
                }
                VpnState.CONNECTING -> Text(
                    message.ifBlank { "Ouverture du tunnel…" },
                    style = MaterialTheme.typography.bodyMedium, color = Muted, textAlign = TextAlign.Center
                )
                VpnState.ERROR -> Text(
                    message.ifBlank { "Impossible de se connecter." },
                    style = MaterialTheme.typography.bodySmall, color = Muted, textAlign = TextAlign.Center, maxLines = 4,
                    modifier = Modifier.padding(horizontal = 12.dp)
                )
                else -> Text("Touchez le bouton pour vous connecter", style = MaterialTheme.typography.bodyMedium, color = Muted)
            }
            if (blocking) {
                Spacer(Modifier.height(12.dp))
                Text(
                    "Le kill switch bloque internet tant que le VPN n'est pas rétabli.",
                    style = MaterialTheme.typography.bodySmall, color = Red, textAlign = TextAlign.Center
                )
                OutlinedButton(onClick = onDisconnect) { Text("Débloquer internet") }
            }
        }

        // ---------- profil
        GlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Profil", style = MaterialTheme.typography.titleMedium, color = Ivory)
                if (profiles.isEmpty())
                    Text(
                        "Aucun profil. Ajoutez un serveur ou importez une configuration dans l'onglet Profils.",
                        style = MaterialTheme.typography.bodyMedium, color = Muted
                    )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(profiles) { p ->
                        ProfileChip(
                            name = p.name,
                            locked = p.locked,
                            note = if (p.isExpired()) "expiré" else if (vm.isDisabled(p)) "désactivé" else "",
                            selected = p.id == selId,
                            enabled = !busy
                        ) { vm.select(p.id) }
                    }
                }
            }
        }

        // ---------- débit
        GlassCard {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Débit en direct", style = MaterialTheme.typography.titleMedium, color = Ivory)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                    SpeedColumn(Modifier.weight(1f), "Envoi", Icons.Default.ArrowUpward, Rose, Stats.fmtSpeed(s.speedUp), up)
                    SpeedColumn(Modifier.weight(1f), "Réception", Icons.Default.ArrowDownward, Sky, Stats.fmtSpeed(s.speedDown), down)
                }
            }
        }

        // ---------- consommation
        GlassCard {
            Column {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Consommation", style = MaterialTheme.typography.titleMedium, color = Ivory, modifier = Modifier.weight(1f))
                    TextButton(onClick = { Stats.reset() }) { Text("Remettre à zéro", color = Gold) }
                }
                listOf(
                    "Cette session" to (s.sessionUp to s.sessionDown),
                    "Aujourd'hui" to (s.todayUp to s.todayDown),
                    "Depuis le début" to (s.totalUp to s.totalDown)
                ).forEachIndexed { i, (label, v) ->
                    if (i > 0) HairlineDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = Ivory, modifier = Modifier.weight(1f))
                        Text("▲ " + Stats.fmtBytes(v.first), color = Rose, fontWeight = FontWeight.Medium)
                        Spacer(Modifier.width(16.dp))
                        Text("▼ " + Stats.fmtBytes(v.second), color = Sky, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** Carte arrondie semi-transparente : donne du relief à chaque section de l'accueil. */
@Composable
private fun GlassCard(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(CardBg)
            .border(1.dp, Hairline, RoundedCornerShape(20.dp))
            .padding(16.dp)
    ) { content() }
}

/** Bouton de connexion : l'élément mémorable de l'app. Son animation raconte l'état du VPN. */
@Composable
fun PowerOrb(state: VpnState, onClick: () -> Unit) {
    val accent = when (state) { VpnState.CONNECTED -> Green; VpnState.ERROR -> Red; else -> Gold }
    val inf = rememberInfiniteTransition(label = "orb")
    val spin by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(1500, easing = LinearEasing)), label = "spin")
    val wave by inf.animateFloat(0f, 1f, infiniteRepeatable(tween(2800, easing = LinearEasing)), label = "wave")
    val glow by animateFloatAsState(
        when (state) { VpnState.CONNECTED -> 0.30f; VpnState.CONNECTING -> 0.18f; VpnState.ERROR -> 0.14f; else -> 0.08f },
        label = "glow"
    )
    val connected = state == VpnState.CONNECTED
    Box(Modifier.size(248.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = size.minDimension / 2f
            val ring = r * 0.74f
            drawCircle(Brush.radialGradient(listOf(accent.copy(alpha = glow), Color.Transparent), center = c, radius = r), radius = r)
            drawCircle(
                color = accent.copy(alpha = if (state == VpnState.CONNECTING) 0.22f else 0.5f),
                radius = ring, style = Stroke(1.5.dp.toPx())
            )
            if (connected) {
                for (k in 0..1) {
                    val t = (wave + k * 0.5f) % 1f
                    drawCircle(
                        color = accent.copy(alpha = (1f - t) * 0.35f),
                        radius = ring + (r - ring) * t, style = Stroke(1.5.dp.toPx())
                    )
                }
            }
            if (state == VpnState.CONNECTING) {
                rotate(spin, pivot = c) {
                    drawArc(
                        brush = Brush.sweepGradient(listOf(Color.Transparent, accent), center = c),
                        startAngle = 0f, sweepAngle = 300f, useCenter = false,
                        topLeft = Offset(c.x - ring, c.y - ring), size = Size(ring * 2f, ring * 2f),
                        style = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
                    )
                }
            }
        }
        Box(
            Modifier.size(132.dp).clip(CircleShape)
                .background(
                    if (connected) Brush.verticalGradient(listOf(Green, Color(0xFF1FA67B)))
                    else Brush.verticalGradient(listOf(Raised, CardBg))
                )
                .border(1.5.dp, accent.copy(alpha = if (connected) 0f else 0.8f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Default.PowerSettingsNew, "Connexion",
                tint = if (connected) Bg else accent, modifier = Modifier.size(56.dp)
            )
        }
    }
}

@Composable
private fun ProfileChip(name: String, locked: Boolean, note: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.clip(shape)
            .background(if (selected) Raised else Color.Transparent)
            .border(if (selected) 1.5.dp else 1.dp, if (selected) Gold else Hairline, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (locked) {
            Icon(Icons.Default.Lock, null, tint = Muted, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            name, fontWeight = FontWeight.Medium,
            color = if (selected) Gold else if (enabled) Ivory else Muted
        )
        if (note.isNotBlank()) {
            Spacer(Modifier.width(6.dp))
            Text(note, style = MaterialTheme.typography.bodySmall, color = Red)
        }
    }
}

@Composable
private fun SpeedColumn(modifier: Modifier, label: String, icon: ImageVector, color: Color, value: String, history: List<Float>) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = color, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(label, style = MaterialTheme.typography.bodySmall, color = Muted)
        }
        Text(value, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = Ivory)
        Sparkline(history, color, Modifier.fillMaxWidth().height(44.dp))
    }
}

@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val base = size.height - 2f
        if (values.size < 2) {
            drawLine(color.copy(alpha = 0.25f), Offset(0f, base), Offset(size.width, base), 2.dp.toPx())
            return@Canvas
        }
        val max = (values.maxOrNull() ?: 1f).coerceAtLeast(1f)
        val step = size.width / (values.size - 1)
        val line = Path()
        values.forEachIndexed { i, v ->
            val x = i * step
            val y = base - (v / max) * (size.height - 6f)
            if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
        }
        val area = Path()
        area.addPath(line)
        area.lineTo(size.width, size.height)
        area.lineTo(0f, size.height)
        area.close()
        drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.28f), Color.Transparent)))
        drawPath(line, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
