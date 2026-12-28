package uy.eco.musica.pc

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL
import java.security.MessageDigest
import javax.jmdns.JmDNS
import javax.jmdns.ServiceEvent
import javax.jmdns.ServiceListener
import javax.swing.SwingUtilities

/*
 * Manejar desde la compu lo que suena en la tele: la app Alfa Music de Google TV (por el wifi,
 * como desde el celular) o un Chromecast (el reproductor estándar de Google; la compu maneja la
 * cola y le sirve los temas por el wifi, ver Transmitir.kt).
 */

/** Una tele o Chromecast encontrado en el wifi. */
data class TvDevice(val name: String, val host: String, val port: Int, val cast: Boolean)

data class TvItem(val index: Int, val title: String, val artist: String, val thumb: String?)

/** Lo que suena en la tele. */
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

/** A dónde van las órdenes cuando hay una tele conectada. */
interface Destino {
    val device: TvDevice
    fun playSongs(songs: List<Song>, start: Int, shuffle: Boolean, name: String, id: String)
    fun enqueue(song: Song)
    fun playStations(list: List<Station>, index: Int)
    /** play, pausa, siguiente, anterior, ir (ms), tema (i), aleatorio (si), volumen (v de 0 a 1). */
    fun action(a: String, extra: JSONObject = JSONObject())
    fun close()
}

object Tele {
    var devices by mutableStateOf<List<TvDevice>>(emptyList())
        private set
    var target by mutableStateOf<Destino?>(null)
        private set
    var state by mutableStateOf<TvState?>(null)
    var connecting by mutableStateOf<TvDevice?>(null)

    private var dns: JmDNS? = null

    /** Busca en el wifi (una sola vez, al abrir la app; sigue escuchando mientras está abierta). */
    fun startDiscovery() {
        if (dns != null) return
        Thread({
            runCatching {
                val ip = localIp() ?: return@runCatching
                val j = JmDNS.create(InetAddress.getByName(ip), "alfa-pc")
                dns = j
                j.addServiceListener("_alfamusic._tcp.local.", listener(cast = false))
                j.addServiceListener("_googlecast._tcp.local.", listener(cast = true))
            }
        }, "buscar-teles").apply { isDaemon = true }.start()
    }

    private fun listener(cast: Boolean) = object : ServiceListener {
        override fun serviceAdded(e: ServiceEvent) { e.dns.requestServiceInfo(e.type, e.name, 3000) }
        override fun serviceRemoved(e: ServiceEvent) {
            ui { devices = devices.filterNot { it.cast == cast && it.name == nameOf(e, cast) } }
        }
        override fun serviceResolved(e: ServiceEvent) {
            val info = e.info ?: return
            val host = info.inet4Addresses.firstOrNull()?.hostAddress ?: return
            val d = TvDevice(nameOf(e, cast), host, info.port, cast)
            ui { devices = (devices.filterNot { it.host == d.host && it.port == d.port } + d).sortedBy { it.name.lowercase() } }
        }
    }

    private fun nameOf(e: ServiceEvent, cast: Boolean): String =
        (if (cast) e.info?.getPropertyString("fn") else null)?.ifBlank { null } ?: e.name.replace("\\032", " ")

    fun connect(d: TvDevice) {
        disconnect()
        connecting = d
        Thread({
            val dest = runCatching { if (d.cast) CastDestino(d) else AlfaTv(d) }
            ui {
                connecting = null
                dest.onSuccess {
                    target = it
                    Player.handOff(it)
                    Toast.show("Conectado a ${d.name}")
                }.onFailure {
                    Toast.show(if (d.cast) "No se pudo conectar con el Chromecast" else "La tele no respondió. ¿Tiene Alfa Music abierta?")
                }
            }
        }, "conectar-tele").apply { isDaemon = true }.start()
    }

    fun disconnect() {
        target?.let { runCatching { it.close() } }
        target = null
        state = null
    }

    /** Se perdió la conexión (desde cualquier hilo). */
    fun lost(d: TvDevice, why: String) = ui {
        if (target?.device == d) {
            target = null
            state = null
            Toast.show(why)
        }
    }

    fun ui(block: () -> Unit) = SwingUtilities.invokeLater(block)
}

/** La IP de la compu en el wifi de la casa (la de la salida a internet). */
fun localIp(): String? = runCatching {
    DatagramSocket().use { s ->
        s.connect(InetAddress.getByName("8.8.8.8"), 53)
        (s.localAddress as? Inet4Address)?.takeIf { it.isSiteLocalAddress }?.hostAddress
    }
}.getOrNull() ?: runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isVirtual }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
}.getOrNull()

// ───────────── La app Alfa Music de la tele (Google TV) ─────────────

/** Misma clave que el celular: solo las apps del mismo grupo se pueden manejar entre sí. */
private val remoteToken: String by lazy {
    MessageDigest.getInstance("SHA-256").digest(("alfa-remoto:" + Config.FS_GROUP).toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)
}

private class AlfaTv(override val device: TvDevice) : Destino {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val poll: Job

    init {
        // Si no contesta, no se conecta.
        val first = parse(request("GET", "/estado", null))
        Tele.ui { Tele.state = first }
        poll = scope.launch {
            var fails = 0
            while (isActive) {
                delay(1000)
                val s = runCatching { request("GET", "/estado", null) }.getOrNull()
                if (s != null) { val st = parse(s); Tele.ui { if (Tele.target === this@AlfaTv) Tele.state = st }; fails = 0 }
                else if (++fails >= 4) { Tele.lost(device, "Se perdió la conexión con ${device.name}"); break }
            }
        }
    }

    private fun send(cmd: JSONObject) {
        scope.launch {
            runCatching { request("POST", "/comando", cmd.toString()) }
                .onSuccess { s -> val st = parse(s); Tele.ui { Tele.state = st } }
                .onFailure { Tele.ui { Toast.show("La tele no respondió. ¿Tiene Alfa Music abierta?") } }
        }
    }

    override fun action(a: String, extra: JSONObject) {
        extra.put("accion", a)
        send(extra)
    }

    override fun playSongs(songs: List<Song>, start: Int, shuffle: Boolean, name: String, id: String) {
        val arr = JSONArray()
        songs.forEach { arr.put(it.toJson()) }
        action("canciones", JSONObject().put("canciones", arr).put("desde", start).put("aleatorio", shuffle).put("pl_id", id).put("pl_nombre", name))
    }

    override fun enqueue(song: Song) = action("agregar", JSONObject().put("cancion", song.toJson()))

    override fun playStations(list: List<Station>, index: Int) =
        action("radios", JSONObject().put("ids", JSONArray(list.map { it.id })).put("desde", index))

    override fun close() { poll.cancel() }

    private fun request(method: String, path: String, body: String?): String {
        val conn = URL("http://${device.host}:${device.port}$path").openConnection() as HttpURLConnection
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
