package uy.eco.musica

import android.content.Context
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import uy.eco.musica.karaoke.Align
import uy.eco.musica.karaoke.Alignment
import uy.eco.musica.karaoke.Features
import uy.eco.musica.karaoke.RangeFetch
import kotlin.math.abs

/**
 * Sincroniza la letra con una versión karaoke.
 *
 * La letra viene cronometrada para una grabación original (LRCLIB tiene varias ediciones: disco,
 * radio, en vivo…). Se busca en YouTube Music la original que corresponde a alguna de esas
 * ediciones, se baja el comienzo de las dos grabaciones (solo lo necesario, en pedazos) y se
 * comparan sus acordes y su ritmo. El resultado se guarda en Firebase: la próxima vez que
 * cualquiera abra esa karaoke, la letra queda sincronizada al instante.
 */
object KaraokeSync {

    /** Sube cuando cambia el método: los resultados viejos (no corregidos a mano) se recalculan. */
    const val VERSION = 2

    private const val ORIGINAL_SEC = 60
    private const val KARAOKE_SEC = 80
    // Alcanza para esos segundos aun con el audio de más calidad (~160 kbps).
    private const val ORIGINAL_BYTES = 1_300_000
    private const val KARAOKE_BYTES = 1_750_000

    /** Lo guardado para una karaoke. [ok] false = no coincide (se muestra sin seguimiento). */
    data class Saved(
        val lagMs: Long,
        val ratio: Double,
        val lyricsDurSec: Long,
        val ok: Boolean,
        val manual: Boolean,
        val version: Int,
    ) {
        val alignment get() = Alignment(lagMs, ratio, 0f, 0f)
        val current get() = manual || version >= VERSION
    }

    class Outcome(val lyrics: LyricsMatch?, val alignment: Alignment?, val detail: String)

    class Loaded(val features: Features, val fetchMs: Long, val decodeMs: Long, val bytes: Int)

    /** Baja y analiza el comienzo de una canción. */
    fun load(id: String, seconds: Int, bytes: Int): Loaded {
        val audio = Repo.resolve(id)
        val t0 = System.currentTimeMillis()
        val data = RangeFetch.head(audio.url, audio.userAgent, bytes)
        val t1 = System.currentTimeMillis()
        val f = AudioDecode.features(data, seconds)
        return Loaded(f, t1 - t0, System.currentTimeMillis() - t1, data.size)
    }

    fun loadKaraoke(id: String): Loaded = load(id, KARAOKE_SEC, KARAOKE_BYTES)

    /** Una instrumental oficial de la misma duración que una edición de la letra: es la misma grabación sin voz. */
    fun guess(song: Song, durationSec: Long, options: List<LyricsMatch>): Pair<LyricsMatch, Alignment>? {
        val t = song.title.lowercase()
        if (!t.contains("instrumental") || t.contains("karaoke")) return null
        val m = options.filter { abs(it.durationSec - durationSec) <= 1 }.minByOrNull { abs(it.durationSec - durationSec) }
            ?: return null
        return m to Alignment(0, 1.0, 0f, 0f)
    }

    /** Busca la original en YouTube Music que corresponde a alguna edición de la letra (±2 s). */
    private fun findOriginal(options: List<LyricsMatch>, karaokeId: String): Pair<Song, LyricsMatch>? {
        val queries = options.flatMap { listOf("${it.artist} ${it.track}") }.distinct().take(3)
        for (q in queries) {
            val results = runCatching { Repo.search(q) }.getOrDefault(emptyList()).take(12)
            for (r in results) {
                if (r.id == karaokeId || r.durationSec <= 0) continue
                val m = options.filter { abs(it.durationSec - r.durationSec) <= 2 }
                    .minByOrNull { abs(it.durationSec - r.durationSec) }
                if (m != null) return r to m
            }
        }
        return null
    }

    /** Compara la karaoke con su original. [karaoke] ya se empezó a bajar mientras se buscaba la letra. */
    suspend fun analyze(song: Song, options: List<LyricsMatch>, karaoke: Deferred<Loaded?>): Outcome =
        withContext(Dispatchers.IO) {
            val t0 = System.currentTimeMillis()
            val durs = options.joinToString(",") { "${it.durationSec}" }
            val found = findOriginal(options, song.id)
                ?: return@withContext Outcome(null, null, "sin original en YouTube Music para las letras de $durs s")
            val (original, lyrics) = found
            val searchMs = System.currentTimeMillis() - t0
            coroutineScope {
                val o = async { runCatching { load(original.id, ORIGINAL_SEC, ORIGINAL_BYTES) } }
                karaoke.start()
                val k = runCatching { karaoke.await() }.getOrNull()
                val oo = o.await().getOrElse {
                    return@coroutineScope Outcome(lyrics, null, "no se pudo bajar la original: ${ErrorLog.describe(it)}")
                }
                if (k == null) return@coroutineScope Outcome(lyrics, null, "no se pudo bajar la karaoke")
                val t1 = System.currentTimeMillis()
                val c = Align.check(oo.features, k.features)
                val alignMs = System.currentTimeMillis() - t1
                val detail = "original «${original.title.take(40)}» ${original.durationSec} s (letras $durs s) · " +
                    "búsqueda $searchMs ms · original ${oo.bytes / 1000} KB en ${oo.fetchMs}+${oo.decodeMs} ms (${oo.features.seconds.toInt()} s) · " +
                    "karaoke ${k.bytes / 1000} KB en ${k.fetchMs}+${k.decodeMs} ms (${k.features.seconds.toInt()} s) · " +
                    "cálculo $alignMs ms · $c"
                Outcome(lyrics, c.accepted, detail)
            }
        }

    // ── Memoria: en el teléfono y compartida en Firebase ──

    private fun sp(context: Context) = context.getSharedPreferences("karaoke", Context.MODE_PRIVATE)

    private fun Saved.toJson() = JSONObject().put("lag", lagMs).put("ritmo", ratio).put("dur", lyricsDurSec)
        .put("ok", ok).put("manual", manual).put("version", version)

    private fun savedFrom(o: JSONObject) = Saved(
        lagMs = o.optLong("lag"),
        ratio = o.optDouble("ritmo", 1.0),
        lyricsDurSec = o.optLong("dur"),
        ok = o.optBoolean("ok"),
        manual = o.optBoolean("manual"),
        version = o.optInt("version"),
    )

    /** Lo que ya se sabe de esta karaoke (primero en el teléfono, después en Firebase). Bloquea. */
    fun remembered(context: Context, id: String): Saved? {
        val local = sp(context).getString(id, null)?.let { runCatching { savedFrom(JSONObject(it)) }.getOrNull() }
        if (local != null && local.current) return local
        if (!Cloud.enabled) return local
        val cloud = runCatching { Cloud.karaokeGet(id) }.getOrNull()?.let { f ->
            fun num(k: String) = f.optJSONObject(k)?.let { it.optString("integerValue").toLongOrNull() ?: it.optDouble("doubleValue", Double.NaN).takeIf { d -> !d.isNaN() }?.toLong() }
            fun dbl(k: String) = f.optJSONObject(k)?.let { it.optString("doubleValue").toDoubleOrNull() ?: it.optString("integerValue").toDoubleOrNull() }
            fun bool(k: String) = f.optJSONObject(k)?.optBoolean("booleanValue") ?: false
            Saved(num("lag") ?: 0, dbl("ritmo") ?: 1.0, num("dur") ?: 0, bool("ok"), bool("manual"), (num("version") ?: 0).toInt())
        }
        if (cloud != null) sp(context).edit().putString(id, cloud.toJson().toString()).apply()
        return cloud ?: local
    }

    /** Guarda el resultado (en el teléfono y para todos). No bloquea. */
    fun remember(context: Context, song: Song, saved: Saved, detail: String) {
        sp(context).edit().putString(song.id, saved.toJson().toString()).apply()
        if (!Cloud.enabled) return
        Thread({
            runCatching { Cloud.karaokeSave(song.id, saved.lagMs, saved.ratio, saved.lyricsDurSec, saved.ok, saved.manual, saved.version, song.title, detail) }
        }, "karaoke-guardar").apply { isDaemon = true }.start()
    }
}
