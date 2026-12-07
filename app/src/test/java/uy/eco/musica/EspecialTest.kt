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
}
