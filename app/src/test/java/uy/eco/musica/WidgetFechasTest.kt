package uy.eco.musica

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class WidgetFechasTest {
    private fun d(y: Int, m: Int, day: Int) = LocalDate.of(y, m, day)

    @Test
    fun pascuaYCarnaval() {
        assertEquals(d(2026, 4, 5), WidgetLook.easter(2026))
        assertEquals(d(2027, 3, 28), WidgetLook.easter(2027))
        // Carnaval: lunes y martes, 48 y 47 días antes de Pascua.
        assertTrue(WidgetLook.matches("pascua:-48:-47", d(2027, 2, 8)))
        assertTrue(WidgetLook.matches("pascua:-48:-47", d(2027, 2, 9)))
        assertFalse(WidgetLook.matches("pascua:-48:-47", d(2027, 2, 10)))
    }

    @Test
    fun domingosYFechasFijas() {
        assertTrue(WidgetLook.matches("domingo:5:2", d(2027, 5, 9)))   // día de la madre 2027
        assertFalse(WidgetLook.matches("domingo:5:2", d(2027, 5, 2)))
        assertTrue(WidgetLook.matches("12-24:12-25", d(2026, 12, 24)))
        assertTrue(WidgetLook.matches("12-31:01-01", d(2027, 1, 1)))   // cruza el año
        assertTrue(WidgetLook.matches("12-31:01-01", d(2026, 12, 31)))
        assertFalse(WidgetLook.matches("12-31:01-01", d(2026, 12, 30)))
        assertTrue(WidgetLook.matches("08-25", d(2027, 8, 25)))
        assertFalse(WidgetLook.matches("regla rota", d(2027, 8, 25)))
    }

    @Test
    fun fondosDeLaAppIgualesAFirebase() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "contenido").isDirectory }
        val remote = File(root, "contenido/fondos.json").readText()
        assertEquals("app/src/main/assets/fondos.json tiene que ser igual a contenido/fondos.json",
            remote, File(root, "app/src/main/assets/fondos.json").readText())
        val fechas = JSONObject(remote).getJSONArray("fechas")
        for (i in 0 until fechas.length()) {
            val f = fechas.getJSONObject(i)
            // Cada regla tiene que coincidir con algún día del año.
            val hit = (0 until 366).any { WidgetLook.matches(f.getString("regla"), d(2027, 1, 1).plusDays(it.toLong())) }
            assertTrue("la regla de ${f.getString("id")} nunca coincide", hit)
        }
    }
}
