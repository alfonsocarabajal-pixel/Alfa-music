package uy.eco.musica.karaoke

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lo que se compara de una grabación, cada 50 ms:
 *  - [onset]: cuánto «golpea» el sonido en ese momento (batería, ataques de instrumentos).
 *  - [chroma]: qué notas suenan (las 12 notas, sin importar la octava). Sigue igual aunque la
 *    karaoke sea otra grabación con otros instrumentos, porque los acordes son los mismos.
 */
class Features(val onset: FloatArray, val chroma: Array<FloatArray>) {
    val frames: Int get() = onset.size
    val seconds: Float get() = frames.toFloat() / Analysis.FPS
}

object Analysis {
    /** Cuadros por segundo. */
    const val FPS = 20
    /** Frecuencia de trabajo (alcanza para las notas y es liviana). */
    const val RATE = 12_000
    private const val N = 1024
    private const val MIN_HZ = 180.0
    private const val MAX_HZ = 2_600.0

    private val window = FloatArray(N) { (0.5 - 0.5 * cos(2 * PI * it / N)).toFloat() }
    private val cosT = FloatArray(N / 2) { cos(-2 * PI * it / N).toFloat() }
    private val sinT = FloatArray(N / 2) { sin(-2 * PI * it / N).toFloat() }
    private val bitRev = IntArray(N).also { r ->
        val bits = Integer.numberOfTrailingZeros(N)
        for (i in 0 until N) r[i] = Integer.reverse(i) ushr (32 - bits)
    }

    /** Calcula los rasgos de un audio mono ([pcm] entre -1 y 1, a [rate] muestras por segundo). */
    fun features(pcm: FloatArray, rate: Int = RATE): Features {
        val hop = rate / FPS
        val frames = if (pcm.size < N) 0 else (pcm.size - N) / hop + 1
        val onset = FloatArray(frames)
        val chroma = Array(frames) { FloatArray(12) }
        if (frames == 0) return Features(onset, chroma)

        val half = N / 2
        val pitch = IntArray(half) { b ->
            val f = b.toDouble() * rate / N
            if (f < MIN_HZ || f > MAX_HZ) -1
            else ((12 * log2(f / 440.0)).roundToInt() % 12 + 12 + 9) % 12 // 0 = Do
        }
        val re = FloatArray(N)
        val im = FloatArray(N)
        var prev = FloatArray(half)
        var cur = FloatArray(half)
        for (fr in 0 until frames) {
            val start = fr * hop
            for (i in 0 until N) {
                re[bitRev[i]] = pcm[start + i] * window[i]
                im[i] = 0f
            }
            fft(re, im)
            var flux = 0f
            val c = chroma[fr]
            for (b in 1 until half) {
                val mag = sqrt(re[b] * re[b] + im[b] * im[b])
                val l = ln(1f + 100f * mag)
                cur[b] = l
                val d = l - prev[b]
                if (d > 0) flux += d
                val p = pitch[b]
                if (p >= 0) c[p] += l
            }
            onset[fr] = if (fr == 0) 0f else flux
            val t = prev; prev = cur; cur = t
        }
        return Features(onset, chroma)
    }

    /** FFT en el lugar (los datos de entrada ya vienen en orden de bits invertido en [re]). */
    private fun fft(re: FloatArray, im: FloatArray) {
        var size = 2
        while (size <= N) {
            val halfSize = size / 2
            val step = N / size
            var i = 0
            while (i < N) {
                var k = 0
                for (j in i until i + halfSize) {
                    val wr = cosT[k]
                    val wi = sinT[k]
                    val l = j + halfSize
                    val tr = wr * re[l] - wi * im[l]
                    val ti = wr * im[l] + wi * re[l]
                    re[l] = re[j] - tr
                    im[l] = im[j] - ti
                    re[j] += tr
                    im[j] += ti
                    k += step
                }
                i += size
            }
            size *= 2
        }
    }
}

/**
 * Baja un audio a [Analysis.RATE] mientras se decodifica (sin guardar el original entero):
 * se le van pasando muestras mono con [add].
 */
class Downsampler(private val inRate: Int, maxSeconds: Int) {
    val outRate: Int = minOf(inRate, Analysis.RATE)
    private val out = FloatArray(maxSeconds * outRate)
    private var size = 0
    private var acc = 0.0
    private var n = 0
    private var phase = 0L

    val full: Boolean get() = size >= out.size
    val seconds: Float get() = size.toFloat() / outRate

    fun add(sample: Float) {
        if (full) return
        acc += sample
        n++
        phase += outRate
        if (phase >= inRate) {
            phase -= inRate
            out[size++] = (acc / n).toFloat()
            acc = 0.0
            n = 0
        }
    }

    fun samples(): FloatArray = out.copyOf(size)
}

/** Un tramo de [seconds] segundos desde [fromSec]. */
fun Features.slice(fromSec: Float, seconds: Float): Features {
    val from = (fromSec * Analysis.FPS).toInt().coerceIn(0, frames)
    val to = (from + (seconds * Analysis.FPS).toInt()).coerceIn(from, frames)
    return Features(onset.copyOfRange(from, to), chroma.copyOfRange(from, to))
}
