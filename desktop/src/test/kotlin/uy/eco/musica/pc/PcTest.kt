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
}
