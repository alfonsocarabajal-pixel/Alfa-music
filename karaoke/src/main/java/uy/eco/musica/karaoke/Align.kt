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
    /** Exigencias para darla por buena (ajustadas con canciones de prueba; ver AlignTest). */
    var minScore = 0.12f
    /** Coincidencia «muy clara»: no hace falta que las dos mitades confirmen. */
    var clearConfidence = 1.5f
    /** Con las dos mitades de acuerdo alcanza con que sea apenas mejor que cualquier otra. */
    var agreedConfidence = 1.05f

    private val RATIOS = (0..16).map { 0.96 + it * 0.005 }
    private const val ONSET_WEIGHT = 0.5f

    /**
     * Busca el corrimiento y la velocidad de [karaoke] respecto de [original] y los confirma:
     * se aceptan si la coincidencia es muy clara, o si las dos mitades del fragmento, analizadas
     * por separado, dicen lo mismo. Si no, devuelve null (mejor sin seguimiento que mal sincronizada).
     */
    fun align(
        original: Features,
        karaoke: Features,
        fromFrame: Int = 0,
        frames: Int = original.frames - fromFrame,
        minLagSec: Int = -10,
        maxLagSec: Int = 40,
    ): Alignment? = check(original, karaoke, fromFrame, frames, minLagSec, maxLagSec).accepted

    class Check(val best: Alignment?, val halvesAgree: Boolean, val accepted: Alignment?) {
        override fun toString() = if (best == null) "sin datos" else
            "${best.lagMs} ms ×${"%.3f".format(best.ratio)} puntaje ${"%.3f".format(best.score)} claridad ${"%.2f".format(best.confidence)} " +
                (if (halvesAgree) "mitades de acuerdo" else "mitades no coinciden") + if (accepted != null) " → OK" else " → no"
    }

    fun check(
        original: Features,
        karaoke: Features,
        fromFrame: Int = 0,
        frames: Int = original.frames - fromFrame,
        minLagSec: Int = -10,
        maxLagSec: Int = 40,
    ): Check {
        val len = frames.coerceAtMost(original.frames - fromFrame)
        val full = best(original, karaoke, fromFrame, len, minLagSec, maxLagSec) ?: return Check(null, false, null)
        val half = len / 2
        val agree = half >= Analysis.FPS * 15 && listOf(fromFrame, fromFrame + half).all { from ->
            val h = best(original, karaoke, from, half, minLagSec, maxLagSec) ?: return@all false
            // Que ubiquen el medio de esa mitad en el mismo lugar de la karaoke (±0,3 s).
            val midMs = (from + half / 2) * 1000L / Analysis.FPS
            abs(h.karaokeTimeMs(midMs) - full.karaokeTimeMs(midMs)) <= 300
        }
        val ok = full.score >= minScore &&
            (full.confidence >= clearConfidence || (agree && full.confidence >= agreedConfidence))
        return Check(full, agree, if (ok) full else null)
    }

    /** El mejor resultado, aunque no sea claro (para diagnóstico y para confirmar). */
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
        val nk = karaoke.frames

        // Qué tan parecidas son las notas de cada cuadro de la original con cada cuadro de la karaoke.
        val sim = Array(oLen) { t ->
            val a = oc[t]
            val row = FloatArray(nk)
            for (j in 0 until nk) {
                val b = kc[j]
                var d = 0f
                for (p in 0 until 12) d += a[p] * b[p]
                row[j] = d
            }
            row
        }

        val minLag = minLagSec * fps
        val maxLag = maxLagSec * fps
        val lagCount = maxLag - minLag + 1
        val idx = Array(RATIOS.size) { ri -> IntArray(oLen) { t -> ((fromFrame + t) * RATIOS[ri]).roundToInt() } }
        val minOverlap = fps * 15

        // Puntaje = suma sobre todo el fragmento (no promedio): así gana la explicación que cubre
        // todo el fragmento y no una que solo hace coincidir una estrofa repetida.
        fun score(ri: Int, lag: Int, extra: ((Int, Int) -> Float)?): Float {
            val ix = idx[ri]
            var sum = 0f
            var n = 0
            for (t in 0 until oLen) {
                val j = lag + ix[t]
                if (j < 0 || j >= nk) continue
                sum += sim[t][j]
                if (extra != null) sum += extra(t, j)
                n++
            }
            return if (n >= minOverlap) sum / oLen else Float.NEGATIVE_INFINITY
        }

        val scores = Array(RATIOS.size) { ri -> FloatArray(lagCount) { li -> score(ri, minLag + li, null) } }
        var bestR = 0
        var bestL = 0
        for (ri in RATIOS.indices) for (li in 0 until lagCount) {
            if (scores[ri][li] > scores[bestR][bestL]) { bestR = ri; bestL = li }
        }
        val peak = scores[bestR][bestL]
        if (peak == Float.NEGATIVE_INFINITY) return null

        // La segunda mejor explicación «distinta»: que ubique el medio del fragmento a más de 1 s.
        val mid = fromFrame + oLen / 2
        val bestPos = minLag + bestL + RATIOS[bestR] * mid
        var second = 0f
        for (ri in RATIOS.indices) for (li in 0 until lagCount) {
            val s = scores[ri][li]
            if (s <= second) continue
            if (abs(minLag + li + RATIOS[ri] * mid - bestPos) > fps) second = s
        }

        // Ajuste fino con los golpes, solo muy cerca (±0,15 s): más lejos, la batería repetida confunde.
        val oo = prepareOnset(original.onset, fromFrame, oLen)
        val ko = prepareOnset(karaoke.onset, 0, nk)
        val onset: (Int, Int) -> Float = { t, j -> ONSET_WEIGHT * oo[t] * ko[j] }
        var fineR = bestR
        var fineL = bestL
        var fineScore = Float.NEGATIVE_INFINITY
        for (ri in RATIOS.indices) for (li in 0 until lagCount) {
            if (abs(minLag + li + RATIOS[ri] * mid - bestPos) > 3) continue
            val s = score(ri, minLag + li, onset)
            if (s > fineScore) { fineScore = s; fineR = ri; fineL = li }
        }

        return Alignment(
            lagMs = (minLag + fineL) * 1000L / fps,
            ratio = RATIOS[fineR],
            score = peak,
            confidence = if (second <= 0f) 10f else peak / second,
        )
    }

    /** Notas suavizadas (¼ s), sin el volumen del cuadro ni el «color» de la grabación, con largo 1. */
    private fun prepareChroma(c: Array<FloatArray>, from: Int, len: Int): Array<FloatArray> {
        val smooth = Array(len) { t ->
            val v = FloatArray(12)
            for (d in -2..2) {
                val s = from + t + d
                if (s < from || s >= from + len) continue
                for (p in 0 until 12) v[p] += c[s][p]
            }
            // Un golpe de batería «enciende» las 12 notas a la vez: eso no es una nota, se quita.
            val m = v.average().toFloat()
            for (p in 0 until 12) v[p] -= m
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
