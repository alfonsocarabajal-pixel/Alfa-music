package uy.eco.musica.karaoke

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/**
 * Canciones de mentira: acordes, batería y una voz. La «karaoke» es otra grabación (otros
 * instrumentos, sin voz, otra introducción y a veces un poco más lenta o más rápida).
 */
class AlignTest {
    private val rate = Analysis.RATE

    /** Una canción: introducción, estrofa, estribillo, estrofa, estribillo (acordes por compás de 2 s). */
    private fun structure(seed: Int): IntArray {
        val r = Random(seed)
        val pick = { IntArray(8) { r.nextInt(24) } } // 12 mayores y 12 menores
        val intro = pick().copyOf(4)
        val verse = pick()
        val chorus = pick()
        return intro + verse + chorus + verse + chorus + verse + chorus
    }

    private fun chordNotes(c: Int): IntArray {
        val root = 48 + c % 12
        return if (c < 12) intArrayOf(root, root + 4, root + 7) else intArrayOf(root, root + 3, root + 7)
    }

    private fun hz(midi: Int) = 440.0 * 2.0.pow((midi - 69) / 12.0)

    /**
     * Genera [seconds] de audio. Momento musical = (tiempo − [introSec]) / [ratio].
     * [karaoke]: otro timbre, batería más suave y sin voz; antes de la intro suena otra cosa.
     */
    private fun render(chords: IntArray, seconds: Int, karaoke: Boolean, introSec: Double = 0.0, ratio: Double = 1.0, seed: Int = 3): FloatArray {
        val r = Random(seed)
        val out = FloatArray(seconds * rate)
        val bar = 2.0
        val melody = IntArray(chords.size * 4) { 60 + r.nextInt(12) }
        for (n in out.indices) {
            val tau = n.toDouble() / rate
            val t = (tau - introSec) / ratio
            if (t < 0) {
                // Intro distinta: un «colchón» suave y ruido.
                out[n] = (0.05 * sin(2 * PI * 220.0 * tau) + 0.02 * (r.nextDouble() - 0.5)).toFloat()
                continue
            }
            val b = (t / bar).toInt()
            if (b >= chords.size) continue
            var v = 0.0
            for (m in chordNotes(chords[b])) {
                val f = hz(m)
                v += if (karaoke) 0.10 * (sin(2 * PI * f * tau) + sin(2 * PI * 3 * f * tau) / 3 + sin(2 * PI * 5 * f * tau) / 5)
                else 0.10 * (sin(2 * PI * f * tau) + 0.5 * sin(2 * PI * 2 * f * tau) + 0.25 * sin(2 * PI * 4 * f * tau))
            }
            // Batería: un golpe en cada tiempo (½ s musical), y más fuerte en el 1.
            val beatPos = (t % 0.5)
            if (beatPos < 0.04) {
                val amp = if ((t % bar) < 0.04) 0.6 else 0.35
                v += (if (karaoke) 0.6 else 1.0) * amp * (r.nextDouble() - 0.5) * (1 - beatPos / 0.04)
            }
            if (!karaoke) {
                val note = melody[(t / 0.5).toInt().coerceAtMost(melody.size - 1)]
                v += 0.15 * sin(2 * PI * hz(note) * tau)
            }
            out[n] = v.toFloat()
        }
        return out
    }

    /** Error máximo (ms) de la letra a los 10, 30 y 60 s de la canción. */
    private fun error(a: Alignment, intro: Double, ratio: Double) = listOf(10_000L, 30_000L, 60_000L)
        .maxOf { t -> abs(a.karaokeTimeMs(t) - (intro * 1000 + ratio * t)) }

    @Test
    fun encuentraIntroYVelocidad() {
        val r = Random(0)
        var accepted = 0
        val cases = 16
        for (seed in 20 until 20 + cases) {
            val intro = -8 + r.nextDouble() * 38
            val ratio = listOf(1.0, 1.0, 1.0, 0.985, 1.015, 1.03, 0.97)[r.nextInt(7)]
            val chords = structure(seed)
            val original = Analysis.features(render(chords, 60, karaoke = false))
            val k = Analysis.features(render(chords, 80, karaoke = true, introSec = intro, ratio = ratio, seed = seed + 100))
            val start = System.currentTimeMillis()
            val c = Align.check(original, k)
            val ms = System.currentTimeMillis() - start
            val best = c.best
            assertNotNull("canción $seed: sin resultado", best)
            val err = error(best!!, intro, ratio)
            println("canción $seed intro ${"%.1f".format(intro)} s ×$ratio → $c · error ${err.toLong()} ms · $ms ms")
            // Lo importante: si la da por buena, tiene que estar bien (si duda, se muestra sin seguimiento).
            if (c.accepted != null) {
                assertTrue("canción $seed: la dio por buena con un error de ${err.toLong()} ms", err <= 150)
                accepted++
            }
        }
        // La mayoría tiene que quedar sincronizada (el resto, sin seguimiento: nunca mal).
        assertTrue("solo $accepted de $cases quedaron sincronizadas", accepted >= cases * 2 / 3)
    }

    @Test
    fun siSonCancionesDistintasNoInventa() {
        var accepted = 0
        for (s in 40 until 52 step 2) {
            val a = Analysis.features(render(structure(s), 60, karaoke = false))
            val b = Analysis.features(render(structure(s + 1), 80, karaoke = true, introSec = 5.0 + s % 7, seed = s))
            val c = Align.check(a, b)
            println("canciones distintas $s → $c")
            if (c.accepted != null) accepted++
        }
        assertTrue("$accepted de 6 pares de canciones distintas se dieron por sincronizadas", accepted <= 1)
    }

    @Test
    fun bajaLaFrecuencia() {
        val d = Downsampler(48_000, 10)
        repeat(48_000 * 2) { d.add(1f) }
        assertTrue(abs(d.seconds - 2f) < 0.01f)
    }
}
