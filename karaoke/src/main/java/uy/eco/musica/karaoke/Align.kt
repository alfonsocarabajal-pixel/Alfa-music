package uy.eco.musica.karaoke

import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Cómo se corresponde la karaoke con la grabación original:
 * momento en la karaoke = [lagMs] + [ratio] × momento en la original.
 * ([ratio] distinto de 1 = la karaoke va un poco más lenta o más rápida.)
 */
data class Alignment(val lagMs: Long, val ratio: Double, val score: Float, val confidence: Float) {
    fun karaokeTimeMs(originalMs: Long): Long = lagMs + (ratio * originalMs).toLong()
}

object Align {
    /** Exigencias para darla por buena (ajustadas con canciones reales, ver KaraokeRealTest). */
    var minScore = 0.10f
    var minConfidence = 1.15f

    private val RATIOS = (0..16).map { 0.96 + it * 0.005 }
    private const val ONSET_WEIGHT = 0.5f

    /**
     * Busca el corrimiento y la velocidad de [karaoke] respecto de [original].
     * Usa los cuadros de la original desde [fromFrame] (normalmente el comienzo).
     * Devuelve null si no hay una coincidencia clara.
     */
    fun align(
        original: Features,
        karaoke: Features,
        fromFrame: Int = 0,
        frames: Int = original.frames - fromFrame,
        minLagSec: Int = -10,
        maxLagSec: Int = 40,
    ): Alignment? = best(original, karaoke, fromFrame, frames, minLagSec, maxLagSec)
        ?.takeIf { it.score >= minScore && it.confidence >= minConfidence }

    /** Igual que [align], pero devuelve el mejor resultado aunque no sea claro (para diagnóstico). */
    fun best(
        original: Features,
        karaoke: Features,
        fromFrame: Int = 0,
        frames: Int = original.frames - fromFrame,
        minLagSec: Int = -10,
        maxLagSec: Int = 40,
    ): Alignment? {
        val fps = Analysis.FPS
        val oLen = frames.coerceAtMost(original.frames - fromFrame)
        if (oLen < fps * 10 || karaoke.frames < fps * 10) return null
        val oc = prepareChroma(original.chroma, fromFrame, oLen)
        val kc = prepareChroma(karaoke.chroma, 0, karaoke.frames)
        val oo = prepareOnset(original.onset, fromFrame, oLen)
        val ko = prepareOnset(karaoke.onset, 0, karaoke.frames)
        val nk = karaoke.frames

        // Parecido entre cada cuadro de la original y cada cuadro de la karaoke.
        val sim = Array(oLen) { t ->
            val a = oc[t]
            val row = FloatArray(nk)
            for (j in 0 until nk) {
                val b = kc[j]
                var d = 0f
                for (p in 0 until 12) d += a[p] * b[p]
                row[j] = d + ONSET_WEIGHT * oo[t] * ko[j]
            }
            row
        }

        val minLag = minLagSec * fps
        val maxLag = maxLagSec * fps
        val lagCount = maxLag - minLag + 1
        val scores = Array(RATIOS.size) { FloatArray(lagCount) }
        val minOverlap = fps * 15
        for ((ri, r) in RATIOS.withIndex()) {
            val idx = IntArray(oLen) { t -> ((fromFrame + t) * r).roundToInt() }
            val row = scores[ri]
            for (li in 0 until lagCount) {
                val lag = minLag + li
                var sum = 0f
                var n = 0
                for (t in 0 until oLen) {
                    val j = lag + idx[t]
                    if (j < 0 || j >= nk) continue
                    sum += sim[t][j]
                    n++
                }
                row[li] = if (n >= minOverlap) sum / n else Float.NEGATIVE_INFINITY
            }
        }

        var bestR = 0
        var bestL = 0
        for (ri in RATIOS.indices) for (li in 0 until lagCount) {
            if (scores[ri][li] > scores[bestR][bestL]) { bestR = ri; bestL = li }
        }
        val peak = scores[bestR][bestL]
        if (peak == Float.NEGATIVE_INFINITY) return null

        // La segunda mejor explicación «distinta»: que ubique la mitad del fragmento a más de 1 s.
        val mid = fromFrame + oLen / 2
        val bestPos = minLag + bestL + RATIOS[bestR] * mid
        var second = 0f
        for (ri in RATIOS.indices) for (li in 0 until lagCount) {
            val s = scores[ri][li]
            if (s <= second) continue
            val pos = minLag + li + RATIOS[ri] * mid
            if (abs(pos - bestPos) > fps) second = s
        }
        val confidence = if (second <= 0f) 10f else peak / second
        return Alignment(
            lagMs = (minLag + bestL) * 1000L / fps,
            ratio = RATIOS[bestR],
            score = peak,
            confidence = confidence,
        )
    }

    /** Notas suavizadas (¼ s), sin el «color» general de la grabación y con largo 1. */
    private fun prepareChroma(c: Array<FloatArray>, from: Int, len: Int): Array<FloatArray> {
        val smooth = Array(len) { t ->
            val v = FloatArray(12)
            for (d in -2..2) {
                val s = from + t + d
                if (s < from || s >= from + len) continue
                for (p in 0 until 12) v[p] += c[s][p]
            }
            v
        }
        val mean = FloatArray(12)
        smooth.forEach { v -> for (p in 0 until 12) mean[p] += v[p] }
        for (p in 0 until 12) mean[p] /= len
        for (v in smooth) {
            var norm = 0f
            for (p in 0 until 12) { v[p] -= mean[p]; norm += v[p] * v[p] }
            norm = sqrt(norm)
            if (norm < 1e-6f) v.fill(0f) else for (p in 0 until 12) v[p] /= norm
        }
        return smooth
    }

    /** Golpes respecto del promedio del último segundo, normalizados (media 0, desvío 1). */
    private fun prepareOnset(o: FloatArray, from: Int, len: Int): FloatArray {
        val fps = Analysis.FPS
        val out = FloatArray(len)
        var run = 0f
        for (t in 0 until len) {
            run += o[from + t]
            if (t >= fps) run -= o[from + t - fps]
            val avg = run / minOf(t + 1, fps)
            out[t] = maxOf(0f, o[from + t] - avg)
        }
        val mean = out.average().toFloat()
        var sd = 0f
        for (v in out) sd += (v - mean) * (v - mean)
        sd = sqrt(sd / len).coerceAtLeast(1e-6f)
        for (t in 0 until len) out[t] = (out[t] - mean) / sd
        return out
    }
}
