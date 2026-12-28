package uy.eco.musica.pc

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.runtime.State
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URI
import java.util.Collections

enum class ThemeMode(val title: String, val description: String) {
    NORMAL("Normal", "Clarito, en el color que elijas"),
    OSCURO("Oscuro", "Tonos de negro y letras blancas"),
    CLARO("Claro", "Gris muy suave, sin blanco puro"),
}

enum class Palette(
    val title: String, val bg: Color, val container: Color, val high: Color, val primary: Color,
    /** Colores del degradé de arriba (vacío = un solo color). */
    val glow: List<Color> = emptyList(),
    /** El degradé se mueve despacito. */
    val animated: Boolean = false,
) {
    VIOLETA("Violeta", Color(0xFFEEE7FA), Color(0xFFDFD3F5), Color(0xFFD3C4F0), Color(0xFF5B3FD1)),
    CELESTE("Celeste", Color(0xFFE6F0FA), Color(0xFFD2E4F5), Color(0xFFC4DAF1), Color(0xFF1F6FB2)),
    MENTA("Menta", Color(0xFFE4F3EB), Color(0xFFCDE9DA), Color(0xFFBFE2CF), Color(0xFF1E7A55)),
    DURAZNO("Durazno", Color(0xFFFBEAE0), Color(0xFFF5D6C5), Color(0xFFF0C9B4), Color(0xFFB5502B)),
    ATARDECER(
        "Atardecer", Color(0xFFFCEBE8), Color(0xFFF7D7DA), Color(0xFFF1C6D0), Color(0xFFC2416B),
        glow = listOf(Color(0xFFFFCFAE), Color(0xFFF9B3C9), Color(0xFFD8C1F2)),
    ),
    OCEANO(
        "Océano", Color(0xFFE4F2F6), Color(0xFFCFE7EE), Color(0xFFBFDFE9), Color(0xFF0E7490),
        glow = listOf(Color(0xFF9EDCF2), Color(0xFFB9EDE6), Color(0xFFD6F3EE)),
    ),
    AURORA(
        "Aurora", Color(0xFFE8F2F1), Color(0xFFD4E9E8), Color(0xFFC6E0E3), Color(0xFF3B6FB0),
        glow = listOf(Color(0xFFADEFD5), Color(0xFFB3D6F7), Color(0xFFD9C2F5)),
        animated = true,
    ),
    ARCOIRIS(
        "Arcoíris", Color(0xFFF1ECF7), Color(0xFFE3DAF1), Color(0xFFD8CCEC), Color(0xFF6D4BD6),
        glow = listOf(Color(0xFFFFC8C8), Color(0xFFFFE3B0), Color(0xFFC9F0C4), Color(0xFFBFDDFB), Color(0xFFDCC6F7)),
        animated = true,
    ),
}

/** Cómo se ve la app (Preferencias). */
object Look {
    var mode by mutableStateOf(runCatching { ThemeMode.valueOf(Store.get("tema", "NORMAL")) }.getOrDefault(ThemeMode.NORMAL))
        private set
    var palette by mutableStateOf(runCatching { Palette.valueOf(Store.get("paleta", "VIOLETA")) }.getOrDefault(Palette.VIOLETA))
        private set
    /** La skin retro (reproductor de los 90). */
    var retro by mutableStateOf(Store.get("retro") == "1")
        private set
    var songColor by mutableStateOf<Color?>(null)

    fun chooseMode(m: ThemeMode) { mode = m; Store.put("tema", m.name) }
    fun choosePalette(p: Palette) { palette = p; Store.put("paleta", p.name) }
    fun chooseRetro(on: Boolean) { retro = on; Store.put("retro", if (on) "1" else "0") }

    /** El color más vivo de una carátula (o null si es casi gris). */
    fun dominant(img: ImageBitmap): Color? {
        val awt = img.toAwtImage()
        val w = awt.width
        val h = awt.height
        if (w == 0 || h == 0) return null
        val weight = FloatArray(12); val r = FloatArray(12); val g = FloatArray(12); val b = FloatArray(12)
        val hsb = FloatArray(3)
        for (y in 0 until 24) for (x in 0 until 24) {
            val p = awt.getRGB(x * w / 24, y * h / 24)
            val pr = (p shr 16) and 255; val pg = (p shr 8) and 255; val pb = p and 255
            java.awt.Color.RGBtoHSB(pr, pg, pb, hsb)
            val wt = hsb[1] * hsb[2] * hsb[2]
            if (wt < 0.05f) continue
            val bin = (hsb[0] * 12).toInt().coerceIn(0, 11)
            weight[bin] += wt; r[bin] += pr * wt; g[bin] += pg * wt; b[bin] += pb * wt
        }
        val best = weight.indices.maxByOrNull { weight[it] } ?: return null
        if (weight[best] < 8f) return null
        java.awt.Color.RGBtoHSB((r[best] / weight[best]).toInt(), (g[best] / weight[best]).toInt(), (b[best] / weight[best]).toInt(), hsb)
        return Color(java.awt.Color.HSBtoRGB(hsb[0], hsb[1].coerceIn(0.45f, 0.75f), 0.92f))
    }
}

private fun deep(c: Color): Color {
    val hsb = java.awt.Color.RGBtoHSB((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt(), null)
    return Color(java.awt.Color.HSBtoRGB(hsb[0], hsb[1].coerceIn(0.55f, 0.85f), 0.52f))
}

private fun normalScheme(p: Palette, song: Color?): ColorScheme {
    val accent = song?.let { deep(it) } ?: p.primary
    fun tint(base: Color, amount: Float) = if (song == null) base else lerp(base, song, amount)
    val text = Color(0xFF1F1B2E)
    return lightColorScheme(
        primary = accent, onPrimary = Color.White,
        primaryContainer = tint(p.high, 0.15f), onPrimaryContainer = text,
        secondary = lerp(accent, text, 0.3f), secondaryContainer = tint(p.container, 0.12f), onSecondaryContainer = text,
        background = tint(p.bg, 0.06f), onBackground = text, surface = tint(p.bg, 0.06f), onSurface = text,
        surfaceVariant = tint(p.container, 0.08f), onSurfaceVariant = Color(0xFF5A5470),
        surfaceContainerLow = tint(lerp(p.bg, Color.White, 0.4f), 0.05f), surfaceContainer = tint(p.container, 0.08f),
        surfaceContainerHigh = tint(p.high, 0.10f), surfaceContainerHighest = tint(lerp(p.high, accent, 0.08f), 0.10f),
        outline = Color(0xFF8C84A6), outlineVariant = lerp(p.high, text, 0.12f),
    )
}

private val darkBlack = darkColorScheme(
    primary = Color(0xFFE6E6E6), onPrimary = Color.Black, primaryContainer = Color(0xFF2A2A2A), onPrimaryContainer = Color.White,
    secondary = Color(0xFFBDBDBD), secondaryContainer = Color(0xFF1E1E1E), onSecondaryContainer = Color.White,
    background = Color.Black, onBackground = Color.White, surface = Color.Black, onSurface = Color.White,
    surfaceVariant = Color(0xFF1C1C1C), onSurfaceVariant = Color(0xFFB0B0B0),
    surfaceContainerLow = Color(0xFF0E0E0E), surfaceContainer = Color(0xFF141414), surfaceContainerHigh = Color(0xFF1B1B1B),
    surfaceContainerHighest = Color(0xFF232323), outline = Color(0xFF5E5E5E), outlineVariant = Color(0xFF2E2E2E),
)

private val lightNeutral = lightColorScheme(
    primary = Color(0xFF5B3FD1), onPrimary = Color.White, primaryContainer = Color(0xFFE4E2EA), onPrimaryContainer = Color(0xFF1C1B1F),
    secondary = Color(0xFF5F5D6B), secondaryContainer = Color(0xFFE6E5EB), onSecondaryContainer = Color(0xFF1C1B1F),
    background = Color(0xFFF4F4F6), onBackground = Color(0xFF1C1B1F), surface = Color(0xFFF4F4F6), onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFE7E6EC), onSurfaceVariant = Color(0xFF5E5C68),
    surfaceContainerLow = Color(0xFFF8F8FA), surfaceContainer = Color(0xFFEFEFF3), surfaceContainerHigh = Color(0xFFE9E9EE),
    surfaceContainerHighest = Color(0xFFE3E3E9), outline = Color(0xFF8E8C98), outlineVariant = Color(0xFFD3D2DA),
)

@Composable
fun AlfaTheme(content: @Composable () -> Unit) {
    val target = when (Look.mode) {
        ThemeMode.NORMAL -> normalScheme(Look.palette, Look.songColor)
        ThemeMode.OSCURO -> darkBlack
        ThemeMode.CLARO -> lightNeutral
    }
    @Composable fun a(c: Color) = animateColorAsState(c, tween(700), label = "color").value
    MaterialTheme(
        colorScheme = target.copy(
            primary = a(target.primary), background = a(target.background), surface = a(target.surface),
            secondaryContainer = a(target.secondaryContainer), surfaceContainerHigh = a(target.surfaceContainerHigh),
        ),
        content = content,
    )
}

/** Fondo de la ventana: en Normal, arriba el color elegido (o su degradé, que en Aurora y Arcoíris se mueve). */
@Composable
fun AppBackground(content: @Composable BoxScope.() -> Unit) {
    val bg = MaterialTheme.colorScheme.background
    val p = Look.palette
    val normal = Look.mode == ThemeMode.NORMAL
    val glow by animateColorAsState(
        if (normal && p.glow.isEmpty()) lerp(p.high, p.primary, 0.18f) else Color.Transparent, tween(900), label = "brillo",
    )
    // Se lee solo al dibujar: así el movimiento no vuelve a armar la pantalla en cada cuadro.
    val shift: State<Float>? = if (normal && p.animated) {
        rememberInfiniteTransition(label = "degradé").animateFloat(
            0f, 1f, infiniteRepeatable(tween(9000, easing = LinearEasing), RepeatMode.Reverse), label = "degradé",
        )
    } else null
    Box(
        Modifier.fillMaxSize().background(bg)
            .then(
                if (normal && p.glow.isNotEmpty()) Modifier.drawBehind {
                    val h = size.height * 0.5f
                    val dx = size.width * ((shift?.value ?: 0.5f) - 0.5f)
                    drawRect(
                        Brush.linearGradient(p.glow, start = Offset(dx - size.width * 0.3f, 0f), end = Offset(dx + size.width * 1.3f, h)),
                        size = Size(size.width, h),
                    )
                    drawRect(Brush.verticalGradient(0f to Color.Transparent, 1f to bg, startY = h * 0.15f, endY = h), size = Size(size.width, h))
                } else Modifier
            )
            .background(Brush.verticalGradient(0f to glow, 0.35f to Color.Transparent)),
        content = content,
    )
}

// ── Imágenes (carátulas y logos), con memoria ──

object Images {
    private val cache = Collections.synchronizedMap(object : LinkedHashMap<String, ImageBitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ImageBitmap>?) = size > 300
    })

    fun cached(url: String): ImageBitmap? = cache[url]

    fun load(url: String): ImageBitmap? {
        cache[url]?.let { return it }
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 10_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "Mozilla/5.0")
            val bytes = c.inputStream.use { it.readBytes() }
            org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap().also { cache[url] = it }
        } catch (e: Exception) {
            null
        } finally {
            c.disconnect()
        }
    }
}

@Composable
fun Thumb(url: String?, size: Dp, modifier: Modifier = Modifier, square: Boolean = false) {
    val img by produceState(url?.let { Images.cached(it) }, url) {
        value = url?.let { Images.cached(it) }
        if (url != null && value == null) value = withContext(Dispatchers.IO) { Images.load(url) }
    }
    Box(modifier.size(size).clip(RoundedCornerShape(if (square) 0.dp else size * 0.14f)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        img?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

/** La carátula muy difuminada y oscurecida, de fondo (karaoke, sonando ahora). */
@Composable
fun BlurredArt(url: String?, modifier: Modifier = Modifier, dim: Float = 0.55f) {
    val img by produceState<ImageBitmap?>(null, url) {
        value = url?.let { withContext(Dispatchers.IO) { Images.load(it) } }
    }
    Box(modifier.background(Color(0xFF0F0B1A))) {
        img?.let { Image(it, null, Modifier.fillMaxSize().blur(48.dp), contentScale = ContentScale.Crop) }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    }
}
