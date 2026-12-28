package uy.eco.musica.pc

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Botón 📺 de arriba: elegir una tele o Chromecast (o desconectarse). */
@Composable
fun TvButton() {
    var open by remember { mutableStateOf(false) }
    val on = Tele.target != null
    IconButton(onClick = { open = true }) {
        Icon(if (on) Ico.CastConnected else Ico.Cast, "Reproducir en la tele",
            tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground)
    }
    if (open) DevicesDialog { open = false }
}

@Composable
private fun DevicesDialog(onDismiss: () -> Unit) {
    val current = Tele.target?.device
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Ico.Tv, null) },
        title = { Text("Reproducir en la tele") },
        text = {
            Column {
                if (current != null) {
                    Text("Sonando en ${current.name}", fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                }
                val list = Tele.devices
                if (list.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        Text("  Buscando teles en el wifi…")
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Aparecen las teles con Alfa Music abierta y los Chromecast que estén en el mismo wifi que la compu. " +
                            "Si Windows pregunta si deja a Alfa Music usar la red, hay que tocar «Permitir».",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else list.forEach { d ->
                    val busy = Tele.connecting == d
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                            .background(if (d == current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                            .clickable(enabled = d != current && Tele.connecting == null) { Tele.connect(d) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (d.cast) Ico.Cast else Ico.Tv, null, tint = MaterialTheme.colorScheme.primary)
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            Text(d.name, fontWeight = FontWeight.Medium)
                            Text(if (d.cast) "Chromecast" else "Alfa Music en la tele", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            if (current != null) OutlinedButton(onClick = { Tele.disconnect(); onDismiss() }) { Icon(Ico.LinkOff, null); Text(" Desconectar") }
        },
    )
}

/** La barra de abajo mientras suena en la tele: lo que suena allá y sus controles. */
@Composable
fun TvBar() {
    val dest = Tele.target ?: return
    val s = Tele.state ?: TvState()
    var showNext by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var drag by remember { mutableFloatStateOf(0f) }
    var vol by remember { mutableFloatStateOf(s.volume) }
    var volTouched by remember { mutableStateOf(0L) }
    // La posición avanza sola entre una consulta y otra.
    var tick by remember { mutableStateOf(0L) }
    LaunchedEffect(s) { val t0 = System.currentTimeMillis(); while (true) { tick = System.currentTimeMillis() - t0; delay(250) } }
    LaunchedEffect(s.volume) { if (System.currentTimeMillis() - volTouched > 2500) vol = s.volume }
    val pos = (s.positionMs + if (s.playing) tick else 0).let { if (s.durationMs > 0) it.coerceAtMost(s.durationMs) else it }
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column {
            Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.primary).padding(horizontal = 16.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(if (dest.device.cast) Ico.Cast else Ico.Tv, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onPrimary)
                Text("  Sonando en ${dest.device.name}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.weight(1f))
                Text("Desconectar", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.clickable { Tele.disconnect() }.padding(horizontal = 6.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Thumb(s.image, 52.dp)
                    Column(Modifier.padding(start = 12.dp)) {
                        Text(s.title.ifBlank { "Nada sonando en la tele" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                        Text(s.artist, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1.4f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!dest.device.cast) IconButton(onClick = { Player.toggleShuffle() }, enabled = !s.station) {
                            Icon(Ico.Shuffle, "Aleatorio", tint = if (s.shuffle) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton(onClick = { Player.previous() }) { Icon(Ico.SkipPrevious, "Anterior") }
                        Box(Modifier.size(44.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary).clickable { Player.toggle() },
                            contentAlignment = Alignment.Center) {
                            if (s.buffering) CircularProgressIndicator(Modifier.size(22.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                            else Icon(if (s.playing) Ico.Pause else Ico.PlayArrow, if (s.playing) "Pausa" else "Reproducir", tint = MaterialTheme.colorScheme.onPrimary)
                        }
                        IconButton(onClick = { Player.next() }) { Icon(Ico.SkipNext, "Siguiente") }
                        if (s.next.isNotEmpty()) IconButton(onClick = { showNext = true }) { Icon(Ico.QueueMusic, "A continuación") }
                    }
                    if (!s.station && s.durationMs > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(formatTime((if (dragging) (drag * s.durationMs).toLong() else pos) / 1000), style = MaterialTheme.typography.labelSmall)
                        Slider(
                            value = if (dragging) drag else (pos.toFloat() / s.durationMs).coerceIn(0f, 1f),
                            onValueChange = { dragging = true; drag = it },
                            onValueChangeFinished = { Player.seek((drag * s.durationMs).toLong()); dragging = false },
                            modifier = Modifier.weight(1f).padding(horizontal = 8.dp).height(24.dp),
                        )
                        Text(formatTime(s.durationMs / 1000), style = MaterialTheme.typography.labelSmall)
                    } else Text(if (s.station) "En vivo" else " ", style = MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Icon(Ico.VolumeUp, "Volumen de la tele", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Slider(vol, { vol = it; volTouched = System.currentTimeMillis() },
                        onValueChangeFinished = { dest.action("volumen", JSONObject().put("v", vol.toDouble())) },
                        modifier = Modifier.width(140.dp).padding(start = 8.dp))
                }
            }
        }
    }
    if (showNext) AlertDialog(
        onDismissRequest = { showNext = false },
        title = { Text("A continuación en la tele") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(s.next, key = { it.index }) { n ->
                    SongRow(n.thumb, n.title, n.artist, false, onClick = { dest.action("tema", JSONObject().put("i", n.index)); showNext = false })
                }
            }
        },
        confirmButton = { TextButton(onClick = { showNext = false }) { Text("Cerrar") } },
    )
}
