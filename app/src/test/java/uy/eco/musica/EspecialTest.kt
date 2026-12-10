package uy.eco.musica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class EspecialTest {
    @Test
    fun laFechaEsUnDomingo() {
        val d = Especial.date
        assertEquals(DayOfWeek.SUNDAY, d.dayOfWeek)
        assertEquals(2027, d.year)
    }

    @Test
    fun losTextosSeDecodifican() {
        val (a, b) = Especial.lines
        assertTrue(a.isNotBlank() && b.isNotBlank())
        assertEquals("25e50ab6da19de616a025f14", Especial.fingerprint(a + "|" + b))
    }

    @Test
    fun losAvisosSeDecodificanTalCual() {
        val f = Especial::class.java.getDeclaredField("STEPS").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val steps = f.get(Especial) as List<Pair<java.time.LocalTime, String>>
        assertEquals(listOf(10, 12, 14, 15), steps.map { it.first.hour })
        val texts = steps.map { Especial.decode(it.second) }
        assertEquals("fde21100093cb3dbcd926da5", Especial.fingerprint(texts.joinToString("|")))
    }
}
