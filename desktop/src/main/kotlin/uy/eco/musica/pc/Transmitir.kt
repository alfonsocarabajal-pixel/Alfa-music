package uy.eco.musica.pc

import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/*
 * «Transmitir» a un Chromecast desde la compu, sin librerías de Google: se habla el protocolo del
 * Chromecast (mensajes por una conexión segura en el puerto 8009) y se usa el reproductor estándar
 * que traen todos (no hay que registrar nada). Igual que en el celular: las radios van directo y
 * los temas los sirve la compu por el wifi, de a pedazos y con el enlace renovado si YouTube corta.
 */

/** El sobre de cada mensaje (protobuf «CastMessage», armado a mano: son 6 campos). */
internal object CastWire {
    data class Msg(val src: String, val dst: String, val ns: String, val payload: String)

    fun encode(src: String, dst: String, ns: String, payload: String): ByteArray {
        val b = ByteArrayOutputStream()
        fun varint(v: Long) { var x = v; while (x and 0x7FL.inv() != 0L) { b.write(((x and 0x7FL) or 0x80L).toInt()); x = x ushr 7 }; b.write(x.toInt()) }
        fun str(field: Int, s: String) { val bytes = s.toByteArray(Charsets.UTF_8); varint(((field shl 3) or 2).toLong()); varint(bytes.size.toLong()); b.write(bytes) }
        varint(0x08); varint(0) // versión del protocolo
        str(2, src); str(3, dst); str(4, ns)
        varint(0x28); varint(0) // el contenido es texto
        str(6, payload)
        return b.toByteArray()
    }

    fun decode(bytes: ByteArray): Msg {
        var i = 0
        fun varint(): Long { var shift = 0; var r = 0L; while (true) { val c = bytes[i++].toInt() and 0xFF; r = r or ((c and 0x7F).toLong() shl shift); if (c < 0x80) return r; shift += 7 } }
        val f = HashMap<Int, String>()
        while (i < bytes.size) {
            val tag = varint().toInt()
            when (tag and 7) {
                0 -> varint()
                2 -> { val len = varint().toInt(); f[tag ushr 3] = String(bytes, i, len, Charsets.UTF_8); i += len }
                5 -> i += 4
                1 -> i += 8
                else -> break
            }
        }
        return Msg(f[2].orEmpty(), f[3].orEmpty(), f[4].orEmpty(), f[6].orEmpty())
    }
}

/** La conexión con el Chromecast. Su certificado es propio del aparato: no se puede verificar como el de un sitio. */
private class CastChannel(host: String, port: Int, onMessage: (CastWire.Msg) -> Unit, onClosed: () -> Unit) {
    private val sock: SSLSocket
    private val out: DataOutputStream
    @Volatile private var closed = false

    init {
        val anyCert = object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>, a: String) {}
            override fun checkServerTrusted(c: Array<X509Certificate>, a: String) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(anyCert), SecureRandom()) }
        val s = ctx.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(host, port), 5000)
        s.soTimeout = 30_000 // cada 5 segundos hay «ping»: si en 30 no llega nada, se cortó
        s.startHandshake()
        sock = s
        out = DataOutputStream(BufferedOutputStream(s.outputStream))
        thread(isDaemon = true, name = "chromecast") {
            try {
                val input = DataInputStream(s.inputStream)
                while (!closed) {
                    val len = input.readInt()
                    if (len !in 0..1_000_000) break
                    val b = ByteArray(len)
                    input.readFully(b)
                    runCatching { onMessage(CastWire.decode(b)) }
                }
            } catch (_: Exception) {
            } finally {
                val wasOpen = !closed
                close()
                if (wasOpen) onClosed()
            }
        }
    }

    @Synchronized fun send(ns: String, dst: String, json: JSONObject) {
        if (closed) return
        runCatching {
            val b = CastWire.encode("sender-0", dst, ns, json.toString())
            out.writeInt(b.size)
            out.write(b)
            out.flush()
        }
    }

    fun close() { closed = true; runCatching { sock.close() } }
}

private const val NS_CONN = "urn:x-cast:com.google.cast.tp.connection"
private const val NS_BEAT = "urn:x-cast:com.google.cast.tp.heartbeat"
private const val NS_RECV = "urn:x-cast:com.google.cast.receiver"
private const val NS_MEDIA = "urn:x-cast:com.google.cast.media"
/** El reproductor estándar de Google (Default Media Receiver). */
private const val APP = "CC1AD845"

/** Un Chromecast conectado: la cola la maneja la compu. */
internal class CastDestino(override val device: TvDevice) : Destino {
    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "transmitir").apply { isDaemon = true } }
    private val proxy = CastProxy()
    private val ready = CountDownLatch(1)
    private val ch: CastChannel
    @Volatile private var closing = false
    private var requestId = 0

    @Volatile private var transport: String? = null
    @Volatile private var sessionId: String? = null
    @Volatile private var mediaSession = -1

    // La cola (solo se toca desde el hilo «transmitir»).
    private var songs: List<Song> = emptyList()
    private var index = 0
    private var stations: List<Station>? = null
    private var stationIndex = 0
    @Volatile private var loadToken = 0
    private var handledToken = -1

    // Lo último que contó el Chromecast.
    @Volatile private var playerState = "IDLE"
    @Volatile private var currentTime = 0.0
    @Volatile private var timeAt = 0L
    @Volatile private var duration = 0.0
    @Volatile private var volume = 0.5

    init {
        ch = CastChannel(device.host, device.port, ::onMessage) {
            if (!closing) { cleanup(); Tele.lost(device, "Se cortó la transmisión a ${device.name}") }
        }
        ch.send(NS_CONN, "receiver-0", JSONObject().put("type", "CONNECT"))
        ch.send(NS_RECV, "receiver-0", JSONObject().put("type", "LAUNCH").put("appId", APP).put("requestId", nextId()))
        if (!ready.await(20, TimeUnit.SECONDS)) { close(); throw IOException("El Chromecast no abrió el reproductor") }
        thread(isDaemon = true, name = "transmitir-pulso") {
            var n = 0
            while (!closing) {
                if (n++ % 5 == 0) ch.send(NS_BEAT, "receiver-0", JSONObject().put("type", "PING"))
                runCatching { exec.execute { publish() } }
                Thread.sleep(1000)
            }
        }
    }

    @Synchronized private fun nextId() = ++requestId

    private fun onMessage(m: CastWire.Msg) {
        val o = runCatching { JSONObject(m.payload) }.getOrNull() ?: return
        val type = o.optString("type")
        when (m.ns) {
            NS_BEAT -> if (type == "PING") ch.send(NS_BEAT, m.src, JSONObject().put("type", "PONG"))
            NS_CONN -> if (type == "CLOSE" && m.src == transport && !closing) { cleanup(); Tele.lost(device, "${device.name} dejó de transmitir") }
            NS_RECV -> if (type == "RECEIVER_STATUS") {
                val st = o.optJSONObject("status") ?: return
                st.optJSONObject("volume")?.let { v -> if (v.has("level")) volume = v.optDouble("level") }
                val apps = st.optJSONArray("applications")
                val app = (0 until (apps?.length() ?: 0)).map { apps!!.getJSONObject(it) }.firstOrNull { it.optString("appId") == APP }
                if (app == null) {
                    // Alguien cerró el reproductor (desde el control de la tele o desde otro celular).
                    if (transport != null && !closing) { cleanup(); Tele.lost(device, "${device.name} dejó de transmitir") }
                    return
                }
                val t = app.optString("transportId")
                if (t.isNotBlank() && t != transport) {
                    transport = t
                    sessionId = app.optString("sessionId")
                    ch.send(NS_CONN, t, JSONObject().put("type", "CONNECT"))
                    ready.countDown()
                }
            }
            NS_MEDIA -> when (type) {
                "MEDIA_STATUS" -> {
                    val st = o.optJSONArray("status")?.optJSONObject(0) ?: return
                    mediaSession = st.optInt("mediaSessionId", mediaSession)
                    playerState = st.optString("playerState", playerState)
                    if (st.has("currentTime")) { currentTime = st.optDouble("currentTime"); timeAt = System.currentTimeMillis() }
                    st.optJSONObject("media")?.optDouble("duration")?.takeIf { it > 0 }?.let { duration = it }
                    val reason = st.optString("idleReason")
                    if (playerState == "IDLE" && (reason == "FINISHED" || reason == "ERROR")) runCatching { exec.execute { songEnded() } }
                }
                "LOAD_FAILED" -> runCatching { exec.execute { songEnded() } }
            }
        }
    }

    /** Terminó el tema (o falló): pasa al siguiente, una sola vez por tema. */
    private fun songEnded() {
        if (stations != null || handledToken == loadToken) return
        handledToken = loadToken
        if (index + 1 < songs.size) load(index + 1)
    }

    private fun media(o: JSONObject) {
        val t = transport ?: return
        ch.send(NS_MEDIA, t, o.put("requestId", nextId()))
    }

    private fun control(type: String, extra: JSONObject.() -> Unit = {}) {
        if (mediaSession < 0) return
        media(JSONObject().put("type", type).put("mediaSessionId", mediaSession).apply(extra))
    }

    override fun playSongs(songs: List<Song>, start: Int, shuffle: Boolean, name: String, id: String) = exec.execute {
        if (songs.isEmpty()) return@execute
        stations = null
        this.songs = if (shuffle) songs.shuffled() else songs
        load(if (shuffle) 0 else start.coerceIn(0, songs.size - 1))
    }

    override fun enqueue(song: Song) = exec.execute {
        if (stations != null || songs.isEmpty()) { stations = null; songs = listOf(song); load(0) }
        else songs = songs.toMutableList().apply { add(index + 1, song) }
        publish()
    }

    override fun playStations(list: List<Station>, index: Int) = exec.execute {
        if (list.isEmpty()) return@execute
        stations = list
        loadStation(index.coerceIn(0, list.size - 1))
    }

    override fun action(a: String, extra: JSONObject) = exec.execute {
        when (a) {
            "play" -> control("PLAY")
            "pausa" -> control("PAUSE")
            "siguiente" -> {
                val st = stations
                if (st != null) loadStation((stationIndex + 1) % st.size)
                else if (index + 1 < songs.size) load(index + 1)
            }
            "anterior" -> {
                val st = stations
                if (st != null) loadStation((stationIndex - 1 + st.size) % st.size)
                else if (positionMs() > 3000 || index == 0) control("SEEK") { put("currentTime", 0.0) }
                else load(index - 1)
            }
            "ir" -> control("SEEK") { put("currentTime", extra.optLong("ms") / 1000.0) }
            "tema" -> extra.optInt("i").takeIf { it in songs.indices }?.let { load(it) }
            "aleatorio" -> if (extra.optBoolean("si") && index + 1 < songs.size) songs = songs.take(index + 1) + songs.drop(index + 1).shuffled()
            "volumen" -> {
                volume = extra.optDouble("v").coerceIn(0.0, 1.0)
                ch.send(NS_RECV, "receiver-0", JSONObject().put("type", "SET_VOLUME").put("volume", JSONObject().put("level", volume)).put("requestId", nextId()))
            }
        }
        publish()
    }

    private fun load(i: Int) {
        val s = songs.getOrNull(i) ?: return
        val ip = localIp() ?: run { Tele.ui { Toast.show("La compu no está conectada al wifi") }; return }
        index = i
        val token = ++loadToken
        mediaSession = -1
        playerState = "BUFFERING"
        currentTime = 0.0; timeAt = System.currentTimeMillis(); duration = s.durationSec.toDouble()
        publish()
        // Se averigua el formato del audio (y queda guardado para cuando el Chromecast lo pida).
        val audio = runCatching { Motor.impl.resolve(s.id) }.getOrNull()
        if (token != loadToken) return
        val md = JSONObject().put("metadataType", 3).put("title", s.title).put("artist", s.artist)
        (s.art ?: s.thumb)?.let { md.put("images", JSONArray().put(JSONObject().put("url", it))) }
        val info = JSONObject()
            .put("contentId", "http://$ip:${proxy.port}/a/${s.id}")
            .put("streamType", "BUFFERED")
            .put("contentType", mimeOf(audio?.url))
            .put("metadata", md)
        if (s.durationSec > 0) info.put("duration", s.durationSec.toDouble())
        media(JSONObject().put("type", "LOAD").put("sessionId", sessionId).put("media", info).put("autoplay", true).put("currentTime", 0))
    }

    private fun loadStation(i: Int) {
        val st = stations?.getOrNull(i) ?: return
        stationIndex = i
        loadToken++
        mediaSession = -1
        playerState = "BUFFERING"
        duration = 0.0
        val md = JSONObject().put("metadataType", 3).put("title", st.name).put("artist", st.dial)
        st.logo?.let { md.put("images", JSONArray().put(JSONObject().put("url", it))) }
        val info = JSONObject()
            .put("contentId", st.url)
            .put("streamType", "LIVE")
            .put("contentType", if (".m3u8" in st.url) "application/x-mpegURL" else "audio/mpeg")
            .put("metadata", md)
        media(JSONObject().put("type", "LOAD").put("sessionId", sessionId).put("media", info).put("autoplay", true))
        publish()
    }

    private fun positionMs(): Long {
        val base = (currentTime * 1000).toLong()
        return if (playerState == "PLAYING") base + (System.currentTimeMillis() - timeAt) else base
    }

    /** Lo que suena en el Chromecast, para la barra de abajo. */
    private fun publish() {
        val radio = stations?.getOrNull(stationIndex)
        val song = if (radio == null) songs.getOrNull(index) else null
        val dur = (duration * 1000).toLong()
        val st = TvState(
            title = radio?.name ?: song?.title.orEmpty(),
            artist = radio?.dial ?: song?.artist.orEmpty(),
            image = radio?.logo ?: song?.art ?: song?.thumb,
            playing = playerState == "PLAYING",
            buffering = playerState == "BUFFERING" || playerState == "LOADING",
            station = radio != null,
            positionMs = positionMs().let { if (dur > 0) it.coerceAtMost(dur) else it },
            durationMs = dur,
            volume = volume.toFloat(),
            shuffle = false,
            next = if (radio != null) emptyList()
            else songs.drop(index + 1).take(25).mapIndexed { k, s -> TvItem(index + 1 + k, s.title, s.artist, s.thumb) },
        )
        Tele.ui { if (Tele.target === this) Tele.state = st }
    }

    private fun cleanup() {
        closing = true
        proxy.close()
        exec.shutdownNow()
        ch.close()
    }

    override fun close() {
        if (closing) return
        // Corta el reproductor en la tele (como «Dejar de transmitir»).
        sessionId?.let { ch.send(NS_RECV, "receiver-0", JSONObject().put("type", "STOP").put("sessionId", it).put("requestId", nextId())) }
        cleanup()
    }
}

/** El tipo de audio, que YouTube cuenta en la dirección («mime=audio/webm»). */
private fun mimeOf(url: String?): String = url?.let { u ->
    Regex("[?&]mime=([^&]+)").find(u)?.groupValues?.get(1)?.let { URLDecoder.decode(it, "UTF-8") }
}?.ifBlank { null } ?: "audio/webm"

/** La compu le sirve el audio de los temas al Chromecast: http://IP:puerto/a/ID. */
internal class CastProxy {
    private val server = ServerSocket(0)
    val port: Int get() = server.localPort

    init {
        thread(isDaemon = true, name = "transmitir-servidor") {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(s) }; runCatching { s.close() } }
            }
        }
    }

    fun close() { runCatching { server.close() } }

    private fun handle(sock: Socket) {
        sock.soTimeout = 30_000
        val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val first = input.readLine() ?: return
        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
        val out = sock.getOutputStream()
        val id = Regex("/a/([A-Za-z0-9_-]{11})").find(first)?.groupValues?.get(1)
            ?: return out.status("404 Not Found")
        val range = headers.firstOrNull { it.startsWith("Range:", true) }?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
        val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val to = range?.groupValues?.get(2)?.toLongOrNull()
        try {
            serve(id, from, to, range != null, first.startsWith("HEAD "), out)
        } catch (_: Exception) {
            runCatching { out.status("502 Bad Gateway") }
        }
    }

    private fun OutputStream.status(s: String) {
        write("HTTP/1.1 $s\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); flush()
    }

    private fun serve(id: String, from: Long, to: Long?, ranged: Boolean, head: Boolean, out: OutputStream) {
        val firstPart = YtChunks.get(id, from, if (to != null) minOf(to, from + YtChunks.SIZE - 1) else from + YtChunks.SIZE - 1)
        val total = firstPart.total
        if (from >= total) { out.status("416 Range Not Satisfiable"); return }
        val end = minOf(to ?: (total - 1), total - 1)
        val sb = StringBuilder()
        if (ranged) sb.append("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes $from-$end/$total\r\n") else sb.append("HTTP/1.1 200 OK\r\n")
        sb.append("Content-Length: ${end - from + 1}\r\nContent-Type: ${firstPart.mime}\r\nAccept-Ranges: bytes\r\n")
        sb.append("Access-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n")
        out.write(sb.toString().toByteArray())
        if (head) { out.flush(); return }
        var pos = from
        var part = firstPart
        while (true) {
            val n = minOf(part.bytes.size.toLong(), end - pos + 1).toInt()
            if (n <= 0) break
            out.write(part.bytes, 0, n)
            pos += n
            if (pos > end) break
            part = YtChunks.get(id, pos, minOf(pos + YtChunks.SIZE - 1, end))
        }
        out.flush()
    }
}

/**
 * El audio de YouTube de a pedazos de 1 MB (como en el celular): si YouTube corta un enlace
 * (401/403/410), se pide uno nuevo y se sigue desde el mismo byte.
 */
internal object YtChunks {
    const val SIZE = 1L shl 20

    class Part(val bytes: ByteArray, val total: Long, val mime: String)

    fun get(id: String, start: Long, endIncl: Long): Part {
        var lastError: Exception? = null
        repeat(3) { attempt ->
            val audio = Motor.impl.resolve(id)
            val c = URL(audio.url).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 15_000
                c.readTimeout = 20_000
                c.setRequestProperty("User-Agent", audio.userAgent)
                c.setRequestProperty("Range", "bytes=$start-$endIncl")
                when (val code = c.responseCode) {
                    206, 200 -> {
                        val total = c.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull()
                            ?: c.contentLengthLong.takeIf { code == 200 && it > 0 }
                            ?: throw IOException("Sin largo")
                        val bytes = c.inputStream.use { input ->
                            if (code == 200) { input.skipNBytes(start); input.readNBytes((endIncl - start + 1).toInt()) } else input.readAllBytes()
                        }
                        return Part(bytes, total, mimeOf(audio.url))
                    }
                    401, 403, 410 -> { Motor.impl.invalidate(id); lastError = IOException("HTTP $code") }
                    else -> throw IOException("HTTP $code")
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt > 0) Motor.impl.invalidate(id)
            } finally {
                c.disconnect()
            }
        }
        throw lastError ?: IOException("No se pudo")
    }
}
