package uy.eco.musica

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.View
import androidx.annotation.OptIn
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.mediarouter.app.MediaRouteButton
import com.google.android.gms.cast.MediaInfo
import com.google.android.gms.cast.MediaLoadRequestData
import com.google.android.gms.cast.MediaMetadata
import com.google.android.gms.cast.MediaSeekOptions
import com.google.android.gms.cast.MediaStatus
import com.google.android.gms.cast.framework.CastButtonFactory
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastOptions
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.CastState
import com.google.android.gms.cast.framework.OptionsProvider
import com.google.android.gms.cast.framework.SessionManagerListener
import com.google.android.gms.cast.framework.SessionProvider
import com.google.android.gms.cast.framework.media.CastMediaOptions
import com.google.android.gms.cast.framework.media.MediaIntentReceiver
import com.google.android.gms.cast.framework.media.NotificationOptions
import com.google.android.gms.cast.framework.media.RemoteMediaClient
import com.google.android.gms.common.images.WebImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/*
 * «Transmitir» a un Chromecast (los viejitos, sin control): se usa el reproductor que Google ya
 * trae en todos los Chromecast (no hay que registrar nada). Las radios van directo; los temas
 * los sirve el celular por el wifi (CastProxy), así el audio se trae de a pedazos y con el enlace
 * renovado si YouTube corta, igual que cuando suena en el teléfono.
 * Se maneja con los mismos controles que «Reproducir en la tele» (TvRemote).
 */

/** Configuración del Chromecast: el reproductor estándar de Google y la notificación con pausa. */
class CastOptionsProvider : OptionsProvider {
    override fun getCastOptions(context: Context): CastOptions {
        val notification = NotificationOptions.Builder()
            .setActions(listOf(MediaIntentReceiver.ACTION_TOGGLE_PLAYBACK, MediaIntentReceiver.ACTION_STOP_CASTING), intArrayOf(0, 1))
            .setTargetActivityClassName(MainActivity::class.java.name)
            .build()
        return CastOptions.Builder()
            .setReceiverApplicationId(com.google.android.gms.cast.CastMediaControlIntent.DEFAULT_MEDIA_RECEIVER_APPLICATION_ID)
            .setCastMediaOptions(CastMediaOptions.Builder().setNotificationOptions(notification).build())
            .build()
    }

    override fun getAdditionalSessionProviders(context: Context): List<SessionProvider>? = null
}

/** El celular le sirve el audio de los temas al Chromecast (http://IP:puerto/a/ID). */
@OptIn(UnstableApi::class)
private class CastProxy {
    private val server = ServerSocket(0)
    val port get() = server.localPort

    init {
        thread(isDaemon = true, name = "alfa-transmitir") {
            while (!server.isClosed) {
                val s = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) { runCatching { handle(s) }; runCatching { s.close() } }
            }
        }
    }

    fun close() = runCatching { server.close() }

    private fun handle(sock: Socket) {
        sock.soTimeout = 30_000
        val input = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
        val first = input.readLine() ?: return
        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
        val head = first.startsWith("HEAD ")
        val id = Regex("/a/([A-Za-z0-9_-]{11})").find(first)?.groupValues?.get(1)
        val out = sock.getOutputStream()
        if (id == null) {
            out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
        }
        val range = headers.firstOrNull { it.startsWith("Range:", true) }
            ?.let { Regex("bytes=(\\d+)-(\\d*)").find(it) }
        val from = range?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val to = range?.groupValues?.get(2)?.toLongOrNull()
        val src = YtDataSource(DefaultHttpDataSource.Factory().setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000))
        try {
            val spec = DataSpec.Builder().setUri("ytm://$id").setPosition(from)
                .apply { if (to != null) setLength(to - from + 1) }.build()
            val len = src.open(spec)
            val mime = mimeOf(src.uri?.toString())
            val total = if (len != C.LENGTH_UNSET.toLong() && to == null) from + len else null
            val sb = StringBuilder()
            if (range != null && len != C.LENGTH_UNSET.toLong()) {
                sb.append("HTTP/1.1 206 Partial Content\r\n")
                sb.append("Content-Range: bytes $from-${from + len - 1}/${total ?: "*"}\r\n")
            } else sb.append("HTTP/1.1 200 OK\r\n")
            if (len != C.LENGTH_UNSET.toLong()) sb.append("Content-Length: $len\r\n")
            sb.append("Content-Type: $mime\r\nAccept-Ranges: bytes\r\nAccess-Control-Allow-Origin: *\r\nConnection: close\r\n\r\n")
            out.write(sb.toString().toByteArray())
            if (head) return
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = src.read(buf, 0, buf.size)
                if (n == C.RESULT_END_OF_INPUT) break
                out.write(buf, 0, n)
            }
            out.flush()
        } catch (e: Exception) {
            runCatching { out.write("HTTP/1.1 502 Bad Gateway\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) }
        } finally {
            runCatching { src.close() }
        }
    }
}

private fun mimeOf(url: String?): String =
    url?.let { runCatching { Uri.parse(it).getQueryParameter("mime") }.getOrNull() }?.ifBlank { null } ?: "audio/webm"

/** La IP del celular en el wifi de la casa. */
private fun localIp(): String? = runCatching {
    NetworkInterface.getNetworkInterfaces().toList()
        .filter { it.isUp && !it.isLoopback }
        .sortedBy { if (it.name.startsWith("wlan")) 0 else 1 }
        .flatMap { it.inetAddresses.toList() }
        .firstOrNull { it is Inet4Address && it.isSiteLocalAddress }?.hostAddress
}.getOrNull()

/** El Chromecast conectado: qué suena, la cola (la maneja el celular) y los controles. */
object CastLink {
    /** Para mostrar u ocultar el botón «Transmitir» (hay un Chromecast en la red). */
    val castState = androidx.compose.runtime.mutableIntStateOf(CastState.NO_DEVICES_AVAILABLE)

    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var app: Context? = null
    private var session: CastSession? = null
    private val client: RemoteMediaClient? get() = session?.remoteMediaClient
    private var proxy: CastProxy? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var onConnected: () -> Unit = {}

    private var songs: List<Song> = emptyList()
    private var index = 0
    private var stations: List<Station>? = null
    private var stationIndex = 0
    private var loadToken = 0
    private var handledToken = -1
    private var ticker: kotlinx.coroutines.Job? = null

    val active get() = session != null

    /** Se llama al abrir la app (en el teléfono). Si no hay Google Play, no hace nada. */
    fun init(context: Context, pauseLocal: () -> Unit) {
        if (app != null) return
        app = context.applicationContext
        onConnected = pauseLocal
        val cast = runCatching { CastContext.getSharedInstance(context.applicationContext) }.getOrNull() ?: return
        castState.intValue = cast.castState
        cast.addCastStateListener { castState.intValue = it }
        cast.sessionManager.addSessionManagerListener(object : SessionManagerListener<CastSession> {
            override fun onSessionStarted(s: CastSession, id: String) = attach(s)
            override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = attach(s)
            override fun onSessionEnded(s: CastSession, error: Int) = detach()
            override fun onSessionSuspended(s: CastSession, reason: Int) {}
            override fun onSessionStarting(s: CastSession) {}
            override fun onSessionStartFailed(s: CastSession, error: Int) {
                TvRemote.message.value = "No se pudo conectar con el Chromecast"
            }
            override fun onSessionEnding(s: CastSession) {}
            override fun onSessionResuming(s: CastSession, id: String) {}
            override fun onSessionResumeFailed(s: CastSession, error: Int) {}
        }, CastSession::class.java)
        cast.sessionManager.currentCastSession?.let { attach(it) }
    }

    private val callback = object : RemoteMediaClient.Callback() {
        override fun onStatusUpdated() {
            publish()
            val st = client?.mediaStatus ?: return
            // Terminó el tema (o falló): pasa al siguiente, una sola vez por tema.
            if (st.playerState == MediaStatus.PLAYER_STATE_IDLE && stations == null && handledToken != loadToken &&
                (st.idleReason == MediaStatus.IDLE_REASON_FINISHED || st.idleReason == MediaStatus.IDLE_REASON_ERROR)
            ) {
                handledToken = loadToken
                if (index + 1 < songs.size) load(index + 1)
            }
        }
    }

    private fun attach(s: CastSession) {
        if (session == s) return
        session = s
        onConnected()
        proxy?.close()
        proxy = runCatching { CastProxy() }.getOrNull()
        wifiLock = runCatching {
            app?.getSystemService(WifiManager::class.java)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "alfa-transmitir")
                ?.apply { setReferenceCounted(false); acquire() }
        }.getOrNull()
        s.remoteMediaClient?.registerCallback(callback)
        TvRemote.connectCast(TvDevice(s.castDevice?.friendlyName ?: "Chromecast", "cast", 0))
        ticker?.cancel()
        ticker = scope.launch { while (isActive) { publish(); delay(1000) } }
    }

    private fun detach() {
        session?.remoteMediaClient?.unregisterCallback(callback)
        session = null
        ticker?.cancel()
        proxy?.close(); proxy = null
        runCatching { wifiLock?.release() }; wifiLock = null
        if (TvRemote.connected.value?.host == "cast") TvRemote.disconnect()
    }

    /** Corta la transmisión (desde «Desconectar»). */
    fun end() {
        runCatching { app?.let { CastContext.getSharedInstance(it).sessionManager.endCurrentSession(true) } }
    }

    fun playSongs(list: List<Song>, start: Int, shuffle: Boolean) {
        if (list.isEmpty()) return
        stations = null
        songs = if (shuffle) list.shuffled() else list
        load(if (shuffle) 0 else start.coerceIn(0, list.size - 1))
    }

    fun enqueue(s: Song) {
        if (stations != null || songs.isEmpty()) { playSongs(listOf(s), 0, false); return }
        songs = songs.toMutableList().apply { add(index + 1, s) }
        publish()
    }

    fun playStations(list: List<Station>, i: Int) {
        if (list.isEmpty()) return
        stations = list
        loadStation(i.coerceIn(0, list.size - 1))
    }

    fun action(a: String, extra: org.json.JSONObject) {
        val c = client ?: return
        when (a) {
            "play" -> c.play()
            "pausa" -> c.pause()
            "siguiente" -> {
                val st = stations
                if (st != null) loadStation((stationIndex + 1) % st.size)
                else if (index + 1 < songs.size) load(index + 1)
            }
            "anterior" -> {
                val st = stations
                if (st != null) loadStation((stationIndex - 1 + st.size) % st.size)
                else if (c.approximateStreamPosition > 3000 || index == 0) c.seek(MediaSeekOptions.Builder().setPosition(0).build())
                else load(index - 1)
            }
            "ir" -> c.seek(MediaSeekOptions.Builder().setPosition(extra.optLong("ms")).build())
            "tema" -> {
                val i = extra.optInt("i")
                if (i in songs.indices) load(i)
            }
            "aleatorio" -> {
                if (extra.optBoolean("si") && index + 1 < songs.size) {
                    songs = songs.take(index + 1) + songs.drop(index + 1).shuffled()
                    publish()
                }
            }
            "volumen" -> runCatching { session?.volume = extra.optDouble("v").coerceIn(0.0, 1.0) }
        }
    }

    private fun load(i: Int) {
        val s = songs.getOrNull(i) ?: return
        val p = proxy ?: return
        val ip = localIp() ?: run { TvRemote.message.value = "El celular no está en el wifi"; return }
        index = i
        val token = ++loadToken
        scope.launch {
            // Se averigua el formato del audio (y queda guardado para cuando el Chromecast lo pida).
            val audio = withContext(Dispatchers.IO) { runCatching { Repo.resolve(s.id) }.getOrNull() }
            if (token != loadToken) return@launch
            val md = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
                putString(MediaMetadata.KEY_TITLE, s.title)
                putString(MediaMetadata.KEY_ARTIST, s.artist)
                (s.art ?: s.thumb)?.let { addImage(WebImage(Uri.parse(it))) }
            }
            val info = MediaInfo.Builder("http://$ip:${p.port}/a/${s.id}")
                .setStreamType(MediaInfo.STREAM_TYPE_BUFFERED)
                .setContentType(mimeOf(audio?.url))
                .setMetadata(md)
                .apply { if (s.durationSec > 0) setStreamDuration(s.durationSec * 1000) }
                .build()
            client?.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
            publish()
        }
    }

    private fun loadStation(i: Int) {
        val st = stations?.getOrNull(i) ?: return
        stationIndex = i
        loadToken++
        val md = MediaMetadata(MediaMetadata.MEDIA_TYPE_MUSIC_TRACK).apply {
            putString(MediaMetadata.KEY_TITLE, st.name)
            putString(MediaMetadata.KEY_ARTIST, st.dial)
            st.logo?.let { addImage(WebImage(Uri.parse(it))) }
        }
        val info = MediaInfo.Builder(st.url)
            .setStreamType(MediaInfo.STREAM_TYPE_LIVE)
            .setContentType(if (".m3u8" in st.url) "application/x-mpegURL" else "audio/mpeg")
            .setMetadata(md)
            .build()
        client?.load(MediaLoadRequestData.Builder().setMediaInfo(info).setAutoplay(true).build())
        publish()
    }

    /** Lo que suena en el Chromecast, para la barrita y la pantalla de control. */
    private fun publish() {
        val c = client ?: return
        val st = c.mediaStatus
        val radio = stations?.getOrNull(stationIndex)
        val song = if (radio == null) songs.getOrNull(index) else null
        TvRemote.state.value = TvState(
            title = radio?.name ?: song?.title.orEmpty(),
            artist = radio?.dial ?: song?.artist.orEmpty(),
            image = radio?.logo ?: song?.art ?: song?.thumb,
            playing = st?.playerState == MediaStatus.PLAYER_STATE_PLAYING,
            buffering = st?.playerState == MediaStatus.PLAYER_STATE_BUFFERING || st?.playerState == MediaStatus.PLAYER_STATE_LOADING,
            station = radio != null,
            positionMs = c.approximateStreamPosition,
            durationMs = c.streamDuration.coerceAtLeast(0),
            volume = (session?.volume ?: 0.0).toFloat(),
            shuffle = false,
            next = if (radio != null) emptyList()
            else songs.drop(index + 1).take(25).mapIndexed { k, s -> TvItem(index + 1 + k, s.title, s.artist, s.thumb) },
        )
    }
}

/** Botón «Transmitir» de Google (aparece solo si hay un Chromecast en el wifi). */
@Composable
fun CastButton() {
    if (CastLink.castState.intValue == CastState.NO_DEVICES_AVAILABLE) return
    AndroidView(
        modifier = Modifier.size(40.dp),
        factory = { ctx ->
            MediaRouteButton(ContextThemeWrapper(ctx, androidx.appcompat.R.style.Theme_AppCompat_DayNight_NoActionBar)).also {
                runCatching { CastButtonFactory.setUpMediaRouteButton(ctx.applicationContext, it) }
                it.visibility = View.VISIBLE
            }
        },
    )
}
