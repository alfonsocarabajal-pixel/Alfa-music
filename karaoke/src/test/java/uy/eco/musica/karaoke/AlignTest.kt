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

    @Test
    fun encuentraIntroYVelocidad() {
        val chords = structure(11)
        val original = Analysis.features(render(chords, 60, karaoke = false))
        for ((intro, ratio) in listOf(0.0 to 1.0, 7.3 to 1.0, 12.0 to 1.02, -3.0 to 0.98, 21.5 to 1.0)) {
            val k = Analysis.features(render(chords, 80, karaoke = true, introSec = intro, ratio = ratio, seed = 5))
            val start = System.currentTimeMillis()
            val a = Align.align(original, k)
            val ms = System.currentTimeMillis() - start
            assertNotNull("intro $intro, ritmo $ratio: no la encontró", a)
            println("intro $intro ritmo $ratio → ${a!!.lagMs} ms ×${a.ratio} (puntaje ${a.score}, claridad ${a.confidence}, $ms ms)")
            assertTrue("intro $intro → ${a.lagMs} ms", abs(a.lagMs - intro * 1000) <= 150)
            assertTrue("ritmo $ratio → ${a.ratio}", abs(a.ratio - ratio) <= 0.006)
        }
    }

    @Test
    fun siSonCancionesDistintasNoInventa() {
        val a = Analysis.features(render(structure(1), 60, karaoke = false))
        val b = Analysis.features(render(structure(2), 80, karaoke = true, introSec = 5.0))
        val best = Align.best(a, b)
        println("canciones distintas → puntaje ${best?.score}, claridad ${best?.confidence}")
        assertNull(Align.align(a, b))
    }

    @Test
    fun bajaLaFrecuencia() {
        val d = Downsampler(48_000, 10)
        repeat(48_000 * 2) { d.add(1f) }
        assertTrue(abs(d.seconds - 2f) < 0.01f)
    }
}
