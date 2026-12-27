package uy.eco.musica.pc

// ESTE ARCHIVO ES IGUAL EN EL CELULAR/TELE Y EN LA PC (desktop/.../pc/Efectos.kt): solo cambia el «package».
// Si se cambia uno, copiar el otro.

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** Los efectos para elegir (como los de los reproductores de antes). */
enum class Effect(val title: String) {
    BARRAS("Barras"),
    ONDAS("Ondas"),
    CIRCULO("Círculo"),
    GALAXIA("Galaxia"),
    LAVA("Lava"),
}

/**
 * Lo que «se escucha»: espectro (32 bandas), forma de onda y graves, calculados del audio que
 * suena (sin micrófono). Como el audio se prepara un poco antes de salir por el parlante, se
 * muestra con [latencyMs] de demora para que quede al ritmo.
 */
object Sound {
    const val BANDS = 32
    private const val N = 512
    private const val HISTORY = 64

    /** Solo se calcula mientras hay un efecto en pantalla. */
    @Volatile var active = false
    @Volatile var latencyMs = 250L

    class Snapshot(val time: Long, val bands: FloatArray, val wave: FloatArray, val bass: Float, val level: Float)

    private val history = arrayOfNulls<Snapshot>(HISTORY)
    private var head = 0
    private val smooth = FloatArray(BANDS)
    private val buf = FloatArray(N)
    private var filled = 0
    private val re = FloatArray(N)
    private val im = FloatArray(N)
    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val empty = Snapshot(0, FloatArray(BANDS), FloatArray(128), 0f, 0f)

    /** Muestras en mono (entre -1 y 1), a cualquier ritmo; cada 512 se calcula un cuadro. */
    @Synchronized
    fun feed(samples: FloatArray, count: Int = samples.size) {
        if (!active) return
        var i = 0
        while (i < count) {
            val n = min(N - filled, count - i)
            System.arraycopy(samples, i, buf, filled, n)
            filled += n
            i += n
            if (filled == N) { analyze(); filled = 0 }
        }
    }

    /** Lo que se ve ahora (con la demora del parlante). */
    @Synchronized
    fun current(): Snapshot {
        val target = System.nanoTime() / 1_000_000 - latencyMs
        var best: Snapshot? = null
        for (k in 0 until HISTORY) {
            val s = history[(head - 1 - k + HISTORY * 2) % HISTORY] ?: break
            best = s
            if (s.time <= target) break
        }
        return best ?: empty
    }

    fun clear() = synchronized(this) { history.fill(null); smooth.fill(0f); filled = 0 }

    private fun analyze() {
        var sq = 0f
        for (i in 0 until N) { re[i] = buf[i] * window[i]; im[i] = 0f; sq += buf[i] * buf[i] }
        fft()
        val bands = FloatArray(BANDS)
        // Bandas logarítmicas de ~50 Hz a ~16 kHz.
        for (b in 0 until BANDS) {
            val lo = (1.5 * Math.pow(170.0, b / BANDS.toDouble())).toInt().coerceIn(1, 255)
            val hi = (1.5 * Math.pow(170.0, (b + 1) / BANDS.toDouble())).toInt().coerceIn(lo + 1, 256)
            var sum = 0f
            for (k in lo until hi) sum += sqrt(re[k] * re[k] + im[k] * im[k])
            val lvl = (ln(1f + sum / (hi - lo) * 3f) / 3.2f).coerceIn(0f, 1f)
            // Sube rápido y baja de a poco.
            smooth[b] = if (lvl > smooth[b]) lvl else smooth[b] * 0.82f + lvl * 0.18f
            bands[b] = smooth[b]
        }
        val wave = FloatArray(128) { buf[it * 4] }
        val bass = (bands[0] + bands[1] + bands[2] + bands[3]) / 4f
        val s = Snapshot(System.nanoTime() / 1_000_000, bands, wave, bass, sqrt(sq / N).coerceIn(0f, 1f))
        history[head] = s
        head = (head + 1) % HISTORY
    }

    private fun fft() {
        var j = 0
        for (i in 1 until N) {
            var bit = N shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t }
        }
        var size = 2
        while (size <= N) {
            val half = size / 2
            val ang = -2 * PI / size
            for (start in 0 until N step size) for (k in 0 until half) {
                val wr = cos(ang * k).toFloat(); val wi = sin(ang * k).toFloat()
                val a = start + k; val b = a + half
                val tr = wr * re[b] - wi * im[b]; val ti = wr * im[b] + wi * re[b]
                re[b] = re[a] - tr; im[b] = im[a] - ti
                re[a] += tr; im[a] += ti
            }
            size *= 2
        }
    }
}

private fun hue(h: Float, s: Float = 0.85f, v: Float = 1f, a: Float = 1f): Color {
    val hh = ((h % 360f) + 360f) % 360f / 60f
    val c = v * s
    val x = c * (1 - kotlin.math.abs(hh % 2 - 1))
    val (r, g, b) = when (hh.toInt()) {
        0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x)
        3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x)
    }
    val m = v - c
    return Color(r + m, g + m, b + m, a)
}

private class Star(var x: Float, var y: Float, var z: Float)

/** Dibuja el efecto elegido, al ritmo de lo que suena. Ocupa todo su lugar (fondo negro). */
@Composable
fun EffectCanvas(effect: Effect, modifier: Modifier = Modifier) {
    val frame by produceState(0L) { while (true) withFrameNanos { value = it } }
    val peaks = remember { FloatArray(Sound.BANDS) }
    val stars = remember { Array(260) { Star(Random.nextFloat() * 2 - 1, Random.nextFloat() * 2 - 1, Random.nextFloat()) } }
    val state = remember { floatArrayOf(0f, 0f) } // [0] = tiempo acumulado, [1] = último cuadro
    Canvas(modifier) {
        val now = frame / 1_000_000_000f
        val dt = if (state[1] == 0f) 0.016f else (now - state[1]).coerceIn(0f, 0.1f)
        state[1] = now
        state[0] += dt
        val t = state[0]
        val s = Sound.current()
        drawRect(Color.Black)
        when (effect) {
            Effect.BARRAS -> bars(s, peaks, t, dt)
            Effect.ONDAS -> waves(s, t)
            Effect.CIRCULO -> circle(s, t)
            Effect.GALAXIA -> galaxy(s, stars, t, dt)
            Effect.LAVA -> lava(s, t)
        }
    }
}

private fun DrawScope.bars(s: Sound.Snapshot, peaks: FloatArray, t: Float, dt: Float) {
    val n = Sound.BANDS
    val gap = size.width * 0.004f
    val w = (size.width * 0.9f - gap * (n - 1)) / n
    val left = size.width * 0.05f
    val base = size.height * 0.68f
    val maxH = size.height * 0.58f
    for (i in 0 until n) {
        val v = s.bands[i]
        val h = max(4f, v * maxH)
        val x = left + i * (w + gap)
        val c1 = hue(t * 20 + i * 8f)
        val c2 = hue(t * 20 + i * 8f + 60, v = 0.7f)
        drawRect(Brush.verticalGradient(listOf(c1, c2), startY = base - h, endY = base), Offset(x, base - h), Size(w, h))
        // Reflejo
        drawRect(Brush.verticalGradient(listOf(c2.copy(alpha = 0.35f), Color.Transparent), startY = base, endY = base + h * 0.5f),
            Offset(x, base + gap), Size(w, h * 0.5f))
        // Tope que cae despacio
        peaks[i] = if (v > peaks[i]) v else max(0f, peaks[i] - dt * 0.35f)
        drawRect(Color.White.copy(alpha = 0.9f), Offset(x, base - peaks[i] * maxH - 8f), Size(w, 5f))
    }
}

private fun DrawScope.waves(s: Sound.Snapshot, t: Float) {
    val mid = size.height / 2
    val amp = size.height * 0.32f
    for (layer in 0 until 3) {
        val path = Path()
        val k = 1f - layer * 0.25f
        for (i in s.wave.indices) {
            val x = size.width * i / (s.wave.size - 1)
            val y = mid + s.wave[i] * amp * k * 2.2f + sin(t * 1.5f + i * 0.08f + layer) * 6f
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val c = hue(t * 30 + layer * 90)
        drawPath(path, c.copy(alpha = 0.25f), style = Stroke(width = 18f, cap = StrokeCap.Round))
        drawPath(path, c, style = Stroke(width = 4f, cap = StrokeCap.Round))
    }
    // Brillo con el volumen
    drawCircle(Brush.radialGradient(listOf(hue(t * 30, a = 0.25f * s.level * 3), Color.Transparent),
        center = Offset(size.width / 2, mid), radius = size.minDimension * 0.6f), size.minDimension * 0.6f, Offset(size.width / 2, mid))
}

private fun DrawScope.circle(s: Sound.Snapshot, t: Float) {
    val c = Offset(size.width / 2, size.height / 2)
    val r = size.minDimension * (0.16f + s.bass * 0.08f)
    val rays = Sound.BANDS * 4
    drawCircle(Brush.radialGradient(listOf(hue(t * 25, a = 0.5f), Color.Transparent), c, r * 3f), r * 3f, c)
    for (i in 0 until rays) {
        val b = s.bands[(if (i % (Sound.BANDS * 2) < Sound.BANDS) i % Sound.BANDS else Sound.BANDS - 1 - i % Sound.BANDS)]
        val a = (2 * PI * i / rays + t * 0.25f).toFloat()
        val len = r * 0.15f + b * size.minDimension * 0.28f
        val from = Offset(c.x + cos(a) * r, c.y + sin(a) * r)
        val to = Offset(c.x + cos(a) * (r + len), c.y + sin(a) * (r + len))
        drawLine(hue(t * 25 + i * 3f), from, to, strokeWidth = 5f, cap = StrokeCap.Round)
    }
    drawCircle(hue(t * 25 + 180, v = 0.9f), r * 0.92f, c, style = Stroke(width = 6f))
    drawCircle(Color.Black, r * 0.85f, c)
}

private fun DrawScope.galaxy(s: Sound.Snapshot, stars: Array<Star>, t: Float, dt: Float) {
    val c = Offset(size.width / 2, size.height / 2)
    val speed = 0.12f + s.bass * 1.6f
    val treble = (s.bands[20] + s.bands[24] + s.bands[28]) / 3f
    for (st in stars) {
        st.z -= dt * speed
        if (st.z <= 0.02f) { st.x = Random.nextFloat() * 2 - 1; st.y = Random.nextFloat() * 2 - 1; st.z = 1f }
        val px = c.x + st.x / st.z * size.width * 0.35f
        val py = c.y + st.y / st.z * size.height * 0.35f
        if (px < 0 || px > size.width || py < 0 || py > size.height) { st.z = 1f; continue }
        val rad = (1f - st.z) * 5f + 0.5f
        drawCircle(hue(200 + treble * 160 + st.x * 40, s = 0.5f, a = (1.2f - st.z).coerceIn(0f, 1f)), rad, Offset(px, py))
    }
    drawCircle(Brush.radialGradient(listOf(hue(t * 15 + 260, a = 0.35f * (0.3f + s.bass)), Color.Transparent), c, size.minDimension * 0.5f),
        size.minDimension * 0.5f, c)
}

private fun DrawScope.lava(s: Sound.Snapshot, t: Float) {
    val groups = listOf(0 until 4, 4 until 10, 10 until 18, 18 until 26, 26 until 32)
    groups.forEachIndexed { i, g ->
        var v = 0f
        for (k in g) v += s.bands[k]
        v /= (g.last - g.first + 1)
        val x = size.width * (0.5f + 0.38f * sin(t * (0.13f + i * 0.04f) + i * 1.7f))
        val y = size.height * (0.5f + 0.35f * cos(t * (0.11f + i * 0.05f) + i * 2.3f))
        val r = size.minDimension * (0.18f + v * 0.35f)
        drawCircle(Brush.radialGradient(listOf(hue(t * 12 + i * 72, a = 0.85f), Color.Transparent), Offset(x, y), r),
            r, Offset(x, y), blendMode = BlendMode.Plus)
    }
}
