package uy.eco.musica

import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.foundation.border
import android.content.Context
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

// Piezas visuales que se usan en varias pantallas.

/**
 * En la tele (se maneja con el control remoto): lo que está elegido se agranda apenas y lleva un
 * borde de color, para que se vea dónde estás parado. En el teléfono no cambia nada.
 * Va antes del `clickable`.
 */
@Composable
internal fun Modifier.tvFocus(shape: androidx.compose.ui.graphics.Shape = RoundedCornerShape(12.dp)): Modifier {
    val context = LocalContext.current
    val tv = androidx.compose.runtime.remember { Presences.isTv(context) }
    if (!tv) return this
    var focused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.04f else 1f, tween(150), label = "foco")
    return this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .border(if (focused) 3.dp else 0.dp, if (focused) MaterialTheme.colorScheme.primary else Color.Transparent, shape)
        .onFocusChanged { focused = it.hasFocus }
}

/** Una imagen de internet que llena su lugar (recortada al centro). */
@Composable
internal fun CoverImage(url: String?, modifier: Modifier = Modifier, max: Int = 256) {
    val image by produceState<ImageBitmap?>(url?.let { Images.cached(it, max) }, url) {
        value = url?.let { Images.cached(it, max) }
        if (url != null && value == null) {
            value = withContext(Dispatchers.IO) { runCatching { Images.load(url, max) }.getOrNull() }
        }
    }
    Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant)) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
    }
}

/** Portada de una playlist: 4 carátulas distintas en cuadrícula, o una sola si no hay tantas. */
@Composable
internal fun Mosaic(urls: List<String?>, modifier: Modifier = Modifier, max: Int = 256) {
    val distinct = urls.filterNotNull().distinct()
    if (distinct.size < 4) {
        CoverImage(distinct.firstOrNull(), modifier, max)
        return
    }
    Column(modifier) {
        for (r in 0..1) Row(Modifier.weight(1f).fillMaxWidth()) {
            for (c in 0..1) CoverImage(distinct[r * 2 + c], Modifier.weight(1f).fillMaxHeight(), max)
        }
    }
}

/** Mosaico cuadrado chico con esquinas redondeadas (para las listas). */
@Composable
internal fun MosaicThumb(urls: List<String?>, size: Dp) {
    Mosaic(urls, Modifier.size(size).clip(RoundedCornerShape(size * 0.18f)))
}

/** ▶ que se transforma en ⏸ (y al revés) con un pequeño giro de escala. */
@Composable
internal fun PlayPauseIcon(playing: Boolean, tint: Color, modifier: Modifier = Modifier) {
    AnimatedContent(
        targetState = playing,
        transitionSpec = {
            (scaleIn(tween(220), initialScale = 0.6f) + fadeIn(tween(220))) togetherWith
                (scaleOut(tween(160), targetScale = 0.6f) + fadeOut(tween(160)))
        },
        label = "play-pausa",
    ) { p ->
        Icon(
            if (p) Icons.Default.Pause else Icons.Default.PlayArrow,
            contentDescription = if (p) "Pausa" else "Reproducir",
            tint = tint,
            modifier = modifier,
        )
    }
}

/** Tres barritas de ecualizador: se mueven mientras suena y quedan quietas en pausa. */
@Composable
internal fun EqBars(playing: Boolean, color: Color, modifier: Modifier = Modifier) {
    val t = rememberInfiniteTransition(label = "eq")
    val speeds = listOf(420, 560, 360)
    val heights = speeds.mapIndexed { i, ms ->
        t.animateFloat(
            initialValue = 0.25f + i * 0.1f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(ms, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "barra$i",
        )
    }
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
        heights.forEachIndexed { i, h ->
            val f = if (playing) h.value else listOf(0.35f, 0.6f, 0.45f)[i]
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight(f)
                    .clip(RoundedCornerShape(1.5.dp))
                    .background(color)
            )
        }
    }
}

/** Escala de la carátula: «respira» apenas mientras suena y se achica un poco en pausa. */
@Composable
internal fun breathScale(playing: Boolean): Float {
    val t = rememberInfiniteTransition(label = "respira")
    val breath by t.animateFloat(
        1f, 1.025f, infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "respira",
    )
    val base by animateFloatAsState(if (playing) 1f else 0.9f, tween(450), label = "pausa")
    return base * if (playing) breath else 1f
}

/** Mensaje de pantalla vacía con un ícono grande en un círculo suave. */
@Composable
internal fun EmptyState(icon: ImageVector, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(96.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
        }
        Text(
            text,
            modifier = Modifier.padding(top = 16.dp),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ── «Seguir escuchando»: las últimas playlists y radios que sonaron ──

internal data class Reciente(val type: String, val id: String, val name: String, val art: List<String>) {
    val isRadio get() = type == "radio"
}

internal object Recientes {
    private const val MAX = 8
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("alfa", Context.MODE_PRIVATE)

    fun load(c: Context): List<Reciente> = runCatching {
        val arr = JSONArray(sp(c).getString("seguir", "[]"))
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val a = o.optJSONArray("art") ?: JSONArray()
            Reciente(o.getString("t"), o.getString("id"), o.optString("n"), (0 until a.length()).map { a.getString(it) })
        }
    }.getOrDefault(emptyList())

    fun add(c: Context, r: Reciente) {
        val list = (listOf(r) + load(c).filterNot { it.type == r.type && it.id == r.id }).take(MAX)
        val arr = JSONArray()
        list.forEach { e ->
            arr.put(JSONObject().put("t", e.type).put("id", e.id).put("n", e.name).put("art", JSONArray(e.art)))
        }
        sp(c).edit().putString("seguir", arr.toString()).apply()
    }

    fun playlist(c: Context, p: Playlist) = add(c, Reciente("pl", p.id, p.name, p.songs.mapNotNull { it.thumb }.distinct().take(4)))
    fun radio(c: Context, s: Station) = add(c, Reciente("radio", s.id, s.name, listOfNotNull(s.logo)))
}

/** Fila deslizable de tarjetas con lo último que sonó (playlists y radios). */
@Composable
internal fun ContinueRow(
    ui: PlayerUi,
    onOpenPlaylist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // Se vuelve a leer cuando cambia lo que suena (así aparece lo recién escuchado).
    val items = androidx.compose.runtime.remember(ui.current?.mediaId, ui.loadedId) { Recientes.load(context) }
        .filterNot { (!it.isRadio && it.id == ui.loadedId) || (it.isRadio && ui.current?.mediaId == STATION_PREFIX + it.id) }
    if (items.isEmpty()) return
    Column(modifier) {
        Text(
            "Seguir escuchando",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp),
        )
        LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(items, key = { it.type + it.id }) { r ->
                Column(
                    Modifier
                        .width(112.dp)
                        .tvFocus(RoundedCornerShape(14.dp))
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            if (r.isRadio) {
                                val all = Stations.all(context)
                                val i = all.indexOfFirst { it.id == r.id }
                                if (i >= 0) ui.playStations(all, i)
                            } else onOpenPlaylist(r.id)
                        }
                        .padding(4.dp),
                ) {
                    if (r.isRadio) Box(
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(18.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("📻", style = MaterialTheme.typography.headlineMedium)
                        r.art.firstOrNull()?.let { CoverImage(it, Modifier.fillMaxSize().padding(10.dp).clip(RoundedCornerShape(12.dp))) }
                    } else Mosaic(r.art, Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(18.dp)))
                    Text(
                        r.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 6.dp),
                    )
                    Text(
                        when {
                            r.isRadio -> "Radio"
                            r.id.startsWith(ArtistasState.PREFIX + "todo-") -> "Artista"
                            r.id.startsWith(ArtistasState.PREFIX) -> "Disco"
                            else -> "Playlist"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(8.dp))
    }
}
