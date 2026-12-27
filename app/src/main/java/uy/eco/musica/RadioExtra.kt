package uy.eco.musica

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Pestaña Música mientras suena una radio: se sigue viendo lo que se estaba escuchando en
 * streaming, con un botón para volver a eso (o tocar un tema para retomar desde ahí).
 */
@Composable
internal fun PausedMusicList(ui: PlayerUi, onOpenPlaylist: (String) -> Unit) {
    val m = ui.pausedMusic ?: return
    LazyColumn(Modifier.fillMaxSize()) {
        item { ContinueRow(ui, onOpenPlaylist) }
        item {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
                Text(
                    m.playlistName.ifBlank { "Lo que estabas escuchando" },
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    "${m.songs.size} canciones · en pausa mientras suena la radio",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = { ui.resumeMusic() }, modifier = Modifier.padding(top = 10.dp)) {
                    Icon(Icons.Default.PlayArrow, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text("Volver a la música")
                }
            }
        }
        itemsIndexed(m.songs) { i, (song, radio) ->
            SongRow(
                thumb = song.thumb,
                title = song.title,
                subtitle = listOfNotNull(song.artist.takeIf { it.isNotBlank() }, if (radio) "Sugerencia" else null).joinToString(" · "),
                highlighted = i == m.index,
                onClick = { ui.resumeMusic(start = i) },
            ) {}
        }
    }
}

/** Tarjeta de «al aire» para la pestaña Radios: qué suena y el botón para identificarlo. */
@Composable
internal fun OnAirCard(ui: PlayerUi, onIdentify: () -> Unit) {
    val item = ui.current?.takeIf { it.isStation } ?: return
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            EqBars(ui.isPlaying, MaterialTheme.colorScheme.primary, Modifier.size(width = 15.dp, height = 18.dp))
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(
                    item.mediaMetadata.title?.toString().orEmpty(),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    item.onAir ?: "Esta radio no dice qué tema suena",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (item.onAir != null) TextButton(onClick = onIdentify) {
                Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("¿Qué tema es?")
            }
        }
    }
}

/**
 * Busca en streaming el tema que está sonando en la radio y ofrece escucharlo
 * o agregarlo a una playlist.
 */
@Composable
internal fun IdentifyDialog(
    ui: PlayerUi,
    onAdd: ((Song) -> Unit)?,
    onDismiss: () -> Unit,
) {
    val onAir = ui.current?.onAir
    val station = ui.current?.mediaMetadata?.title?.toString().orEmpty()
    val results by produceState<List<Song>?>(null, onAir) {
        value = if (onAir == null) emptyList()
        else withContext(Dispatchers.IO) {
            // «Artista - Tema» suele encontrarse mejor sin paréntesis ni "(en vivo)".
            val q = onAir.replace(Regex("\\(.*?\\)|\\[.*?]"), " ").replace(Regex("\\s+"), " ").trim()
            runCatching { Repo.search(q).take(5) }.getOrDefault(emptyList())
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Default.Radio, contentDescription = null) },
        title = { Text(if (onAir != null) "Suena en $station" else "¿Qué tema es?") },
        text = {
            Column {
                if (onAir == null) {
                    Text("Esta radio no informa qué tema está pasando, así que no hay cómo saberlo desde la app.")
                    return@Column
                }
                Text(onAir, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                val r = results
                when {
                    r == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    r.isEmpty() -> Text("No lo encontré en streaming.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        Text(
                            "Encontrado en streaming:",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        r.forEachIndexed { i, song ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Thumb(song.thumb, if (i == 0) 52.dp else 40.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                    Text(song.title, style = MaterialTheme.typography.bodyMedium, fontWeight = if (i == 0) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(listOf(song.artist, formatTime(song.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { ui.playNow(song); onDismiss() }) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = "Escuchar")
                                }
                                if (onAdd != null) IconButton(onClick = { onAdd(song); onDismiss() }) {
                                    Icon(Icons.AutoMirrored.Filled.PlaylistAdd, contentDescription = "Agregar a playlist")
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            val first = results?.firstOrNull()
            if (first != null) OutlinedButton(onClick = { ui.enqueueAfterRadio(first); onDismiss() }) { Text("Para después") }
        },
    )
}
