package uy.eco.musica

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.Color
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import org.json.JSONArray

/** Una emisora de radio en vivo (AM o FM). */
data class Station(
    val id: String,
    val name: String,
    val band: String,       // "AM" o "FM"
    val frequency: String,  // "99.5", "690" o vacío si no se conoce
    val url: String,
    val logo: String?,
    val country: String = "UY", // "UY" o "AR"
) {
    /** "FM 99.5", "AM 690" o solo "FM". */
    val dial: String get() = listOf(band, frequency).filter { it.isNotBlank() }.joinToString(" ")
}

internal const val STATION_PREFIX = "emisora:"
private const val EXTRA_STATION = "eco_emisora"

/** Las emisoras precargadas (app/src/main/assets/emisoras.json). */
object Stations {
    @Volatile private var cache: List<Station>? = null

    fun all(context: Context): List<Station> = cache ?: synchronized(this) {
        cache ?: load(context).also { cache = it }
    }

    /** Llegó una lista nueva de radios desde Firebase: se recarga la próxima vez. */
    fun reset() { cache = null }

    private fun load(context: Context): List<Station> {
        val bundled = parse(context.applicationContext.assets.open("emisoras.json").bufferedReader().use { it.readText() })
        val remote = Content.cachedStations(context)?.let { parse(it) }?.takeIf { it.isNotEmpty() } ?: return bundled
        // Si la lista de internet todavía no trae las argentinas, se suman las que vienen con la app.
        return if (remote.any { it.country == "AR" }) remote else sort(remote + bundled.filter { it.country == "AR" })
    }

    private fun sort(list: List<Station>) =
        list.sortedWith(compareBy({ it.country != "UY" }, { it.band }, { it.frequency.toDoubleOrNull() ?: Double.MAX_VALUE }, { it.name }))

    private fun parse(text: String): List<Station> = runCatching {
        val arr = JSONArray(text)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Station(
                id = o.getString("id"),
                name = o.getString("nombre"),
                band = o.optString("banda", "FM"),
                frequency = o.optString("frecuencia"),
                url = o.getString("url"),
                logo = o.optString("logo").ifBlank { null },
                country = o.optString("pais", "UY").ifBlank { "UY" },
            )
        }.let { sort(it) }
    }.getOrDefault(emptyList())

    fun byMediaId(context: Context, mediaId: String): Station? =
        if (!mediaId.startsWith(STATION_PREFIX)) null
        else all(context).firstOrNull { it.id == mediaId.removePrefix(STATION_PREFIX) }
}

/** La emisora como elemento de la cola: se reproduce directo desde su transmisión en vivo. */
fun Station.toMediaItem(): MediaItem =
    MediaItem.Builder()
        .setMediaId(STATION_PREFIX + id)
        .setUri(url)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(name)
                .setArtist("$dial · En vivo")
                .setArtworkUri(logo?.let(Uri::parse))
                .setExtras(Bundle().apply { putBoolean(EXTRA_STATION, true) })
                .build()
        )
        .build()

/** ¿Es una emisora de radio en vivo (y no una canción)? */
val MediaItem.isStation: Boolean
    get() = mediaId.startsWith(STATION_PREFIX)

internal const val EXTRA_ONAIR = "eco_al_aire"

/** Lo que la emisora dice que está sonando («Artista - Tema»), si lo informa. */
val MediaItem.onAir: String?
    get() = mediaMetadata.extras?.getString(EXTRA_ONAIR)?.takeIf { it.isNotBlank() }

/** Limpia el texto que manda la radio: saca avisos, nombres de la emisora y basura común. */
internal fun cleanOnAir(raw: String?, station: String): String? {
    val t = raw?.trim()?.trim('-', ' ', '|')?.replace(Regex("\\s+"), " ") ?: return null
    if (t.length < 4) return null
    val low = t.lowercase()
    if (low == station.lowercase() || station.lowercase() in low && !t.contains(" - ")) return null
    if (listOf("publicidad", "tanda", "comercial", "en vivo", "live", "unknown", "desconocido", "advert").any { low == it || low.startsWith("$it ") }) return null
    return t
}

@Composable
fun RadiosScreen(ui: PlayerUi, onIdentify: () -> Unit = {}) {
    val context = LocalContext.current
    val all = Stations.all(context)
    var band by rememberSaveable { mutableStateOf("") } // "" = todas, "AM"/"FM" = Uruguay, "AR" = Argentina
    val shown = when (band) {
        "" -> all
        "AR" -> all.filter { it.country == "AR" }
        else -> all.filter { it.band == band && it.country == "UY" }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            listOf("" to "Todas", "AM" to "AM", "FM" to "FM", "AR" to "AR").forEach { (value, label) ->
                FilterChip(selected = band == value, onClick = { band = value }, label = { Text(label) })
            }
        }
        OnAirCard(ui, onIdentify)
        if (shown.isEmpty()) {
            Text(
                "No hay emisoras cargadas",
                modifier = Modifier.padding(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            return
        }
        // Fichas en cuadrícula: el logo grande y el nombre abajo.
        androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
            // Teléfono: 3 por fila. Tele: más chicas, las que entren (si no, los logos quedan gigantes).
            columns = androidx.compose.foundation.lazy.grid.GridCells.Adaptive(if (Presences.isTv(context)) 120.dp else 100.dp),
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(shown.size, key = { shown[it].id }) { i ->
                val station = shown[i]
                val playing = ui.current?.mediaId == STATION_PREFIX + station.id
                Column(
                    Modifier
                        .tvFocus(RoundedCornerShape(16.dp))
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { ui.playStations(shown, i) }
                        .background(if (playing) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .padding(6.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(contentAlignment = Alignment.BottomEnd) {
                        StationLogo(station)
                        if (playing) Box(
                            Modifier
                                .padding(6.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color.Black.copy(alpha = 0.55f))
                                .padding(horizontal = 5.dp, vertical = 4.dp)
                        ) {
                            EqBars(ui.isPlaying, Color.White, Modifier.size(width = 13.dp, height = 14.dp))
                        }
                    }
                    Text(
                        station.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        station.dial,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** Logo de la emisora; si no tiene (o no carga), se ve la banda: "AM" / "FM". */
@Composable
private fun StationLogo(station: Station) {
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            station.band,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Black,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        if (station.logo != null) CoverLogo(station.logo)
    }
}

/** El logo entero (sin recortar), sobre fondo blanco, como una ficha. */
@Composable
private fun CoverLogo(url: String) {
    val image by androidx.compose.runtime.produceState(Images.cached(url), url) {
        if (value == null) value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { Images.load(url) }.getOrNull() }
    }
    image?.let {
        Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
            androidx.compose.foundation.Image(
                it, contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                modifier = Modifier.fillMaxSize().padding(6.dp),
            )
        }
    }
}
