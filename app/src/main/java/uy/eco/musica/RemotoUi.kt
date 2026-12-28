package uy.eco.musica

import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Landscape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.CastConnected
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Botón 📺 de arriba: aparece cuando hay una tele con Alfa Music en el wifi (o si ya estás conectado). */
@Composable
fun TvButton(pause: () -> Unit) {
    val devices = TvRemote.devices.value
    val connected = TvRemote.connected.value
    if (devices.isEmpty() && connected == null) return
    var open by remember { mutableStateOf(false) }
    IconButton(onClick = { open = true }, modifier = Modifier.size(40.dp)) {
        Icon(
            if (connected != null) Icons.Default.CastConnected else Icons.Default.Cast,
            contentDescription = "Reproducir en la tele",
            tint = if (connected != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onBackground,
        )
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        icon = { Icon(Icons.Default.Tv, contentDescription = null) },
        title = { Text(if (connected != null) "Conectado a la tele" else "Reproducir en la tele") },
        text = {
            Column {
                if (connected != null) Text(
                    "Lo que elijas suena en ${connected.name}. Desde acá manejás pausa, temas y volumen.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                else Text("Elegí la tele. Lo que pongas en el celular va a sonar allá.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                devices.forEach { d ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                if (connected != d) { pause(); TvRemote.connect(d) }
                                open = false
                            }
                            .padding(vertical = 10.dp, horizontal = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Tv, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Text(d.name, modifier = Modifier.padding(start = 12.dp).weight(1f), fontWeight = if (d == connected) FontWeight.Bold else null)
                        if (d == connected) Text("✓", color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        },
        confirmButton = {
            if (connected != null) TextButton(onClick = { TvRemote.disconnect(); open = false }) { Text("Desconectar") }
            else TextButton(onClick = { open = false }) { Text("Cerrar") }
        },
    )
}

/** La barrita de abajo mientras manejás la tele: qué suena allá, con sus botones. */
@Composable
fun TvMiniPlayer(onOpen: () -> Unit) {
    val d = TvRemote.connected.value ?: return
    val s = TvRemote.state.value
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(22.dp),
        shadowElevation = 10.dp,
        modifier = Modifier.navigationBarsPadding().padding(start = 10.dp, end = 10.dp, bottom = 8.dp, top = 4.dp),
    ) {
        Row(
            Modifier.clickable(onClick = onOpen).padding(start = 8.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(contentAlignment = Alignment.BottomEnd) {
                Thumb(s?.image, 44.dp)
                Icon(Icons.Default.Tv, contentDescription = null, modifier = Modifier.size(16.dp).clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary).padding(2.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    s?.title?.ifBlank { null } ?: "Conectado a ${d.name}",
                    style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "📺 En la tele" + (s?.artist?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (s?.buffering == true) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            IconButton(onClick = { TvRemote.action("anterior") }) { Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior") }
            IconButton(
                onClick = { TvRemote.action(if (s?.playing == true) "pausa" else "play") },
                modifier = Modifier.size(42.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
            ) { PlayPauseIcon(s?.playing == true, MaterialTheme.colorScheme.onPrimary) }
            IconButton(onClick = { TvRemote.action("siguiente") }) { Icon(Icons.Default.SkipNext, contentDescription = "Siguiente") }
        }
    }
}

/** El control completo de la tele: carátula, barra del tema, volumen y lo que viene. */
@Composable
fun TvRemoteScreen(onClose: () -> Unit) {
    val d = TvRemote.connected.value
    if (d == null) { onClose(); return }
    BackHandler(onBack = onClose)
    val s = TvRemote.state.value ?: TvState()
    var seeking by remember { mutableStateOf<Float?>(null) }
    var vol by remember { mutableStateOf<Float?>(null) }
    var lastVolSent by remember { mutableFloatStateOf(-1f) }
    Box(Modifier.fillMaxSize()) {
        BlurredArt(s.image, Modifier.fillMaxSize(), dim = 0.55f)
        Column(
            Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Cerrar", tint = Color.White) }
                Text("📺 Sonando en ${d.name}", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f), textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { TvRemote.disconnect(); onClose() }) { Text("Desconectar", color = Color.White) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                CoverImage(s.image, Modifier.fillMaxHeight().aspectRatio(1f, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(20.dp)), max = 720)
            }
            Text(s.title.ifBlank { "Nada sonando" }, color = Color.White, style = MaterialTheme.typography.headlineSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
            Text(s.artist, color = Color.White.copy(alpha = 0.75f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!s.station && s.durationMs > 0) {
                val frac = seeking ?: (s.positionMs.toFloat() / s.durationMs).coerceIn(0f, 1f)
                Slider(
                    value = frac,
                    onValueChange = { seeking = it },
                    onValueChangeFinished = {
                        seeking?.let { f -> TvRemote.action("ir") { put("ms", (f * s.durationMs).toLong()) } }
                        seeking = null
                    },
                    colors = SliderDefaults.colors(thumbColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(formatTime((frac * s.durationMs).toLong() / 1000), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(s.durationMs / 1000), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                }
            } else Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { TvRemote.action("aleatorio") { put("si", !s.shuffle) } }, enabled = !s.station) {
                    Icon(Icons.Default.Shuffle, contentDescription = "Aleatorio",
                        tint = if (s.shuffle) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.7f))
                }
                IconButton(onClick = { TvRemote.action("anterior") }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                IconButton(
                    onClick = { TvRemote.action(if (s.playing) "pausa" else "play") },
                    modifier = Modifier.size(76.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                ) { PlayPauseIcon(s.playing, MaterialTheme.colorScheme.onPrimary, Modifier.size(44.dp)) }
                IconButton(onClick = { TvRemote.action("siguiente") }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Siguiente", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.size(48.dp))
            }
            // Volumen de la tele.
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Filled.VolumeUp, contentDescription = "Volumen", tint = Color.White.copy(alpha = 0.8f))
                Slider(
                    value = vol ?: s.volume,
                    onValueChange = { v ->
                        vol = v
                        // Se manda mientras se mueve, pero no en cada pixel.
                        if (kotlin.math.abs(v - lastVolSent) > 0.05f) { lastVolSent = v; TvRemote.action("volumen") { put("v", v.toDouble()) } }
                    },
                    onValueChangeFinished = { vol?.let { v -> TvRemote.action("volumen") { put("v", v.toDouble()) } }; vol = null },
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White.copy(alpha = 0.8f), inactiveTrackColor = Color.White.copy(alpha = 0.25f)),
                )
            }
            if (s.next.isNotEmpty()) {
                Text("A continuación en la tele", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp))
                LazyColumn(Modifier.fillMaxWidth().height(150.dp)) {
                    items(s.next, key = { it.index }) { n ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                .clickable { TvRemote.action("tema") { put("i", n.index) } }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Thumb(n.thumb, 40.dp)
                            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                                Text(n.title, color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(n.artist, color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp).width(1.dp))
        }
    }
}

/**
 * En la tele: tarjeta flotante debajo de las pestañas con lo que suena y sus controles
 * (carátula, tema, ⏮ ⏯ ⏭, paisajes y efectos, y una línea de progreso).
 * «Atrás» desde cualquier lado trae el foco al ⏯.
 */
@Composable
fun TvNowBar(
    ui: PlayerUi,
    playFocus: androidx.compose.ui.focus.FocusRequester,
    onFocusInside: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onLandscape: (() -> Unit)? = null,
    onEffects: (() -> Unit)? = null,
) {
    val item = ui.current ?: return
    var progress by remember { mutableFloatStateOf(0f) }
    androidx.compose.runtime.LaunchedEffect(ui.controller, item.mediaId) {
        while (true) {
            ui.controller?.let { c ->
                val d = c.duration
                progress = if (d > 0) (c.currentPosition.toFloat() / d).coerceIn(0f, 1f) else 0f
            }
            kotlinx.coroutines.delay(1000)
        }
    }
    val m = item.mediaMetadata
    Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            shape = RoundedCornerShape(28.dp),
            shadowElevation = 14.dp,
            border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)),
            modifier = Modifier.widthIn(max = 980.dp).fillMaxWidth().onFocusChanged { onFocusInside(it.hasFocus) },
        ) {
            Column {
                Row(
                    Modifier.padding(start = 10.dp, end = 14.dp, top = 8.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Carátula + tema: al tocarlo se abre «Sonando ahora».
                    Row(
                        Modifier.weight(1f).tvFocus(RoundedCornerShape(18.dp)).clip(RoundedCornerShape(18.dp))
                            .clickable(onClick = onOpen).padding(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Thumb(remember(item.mediaId) { item.toSong().thumb ?: m.artworkUri?.toString() }, 52.dp)
                            Box(Modifier.size(52.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.35f)))
                            EqBars(ui.isPlaying, Color.White, Modifier.size(width = 15.dp, height = 18.dp))
                        }
                        Column(Modifier.padding(start = 14.dp)) {
                            Text(m.title?.toString().orEmpty(), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.artist?.toString().orEmpty(), style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    IconButton(onClick = { ui.previous() }, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", modifier = Modifier.size(30.dp))
                    }
                    IconButton(
                        onClick = { ui.toggle() },
                        modifier = Modifier.padding(horizontal = 6.dp).size(56.dp).focusRequester(playFocus).tvFocus(CircleShape)
                            .clip(CircleShape).background(MaterialTheme.colorScheme.primary),
                    ) { PlayPauseIcon(ui.isPlaying, MaterialTheme.colorScheme.onPrimary, Modifier.size(32.dp)) }
                    IconButton(onClick = { ui.next() }, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.Default.SkipNext, contentDescription = "Siguiente", modifier = Modifier.size(30.dp))
                    }
                    if (onLandscape != null || onEffects != null) Box(
                        Modifier.padding(horizontal = 10.dp).size(width = 1.dp, height = 32.dp)
                            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.15f))
                    )
                    if (onLandscape != null) IconButton(onClick = onLandscape, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.Default.Landscape, contentDescription = "Fotos de paisajes")
                    }
                    if (onEffects != null) IconButton(onClick = onEffects, modifier = Modifier.tvFocus(CircleShape)) {
                        Icon(Icons.Default.AutoAwesome, contentDescription = "Efectos")
                    }
                }
                // Línea fina de progreso.
                Box(
                    Modifier.padding(start = 22.dp, end = 22.dp, bottom = 8.dp).fillMaxWidth().height(3.dp)
                        .clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
                ) {
                    Box(Modifier.fillMaxWidth(progress).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}
