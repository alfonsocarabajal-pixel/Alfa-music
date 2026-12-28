package uy.eco.musica.pc

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import javax.swing.SwingUtilities

/**
 * «¿Qué tema es?»: muchas radios mandan, junto con el audio, el título de lo que está sonando
 * (ICY). Mientras suena una radio, cada 20 segundos se le pregunta. Las radios que no lo mandan
 * (y las de formato HLS) no se pueden identificar: no hay reconocimiento por audio.
 */
object OnAir {
    /** «Artista - Tema» que informa la radio que suena (null si no informa nada). */
    var title by mutableStateOf<String?>(null)
        private set
    /** La radio que suena no manda títulos. */
    var unsupported by mutableStateOf(false)
        private set
    /** Para abrir el cartel «¿Qué tema es?». */
    var dialog by mutableStateOf(false)

    private val noTitles = mutableSetOf<String>()

    fun start() {
        Thread({
            var station: String? = null
            var lastAsk = 0L
            while (true) {
                runCatching {
                    val st = Player.current?.station
                    val now = System.currentTimeMillis()
                    if (st?.id != station) {
                        station = st?.id
                        lastAsk = 0L
                        post(null, st != null && (st.id in noTitles || isHls(st.url)))
                    }
                    if (st != null && Player.playing && !isHls(st.url) && st.id !in noTitles && now - lastAsk > 20_000) {
                        lastAsk = now
                        val raw = runCatching { icyTitle(st.url) }.getOrNull()
                        if (Player.current?.station?.id == st.id) {
                            if (raw == null) { noTitles += st.id; post(null, true) }
                            else post(clean(raw, st.name), false)
                        }
                    }
                }
                Thread.sleep(1000)
            }
        }, "al-aire").apply { isDaemon = true }.start()
    }

    private fun post(t: String?, noInfo: Boolean) = SwingUtilities.invokeLater { title = t; unsupported = noInfo }

    private fun isHls(url: String) = ".m3u8" in url.lowercase()

    /** Lee el primer bloque de datos de la radio y saca «StreamTitle». null = la radio no los manda. */
    fun icyTitle(start: String): String? {
        var url = start
        repeat(4) {
            val c = URL(url).openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 8000
                c.readTimeout = 8000
                c.setRequestProperty("Icy-MetaData", "1")
                c.setRequestProperty("User-Agent", "AlfaMusic/1.0")
                val code = c.responseCode
                if (code in 300..399) {
                    url = URL(URL(url), c.getHeaderField("Location") ?: return null).toString()
                    return@repeat
                }
                val every = c.getHeaderField("icy-metaint")?.trim()?.toIntOrNull() ?: return null
                c.inputStream.use { input ->
                    skipFully(input, every.toLong())
                    val len = input.read() * 16
                    if (len <= 0) return "" // manda títulos, pero ahora no hay ninguno
                    val bytes = ByteArray(len)
                    var off = 0
                    while (off < len) { val n = input.read(bytes, off, len - off); if (n < 0) break; off += n }
                    val text = String(bytes, Charsets.UTF_8).let { if ('\uFFFD' in it) String(bytes, Charsets.ISO_8859_1) else it }
                    return Regex("StreamTitle='(.*?)';").find(text)?.groupValues?.get(1).orEmpty()
                }
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    private fun skipFully(input: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(8192)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) throw java.io.EOFException()
            left -= r
        }
    }

    /** Lo mismo que en el celular: se descartan publicidades y el nombre de la radio. */
    fun clean(raw: String?, station: String): String? {
        val t = raw?.trim()?.trim('-', ' ', '|')?.replace(Regex("\\s+"), " ") ?: return null
        if (t.length < 4) return null
        val low = t.lowercase()
        if (low == station.lowercase() || station.lowercase() in low && !t.contains(" - ")) return null
        if (listOf("publicidad", "tanda", "comercial", "en vivo", "live", "unknown", "desconocido", "advert").any { low == it || low.startsWith("$it ") }) return null
        return t
    }
}

/** Tarjeta «Al aire» (arriba en Radios y en la pestaña Música mientras suena una radio). */
@Composable
fun OnAirCard(modifier: Modifier = Modifier) {
    val st = Player.current?.station ?: return
    val t = OnAir.title ?: return
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Ico.GraphicEq, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text("Al aire en ${st.name}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(t, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            OutlinedButton(onClick = { OnAir.dialog = true }) { Text("¿Qué tema es?") }
        }
    }
}

/** «¿Qué tema es?»: lo que informa la radio, buscado en streaming. */
@Composable
fun IdentifyDialog(onDismiss: () -> Unit) {
    val onAir = OnAir.title
    val station = Player.current?.station?.name.orEmpty()
    val results by produceState<List<Song>?>(null, onAir) {
        value = if (onAir == null) emptyList() else withContext(Dispatchers.IO) {
            // «Artista - Tema» se encuentra mejor sin paréntesis ni «(en vivo)».
            val q = onAir.replace(Regex("\\(.*?\\)|\\[.*?]"), " ").replace(Regex("\\s+"), " ").trim()
            runCatching { Motor.impl.search(q).take(5) }.getOrDefault(emptyList())
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Ico.Radio, null) },
        title = { Text(if (onAir != null) "Suena en $station" else "¿Qué tema es?") },
        text = {
            Column {
                if (onAir == null) {
                    Text(
                        if (OnAir.unsupported) "Esta radio no informa qué tema está pasando, así que no hay cómo saberlo desde la app."
                        else "Todavía no llegó el nombre del tema. Probá en unos segundos.",
                    )
                    return@Column
                }
                Text(onAir, style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                val r = results
                when {
                    r == null -> Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    r.isEmpty() -> Text("No lo encontré en streaming.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else -> {
                        Text("Encontrado en streaming:", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        r.forEachIndexed { i, song ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Thumb(song.thumb, if (i == 0) 52.dp else 40.dp)
                                Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                                    Text(song.title, fontWeight = if (i == 0) FontWeight.Bold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(listOf(song.artist, formatTime(song.durationSec)).filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                IconButton(onClick = { Player.playNow(song); onDismiss() }) { Icon(Ico.PlayArrow, "Escuchar") }
                                if (Nube.enabled) IconButton(onClick = { Dialogs.addTo = song; onDismiss() }) { Icon(Ico.PlaylistAdd, "Agregar a una playlist") }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cerrar") } },
        dismissButton = {
            val first = results?.firstOrNull()
            if (first != null) OutlinedButton(onClick = { Player.laterAfterRadio(first); Toast.show("Guardado para cuando vuelvas a la música"); onDismiss() }) {
                Text("Para después")
            }
        },
    )
}

/** «Lo que estabas escuchando»: la música que quedó en pausa al poner una radio. */
@Composable
fun PausedMusicCard(modifier: Modifier = Modifier) {
    if (!Player.stationsMode) return
    val m = Player.pausedMusic ?: return
    val song = m.items.getOrNull(m.index)?.song ?: return
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Thumb(song.thumb, 44.dp)
            Column(Modifier.weight(1f)) {
                Text("Lo que estabas escuchando", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(m.name.ifBlank { "${song.title} · ${song.artist}" }, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${m.items.size} canciones", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = { Player.resumeMusic() }) { Icon(Ico.PlayArrow, null); Spacer(Modifier.width(4.dp)); Text("Volver a la música") }
        }
    }
}
