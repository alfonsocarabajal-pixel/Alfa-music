package uy.eco.musica.pc

import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FrameGrabber
import org.json.JSONObject
import uy.eco.musica.api.Song
import uy.eco.musica.karaoke.Align
import uy.eco.musica.karaoke.Alignment
import uy.eco.musica.karaoke.Analysis
import uy.eco.musica.karaoke.Downsampler
import uy.eco.musica.karaoke.Features
import uy.eco.musica.karaoke.RangeFetch
import java.io.File
import java.nio.ShortBuffer
import kotlin.math.abs

/**
 * Sincroniza la letra con una versión karaoke, igual que el celular (mismo método y misma memoria
 * compartida en Firebase: lo que sincroniza uno le sirve a todos). Todo bloquea.
 */
object KaraokePc {
    const val VERSION = 2 // la misma que en el celular

    class Saved(val lagMs: Long, val ratio: Double, val lyricsDurSec: Long, val ok: Boolean, val manual: Boolean, val version: Int) {
        val alignment get() = Alignment(lagMs, ratio, 0f, 0f)
        val current get() = manual || version >= VERSION
    }

    class Outcome(val lyrics: LyricsMatch?, val alignment: Alignment?, val detail: String)

    fun remembered(id: String): Saved? {
        val local = Store.get("karaoke_$id").takeIf { it.isNotBlank() }?.let { runCatching { fromJson(JSONObject(it)) }.getOrNull() }
        if (local != null && local.current) return local
        val f = runCatching { Nube.karaokeGet(id) }.getOrNull() ?: return local
        fun num(k: String) = f.optJSONObject(k)?.let { it.optString("integerValue").toLongOrNull() ?: it.optString("doubleValue").toDoubleOrNull()?.toLong() }
        fun dbl(k: String) = f.optJSONObject(k)?.let { it.optString("doubleValue").toDoubleOrNull() ?: it.optString("integerValue").toDoubleOrNull() }
        fun bool(k: String) = f.optJSONObject(k)?.optBoolean("booleanValue") ?: false
        val s = Saved(num("lag") ?: 0, dbl("ritmo") ?: 1.0, num("dur") ?: 0, bool("ok"), bool("manual"), (num("version") ?: 0).toInt())
        Store.put("karaoke_$id", toJson(s).toString())
        return s
    }

    fun remember(song: Song, s: Saved, detail: String) {
        Store.put("karaoke_${song.id}", toJson(s).toString())
        Thread({ runCatching { Nube.karaokeSave(song.id, s.lagMs, s.ratio, s.lyricsDurSec, s.ok, s.manual, s.version, song.title, detail) } }, "karaoke-guardar")
            .apply { isDaemon = true }.start()
    }

    private fun toJson(s: Saved) = JSONObject().put("lag", s.lagMs).put("ritmo", s.ratio).put("dur", s.lyricsDurSec)
        .put("ok", s.ok).put("manual", s.manual).put("version", s.version)

    private fun fromJson(o: JSONObject) = Saved(o.optLong("lag"), o.optDouble("ritmo", 1.0), o.optLong("dur"),
        o.optBoolean("ok"), o.optBoolean("manual"), o.optInt("version"))

    /** Instrumental oficial de la misma duración que una edición de la letra: es la misma grabación sin voz. */
    fun guess(song: Song, durationSec: Long, options: List<LyricsMatch>): Pair<LyricsMatch, Alignment>? {
        val t = song.title.lowercase()
        if (!t.contains("instrumental") || t.contains("karaoke")) return null
        val m = options.filter { abs(it.durationSec - durationSec) <= 1 }.minByOrNull { abs(it.durationSec - durationSec) } ?: return null
        return m to Alignment(0, 1.0, 0f, 0f)
    }

    /** Baja el comienzo de una canción (en pedazos) y calcula sus rasgos. */
    fun load(id: String, seconds: Int, bytes: Int): Features {
        val audio = Motor.impl.resolve(id)
        val data = RangeFetch.head(audio.url, audio.userAgent, bytes)
        val tmp = File.createTempFile("alfa-karaoke", ".bin")
        try {
            tmp.writeBytes(data)
            val g = FFmpegFrameGrabber(tmp)
            g.sampleMode = FrameGrabber.SampleMode.SHORT
            g.sampleRate = Analysis.RATE
            g.audioChannels = 1
            val down = Downsampler(Analysis.RATE, seconds)
            try {
                g.start()
                while (!down.full) {
                    val f = runCatching { g.grabSamples() }.getOrNull() ?: break
                    val sb = f.samples?.getOrNull(0) as? ShortBuffer ?: continue
                    for (i in sb.position() until sb.limit()) down.add(sb.get(i) / 32768f)
                }
            } finally {
                runCatching { g.stop(); g.release() }
            }
            return Analysis.features(down.samples(), down.outRate)
        } finally {
            tmp.delete()
        }
    }

    fun analyze(song: Song, options: List<LyricsMatch>, karaoke: () -> Features?): Outcome {
        val durs = options.joinToString(",") { "${it.durationSec}" }
        var original: Song? = null
        var lyrics: LyricsMatch? = null
        search@ for (q in options.map { "${it.artist} ${it.track}" }.distinct().take(3)) {
            for (r in runCatching { Motor.impl.search(q) }.getOrDefault(emptyList()).take(12)) {
                if (r.id == song.id || r.durationSec <= 0) continue
                val m = options.filter { abs(it.durationSec - r.durationSec) <= 2 }.minByOrNull { abs(it.durationSec - r.durationSec) }
                if (m != null) { original = r; lyrics = m; break@search }
            }
        }
        val o = original ?: return Outcome(null, null, "sin original para las letras de $durs s")
        val of = runCatching { load(o.id, 60, 1_300_000) }.getOrElse { return Outcome(lyrics, null, "no se pudo bajar la original") }
        val kf = karaoke() ?: return Outcome(lyrics, null, "no se pudo bajar la karaoke")
        val c = Align.check(of, kf)
        return Outcome(lyrics, c.accepted, "original «${o.title.take(40)}» ${o.durationSec} s (letras $durs s) · $c")
    }
}
