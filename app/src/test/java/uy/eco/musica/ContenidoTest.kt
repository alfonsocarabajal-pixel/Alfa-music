package uy.eco.musica

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.Calendar

class ContenidoTest {
    @Test
    fun losSaludosDelArchivoSeLeenYSeUsan() {
        val json = File("../contenido/saludos.json").readText()
        val table = Content.parseGreetings(json)
        assertEquals(13, table.size)
        assertTrue(table.values.all { it.isNotEmpty() })
        val old = Greetings.remote
        try {
            Greetings.remote = mapOf("primera" to listOf(Greeting("HOLA {nombre} DESDE FIREBASE", "prueba")))
            val g = Greetings.choose("Choco", 0, Calendar.getInstance())
            assertEquals("HOLA CHOCO DESDE FIREBASE", g.title)
        } finally {
            Greetings.remote = old
        }
    }

    @Test
    fun versionesDelMotor() {
        assertTrue(MotorHost.newer("v0.27.3+10", "v0.27.2+99"))
        assertTrue(MotorHost.newer("v0.27.2+11", "v0.27.2+10"))
        assertFalse(MotorHost.newer("v0.27.2+10", "v0.27.2+10"))
        assertFalse(MotorHost.newer("v0.26.9+500", "v0.27.0+1"))
        assertTrue(MotorHost.newer("v0.27.2+1", ""))
    }
}
