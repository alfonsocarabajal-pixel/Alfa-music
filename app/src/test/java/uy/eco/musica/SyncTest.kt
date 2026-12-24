package uy.eco.musica

import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SyncTest {
    /** Energía de una «canción»: golpes de batería cada tanto, con algo de ruido. */
    private fun song(frames: Int, seed: Int): FloatArray {
        val r = Random(seed)
        val e = FloatArray(frames) { 0.01f + r.nextFloat() * 0.005f }
        var t = 0
        while (t < frames) { e[t] += 0.2f + r.nextFloat() * 0.3f; t += 6 + r.nextInt(8) }
        return e
    }

    @Test
    fun encuentraElCorrimientoDeLaVersionKaraoke() {
        val fps = Sync.FPS
        val original = song(90 * fps, 7)
        for (introSec in listOf(0, 6, 13, -4)) {
            val lag = introSec * fps
            val r = Random(99)
            // La karaoke: la misma música corrida, sin voz (menos energía) y con ruido.
            val karaoke = FloatArray(80 * fps) { i ->
                val src = i - lag
                (if (src in original.indices) original[src] * 0.7f else 0.01f) + r.nextFloat() * 0.01f
            }
            val res = Sync.align(original.copyOf(45 * fps), karaoke)
            assertNotNull("intro $introSec s", res)
            assertTrue("intro $introSec s → ${res!!.offsetMs} ms", abs(res.offsetMs - introSec * 1000L) <= 100)
        }
    }

    @Test
    fun siNoSeParecenNoInventa() {
        val fps = Sync.FPS
        assertNull(Sync.align(song(45 * fps, 1), song(80 * fps, 2)))
    }
}
