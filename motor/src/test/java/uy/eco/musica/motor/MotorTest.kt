package uy.eco.musica.motor

import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL

/**
 * Prueba de punta a punta contra YouTube (corre en GitHub): busca, obtiene el audio y lee
 * los primeros bytes. Si falla, YouTube cambió algo y hay que actualizar el extractor.
 */
class MotorTest {
    private val motor = MotorImpl().apply { init("es", "UY") }

    @Test
    fun buscaYReproduce() {
        val songs = motor.search("Ruben Rada Muriendo de amor")
        assertTrue("la búsqueda no trajo nada", songs.isNotEmpty())
        val audio = motor.resolve(songs.first().id)
        val conn = URL(audio.url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", audio.userAgent)
        conn.setRequestProperty("Range", "bytes=0-65535")
        val code = conn.responseCode
        val bytes = conn.inputStream.use { it.readNBytes(65536).size }
        assertTrue("YouTube respondió $code", code in 200..299)
        assertTrue("llegaron solo $bytes bytes", bytes > 10_000)
    }

    @Test
    fun sugiere() {
        assertTrue(motor.suggestions("bad bun").isNotEmpty())
    }
}
