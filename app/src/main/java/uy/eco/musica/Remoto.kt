package uy.eco.musica

import android.content.Context
import android.media.AudioManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/*
 * «Reproducir en la tele»: el celular controla lo que suena en la app de la tele, por el wifi
 * de la casa (sin internet de por medio).
 *  - La tele abre un servidor chiquito y se anuncia en la red (NSD, tipo «_alfamusic._tcp»).
 *  - El celular la encuentra, le manda órdenes (POST /comando) y le pregunta qué suena (GET /estado).
 *  - Solo responde a quien tiene la app de Alfa Music (una clave que sale del grupo).
 */

private const val SERVICE_TYPE = "_alfamusic._tcp."

/** La clave que comparten todas las apps de Alfa Music (no se puede adivinar desde afuera). */
private val remoteToken: String by lazy {
    MessageDigest.getInstance("SHA-256").digest(("alfa-remoto:" + BuildConfig.FS_GROUP).toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)
}

// ───────────────────────────── En la tele ─────────────────────────────

/** El servidor de la tele: recibe órdenes y cuenta qué suena. Corre dentro del servicio de reproducción. */
class RemoteServer(
    private val context: Context,
    private val player: Player,
    private val onLoaded: (id: String, name: String) -> Unit,
) {
    private var server: ServerSocket? = null
    private var nsd: NsdManager? = null
    private var registration: NsdManager.RegistrationListener? = null

    fun start() {
        if (server != null) return
        val s = runCatching { ServerSocket(0) }.getOrNull() ?: return
        server = s
        thread(isDaemon = true, name = "alfa-remoto") {
            while (!s.isClosed) {
                val sock = runCatching { s.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(sock) }; runCatching { sock.close() } }
            }
        }
        // Se anuncia en la red con el nombre de la tele.
        val info = NsdServiceInfo().apply {
            serviceName = "Alfa Music · " + listOf(Build.MANUFACTURER, Build.MODEL).filter { !it.isNullOrBlank() }
                .distinct().joinToString(" ").replaceFirstChar { it.uppercase() }.take(40)
            serviceType = SERVICE_TYPE
            port = s.localPort
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
        }
        nsd = context.getSystemService(NsdManager::class.java)
        runCatching { nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener); registration = listener }
    }

    fun stop() {
        registration?.let { r -> runCatching { nsd?.unregisterService(r) } }
        registration = null
        runCatching { server?.close() }
        server = null
    }

    private fun handle(sock: Socket) {
        sock.soTimeout = 8000
        val input = BufferedInputStream(sock.getInputStream())
        fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0 || c == '\n'.code) break
                if (c != '\r'.code) sb.append(c.toChar())
            }
            return sb.toString()
        }
        val first = line()
        val headers = generateSequence { line().takeIf { it.isNotEmpty() } }
            .mapNotNull { h -> h.indexOf(':').takeIf { it > 0 }?.let { h.substring(0, it).trim().lowercase() to h.substring(it + 1).trim() } }
            .toMap()
        val len = headers["content-length"]?.toIntOrNull()?.coerceIn(0, 2_000_000) ?: 0
        val body = ByteArray(len).also { var off = 0; while (off < len) { val n = input.read(it, off, len - off); if (n < 0) break; off += n } }
        val (code, out) = when {
            headers["x-alfa"] != remoteToken -> 403 to JSONObject().put("error", "sin permiso")
            first.startsWith("GET /estado") -> 200 to onMain { state() }
            first.startsWith("POST /comando") -> 200 to onMain { command(JSONObject(String(body, Charsets.UTF_8))); state() }
            else -> 404 to JSONObject().put("error", "no existe")
        }
        val bytes = out.toString().toByteArray(Charsets.UTF_8)
        val os = sock.getOutputStream()
        os.write(("HTTP/1.1 $code OK\r\nContent-Type: application/json; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray())
        os.write(bytes)
        os.flush()
    }

    private fun <T> onMain(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

    private val audio get() = context.getSystemService(AudioManager::class.java)

    /** Lo que suena en la tele, con lo que viene después. */
    private fun state(): JSONObject {
        val o = JSONObject()
        val item = player.currentMediaItem
        val am = audio
        val max = am?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 1
        o.put("volumen", (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0).toDouble() / max)
        o.put("sonando", player.isPlaying)
        o.put("cargando", player.playbackState == Player.STATE_BUFFERING)
        o.put("aleatorio", player.shuffleModeEnabled)
        o.put("tele", Build.MODEL.orEmpty())
        if (item == null) return o
        val m = item.mediaMetadata
        o.put("titulo", m.title?.toString().orEmpty())
        o.put("artista", m.artist?.toString().orEmpty())
        o.put("radio", item.isStation)
        o.put("imagen", if (item.isStation) Stations.byMediaId(context, item.mediaId)?.logo.orEmpty() else item.toSong().art ?: item.toSong().thumb.orEmpty())
        o.put("posicion", player.currentPosition.coerceAtLeast(0))
        o.put("duracion", player.duration.coerceAtLeast(0))
        o.put("indice", player.currentMediaItemIndex)
        // Lo que viene (en el orden en que va a sonar), hasta 25 temas.
        val next = JSONArray()
        val t = player.currentTimeline
        if (!t.isEmpty && !item.isStation) {
            var i = t.getNextWindowIndex(player.currentMediaItemIndex, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            while (i != androidx.media3.common.C.INDEX_UNSET && next.length() < 25) {
                val it = player.getMediaItemAt(i)
                next.put(JSONObject().put("i", i).put("t", it.mediaMetadata.title?.toString().orEmpty())
                    .put("a", it.mediaMetadata.artist?.toString().orEmpty()).put("th", it.toSong().thumb.orEmpty()))
                i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            }
        }
        o.put("siguen", next)
        return o
    }

    private fun command(c: JSONObject) {
        when (c.optString("accion")) {
            "play" -> { if (player.playbackState == Player.STATE_IDLE) player.prepare(); player.play() }
            "pausa" -> player.pause()
            "siguiente" -> player.seekToNextMediaItem()
            "anterior" -> if (player.currentMediaItem?.isStation == true) player.seekToPreviousMediaItem() else player.seekToPrevious()
            "ir" -> player.seekTo(c.optLong("ms"))
            "tema" -> { player.seekTo(c.optInt("i"), 0); player.prepare(); player.play() }
            "aleatorio" -> player.shuffleModeEnabled = c.optBoolean("si")
            "volumen" -> audio?.let { am ->
                val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                am.setStreamVolume(AudioManager.STREAM_MUSIC, (c.optDouble("v") * max).toInt().coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
            }
            "canciones" -> {
                val arr = c.optJSONArray("canciones") ?: return
                val items = (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let { j -> songFromJson(j)?.toMediaItem(j.optBoolean("r")) }
                }
                if (items.isEmpty()) return
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.setMediaItems(items, c.optInt("desde").coerceIn(0, items.size - 1), 0)
                if (c.optBoolean("aleatorio")) player.shuffleModeEnabled = true
                player.prepare()
                player.play()
                onLoaded(c.optString("pl_id"), c.optString("pl_nombre"))
            }
            "agregar" -> songFromJson(c.optJSONObject("cancion") ?: return)?.let { s ->
                if (player.mediaItemCount == 0 || player.currentMediaItem?.isStation == true) {
                    player.setMediaItem(s.toMediaItem()); player.prepare(); player.play()
                } else {
                    val firstRadio = (player.currentMediaItemIndex + 1 until player.mediaItemCount)
                        .firstOrNull { player.getMediaItemAt(it).isRadio }
                    if (firstRadio != null) player.addMediaItem(firstRadio, s.toMediaItem()) else player.addMediaItem(s.toMediaItem())
                }
            }
            "radios" -> {
                val all = Stations.all(context)
                val ids = c.optJSONArray("ids")
                val list = if (ids == null) all else (0 until ids.length()).mapNotNull { i -> all.firstOrNull { it.id == ids.optString(i) } }
                if (list.isEmpty()) return
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_ALL
                player.setMediaItems(list.map { it.toMediaItem() }, c.optInt("desde").coerceIn(0, list.size - 1), 0)
                player.prepare()
                player.play()
                onLoaded("", "")
            }
        }
    }
}

// ───────────────────────────── En el celular ─────────────────────────────

data class TvDevice(val name: String, val host: String, val port: Int)

data class TvItem(val index: Int, val title: String, val artist: String, val thumb: String?)

data class TvState(
    val title: String = "",
    val artist: String = "",
    val image: String? = null,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val station: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val volume: Float = 0f,
    val shuffle: Boolean = false,
    val next: List<TvItem> = emptyList(),
)

/** El control de la tele desde el celular: encuentra las teles, se conecta y les manda órdenes. */
object TvRemote {
    val devices = mutableStateOf<List<TvDevice>>(emptyList())
    val connected = mutableStateOf<TvDevice?>(null)
    val state = mutableStateOf<TvState?>(null)
    val message = mutableStateOf<String?>(null)

    val active: Boolean get() = connected.value != null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var poll: Job? = null
    private var discovery: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null

    /** Empieza a buscar teles en el wifi (mientras la app está a la vista). */
    fun startDiscovery(context: Context) {
        if (discovery != null || Presences.isTv(context)) return
        val app = context.applicationContext
        val nsd = app.getSystemService(NsdManager::class.java) ?: return
        lock = runCatching {
            app.getSystemService(WifiManager::class.java)?.createMulticastLock("alfa-teles")?.apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(t: String) {}
            override fun onDiscoveryStopped(t: String) {}
            override fun onStartDiscoveryFailed(t: String, e: Int) {}
            override fun onStopDiscoveryFailed(t: String, e: Int) {}
            override fun onServiceLost(info: NsdServiceInfo) {
                devices.value = devices.value.filterNot { it.name == info.serviceName }
            }
            @Suppress("DEPRECATION")
            override fun onServiceFound(info: NsdServiceInfo) {
                if (!info.serviceType.startsWith("_alfamusic")) return
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo, e: Int) {}
                        override fun onServiceResolved(i: NsdServiceInfo) {
                            val host = i.host?.hostAddress ?: return
                            val d = TvDevice(i.serviceName.removePrefix("Alfa Music · "), host, i.port)
                            devices.value = devices.value.filterNot { it.name == d.name } + d
                        }
                    })
                }
            }
        }
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener); discovery = listener }
    }

    fun stopDiscovery(context: Context) {
        val nsd = context.applicationContext.getSystemService(NsdManager::class.java)
        discovery?.let { d -> runCatching { nsd?.stopServiceDiscovery(d) } }
        discovery = null
        runCatching { lock?.release() }
        lock = null
    }

    fun connect(d: TvDevice) {
        connected.value = d
        state.value = null
        poll?.cancel()
        poll = scope.launch {
            var fails = 0
            while (isActive && connected.value == d) {
                val s = runCatching { request(d, "GET", "/estado", null) }.getOrNull()
                if (s != null) { state.value = parse(s); fails = 0 }
                else if (++fails >= 4) {
                    message.value = "Se perdió la conexión con ${d.name}"
                    disconnect()
                    break
                }
                delay(1000)
            }
        }
    }

    /** Conectado a un Chromecast: los controles van por CastLink (sin pedirle nada a una tele por wifi). */
    fun connectCast(d: TvDevice) {
        poll?.cancel()
        connected.value = d
        state.value = null
    }

    private val isCast get() = connected.value?.host == "cast"

    fun disconnect() {
        if (isCast) CastLink.end()
        poll?.cancel()
        connected.value = null
        state.value = null
    }

    /** Manda una orden a la tele (sin esperar en el hilo principal). */
    fun send(cmd: JSONObject) {
        val d = connected.value ?: return
        scope.launch {
            runCatching { request(d, "POST", "/comando", cmd.toString()) }
                .onSuccess { state.value = parse(it) }
                .onFailure { message.value = "La tele no respondió. ¿Tiene Alfa Music abierta?" }
        }
    }

    fun action(a: String, extra: JSONObject.() -> Unit = {}) {
        if (isCast) { CastLink.action(a, JSONObject().apply(extra)); return }
        send(JSONObject().put("accion", a).apply(extra))
    }

    fun playSongs(songs: List<Song>, start: Int, shuffle: Boolean = false, playlistId: String = "", playlistName: String = "") {
        if (isCast) { CastLink.playSongs(songs, start, shuffle); return }
        val arr = JSONArray()
        songs.forEach { arr.put(it.toJson()) }
        action("canciones") {
            put("canciones", arr); put("desde", start); put("aleatorio", shuffle)
            put("pl_id", playlistId); put("pl_nombre", playlistName)
        }
    }

    fun enqueue(song: Song) {
        if (isCast) { CastLink.enqueue(song); return }
        action("agregar") { put("cancion", song.toJson()) }
    }

    fun playStations(stations: List<Station>, index: Int) {
        if (isCast) { CastLink.playStations(stations, index); return }
        action("radios") { put("ids", JSONArray(stations.map { it.id })); put("desde", index) }
    }

    private fun request(d: TvDevice, method: String, path: String, body: String?): String {
        val conn = URL("http://${d.host}:${d.port}$path").openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 3000
            conn.readTimeout = 5000
            conn.requestMethod = method
            conn.setRequestProperty("X-Alfa", remoteToken)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            if (conn.responseCode != 200) throw java.io.IOException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(text: String): TvState {
        val o = JSONObject(text)
        val next = o.optJSONArray("siguen") ?: JSONArray()
        return TvState(
            title = o.optString("titulo"),
            artist = o.optString("artista"),
            image = o.optString("imagen").ifBlank { null },
            playing = o.optBoolean("sonando"),
            buffering = o.optBoolean("cargando"),
            station = o.optBoolean("radio"),
            positionMs = o.optLong("posicion"),
            durationMs = o.optLong("duracion"),
            volume = o.optDouble("volumen", 0.0).toFloat(),
            shuffle = o.optBoolean("aleatorio"),
            next = (0 until next.length()).map { i ->
                val j = next.getJSONObject(i)
                TvItem(j.optInt("i"), j.optString("t"), j.optString("a"), j.optString("th").ifBlank { null })
            },
        )
    }
}
