package uy.eco.musica

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/** Una foto de paisaje (Wikimedia Commons), con su autor y licencia. */
data class Landscape(val url: String, val author: String, val license: String, val theme: String)

/**
 * Modo paisaje (solo en la tele): mientras suena música, fotos de paisajes a pantalla completa.
 * La lista la arma GitHub una vez por mes (`tools/paisajes.py`) y llega por Firebase.
 */
object Landscapes {
    @Volatile private var lastTouch = System.currentTimeMillis()

    /** Se tocó el control o la pantalla. */
    fun touch() { lastTouch = System.currentTimeMillis() }
    fun idleMs() = System.currentTimeMillis() - lastTouch

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("alfa", Context.MODE_PRIVATE)
    /** Qué aparece en la tele después de 1 minuto sin tocar el control: "paisajes", "efectos" o "nada". */
    fun idleMode(c: Context) = sp(c).getString("reposo", null) ?: if (sp(c).getBoolean("paisajes", true)) "paisajes" else "nada"
    fun setIdleMode(c: Context, v: String) = sp(c).edit().putString("reposo", v).apply()

    @Volatile private var cache: List<Landscape>? = null

    fun list(c: Context): List<Landscape> = cache ?: runCatching {
        val arr = JSONArray(Content.cachedLandscapes(c) ?: return emptyList())
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.getJSONObject(i)
            val u = o.optString("u").takeIf { it.startsWith("https://") } ?: return@mapNotNull null
            Landscape(u, o.optString("autor"), o.optString("licencia"), o.optString("tema"))
        }
    }.getOrDefault(emptyList()).also { if (it.isNotEmpty()) cache = it }

    fun reset() { cache = null }

    /** Baja una foto grande (Wikimedia pide identificarse). En RGB_565 para gastar la mitad de memoria. */
    fun load(url: String): ImageBitmap? {
        val conn = URL(url).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.setRequestProperty("User-Agent", "AlfaMusic/1.0 (app de musica; https://github.com/alfonsocarabajal-pixel/Alfa-music)")
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            conn.inputStream.use { BitmapFactory.decodeStream(it, null, opts) }?.asImageBitmap()
        } finally {
            conn.disconnect()
        }
    }
}

/** Las fotos a pantalla completa, con lo que suena abajo y la hora arriba. Cualquier tecla lo cierra. */
@Composable
fun LandscapeScreen(ui: PlayerUi, onExit: () -> Unit) {
    val context = LocalContext.current
    val list = remember { Landscapes.list(context).shuffled() }
    if (list.isEmpty()) { LaunchedEffect(Unit) { onExit() }; return }
    BackHandler(onBack = onExit)
    var shown by remember { mutableStateOf<Pair<ImageBitmap, Landscape>?>(null) }
    // Una foto cada 20 segundos; la siguiente se baja mientras se ve la actual.
    LaunchedEffect(Unit) {
        var i = 0
        var fails = 0
        while (true) {
            val l = list[i % list.size]
            i++
            val bmp = withContext(Dispatchers.IO) { runCatching { Landscapes.load(l.url) }.getOrNull() }
            if (bmp == null) {
                if (++fails > 5 && shown == null) { onExit(); return@LaunchedEffect }
                delay(1000)
                continue
            }
            fails = 0
            shown = bmp to l
            delay(20_000)
        }
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val time by produceState(clock()) { while (true) { value = clock(); delay(10_000) } }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onPreviewKeyEvent { e ->
                // Las teclas de música siguen manejando la música; cualquier otra cierra las fotos.
                when (e.nativeKeyEvent.keyCode) {
                    AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKey.KEYCODE_MEDIA_PLAY, AndroidKey.KEYCODE_MEDIA_PAUSE,
                    AndroidKey.KEYCODE_MEDIA_NEXT, AndroidKey.KEYCODE_MEDIA_PREVIOUS,
                    AndroidKey.KEYCODE_CHANNEL_UP, AndroidKey.KEYCODE_CHANNEL_DOWN,
                    AndroidKey.KEYCODE_VOLUME_UP, AndroidKey.KEYCODE_VOLUME_DOWN, AndroidKey.KEYCODE_VOLUME_MUTE -> false
                    else -> {
                        if (e.nativeKeyEvent.action == AndroidKey.ACTION_UP) onExit()
                        true
                    }
                }
            }
    ) {
        Crossfade(targetState = shown, animationSpec = tween(1800), label = "paisaje") { pair ->
            if (pair != null) KenBurns(pair.first)
        }
        // Abajo: lo que suena. Arriba a la derecha: la hora.
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))))
                .padding(start = 48.dp, end = 48.dp, top = 80.dp, bottom = 36.dp)
        ) {
            val item = ui.current
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item != null) {
                    Thumb(remember(item.mediaId) { item.toSong().thumb ?: item.mediaMetadata.artworkUri?.toString() }, 72.dp)
                    Column(Modifier.padding(start = 18.dp).weight(1f)) {
                        Text(item.mediaMetadata.title?.toString().orEmpty(), color = Color.White, fontSize = 26.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item.mediaMetadata.artist?.toString().orEmpty(), color = Color.White.copy(alpha = 0.8f), fontSize = 18.sp,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } else Box(Modifier.weight(1f))
                shown?.second?.let { l ->
                    Text(
                        "📷 ${l.author}" + (l.license.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "") + " · Wikimedia Commons",
                        color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.widthIn(max = 380.dp).padding(start = 16.dp),
                    )
                }
            }
        }
        Text(
            time,
            color = Color.White.copy(alpha = 0.85f),
            fontSize = 40.sp,
            fontWeight = FontWeight.Light,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 32.dp, end = 48.dp),
        )
    }
}

/** La foto con un acercamiento lento hacia un punto al azar (efecto «Ken Burns»). */
@Composable
private fun KenBurns(bmp: ImageBitmap) {
    val scale = remember(bmp) { Animatable(1f) }
    val origin = remember(bmp) { TransformOrigin(Random.nextFloat(), Random.nextFloat()) }
    LaunchedEffect(bmp) { scale.animateTo(1.12f, tween(23_000, easing = LinearEasing)) }
    Image(
        bmp, contentDescription = null, contentScale = ContentScale.Crop,
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { scaleX = scale.value; scaleY = scale.value; transformOrigin = origin },
    )
}

private fun clock() = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
