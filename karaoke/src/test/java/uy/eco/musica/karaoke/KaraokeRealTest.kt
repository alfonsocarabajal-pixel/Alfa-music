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

    private fun lrclib(q: String): List<Lrc> {
        val c = URL("https://lrclib.net/api/search?q=" + URLEncoder.encode(q, "UTF-8")).openConnection() as HttpURLConnection
        c.setRequestProperty("User-Agent", "AlfaMusic/1.0 (prueba)")
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        return (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.optString("syncedLyrics").isNotBlank() && !it.optBoolean("instrumental") }
            .map { Lrc(it.optString("trackName"), it.optString("artistName"), it.optDouble("duration", 0.0).toLong()) }
            .distinctBy { it.durationSec }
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
        val options = lrclib(q)
        if (options.isEmpty()) return "$q\tsin letra en LRCLIB"
        val durs = options.joinToString(",") { "${it.durationSec}" }
        var lrc: Lrc? = null
        var original: uy.eco.musica.api.Song? = null
        search@ for (query in options.map { "${it.artist} ${it.track}" }.distinct().take(3)) {
            for (r in motor.search(query).take(12)) {
                val m = options.filter { abs(it.durationSec - r.durationSec) <= 2 }.minByOrNull { abs(it.durationSec - r.durationSec) }
                if (m != null) { lrc = m; original = r; break@search }
            }
        }
        if (original == null || lrc == null) return "$q\tsin original para las letras de $durs s"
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
            val chk = Align.check(oMain, kMain)
            val best = chk.best
            val alignMs = System.currentTimeMillis() - t
            val ok = chk.accepted != null
            // Verificación con un tramo del medio (60–120 s de la original).
            val check = if (o.features.seconds > 110) Align.best(o.features, kl.features, fromFrame = 60 * Analysis.FPS, frames = 60 * Analysis.FPS, maxLagSec = 60) else null
            val agrees = best != null && check != null && abs(best.lagMs - check.lagMs) <= 400 && abs(best.ratio - check.ratio) <= 0.011
            sb.append("\n  ").append(if (ok) "✓" else "·").append(" «${k.title.take(38)}» ${k.durationSec}s")
            sb.append(" → $chk")
            if (check != null) sb.append(" | medio ${check.lagMs} ms ×${"%.3f".format(check.ratio)} p=${"%.3f".format(check.score)} c=${"%.2f".format(check.confidence)} ${if (agrees) "COINCIDE" else "difiere"}")
            sb.append(" | bajada ${kl.fetchMs} ms, cálculo $alignMs ms")
        }
        return sb.toString()
    }
}
