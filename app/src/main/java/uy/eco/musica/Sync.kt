package uy.eco.musica

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Sincronización automática de la letra con una versión karaoke.
 *
 * La letra viene cronometrada para la grabación original. Una versión karaoke suele tener otra
 * introducción, así que está corrida unos segundos. Para encontrar ese corrimiento se compara
 * el «pulso» de las dos grabaciones (dónde golpean la batería y los instrumentos): se busca el
 * desplazamiento en el que los golpes coinciden mejor. Si la coincidencia no es clara, se
 * informa que no se pudo, y la letra se muestra sin seguimiento.
 */
object Sync {

    /** Cuadros por segundo de la «envolvente» (energía del sonido cada 50 ms). */
    const val FPS = 20

    class Result(val offsetMs: Long, val confidence: Float)

    /** De energía por cuadro a «golpes»: cuánto sube el volumen respecto del cuadro anterior. */
    fun onsets(energy: FloatArray): FloatArray {
        if (energy.size < 2) return FloatArray(0)
        val log = FloatArray(energy.size) { ln(1f + 1000f * energy[it]) }
        val out = FloatArray(energy.size) { i -> if (i == 0) 0f else max(0f, log[i] - log[i - 1]) }
        // Normaliza (media 0, desvío 1) para que el volumen general no influya.
        val mean = out.average().toFloat()
        var sd = 0f
        out.forEach { sd += (it - mean) * (it - mean) }
        sd = sqrt(sd / out.size).coerceAtLeast(1e-6f)
        for (i in out.indices) out[i] = (out[i] - mean) / sd
        return out
    }

    /**
     * Busca cuánto está corrida la versión karaoke ([karaoke]) respecto de la original ([original]).
     * Devuelve el corrimiento en milisegundos (positivo: la karaoke empieza más tarde) o null si
     * no hay una coincidencia clara.
     */
    fun align(original: FloatArray, karaoke: FloatArray, minLagSec: Int = -10, maxLagSec: Int = 35): Result? {
        val o = onsets(original)
        val k = onsets(karaoke)
        if (o.size < FPS * 10 || k.size < FPS * 10) return null
        val lags = (minLagSec * FPS)..(maxLagSec * FPS)
        val scores = FloatArray(lags.count())
        lags.forEachIndexed { idx, lag ->
            var sum = 0f
            var n = 0
            for (t in o.indices) {
                val tk = t + lag
                if (tk < 0 || tk >= k.size) continue
                sum += o[t] * k[tk]
                n++
            }
            scores[idx] = if (n > FPS * 8) sum / n else 0f
        }
        val best = scores.indices.maxByOrNull { scores[it] } ?: return null
        val peak = scores[best]
        // Segundo mejor, lejos del primero (más de medio segundo): mide qué tan clara es la coincidencia.
        val second = scores.indices.filter { kotlin.math.abs(it - best) > FPS / 2 }.maxOfOrNull { scores[it] } ?: 0f
        val confidence = if (second <= 0f) peak else peak / second
        if (peak < 0.15f || confidence < 1.25f) return null
        val lagFrames = lags.first + best
        return Result(lagFrames * 1000L / FPS, confidence)
    }
}
