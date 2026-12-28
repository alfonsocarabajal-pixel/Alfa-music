package uy.eco.musica.pc

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import uy.eco.musica.api.Song
import java.text.Normalizer

// Colores propios de la skin (gris metálico, pantalla verde).
private object R {
    val body = Color(0xFF2B2E35)
    val bodyDark = Color(0xFF1C1E23)
    val light = Color(0xFF5C616C)
    val shadow = Color(0xFF0C0D10)
    val lcd = Color(0xFF050A06)
    val green = Color(0xFF3DFF7E)
    val greenDim = Color(0xFF1C5A33)
    val amber = Color(0xFFFFC24A)
    val red = Color(0xFFFF5A4A)
    val logo1 = Color(0xFFB79CFF)
    val logo2 = Color(0xFF5EE6D0)
}

/** Relieve de los 90: borde claro arriba-izquierda y oscuro abajo-derecha (o al revés si está hundido). */
private fun Modifier.bevel(sunken: Boolean = false, width: Dp = 2.dp) = drawBehind {
    val w = width.toPx()
    val tl = if (sunken) R.shadow else R.light
    val br = if (sunken) R.light else R.shadow
    drawRect(tl, Offset.Zero, Size(size.width, w))
    drawRect(tl, Offset.Zero, Size(w, size.height))
    drawRect(br, Offset(0f, size.height - w), Size(size.width, w))
    drawRect(br, Offset(size.width - w, 0f), Size(w, size.height))
}

// ── Letra pixelada propia (5×7) ──

private val GLYPHS: Map<Char, List<String>> = mapOf(
    'A' to listOf("01110", "10001", "10001", "11111", "10001", "10001", "10001"),
    'B' to listOf("11110", "10001", "10001", "11110", "10001", "10001", "11110"),
    'C' to listOf("01110", "10001", "10000", "10000", "10000", "10001", "01110"),
    'D' to listOf("11110", "10001", "10001", "10001", "10001", "10001", "11110"),
    'E' to listOf("11111", "10000", "10000", "11110", "10000", "10000", "11111"),
    'F' to listOf("11111", "10000", "10000", "11110", "10000", "10000", "10000"),
    'G' to listOf("01110", "10001", "10000", "10111", "10001", "10001", "01111"),
    'H' to listOf("10001", "10001", "10001", "11111", "10001", "10001", "10001"),
    'I' to listOf("01110", "00100", "00100", "00100", "00100", "00100", "01110"),
    'J' to listOf("00111", "00010", "00010", "00010", "00010", "10010", "01100"),
    'K' to listOf("10001", "10010", "10100", "11000", "10100", "10010", "10001"),
    'L' to listOf("10000", "10000", "10000", "10000", "10000", "10000", "11111"),
    'M' to listOf("10001", "11011", "10101", "10101", "10001", "10001", "10001"),
    'N' to listOf("10001", "10001", "11001", "10101", "10011", "10001", "10001"),
    'O' to listOf("01110", "10001", "10001", "10001", "10001", "10001", "01110"),
    'P' to listOf("11110", "10001", "10001", "11110", "10000", "10000", "10000"),
    'Q' to listOf("01110", "10001", "10001", "10001", "10101", "10010", "01101"),
    'R' to listOf("11110", "10001", "10001", "11110", "10100", "10010", "10001"),
    'S' to listOf("01111", "10000", "10000", "01110", "00001", "00001", "11110"),
    'T' to listOf("11111", "00100", "00100", "00100", "00100", "00100", "00100"),
    'U' to listOf("10001", "10001", "10001", "10001", "10001", "10001", "01110"),
    'V' to listOf("10001", "10001", "10001", "10001", "10001", "01010", "00100"),
    'W' to listOf("10001", "10001", "10001", "10101", "10101", "10101", "01010"),
    'X' to listOf("10001", "10001", "01010", "00100", "01010", "10001", "10001"),
    'Y' to listOf("10001", "10001", "01010", "00100", "00100", "00100", "00100"),
    'Z' to listOf("11111", "00001", "00010", "00100", "01000", "10000", "11111"),
    '0' to listOf("01110", "10001", "10011", "10101", "11001", "10001", "01110"),
    '1' to listOf("00100", "01100", "00100", "00100", "00100", "00100", "01110"),
    '2' to listOf("01110", "10001", "00001", "00010", "00100", "01000", "11111"),
    '3' to listOf("11111", "00010", "00100", "00010", "00001", "10001", "01110"),
    '4' to listOf("00010", "00110", "01010", "10010", "11111", "00010", "00010"),
    '5' to listOf("11111", "10000", "11110", "00001", "00001", "10001", "01110"),
    '6' to listOf("00110", "01000", "10000", "11110", "10001", "10001", "01110"),
    '7' to listOf("11111", "00001", "00010", "00100", "01000", "01000", "01000"),
    '8' to listOf("01110", "10001", "10001", "01110", "10001", "10001", "01110"),
    '9' to listOf("01110", "10001", "10001", "01111", "00001", "00010", "01100"),
    '-' to listOf("00000", "00000", "00000", "11111", "00000", "00000", "00000"),
    '.' to listOf("00000", "00000", "00000", "00000", "00000", "01100", "01100"),
    ':' to listOf("00000", "01100", "01100", "00000", "01100", "01100", "00000"),
    '\'' to listOf("00100", "00100", "01000", "00000", "00000", "00000", "00000"),
    '(' to listOf("00010", "00100", "01000", "01000", "01000", "00100", "00010"),
    ')' to listOf("01000", "00100", "00010", "00010", "00010", "00100", "01000"),
    '/' to listOf("00001", "00010", "00010", "00100", "01000", "01000", "10000"),
    '&' to listOf("01100", "10010", "10100", "01000", "10101", "10010", "01101"),
    '!' to listOf("00100", "00100", "00100", "00100", "00100", "00000", "00100"),
    '?' to listOf("01110", "10001", "00001", "00010", "00100", "00000", "00100"),
    ',' to listOf("00000", "00000", "00000", "00000", "01100", "00100", "01000"),
    '#' to listOf("01010", "01010", "11111", "01010", "11111", "01010", "01010"),
)

private fun pixelNormalize(s: String) =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").uppercase()

private fun DrawScope.drawPixelText(text: String, x0: Float, y0: Float, px: Float, color: (col: Int) -> Color) {
    var x = x0
    for (ch in pixelNormalize(text)) {
        val g = GLYPHS[ch]
        if (g != null) for (r in 0 until 7) for (c in 0 until 5) {
            if (g[r][c] == '1') drawRect(color((x / px).toInt() + c), Offset(x + c * px, y0 + r * px), Size(px * 0.9f, px * 0.9f))
        }
        x += 6 * px
    }
}

/** Texto en la letra pixelada, quieto. */
@Composable
private fun PixelText(text: String, px: Dp, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(px * (pixelNormalize(text).length * 6), px * 7)) {
        drawPixelText(text, 0f, 0f, px.toPx()) { color }
    }
}

/** El logo «ALFA MUSIC» en letra pixelada, con degradé propio. */
@Composable
private fun RetroLogo() {
    val text = "ALFA MUSIC"
    Canvas(Modifier.size(3.dp * (text.length * 6), 3.dp * 7)) {
        val px = 3.dp.toPx()
        val total = text.length * 6
        drawPixelText(text, 0f, 0f, px) { col -> androidx.compose.ui.graphics.lerp(R.logo1, R.logo2, (col.toFloat() / total).coerceIn(0f, 1f)) }
    }
}

/** Marquesina: el nombre del tema pasando de derecha a izquierda. */
@Composable
private fun Marquee(text: String, px: Dp, modifier: Modifier) {
    val t = rememberInfiniteTransition(label = "marquesina")
    val len = pixelNormalize(text).length * 6 + 18
    val shift by t.animateFloat(0f, 1f, infiniteRepeatable(tween((len * 110).coerceAtLeast(3000), easing = LinearEasing), RepeatMode.Restart), label = "corrimiento")
    Canvas(modifier.height(px * 7)) {
        val p = px.toPx()
        val totalPx = len * p
        val fits = totalPx - 18 * p <= size.width
        clipRectSafe {
            if (fits) drawPixelText(text, 0f, 0f, p) { R.green }
            else {
                val x = -shift * totalPx
                drawPixelText("$text   ***   ", x, 0f, p) { R.green }
                drawPixelText("$text   ***   ", x + totalPx, 0f, p) { R.green }
            }
        }
    }
}

private inline fun DrawScope.clipRectSafe(block: DrawScope.() -> Unit) {
    drawContext.canvas.save()
    drawContext.canvas.clipRect(0f, 0f, size.width, size.height)
    block()
    drawContext.canvas.restore()
}

/** Números digitales de 7 segmentos (para el tiempo). */
@Composable
private fun SevenSeg(text: String, height: Dp, color: Color) {
    val digitW = height * 0.55f
    Canvas(Modifier.size(digitW * text.count { it != ':' } + height * 0.3f * text.count { it == ':' } + 4.dp * text.length, height)) {
        val h = size.height
        val w = digitW.toPx()
        val t = h * 0.1f
        var x = 0f
        val segs = mapOf(
            '0' to "abcdef", '1' to "bc", '2' to "abged", '3' to "abgcd", '4' to "fgbc", '5' to "afgcd",
            '6' to "afgedc", '7' to "abc", '8' to "abcdefg", '9' to "abcfgd", '-' to "g", ' ' to "",
        )
        for (ch in text) {
            if (ch == ':') {
                drawRect(color, Offset(x + t * 0.3f, h * 0.28f), Size(t, t))
                drawRect(color, Offset(x + t * 0.3f, h * 0.64f), Size(t, t))
                x += h * 0.3f + 4.dp.toPx()
                continue
            }
            val on = segs[ch] ?: ""
            fun seg(name: Char, ox: Float, oy: Float, sw: Float, sh: Float) {
                drawRect(if (name in on) color else color.copy(alpha = 0.08f), Offset(x + ox, oy), Size(sw, sh))
            }
            seg('a', t, 0f, w - 2 * t, t)
            seg('g', t, h / 2 - t / 2, w - 2 * t, t)
            seg('d', t, h - t, w - 2 * t, t)
            seg('f', 0f, t, t, h / 2 - t * 1.5f)
            seg('b', w - t, t, t, h / 2 - t * 1.5f)
            seg('e', 0f, h / 2 + t / 2, t, h / 2 - t * 1.5f)
            seg('c', w - t, h / 2 + t / 2, t, h / 2 - t * 1.5f)
            x += w + 4.dp.toPx()
        }
    }
}

/** Espectro real de lo que suena (20 barritas, verde → amarillo → rojo arriba). */
@Composable
private fun Spectrum(modifier: Modifier) {
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(40); frame++ } }
    // Tocar el visor abre los efectos a pantalla completa (como en los reproductores de antes).
    Canvas(modifier.clickable { Fx.open = true }) {
        frame // redibuja
        val bands = Player.engine.bands
        val n = bands.size
        val gap = size.width * 0.012f
        val bw = (size.width - gap * (n - 1)) / n
        val cells = 14
        val ch = size.height / cells
        for (i in 0 until n) {
            val level = if (Player.playing) bands[i] else 0f
            val lit = (level * cells).toInt()
            for (c in 0 until cells) {
                val color = when {
                    c >= cells - 2 -> R.red
                    c >= cells - 5 -> R.amber
                    else -> R.green
                }
                drawRect(if (c < lit) color else R.greenDim.copy(alpha = 0.25f),
                    Offset(i * (bw + gap), size.height - (c + 1) * ch + ch * 0.15f), Size(bw, ch * 0.7f))
            }
        }
    }
}

/** Botón cuadrado con relieve, que se hunde al apretarlo. */
@Composable
private fun RetroButton(onClick: () -> Unit, width: Dp = 38.dp, active: Boolean = false, content: DrawScope.(Color) -> Unit) {
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    Box(
        Modifier.size(width, 30.dp).background(if (pressed) R.bodyDark else R.body).bevel(sunken = pressed)
            .clickable(interactionSource = src, indication = null, onClick = onClick),
    ) {
        Canvas(Modifier.fillMaxSize().padding(8.dp)) { content(if (active) R.green else Color(0xFFD8DCE4)) }
    }
}

private fun DrawScope.tri(color: Color, left: Float, right: Float) {
    val p = Path().apply { moveTo(left, 0f); lineTo(right, size.height / 2); lineTo(left, size.height); close() }
    drawPath(p, color)
}

/** Barra con relieve hundido y una perilla (tiempo o volumen). */
@Composable
private fun RetroBar(value: Float, onChange: (Float) -> Unit, modifier: Modifier, onDone: (() -> Unit)? = null) {
    BoxWithConstraints(modifier.height(14.dp).background(R.bodyDark).bevel(sunken = true)
        .pointerInput(Unit) {
            detectTapGestures { o -> onChange((o.x / size.width).coerceIn(0f, 1f)); onDone?.invoke() }
        }
        .pointerInput(Unit) {
            detectDragGestures(onDragEnd = { onDone?.invoke() }) { change, _ -> onChange((change.position.x / size.width).coerceIn(0f, 1f)) }
        }) {
        val knob = 22.dp
        Box(Modifier.padding(start = (maxWidth - knob) * value.coerceIn(0f, 1f)).size(knob, 14.dp).background(R.light).bevel())
    }
}

@Composable
fun RetroScreen() {
    var page by remember { mutableIntStateOf(0) } // 0 cola/búsqueda, 1 playlists, 2 radios, 3 karaoke
    var showPrefs by remember { mutableStateOf(false) }
    var pos by remember { mutableLongStateOf(0L) }
    var dur by remember { mutableLongStateOf(0L) }
    var seeking by remember { mutableStateOf<Float?>(null) }
    LaunchedEffect(Unit) { while (true) { pos = Player.engine.positionMs; dur = Player.engine.durationMs; delay(200) } }
    val cur = Player.current

    Column(Modifier.fillMaxSize().background(R.bodyDark).padding(6.dp)) {
        // Barra de título: logo propio y botón de preferencias.
        Row(Modifier.fillMaxWidth().background(R.body).bevel().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            RetroLogo()
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(8.dp).drawBehind {
                // Rayitas decorativas de la barra.
                var y = 0f
                while (y < size.height) { drawRect(R.light.copy(alpha = 0.5f), Offset(0f, y), Size(size.width, 1.dp.toPx())); y += 3.dp.toPx() }
            })
            Spacer(Modifier.width(10.dp))
            RetroButton({ showPrefs = true }, width = 30.dp) { c ->
                drawCircle(c, size.minDimension / 2.6f, style = androidx.compose.ui.graphics.drawscope.Stroke(size.minDimension / 7))
            }
        }
        Spacer(Modifier.height(6.dp))
        // La pantalla: tiempo, espectro, marquesina e indicadores.
        Column(Modifier.fillMaxWidth().background(R.body).bevel().padding(8.dp)) {
            Row(Modifier.fillMaxWidth().height(86.dp).background(R.lcd).bevel(sunken = true).padding(8.dp)) {
                Column(Modifier.width(150.dp).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Canvas(Modifier.size(10.dp)) { if (Player.playing) tri(R.green, 0f, size.width) else drawRect(R.green, Offset(1f, 1f), Size(size.width - 2, size.height - 2)) }
                        Spacer(Modifier.width(8.dp))
                        val shown = ((seeking?.let { (it * dur).toLong() } ?: pos) / 1000)
                        SevenSeg(if (cur?.station != null) "--:--" else "%02d:%02d".format((shown / 60) % 100, shown % 60), 34.dp, R.green)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PixelText("EST", 1.5.dp, if (cur != null) R.green else R.greenDim)
                        PixelText("VIVO", 1.5.dp, if (cur?.station != null) R.green else R.greenDim)
                        PixelText("ALEAT", 1.5.dp, if (Player.shuffle) R.green else R.greenDim)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f).fillMaxHeight(), verticalArrangement = Arrangement.SpaceBetween) {
                    val title = cur?.let { "${Player.index + 1}. ${it.song.artist} - ${it.song.title}" + if (it.song.durationSec > 0) " (${formatTime(it.song.durationSec)})" else "" }
                        ?: "ALFA MUSIC - ELEGI QUE ESCUCHAR"
                    Marquee(title, 2.dp, Modifier.fillMaxWidth())
                    Spectrum(Modifier.fillMaxWidth().height(46.dp))
                }
            }
            Spacer(Modifier.height(8.dp))
            RetroBar(seeking ?: if (dur > 0) pos.toFloat() / dur else 0f, { if (dur > 0 && cur?.station == null) seeking = it }, Modifier.fillMaxWidth(),
                onDone = { seeking?.let { Player.seek((it * dur).toLong()) }; seeking = null })
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                RetroButton({ Player.previous() }) { c ->
                    drawRect(c, Offset.Zero, Size(size.width * 0.15f, size.height))
                    drawPath(Path().apply { moveTo(size.width, 0f); lineTo(size.width * 0.2f, size.height / 2); lineTo(size.width, size.height); close() }, c)
                }
                RetroButton({ Player.toggle() }, active = Player.playing) { c ->
                    if (Player.playing) { drawRect(c, Offset(size.width * 0.15f, 0f), Size(size.width * 0.25f, size.height)); drawRect(c, Offset(size.width * 0.6f, 0f), Size(size.width * 0.25f, size.height)) }
                    else tri(c, size.width * 0.15f, size.width * 0.9f)
                }
                RetroButton({ Player.stop() }) { c -> drawRect(c, Offset(size.width * 0.1f, size.height * 0.05f), Size(size.width * 0.8f, size.height * 0.9f)) }
                RetroButton({ Player.next() }) { c -> tri(c, 0f, size.width * 0.8f); drawRect(c, Offset(size.width * 0.85f, 0f), Size(size.width * 0.15f, size.height)) }
                Spacer(Modifier.width(6.dp))
                RetroButton({ Player.toggleShuffle() }, width = 58.dp, active = Player.shuffle) { c -> drawPixelText("ALEAT", 0f, size.height / 2 - 7f, 2f) { c } }
                Spacer(Modifier.weight(1f))
                PixelText("VOL", 1.5.dp, Color(0xFFD8DCE4))
                Spacer(Modifier.width(6.dp))
                var vol by remember { mutableStateOf(Player.volume) }
                RetroBar(vol, { vol = it; Player.volume = it }, Modifier.width(120.dp))
            }
        }
        Spacer(Modifier.height(6.dp))
        // La lista: pestañas con relieve y el contenido en verde sobre negro.
        Column(Modifier.fillMaxWidth().weight(1f).background(R.body).bevel().padding(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf("LISTA", "PLAYLISTS", "RADIOS", "KARAOKE").forEachIndexed { i, label ->
                    RetroButton({ page = i }, width = (label.length * 9 + 20).dp, active = page == i) { c ->
                        drawPixelText(label, 0f, size.height / 2 - 7f, 2f) { c }
                    }
                }
            }
            Spacer(Modifier.height(6.dp))
            Box(Modifier.fillMaxSize().background(R.lcd).bevel(sunken = true).padding(4.dp)) {
                when (page) {
                    1 -> RetroPlaylists()
                    2 -> RetroRadios()
                    3 -> KaraokeTab()
                    else -> RetroQueue()
                }
            }
        }
    }
    if (showPrefs) AlfaTheme { PrefsDialog { showPrefs = false } }
}

private val mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = R.green)

@Composable
private fun RetroRow(text: String, right: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(if (selected) R.green else Color.Transparent).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(text, style = mono.copy(color = if (selected) R.lcd else R.green), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(right, style = mono.copy(color = if (selected) R.lcd else R.green))
    }
}

/** Búsqueda arriba y la cola (o los resultados) abajo. */
@Composable
private fun RetroQueue() {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Song>?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun search() {
        val q = query.trim()
        if (q.isEmpty()) return
        busy = true
        scope.launch {
            results = withContext(Dispatchers.IO) { runCatching { Motor.impl.search(q) }.getOrDefault(emptyList()) }
            busy = false
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("BUSCAR>", style = mono)
            Spacer(Modifier.width(6.dp))
            BasicTextField(query, { query = it }, singleLine = true, textStyle = mono, cursorBrush = SolidColor(R.green),
                modifier = Modifier.weight(1f).padding(4.dp).onKeyEvent { if (it.key == Key.Enter) { search(); true } else false })
            if (results != null) Text("[VOLVER A LA LISTA]", style = mono, modifier = Modifier.clickable { results = null; query = "" }.padding(4.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(R.greenDim))
        val r = results
        LazyColumn(Modifier.fillMaxSize()) {
            if (busy) item { Text("BUSCANDO...", style = mono, modifier = Modifier.padding(6.dp)) }
            if (r != null) items(r, key = { it.id }) { s ->
                RetroRow("${s.artist} - ${s.title}", formatTime(s.durationSec), Player.current?.song?.id == s.id) { Player.playNow(s) }
            } else itemsIndexed(Player.queue, key = { _, q -> q.key }) { i, q ->
                RetroRow("${i + 1}. ${q.song.artist} - ${q.song.title}", if (q.song.durationSec > 0) formatTime(q.song.durationSec) else "", i == Player.index) { Player.playAt(i) }
            }
            if (r == null && Player.queue.isEmpty()) item { Text("LA LISTA ESTA VACIA. ESCRIBI ARRIBA QUE QUERES ESCUCHAR.", style = mono, modifier = Modifier.padding(6.dp)) }
        }
    }
}

@Composable
private fun RetroPlaylists() {
    var lists by remember { mutableStateOf<List<Playlist>?>(null) }
    var open by remember { mutableStateOf<Playlist?>(null) }
    LaunchedEffect(Unit) { lists = withContext(Dispatchers.IO) { runCatching { Nube.listMine() + Nube.listOfficial() }.getOrDefault(emptyList()) } }
    val p = open
    LazyColumn(Modifier.fillMaxSize()) {
        if (p != null) {
            item { Text("< VOLVER   |   ${pixelNormalize(p.name)}", style = mono, modifier = Modifier.clickable { open = null }.padding(6.dp)) }
            item {
                Row(Modifier.padding(6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("> REPRODUCIR", style = mono, modifier = Modifier.clickable { Player.playList(p.name, p.songs, id = p.id) })
                    Text("> ALEATORIO", style = mono, modifier = Modifier.clickable { Player.playList(p.name, p.songs, shuffled = true, id = p.id) })
                }
            }
            itemsIndexed(p.songs) { i, s ->
                RetroRow("${i + 1}. ${s.artist} - ${s.title}", formatTime(s.durationSec), Player.current?.song?.id == s.id) { Player.playList(p.name, p.songs, start = i, id = p.id) }
            }
        } else {
            if (lists == null) item { Text("CARGANDO...", style = mono, modifier = Modifier.padding(6.dp)) }
            items(lists.orEmpty(), key = { (if (it.official) "o" else "m") + it.id }) { pl ->
                RetroRow((if (pl.official) "* " else "") + pl.name, "${pl.songs.size} TEMAS", false) { open = pl }
            }
        }
    }
}

@Composable
private fun RetroRadios() {
    var list by remember { mutableStateOf<List<Station>?>(null) }
    LaunchedEffect(Unit) { list = withContext(Dispatchers.IO) { Stations.all() } }
    val l = list.orEmpty()
    LazyColumn(Modifier.fillMaxSize()) {
        itemsIndexed(l, key = { _, s -> s.id }) { i, st ->
            RetroRow(st.name, st.dial, Player.current?.station?.id == st.id) { Player.playStations(l, i) }
        }
    }
}
