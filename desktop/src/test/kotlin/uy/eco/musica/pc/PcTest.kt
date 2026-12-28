package uy.eco.musica.pc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class PcTest {
    @Test
    fun radiosIncluidas() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "contenido").isDirectory }
        val list = Stations.parse(File(root, "contenido/radios.json").readText())
        assertTrue("hay ${list.size} radios", list.size > 10)
    }

    @Test
    fun claveDeAdministrador() {
        // El mismo usuario que en el celular.
        assertEquals("adm-", Acceso.adminUserId("ADMINXYZ").take(4))
        assertEquals(20, Acceso.adminUserId("ADMINXYZ").length)
    }

    @Test
    fun tiempo() {
        assertEquals("3:05", formatTime(185))
        assertEquals("0:00", formatTime(0))
    }

    @Test
    fun ffmpegCarga() {
        // El decodificador nativo tiene que cargar (si no, no suena nada).
        org.bytedeco.javacpp.Loader.load(org.bytedeco.ffmpeg.global.avutil::class.java)
    }

    @Test
    fun mensajesDelChromecast() {
        val payload = "{\"type\":\"LOAD\",\"media\":{\"title\":\"Canción con eñe y tildes áéí\"}}"
        val m = CastWire.decode(CastWire.encode("sender-0", "web-5", "urn:x-cast:com.google.cast.media", payload))
        assertEquals("sender-0", m.src)
        assertEquals("web-5", m.dst)
        assertEquals("urn:x-cast:com.google.cast.media", m.ns)
        assertEquals(payload, m.payload)
        // Mensajes largos (el largo ocupa varios bytes).
        val big = "a".repeat(5000)
        assertEquals(big, CastWire.decode(CastWire.encode("s", "d", "n", big)).payload)
    }

    @Test
    fun tituloDeLaRadio() {
        assertEquals("Los Iracundos - Puerto Montt", OnAir.clean("  Los Iracundos - Puerto Montt ", "Radio Sarandí"))
        assertEquals(null, OnAir.clean("Radio Sarandí", "Radio Sarandí"))
        assertEquals(null, OnAir.clean("Publicidad", "Radio X"))
    }

    @Test
    fun guardarTextosLargos() {
        val big = (1..3000).joinToString(",") { "tema$it" }
        Store.put("prueba-larga", big)
        assertEquals(big, Store.get("prueba-larga"))
        Store.put("prueba-larga", "corto")
        assertEquals("corto", Store.get("prueba-larga"))
        Store.remove("prueba-larga")
        assertEquals("", Store.get("prueba-larga"))
    }
}
