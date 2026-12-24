package uy.eco.musica.karaoke

import org.json.JSONArray
import org.junit.Assume
import org.junit.Test
import uy.eco.musica.motor.MotorImpl
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.abs

/**
 * Prueba con canciones reales (solo en GitHub, con -PprobarKaraoke): busca la letra, la original
 * y varias karaokes, baja el comienzo de cada una como lo hace la app y las compara.
 * Para saber si el resultado es correcto sin escucharlo, se compara también un tramo del medio
 * de la canción: si los dos tramos dan el mismo corrimiento, el resultado es confiable.
 */
class KaraokeRealTest {

    private val songs = listOf(
        "Soda Stereo De Musica Ligera",
        "Los Fabulosos Cadillacs Matador",
        "Queen Bohemian Rhapsody",
        "Shakira Hips Don't Lie",
        "Luis Miguel La Incondicional",
        "Ricky Martin Livin La Vida Loca",
        "No Te Va Gustar Chau",
        "Enrique Iglesias Bailando",
        "Adele Someone Like You",
        "Abel Pintos Sin Principio Ni Final",
    )

    private val motor by lazy { MotorImpl().apply { init("es", "UY") } }

    @Test
    fun cancionesReales() {
        Assume.assumeTrue(System.getProperty("probarKaraoke") != null)
        val results = songs.map { q -> runCatching { probe(q) }.getOrElse { "$q\tERROR ${it.javaClass.simpleName}: ${it.message}" } }
        File("build/karaoke-resultados.txt").writeText(results.joinToString("\n"))
    }

    private class Lrc(val track: String, val artist: String, val durationSec: Long)

    private fun lrclib(q: String): Lrc? {
        val c = URL("https://lrclib.net/api/search?q=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "AlfaMusic/1.0 (prueba)")
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            if (o.optString("syncedLyrics").isNotBlank() && !o.optBoolean("instrumental")) {
                return Lrc(o.optString("trackName"), o.optString("artistName"), o.optDouble("duration", 0.0).toLong())
            }
        }
        return null
    }

    private class Loaded(val features: Features, val fetchMs: Long, val bytes: Int, val decodeMs: Long)

    private fun load(id: String, bytes: Int): Loaded {
        val audio = motor.resolve(id)
        val t0 = System.currentTimeMillis()
        val data = RangeFetch.head(audio.url, audio.userAgent, bytes)
        val t1 = System.currentTimeMillis()
        val pcm = ffmpeg(data)
        val f = Analysis.features(pcm)
        return Loaded(f, t1 - t0, data.size, System.currentTimeMillis() - t1)
    }

    private fun ffmpeg(data: ByteArray): FloatArray {
        val p = ProcessBuilder("ffmpeg", "-hide_banner", "-loglevel", "error", "-i", "pipe:0",
            "-ac", "1", "-ar", Analysis.RATE.toString(), "-f", "f32le", "pipe:1").start()
        Thread { runCatching { p.outputStream.use { it.write(data) } } }.start()
        Thread { runCatching { p.errorStream.readBytes() } }.start()
        val raw = p.inputStream.readBytes()
        p.waitFor()
        val bb = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(bb.remaining()).also { bb.get(it) }
    }

    private fun probe(q: String): String {
        val lrc = lrclib(q) ?: return "$q\tsin letra en LRCLIB"
        val original = motor.search("${lrc.artist} ${lrc.track}")
            .firstOrNull { lrc.durationSec > 0 && abs(it.durationSec - lrc.durationSec) <= 3 }
            ?: return "$q\tsin original de ${lrc.durationSec} s"
        val candidates = (motor.search("$q instrumental")
            .filter { it.title.contains("instrumental", true) || it.title.contains("karaoke", true) }.take(2) +
            motor.searchKaraoke(q).take(4)).distinctBy { it.id }.filter { it.id != original.id }.take(5)

        val o = load(original.id, 3_200_000)
        val sb = StringBuilder("$q\tletra ${lrc.durationSec}s · original «${original.title.take(30)}» bajada ${o.bytes / 1000} KB en ${o.fetchMs} ms (${o.features.seconds.toInt()} s)")
        val oMain = o.features.slice(0f, 60f)
        for (k in candidates) {
            val kl = runCatching { load(k.id, 3_500_000) }.getOrElse {
                sb.append("\n  ✗ «${k.title.take(40)}» no se pudo bajar: ${it.message?.take(60)}"); continue
            }
            val kMain = kl.features.slice(0f, 80f)
            val t = System.currentTimeMillis()
            val best = Align.best(oMain, kMain)
            val alignMs = System.currentTimeMillis() - t
            val ok = best != null && best.score >= Align.minScore && best.confidence >= Align.minConfidence
            // Verificación con un tramo del medio (60–120 s de la original).
            val check = if (o.features.seconds > 110) Align.best(o.features, kl.features, fromFrame = 60 * Analysis.FPS, frames = 60 * Analysis.FPS, maxLagSec = 60) else null
            val agrees = best != null && check != null && abs(best.lagMs - check.lagMs) <= 400 && abs(best.ratio - check.ratio) <= 0.011
            sb.append("\n  ").append(if (ok) "✓" else "·").append(" «${k.title.take(38)}» ${k.durationSec}s")
            if (best != null) sb.append(" → ${best.lagMs} ms ×${"%.3f".format(best.ratio)} p=${"%.3f".format(best.score)} c=${"%.2f".format(best.confidence)}")
            if (check != null) sb.append(" | medio ${check.lagMs} ms ×${"%.3f".format(check.ratio)} p=${"%.3f".format(check.score)} c=${"%.2f".format(check.confidence)} ${if (agrees) "COINCIDE" else "difiere"}")
            sb.append(" | bajada ${kl.fetchMs} ms, cálculo $alignMs ms")
        }
        return sb.toString()
    }
}
