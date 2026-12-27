package uy.eco.musica

import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * «Sonando ahora»: la carátula grande, con su versión difuminada de fondo, la barra para
 * moverse dentro del tema y los controles grandes. Se cierra con «atrás», la flecha o deslizando hacia abajo.
 */
@Composable
fun NowPlayingScreen(ui: PlayerUi, onClose: () -> Unit, onQueue: () -> Unit, onIdentify: () -> Unit = {}, onDedicate: ((Song) -> Unit)? = null) {
    val item = ui.current
    if (item == null) {
        LaunchedEffect(Unit) { onClose() }
        return
    }
    BackHandler(onBack = onClose)
    val song = remember(item.mediaId) { item.toSong() }
    val bigUrl = song.art ?: song.thumb
    val station = item.isStation

    var position by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(item.mediaId) {
        while (true) {
            ui.controller?.let { c ->
                if (!dragging) position = c.currentPosition.coerceAtLeast(0)
                duration = c.duration.coerceAtLeast(0)
            }
            delay(300)
        }
    }

    val image by produceState(Images.cached(bigUrl ?: "", 720), bigUrl) {
        // Cambió el tema: se muestra la carátula nueva (si ya está guardada) o se baja.
        // Antes quedaba la del tema anterior porque solo se cargaba si no había ninguna.
        value = bigUrl?.let { Images.cached(it, 720) }
        if (bigUrl != null && value == null) value = withContext(Dispatchers.IO) { runCatching { Images.load(bigUrl, 720) }.getOrNull() }
    }

    var dragDown by remember { mutableFloatStateOf(0f) }
    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { if (dragDown > 250f) onClose(); dragDown = 0f },
                    onVerticalDrag = { _, dy -> dragDown = (dragDown + dy).coerceAtLeast(0f) },
                )
            }
    ) {
        BlurredArt(song.thumb ?: bigUrl, Modifier.fillMaxSize(), dim = 0.5f)
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.KeyboardArrowDown, contentDescription = "Cerrar", tint = Color.White)
                }
                Text(
                    if (station) "Radio en vivo" else "Sonando ahora",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                )
                if (!station && onDedicate != null) IconButton(onClick = { onDedicate(song) }) {
                    Icon(Icons.Default.CardGiftcard, contentDescription = "Dedicar", tint = Color.White)
                }
                IconButton(onClick = onQueue) {
                    Icon(Icons.AutoMirrored.Filled.QueueMusic, contentDescription = "Cola", tint = Color.White)
                }
            }
            // La carátula ocupa el lugar que sobra (se achica en pantallas chicas) y «respira» mientras suena.
            val scale = breathScale(ui.isPlaying)
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
            Box(
                Modifier
                    .aspectRatio(1f, matchHeightConstraintsFirst = true)
                    .graphicsLayer { scaleX = scale; scaleY = scale }
                    .shadow(24.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.08f)),
                contentAlignment = Alignment.Center,
            ) {
                val img = image
                if (img != null) Image(img, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                else Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(96.dp))
            }
            }
            Spacer(Modifier.height(16.dp))
            Text(
                item.mediaMetadata.title?.toString().orEmpty(),
                color = Color.White,
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            Text(
                item.mediaMetadata.artist?.toString().orEmpty(),
                color = Color.White.copy(alpha = 0.75f),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // En una radio: botón para saber qué tema suena y buscarlo en streaming.
            if (station) {
                androidx.compose.material3.OutlinedButton(
                    onClick = onIdentify,
                    modifier = Modifier.padding(top = 12.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.5f)),
                ) {
                    Icon(Icons.Default.Search, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("¿Qué tema es?", color = Color.White)
                }
            }
            Spacer(Modifier.height(16.dp))
            if (!station && duration > 0) {
                Slider(
                    value = if (dragging) dragValue else (position.toFloat() / duration).coerceIn(0f, 1f),
                    onValueChange = { dragging = true; dragValue = it },
                    onValueChangeFinished = {
                        ui.controller?.seekTo((dragValue * duration).toLong())
                        position = (dragValue * duration).toLong()
                        dragging = false
                    },
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = MaterialTheme.colorScheme.primary,
                        inactiveTrackColor = Color.White.copy(alpha = 0.25f),
                    ),
                )
                Row(Modifier.fillMaxWidth()) {
                    val shown = if (dragging) (dragValue * duration).toLong() else position
                    Text(formatTime(shown / 1000), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                    Spacer(Modifier.weight(1f))
                    Text(formatTime(duration / 1000), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                }
            } else Spacer(Modifier.height(48.dp))
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { ui.toggleShuffle() }, enabled = !station) {
                    Icon(
                        Icons.Default.Shuffle, contentDescription = "Aleatorio",
                        tint = if (ui.shuffle) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = if (station) 0.2f else 0.7f),
                    )
                }
                IconButton(onClick = { ui.previous() }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Default.SkipPrevious, contentDescription = "Anterior", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                IconButton(
                    onClick = { ui.toggle() },
                    modifier = Modifier
                        .size(76.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary),
                ) {
                    PlayPauseIcon(ui.isPlaying, MaterialTheme.colorScheme.onPrimary, Modifier.size(44.dp))
                }
                IconButton(onClick = { ui.next() }, modifier = Modifier.size(64.dp)) {
                    Icon(Icons.Default.SkipNext, contentDescription = "Siguiente", tint = Color.White, modifier = Modifier.size(40.dp))
                }
                Spacer(Modifier.size(48.dp))
            }
            // A continuación: los próximos temas de la cola, para tocar y saltar a uno.
            val upcoming = if (station) emptyList()
            else ui.queue.dropWhile { it.index != ui.index }.drop(1).take(3)
            if (upcoming.isNotEmpty()) {
                Text(
                    "A continuación",
                    color = Color.White.copy(alpha = 0.85f),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                )
                upcoming.forEach { e ->
                    val m = e.item.mediaMetadata
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { ui.playAt(e.index) }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Thumb(remember(e.item.mediaId) { e.item.toSong().thumb }, 40.dp)
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            Text(m.title?.toString().orEmpty(), color = Color.White, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(m.artist?.toString().orEmpty(), color = Color.White.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
