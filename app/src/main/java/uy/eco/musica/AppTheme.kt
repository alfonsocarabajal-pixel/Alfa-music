package uy.eco.musica

import androidx.compose.material.icons.filled.CardGiftcard
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.sp
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Cómo se ve la app (se elige en Preferencias, la ruedita al lado de las pestañas). */
enum class ThemeMode(val title: String, val description: String) {
    NORMAL("Normal", "Clarito, en el color que elijas"),
    OSCURO("Oscuro", "Tonos de negro y letras blancas"),
    CLARO("Claro", "Gris muy suave, sin blanco puro"),
}

/** Los colores para elegir en el modo Normal (fondo bien clarito + color principal). */
enum class Palette(
    val title: String, val bg: Color, val container: Color, val high: Color, val primary: Color,
    /** Colores del degradé de la cabecera (vacío = un solo color). */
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

/** Estado visual compartido: el modo elegido y el color de la carátula que suena. */
object Look {
    var mode by mutableStateOf(ThemeMode.NORMAL)
    var palette by mutableStateOf(Palette.VIOLETA)
    /** Color principal de la carátula que suena (null = nada o sin color claro). */
    var songColor by mutableStateOf<Color?>(null)
    /** Karaoke a pantalla completa. */
    var karaokeFull by mutableStateOf(false)

    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("alfa", Context.MODE_PRIVATE)

    fun load(context: Context) {
        mode = runCatching { ThemeMode.valueOf(sp(context).getString("tema", null) ?: "NORMAL") }.getOrDefault(ThemeMode.NORMAL)
        palette = runCatching { Palette.valueOf(sp(context).getString("paleta", null) ?: "VIOLETA") }.getOrDefault(Palette.VIOLETA)
    }

    fun savePalette(context: Context, p: Palette) {
        palette = p
        sp(context).edit().putString("paleta", p.name).apply()
    }

    fun save(context: Context, m: ThemeMode) {
        mode = m
        sp(context).edit().putString("tema", m.name).apply()
    }

    val isDark: Boolean get() = mode == ThemeMode.OSCURO

    /**
     * El color que mejor representa una carátula: el tono más «vivo» (saturado y luminoso)
     * entre los que más aparecen. Devuelve null si es casi gris.
     */
    fun dominant(bmp: Bitmap): Color? {
        val small = Bitmap.createScaledBitmap(bmp, 24, 24, true)
        val weight = FloatArray(12)
        val sumR = FloatArray(12); val sumG = FloatArray(12); val sumB = FloatArray(12)
        val hsv = FloatArray(3)
        for (y in 0 until 24) for (x in 0 until 24) {
            val p = small.getPixel(x, y)
            android.graphics.Color.colorToHSV(p, hsv)
            val w = hsv[1] * hsv[2] * hsv[2]
            if (w < 0.05f) continue
            val bin = ((hsv[0] / 30f).toInt()).coerceIn(0, 11)
            weight[bin] += w
            sumR[bin] += android.graphics.Color.red(p) * w
            sumG[bin] += android.graphics.Color.green(p) * w
            sumB[bin] += android.graphics.Color.blue(p) * w
        }
        val best = weight.indices.maxByOrNull { weight[it] } ?: return null
        if (weight[best] < 8f) return null
        val c = android.graphics.Color.rgb(
            (sumR[best] / weight[best]).toInt(), (sumG[best] / weight[best]).toInt(), (sumB[best] / weight[best]).toInt(),
        )
        android.graphics.Color.colorToHSV(c, hsv)
        // Vivo y claro, para que sirva de color principal sobre fondo oscuro.
        hsv[1] = hsv[1].coerceIn(0.45f, 0.75f)
        hsv[2] = 0.92f
        return Color(android.graphics.Color.HSVToColor(hsv))
    }
}

private val Violet = Color(0xFFB79CFF)

/** El color de la carátula, más profundo: para usarlo como color principal sobre fondo claro. */
private fun deep(c: Color): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(android.graphics.Color.rgb((c.red * 255).toInt(), (c.green * 255).toInt(), (c.blue * 255).toInt()), hsv)
    hsv[1] = hsv[1].coerceIn(0.55f, 0.85f)
    hsv[2] = 0.52f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

private fun normalScheme(p: Palette, song: Color?): ColorScheme {
    val accent = song?.let { deep(it) } ?: p.primary
    // Las superficies toman un toque muy leve del color de lo que suena.
    fun tint(base: Color, amount: Float) = if (song == null) base else lerp(base, song, amount)
    val text = Color(0xFF1F1B2E)
    return lightColorScheme(
        primary = accent,
        onPrimary = Color.White,
        primaryContainer = tint(p.high, 0.15f),
        onPrimaryContainer = text,
        secondary = lerp(accent, text, 0.3f),
        secondaryContainer = tint(p.container, 0.12f),
        onSecondaryContainer = text,
        tertiary = Color(0xFFA0405A),
        background = tint(p.bg, 0.06f),
        onBackground = text,
        surface = tint(p.bg, 0.06f),
        onSurface = text,
        surfaceVariant = tint(p.container, 0.08f),
        onSurfaceVariant = Color(0xFF5A5470),
        surfaceContainerLowest = Color(0xFFFCFBFE),
        surfaceContainerLow = tint(lerp(p.bg, Color.White, 0.4f), 0.05f),
        surfaceContainer = tint(p.container, 0.08f),
        surfaceContainerHigh = tint(p.high, 0.10f),
        surfaceContainerHighest = tint(lerp(p.high, accent, 0.08f), 0.10f),
        outline = Color(0xFF8C84A6),
        outlineVariant = lerp(p.high, text, 0.12f),
    )
}

private val darkBlack = darkColorScheme(
    primary = Color(0xFFE6E6E6),
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF2A2A2A),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFBDBDBD),
    secondaryContainer = Color(0xFF1E1E1E),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFFFFB4A8),
    background = Color.Black,
    onBackground = Color.White,
    surface = Color.Black,
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1C1C1C),
    onSurfaceVariant = Color(0xFFB0B0B0),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0E0E0E),
    surfaceContainer = Color(0xFF141414),
    surfaceContainerHigh = Color(0xFF1B1B1B),
    surfaceContainerHighest = Color(0xFF232323),
    outline = Color(0xFF5E5E5E),
    outlineVariant = Color(0xFF2E2E2E),
)

private val lightLavender = lightColorScheme(
    primary = Color(0xFF5B3FD1),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFE4E2EA),
    onPrimaryContainer = Color(0xFF1C1B1F),
    secondary = Color(0xFF5F5D6B),
    secondaryContainer = Color(0xFFE6E5EB),
    onSecondaryContainer = Color(0xFF1C1B1F),
    tertiary = Color(0xFFA0405A),
    background = Color(0xFFF4F4F6),
    onBackground = Color(0xFF1C1B1F),
    surface = Color(0xFFF4F4F6),
    onSurface = Color(0xFF1C1B1F),
    surfaceVariant = Color(0xFFE7E6EC),
    onSurfaceVariant = Color(0xFF5E5C68),
    surfaceContainerLowest = Color(0xFFFCFCFD),
    surfaceContainerLow = Color(0xFFF8F8FA),
    surfaceContainer = Color(0xFFEFEFF3),
    surfaceContainerHigh = Color(0xFFE9E9EE),
    surfaceContainerHighest = Color(0xFFE3E3E9),
    outline = Color(0xFF8E8C98),
    outlineVariant = Color(0xFFD3D2DA),
)

@Composable
fun EcoTheme(content: @Composable () -> Unit) {
    val target = when (Look.mode) {
        ThemeMode.NORMAL -> normalScheme(Look.palette, null) // los colores son siempre los elegidos, no cambian con el tema que suena
        ThemeMode.OSCURO -> darkBlack
        ThemeMode.CLARO -> lightLavender
    }
    // Los cambios de color (otro tema, otra carátula) se hacen de a poco.
    @Composable fun a(c: Color) = animateColorAsState(c, tween(700), label = "color").value
    val scheme = target.copy(
        primary = a(target.primary),
        primaryContainer = a(target.primaryContainer),
        secondaryContainer = a(target.secondaryContainer),
        background = a(target.background),
        surface = a(target.surface),
        surfaceVariant = a(target.surfaceVariant),
        surfaceContainerLow = a(target.surfaceContainerLow),
        surfaceContainer = a(target.surfaceContainer),
        surfaceContainerHigh = a(target.surfaceContainerHigh),
        surfaceContainerHighest = a(target.surfaceContainerHighest),
    )
    MaterialTheme(colorScheme = scheme, typography = ecoType, content = content)
}

/**
 * El fondo de la app: en modo Normal, un brillo arriba con el color elegido. Algunos colores
 * traen un degradé de varios tonos, y otros además se mueven despacito.
 */
@Composable
fun AppBackground(content: @Composable BoxScope.() -> Unit) {
    val bg = MaterialTheme.colorScheme.background
    val p = Look.palette
    val normal = Look.mode == ThemeMode.NORMAL
    val glow by animateColorAsState(
        // La cabecera lleva siempre el color elegido (no cambia con la carátula que suena).
        if (normal && p.glow.isEmpty()) lerp(p.high, p.primary, 0.18f) else Color.Transparent,
        tween(900), label = "brillo",
    )
    // Se lee solo al dibujar: así el movimiento no vuelve a armar la pantalla en cada cuadro.
    val shift: androidx.compose.runtime.State<Float>? = if (normal && p.animated) {
        val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "degradé")
        t.animateFloat(
            0f, 1f,
            androidx.compose.animation.core.infiniteRepeatable(
                tween(9000, easing = androidx.compose.animation.core.LinearEasing),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "degradé",
        )
    } else null
    Box(
        Modifier
            .fillMaxSize()
            .background(bg)
            .then(
                if (normal && p.glow.isNotEmpty()) Modifier.drawBehind {
                    val h = size.height * 0.5f
                    // El degradé recorre la cabecera en diagonal; si es animado, se desliza de lado a lado.
                    val dx = size.width * ((shift?.value ?: 0.5f) - 0.5f)
                    drawRect(
                        androidx.compose.ui.graphics.Brush.linearGradient(
                            p.glow,
                            start = androidx.compose.ui.geometry.Offset(dx - size.width * 0.3f, 0f),
                            end = androidx.compose.ui.geometry.Offset(dx + size.width * 1.3f, h),
                        ),
                        size = androidx.compose.ui.geometry.Size(size.width, h),
                    )
                    // Se funde con el fondo hacia abajo.
                    drawRect(
                        androidx.compose.ui.graphics.Brush.verticalGradient(0f to Color.Transparent, 1f to bg, startY = h * 0.15f, endY = h),
                        size = androidx.compose.ui.geometry.Size(size.width, h),
                    )
                } else Modifier
            )
            .background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to glow, 0.45f to Color.Transparent)),
        content = content,
    )
}

/** La carátula muy difuminada y oscurecida, de fondo (karaoke, sonando ahora). */
@Composable
fun BlurredArt(url: String?, modifier: Modifier = Modifier, dim: Float = 0.55f) {
    val image by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, url) {
        value = url?.let { u -> withContext(Dispatchers.IO) { runCatching { Images.load(u, 96) }.getOrNull() } }
    }
    Box(modifier.background(Color(0xFF0F0B1A))) {
        image?.let { img ->
            // Android 12 o más difumina de verdad; antes, se agranda una versión chiquita (queda suave igual).
            val tiny = androidx.compose.runtime.remember(img) {
                if (Build.VERSION.SDK_INT >= 31) img
                else Bitmap.createScaledBitmap(img.asAndroidBitmap(), 10, 10, true).asImageBitmap()
            }
            Image(
                tiny, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (Build.VERSION.SDK_INT >= 31) Modifier.blur(40.dp) else Modifier),
            )
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = dim)))
    }
}

/** Preferencias: por ahora, cómo se ve la app. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun PreferencesDialog(onDismiss: () -> Unit, onRingtone: (() -> Unit)? = null, onDedications: (() -> Unit)? = null) {
    val context = androidx.compose.ui.platform.LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Preferencias") },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                // Dedicatorias anteriores (recibidas y enviadas).
                if (onDedications != null) {
                    androidx.compose.material3.FilledTonalButton(onClick = onDedications, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.CardGiftcard, null)
                        Text("  Dedicatorias")
                    }
                    if (onRingtone == null) androidx.compose.foundation.layout.Spacer(Modifier.padding(6.dp))
                }
                // Tono de llamada (solo en el celular).
                if (onRingtone != null) {
                    androidx.compose.material3.FilledTonalButton(onClick = onRingtone, modifier = Modifier.fillMaxWidth()) {
                        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Default.NotificationsActive, null)
                        Text("  Usar un tema como tono de llamada")
                    }
                    androidx.compose.foundation.layout.Spacer(Modifier.padding(6.dp))
                }
                Text("Cómo se ve la app", style = MaterialTheme.typography.titleSmall)
                ThemeMode.entries.forEach { m ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { Look.save(context, m) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = Look.mode == m, onClick = { Look.save(context, m) })
                        Column(Modifier.padding(start = 4.dp)) {
                            Text(m.title, style = MaterialTheme.typography.bodyLarge)
                            Text(m.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    // En Normal se elige el color.
                    if (m == ThemeMode.NORMAL && Look.mode == ThemeMode.NORMAL) androidx.compose.foundation.layout.FlowRow(
                        Modifier.padding(start = 48.dp, bottom = 6.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
                    ) {
                        Palette.entries.forEach { p ->
                            val chosen = Look.palette == p
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(CircleShape)
                                    .then(
                                        if (p.glow.isEmpty()) Modifier.background(p.bg)
                                        else Modifier.background(androidx.compose.ui.graphics.Brush.linearGradient(p.glow))
                                    )
                                    .border(if (chosen) 3.dp else 1.dp, if (chosen) p.primary else p.high, CircleShape)
                                    .clickable { Look.savePalette(context, p) }
                                    .semantics { contentDescription = p.title },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(14.dp).clip(CircleShape).background(p.primary))
                            }
                        }
                    }
                    if (m == ThemeMode.NORMAL && Look.mode == ThemeMode.NORMAL) Text(
                        Look.palette.title + when {
                            Look.palette.animated -> " · degradé que se mueve"
                            Look.palette.glow.isNotEmpty() -> " · degradé"
                            else -> ""
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 48.dp, bottom = 4.dp),
                    )
                }
                // En la tele: qué aparece después de 1 minuto sin tocar el control (mientras suena música).
                if (Presences.isTv(context)) {
                    var idle by androidx.compose.runtime.remember { mutableStateOf(Landscapes.idleMode(context)) }
                    Text("Tele: sin tocar el control", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    Text(
                        "Mientras suena música, después de 1 minuto aparece… (también con los botones 🏞 y ✨ de arriba)",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    listOf("paisajes" to "Fotos de paisajes", "efectos" to "Efectos al ritmo de la música", "nada" to "Nada").forEach { (v, label) ->
                        Row(
                            Modifier.fillMaxWidth().clickable { idle = v; Landscapes.setIdleMode(context, v) }.padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = idle == v, onClick = { idle = v; Landscapes.setIdleMode(context, v) })
                            Text(label, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
                // Solo el administrador: recibir también los instaladores de prueba (celular y tele).
                if (Access(context).isAdmin) {
                    var tests by androidx.compose.runtime.remember { mutableStateOf(Updater.testChannel) }
                    Text("Actualizaciones", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 12.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { tests = !tests; Updater.setTestChannel(context, tests) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Recibir versiones de prueba", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "Este equipo se actualiza solo también con los instaladores de prueba (solo vos ves esta opción).",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        androidx.compose.material3.Switch(checked = tests, onCheckedChange = { tests = it; Updater.setTestChannel(context, it) })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
}

/** Tipografía con más carácter: títulos gruesos y grandes, texto secundario más liviano. */
private val ecoType = androidx.compose.material3.Typography().let { t ->
    val W = androidx.compose.ui.text.font.FontWeight
    t.copy(
        headlineSmall = t.headlineSmall.copy(fontWeight = W.ExtraBold, letterSpacing = (-0.3).sp),
        titleLarge = t.titleLarge.copy(fontWeight = W.ExtraBold, fontSize = 24.sp, letterSpacing = (-0.3).sp),
        titleMedium = t.titleMedium.copy(fontWeight = W.Bold, fontSize = 18.sp),
        titleSmall = t.titleSmall.copy(fontWeight = W.SemiBold, fontSize = 15.sp),
        bodySmall = t.bodySmall.copy(fontWeight = W.Normal),
        labelLarge = t.labelLarge.copy(fontWeight = W.SemiBold),
    )
}
