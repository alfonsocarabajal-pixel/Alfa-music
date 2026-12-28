package uy.eco.musica.pc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import uy.eco.musica.motor.MotorImpl

/** Una emisora de radio en vivo. */
data class Station(val id: String, val name: String, val band: String, val frequency: String, val url: String, val logo: String?,
                   val country: String = "UY") {
    val dial: String get() = listOf(band, frequency).filter { it.isNotBlank() }.joinToString(" ")
}

object Stations {
    @Volatile private var cache: List<Station>? = null

    fun all(): List<Station> = cache ?: synchronized(this) {
        cache ?: load().also { cache = it }
    }

    private fun load(): List<Station> {
        val remote = Nube.content("radios")?.let { parse(it) }?.takeIf { it.isNotEmpty() }
        if (remote != null) Store.put("radios", JSONArray(remote.map { it.toJson() }).toString())
        return remote
            ?: Store.get("radios").takeIf { it.isNotBlank() }?.let { parse(it) }
            ?: parse(Stations::class.java.getResource("/radios.json")?.readText().orEmpty())
    }

    private fun Station.toJson() = JSONObject().put("id", id).put("nombre", name).put("banda", band)
        .put("frecuencia", frequency).put("url", url).put("logo", logo ?: "").put("pais", country)

    fun parse(text: String): List<Station> = runCatching {
        val arr = JSONArray(text)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            Station(o.getString("id"), o.getString("nombre"), o.optString("banda", "FM"), o.optString("frecuencia"),
                o.getString("url"), o.optString("logo").ifBlank { null }, o.optString("pais", "UY").ifBlank { "UY" })
        }.sortedWith(compareBy({ it.country != "UY" }, { it.band }, { it.frequency.toDoubleOrNull() ?: Double.MAX_VALUE }, { it.name }))
    }.getOrDefault(emptyList())
}

/** Un elemento de la cola: una canción (o sugerencia de la radio automática), una emisora o una karaoke. */
data class QItem(
    val song: Song,
    val suggestion: Boolean = false,
    val station: Station? = null,
    val karaokeQuery: String? = null,
    val key: Long = nextKey(),
) {
    companion object {
        private var counter = 0L
        @Synchronized fun nextKey() = ++counter
    }
}

/** El motor de YouTube (el mismo del celular). */
object Motor {
    val impl: MotorImpl by lazy { MotorImpl().apply { init("es", "UY") } }
}

/**
 * El reproductor: la cola, los controles y la radio automática (como en el celular).
 * El estado se lee desde la interfaz; se cambia desde el hilo de la interfaz.
 */
object Player {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val engine = AudioEngine()

    var queue by mutableStateOf<List<QItem>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var playing by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    var shuffle by mutableStateOf(false)
        private set
    /** La música que quedó en pausa al poner una radio («Volver a la música»). */
    var pausedMusic by mutableStateOf<PausedMusic?>(null)
        private set
    /** Nombre de la playlist cargada (vacío si la cola se armó a mano). */
    var loadedName by mutableStateOf("")
        private set
    var lastError by mutableStateOf<String?>(null)

    val current: QItem? get() = queue.getOrNull(index)
    val stationsMode: Boolean get() = current?.station != null

    private val played = mutableSetOf<String>()
    private var stopped = false
    private var radioSeed: String? = null
    private var retried: Long? = null

    var volume: Float
        get() = engine.volume
        set(v) { engine.volume = v.coerceIn(0f, 1f); Store.put("volumen", engine.volume.toString()) }

    init {
        engine.volume = Store.get("volumen", "0.8").toFloatOrNull() ?: 0.8f
        restore()
        pausedMusic = PausedMusic.load()
    }

    /** Si hay una tele o un Chromecast conectado, las órdenes van para allá. */
    private val remote: Destino? get() = Tele.target

    // ── Acciones ──

    fun playNow(song: Song) {
        remote?.let { it.playSongs(listOf(song), 0, false, "", ""); return }
        set(listOf(QItem(song)), 0)
        loadedName = ""
        Store.put("ultimo_tema", song.toJson().toString())
    }

    fun playKaraoke(song: Song, query: String) {
        set(listOf(QItem(song, karaokeQuery = query)), 0)
        loadedName = ""
    }

    fun playList(name: String, songs: List<Song>, start: Int = 0, shuffled: Boolean = false, id: String = "") {
        if (songs.isEmpty()) return
        if (id.isNotBlank()) Recientes.playlist(id, name, songs)
        remote?.let { it.playSongs(songs, start, shuffled, name, id); return }
        var items = songs.map { QItem(it) }
        var first = start.coerceIn(0, items.size - 1)
        if (shuffled) {
            items = items.shuffled()
            first = 0
        }
        shuffle = shuffled
        set(items, first)
        loadedName = name
    }

    fun playStations(list: List<Station>, start: Int) {
        if (list.isEmpty()) return
        list.getOrNull(start)?.let { Recientes.radio(it) }
        remote?.let { it.playStations(list, start); return }
        // La música que sonaba queda guardada para «Volver a la música».
        if (!stationsMode) snapshotMusic()
        shuffle = false
        set(list.map { QItem(Song("emisora:" + it.id, it.name, it.dial + " · En vivo", 0, it.logo, it.logo), station = it) }, start)
        loadedName = ""
        Store.put("ultima_radio", list[start].id)
    }

    /** «+»: después de lo agregado a mano, antes de las sugerencias de la radio. */
    fun enqueue(song: Song) {
        remote?.let { it.enqueue(song); return }
        if (queue.isEmpty() || stationsMode) { playNow(song); return }
        val firstSuggestion = (index + 1 until queue.size).firstOrNull { queue[it].suggestion } ?: queue.size
        queue = queue.toMutableList().apply { add(firstSuggestion, QItem(song)) }
        save()
    }

    fun playAt(i: Int) {
        if (i !in queue.indices) return
        remote?.let { r ->
            // Tocar un tema de la cola con la tele conectada: la cola entera va para la tele.
            if (stationsMode) r.playStations(queue.mapNotNull { it.station }, i)
            else r.playSongs(queue.map { it.song }, i, false, loadedName, "")
            return
        }
        index = i
        start(0)
    }

    fun remove(i: Int) {
        if (i !in queue.indices || i == index) return
        queue = queue.toMutableList().apply { removeAt(i) }
        if (i < index) index--
        save()
    }

    fun toggle() {
        remote?.let { it.action(if (Tele.state?.playing == true) "pausa" else "play"); return }
        val c = current ?: return
        when {
            playing -> {
                // Una radio en vivo no se pausa: se corta (al volver, sigue en vivo).
                if (c.station != null) { engine.stop(); playing = false }
                else { engine.paused = true; playing = false }
                save()
            }
            engine.paused && c.station == null && !buffering -> { engine.paused = false; playing = true }
            else -> start(if (c.station == null && !stopped) engine.positionMs else 0)
        }
    }

    /** ⏹: corta y vuelve al principio del tema. */
    fun stop() {
        remote?.let { it.action("pausa"); return }
        engine.stop()
        engine.paused = false
        playing = false
        buffering = false
        stopped = true
        save()
    }

    fun next() {
        remote?.let { it.action("siguiente"); return }
        if (queue.isEmpty()) return
        if (index + 1 < queue.size) playAt(index + 1)
        else if (stationsMode) playAt(0) // las radios dan la vuelta
    }

    fun previous() {
        remote?.let { it.action("anterior"); return }
        if (queue.isEmpty()) return
        when {
            stationsMode -> playAt(if (index > 0) index - 1 else queue.size - 1)
            engine.positionMs > 4000 -> seek(0)
            index > 0 -> playAt(index - 1)
            else -> seek(0)
        }
    }

    fun seek(ms: Long) {
        remote?.let { it.action("ir", org.json.JSONObject().put("ms", ms)); return }
        if (current?.station != null) return
        if (!playing && !engine.paused) start(ms) else engine.seek(ms)
    }

    /** Mueve un tema de la cola (arrastrándolo). El que suena sigue sonando. */
    fun move(from: Int, to: Int) {
        if (from == to || from !in queue.indices || to !in queue.indices) return
        val playingKey = current?.key
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
        index = queue.indexOfFirst { it.key == playingKey }
        save()
    }

    fun toggleShuffle() {
        remote?.let { it.action("aleatorio", org.json.JSONObject().put("si", Tele.state?.shuffle != true)); return }
        shuffle = !shuffle
        if (shuffle && index >= 0) {
            // Lo que falta sonar se mezcla; lo ya sonado queda igual.
            val head = queue.take(index + 1)
            queue = head + queue.drop(index + 1).shuffled()
        }
        save()
    }

    /** Al conectar una tele: lo que sonaba en la compu se pausa y sigue allá. */
    fun handOff(to: Destino) {
        val c = current ?: return
        val wasPlaying = playing
        if (playing) toggle0()
        if (!wasPlaying) return
        if (c.station != null) to.playStations(queue.mapNotNull { it.station }, index)
        else if (c.karaokeQuery == null) to.playSongs(queue.filter { it.karaokeQuery == null }.map { it.song }, index.coerceAtLeast(0), false, loadedName, "")
    }

    /** Pausa en la compu (sin pasar por la tele). */
    private fun toggle0() {
        val c = current ?: return
        if (c.station != null) engine.stop() else engine.paused = true
        playing = false
        save()
    }

    // ── La música mientras suena una radio ──

    private fun snapshotMusic() {
        val items = queue.filter { it.station == null && it.karaokeQuery == null }
        if (items.isEmpty()) return
        val cur = current
        val m = PausedMusic(items, items.indexOfFirst { it.key == cur?.key }.coerceAtLeast(0), engine.positionMs, loadedName)
        pausedMusic = m
        m.save()
    }

    /** «Volver a la música»: sigue donde había quedado. */
    fun resumeMusic() {
        val m = pausedMusic ?: return
        pausedMusic = null
        PausedMusic.clear()
        if (remote != null) { playList(m.name, m.items.map { it.song }, m.index); return }
        queue = m.items
        index = m.index.coerceIn(0, m.items.size - 1)
        played.clear()
        radioSeed = null
        loadedName = m.name
        start(m.positionMs)
    }

    /** «Para después» (desde «¿Qué tema es?»): queda primero en la música en pausa. */
    fun laterAfterRadio(song: Song) {
        val m = pausedMusic
        val next = if (m == null) PausedMusic(listOf(QItem(song)), 0, 0, "")
        else m.copy(items = m.items.toMutableList().apply { add((m.index + 1).coerceAtMost(size), QItem(song)) })
        pausedMusic = next
        next.save()
    }

    // ── Interno ──

    private fun set(items: List<QItem>, start: Int) {
        queue = items
        index = start
        played.clear()
        radioSeed = null
        start(0)
    }

    private fun start(fromMs: Long) {
        val item = current ?: return
        engine.stop()
        stopped = false
        playing = true
        buffering = true
        lastError = null
        played += item.song.id
        val key = item.key
        scope.launch {
            val source = withContext(Dispatchers.IO) {
                runCatching {
                    if (item.station != null) item.station.url to null
                    else Motor.impl.resolve(item.song.id).let { it.url to it.userAgent }
                }
            }
            if (current?.key != key) return@launch
            source.onFailure { fail(item, it); return@launch }
            val (url, ua) = source.getOrThrow()
            engine.play(
                url, ua, fromMs,
                onReady = { scope.launch { if (current?.key == key) buffering = false } },
                onEnded = { scope.launch { if (current?.key == key) onEnded() } },
                onError = { e -> scope.launch { if (current?.key == key) fail(item, e) } },
            )
        }
        save()
        extendRadio()
    }

    private fun onEnded() {
        if (index + 1 < queue.size) playAt(index + 1)
        else {
            playing = false
            extendRadio(andPlay = true)
        }
    }

    private fun fail(item: QItem, e: Throwable) {
        buffering = false
        if (item.station == null) Motor.impl.invalidate(item.song.id)
        if (retried != item.key) {
            // Primer fallo: suele ser un enlace vencido. Se pide uno nuevo y se reintenta.
            retried = item.key
            start(if (item.station == null) engine.positionMs else 0)
            return
        }
        lastError = "No se pudo reproducir «${item.song.title}»"
        playing = false
        if (item.station == null && index + 1 < queue.size) playAt(index + 1)
    }

    /** Radio automática: cuando quedan menos de 2 canciones, agrega relacionadas. */
    private fun extendRadio(andPlay: Boolean = false) {
        val c = current ?: return
        if (c.station != null || c.karaokeQuery != null) return
        if (queue.size - index - 1 >= 2) return
        val seed = c.song.id
        if (seed == radioSeed && !andPlay) return
        radioSeed = seed
        scope.launch {
            val more = withContext(Dispatchers.IO) { runCatching { Motor.impl.related(seed) }.getOrDefault(emptyList()) }
            val ids = queue.map { it.song.id }.toSet()
            val fresh = more.filter { it.id !in ids && it.id !in played }.take(8)
            if (fresh.isEmpty()) return@launch
            queue = queue + fresh.map { QItem(it, suggestion = true) }
            save()
            if (andPlay && !playing) playAt(index + 1)
        }
    }

    // ── Guardar la cola (se recupera al abrir, en pausa) ──

    private fun save() {
        val arr = JSONArray()
        queue.forEach { q -> if (q.station == null && q.karaokeQuery == null) arr.put(q.song.toJson().put("r", q.suggestion)) }
        val cur = current
        Store.put("cola", JSONObject().put("canciones", arr)
            .put("i", queue.filter { it.station == null && it.karaokeQuery == null }.indexOfFirst { it.key == cur?.key }.coerceAtLeast(0))
            .put("pos", engine.positionMs).put("nombre", loadedName).toString())
    }

    private fun restore() {
        runCatching {
            val o = JSONObject(Store.get("cola").ifBlank { return })
            val arr = o.getJSONArray("canciones")
            val items = (0 until arr.length()).mapNotNull { i -> songFromJson(arr.getJSONObject(i))?.let { QItem(it, arr.getJSONObject(i).optBoolean("r")) } }
            if (items.isEmpty()) return
            queue = items
            index = o.optInt("i").coerceIn(0, items.size - 1)
            loadedName = o.optString("nombre")
        }
    }
}

/** La música guardada mientras suena una radio. */
data class PausedMusic(val items: List<QItem>, val index: Int, val positionMs: Long, val name: String) {
    fun save() {
        val arr = JSONArray()
        items.forEach { arr.put(it.song.toJson()) }
        Store.put("musica", JSONObject().put("canciones", arr).put("i", index).put("pos", positionMs).put("nombre", name).toString())
    }

    companion object {
        fun load(): PausedMusic? = runCatching {
            val o = JSONObject(Store.get("musica").ifBlank { return null })
            val arr = o.getJSONArray("canciones")
            val items = (0 until arr.length()).mapNotNull { songFromJson(arr.getJSONObject(it))?.let { s -> QItem(s) } }
            if (items.isEmpty()) null else PausedMusic(items, o.optInt("i").coerceIn(0, items.size - 1), o.optLong("pos"), o.optString("nombre"))
        }.getOrNull()

        fun clear() = Store.remove("musica")
    }
}

fun Song.toJson(): JSONObject = JSONObject().put("id", id).put("t", title).put("a", artist).put("d", durationSec)
    .put("th", thumb ?: "").put("art", art ?: "")

fun songFromJson(o: JSONObject): Song? {
    val id = o.optString("id").takeIf { it.length == 11 } ?: return null
    return Song(id, o.optString("t"), o.optString("a"), o.optLong("d"), o.optString("th").ifBlank { null }, o.optString("art").ifBlank { null })
}
