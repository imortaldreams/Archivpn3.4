package com.archivpn.app.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.archivpn.app.data.AppLog

/** Journal de l'application. Les messages sont colorés : erreurs en corail, réussites en émeraude, tentatives en or. */
@Composable
fun LogsPage() {
    val ctx = LocalContext.current
    val lines by AppLog.lines.collectAsState()
    Column(
        Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ScreenHeader("Journal", "Ce que fait l'application, étape par étape")
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = {
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("archivpn-log", AppLog.text()))
            }) {
                Icon(Icons.Default.ContentCopy, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Copier")
            }
            OutlinedButton(onClick = { AppLog.clear() }) {
                Icon(Icons.Default.DeleteSweep, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Effacer")
            }
        }
        val shape = RoundedCornerShape(16.dp)
        Box(
            Modifier.fillMaxSize().clip(shape).background(Color(0xFF070D1C)).border(1.dp, Hairline, shape).padding(12.dp)
        ) {
            if (lines.isEmpty())
                Text(
                    "Aucun message pour l'instant. Lancez une connexion pour voir son déroulement ici.",
                    style = MaterialTheme.typography.bodyMedium, color = Muted
                )
            LazyColumn(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                items(lines.asReversed()) { l ->
                    val msg = l.drop(8)
                    Text(
                        buildAnnotatedString {
                            withStyle(SpanStyle(color = Muted)) { append(l.take(8)) }
                            withStyle(SpanStyle(color = logColor(msg))) { append(msg) }
                        },
                        fontSize = 11.sp, lineHeight = 15.sp, fontFamily = FontFamily.Monospace
                    )
                }
            }
        }
    }
}

private fun logColor(message: String): Color {
    val m = message.trim().lowercase()
    return when {
        m.contains("echec") || m.contains("erreur") || m.contains("crash") || m.contains("perdue") -> Red
        m.startsWith("connecte") || m.contains(" ok") || m.contains("acceptee") || m.contains("session ouverte") -> Green
        m.startsWith("===") || m.contains("reconnexion") -> Gold
        else -> Ivory.copy(alpha = 0.85f)
    }
}
