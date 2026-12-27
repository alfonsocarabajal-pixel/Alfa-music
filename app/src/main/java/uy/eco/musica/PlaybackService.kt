package uy.eco.musica

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.pm.ServiceInfo
import androidx.core.app.ServiceCompat
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.source.ShuffleOrder.DefaultShuffleOrder
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.util.Util
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import android.os.Bundle
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Comando del servicio: mover un tema en la cola (posiciones en el orden en que suenan). */
internal const val CMD_MOVE = "uy.eco.musica.MOVE"
internal const val ARG_FROM = "from"
internal const val ARG_TO = "to"

/**
 * Servicio que reproduce en segundo plano. Media3 se encarga de la notificación,
 * la pantalla bloqueada, los auriculares Bluetooth y Android Auto.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private lateinit var player: ExoPlayer
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private val played = mutableSetOf<String>()
    private var presenceJob: kotlinx.coroutines.Job? = null
    private var remote: RemoteServer? = null

    companion object {
        /** La app está a la vista (ahí las dedicatorias se muestran en pantalla, no como notificación). */
        @Volatile var appVisible = false
    }

    /** Tiempo real: avisa que la app está en uso (no qué suena). */
    private fun sendPresence() {
        scope.launch(Dispatchers.IO) {
            Presences.publish(this@PlaybackService)
            // Mientras suena música, las dedicatorias nuevas llegan en menos de un minuto.
            if (!appVisible) Dedications.checkThrottled(this@PlaybackService)
        }
    }
    private var radioSeed: String? = null
    private var retriedId: String? = null
    private var lastCount = 0
    private lateinit var sessionPlayer: Player
    private val prefs by lazy { Prefs(this) }

    override fun onCreate() {
        super.onCreate()

        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15_000)
            .setReadTimeoutMs(20_000)

        // "ytm://ID" se traduce a la URL real del audio justo antes de cargarlo (streaming puro),
        // y se trae de a pedazos renovando el enlace si YouTube lo rechaza.
        val resolving = YtDataSource.Factory(http)

        player = ExoPlayer.Builder(this, AudioTap.renderers(this)) // copia del audio para los efectos
            .setMediaSourceFactory(DefaultMediaSourceFactory(this).setDataSourceFactory(resolving))
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                true // pausa si entra una llamada u otra app reproduce audio
            )
            .setHandleAudioBecomingNoisy(true) // pausa al desconectar auriculares
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
        player.addListener(listener)

        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        // Desde la notificación o los auriculares, "anterior" en una emisora en vivo
        // pasa a la emisora anterior (no hay "volver al principio" en una transmisión).
        sessionPlayer = object : ForwardingPlayer(player) {
            override fun seekToPrevious() {
                if (player.currentMediaItem?.isStation == true) player.seekToPreviousMediaItem()
                else super.seekToPrevious()
            }
        }

        session = MediaSession.Builder(this, sessionPlayer)
            .setSessionActivity(openApp)
            .setCallback(callback)
            .build()

        Access(this) // fija el usuario de este teléfono (para el tiempo real), aunque la app no esté abierta
        // En la tele: el celular la puede controlar por el wifi.
        if (Presences.isTv(this)) remote = RemoteServer(this, player) { id, name ->
            prefs.loadedId = id
            prefs.loadedName = name
        }.also { it.start() }
        restoreQueue()
        publishWidget()
    }

    // ── Widget de la pantalla de inicio ──

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (!Widget.isWidgetAction(action)) return super.onStartCommand(intent, flags, startId)
        val wasPlaying = isActive()
        runCatching { handleWidget(action!!) }
            .onFailure { ErrorLog.report("Widget", "$action · ${ErrorLog.describe(it)}") }
        // Android exige que un servicio iniciado así muestre su notificación enseguida.
        // Si no quedó nada sonando (no había qué reproducir), se cumple con un aviso que se quita al instante.
        if (!wasPlaying && !player.playWhenReady) releaseForegroundRequest()
        return START_NOT_STICKY
    }

    private fun isActive() = player.playWhenReady &&
        (player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_READY)

    private fun handleWidget(action: String) {
        session?.let { if (!isSessionAdded(it)) addSession(it) }
        if (!Access(this).activated) return
        when (action) {
            Widget.TOGGLE -> if (isActive()) player.pause() else start()
            Widget.NEXT -> {
                if (player.hasNextMediaItem()) player.seekToNextMediaItem()
                start()
            }
            Widget.PREV -> {
                sessionPlayer.seekToPrevious()
                start()
            }
            Widget.PLAYLIST -> {
                val songs = prefs.lastPlaylistSongs
                if (songs.isEmpty()) return
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.setMediaItems(songs.map { it.toMediaItem() }, 0, 0)
                prefs.loadedId = prefs.lastPlaylistId
                prefs.loadedName = prefs.lastPlaylistName
                start()
            }
            Widget.SONG -> {
                val song = prefs.lastSong ?: return
                player.repeatMode = Player.REPEAT_MODE_OFF
                player.setMediaItem(song.toMediaItem())
                prefs.loadedId = ""
                prefs.loadedName = ""
                start()
            }
            Widget.RADIO -> {
                val station = Widget.station(this)?.first ?: return
                val all = Stations.all(this)
                queueState.saveMusic(player, prefs.loadedId, prefs.loadedName)
                player.shuffleModeEnabled = false
                player.repeatMode = Player.REPEAT_MODE_ALL
                player.setMediaItems(all.map { it.toMediaItem() }, all.indexOf(station).coerceAtLeast(0), 0)
                prefs.loadedId = ""
                prefs.loadedName = ""
                start()
            }
        }
    }

    private fun start() {
        if (player.mediaItemCount == 0) return
        Util.handlePlayButtonAction(player)
    }

    private fun releaseForegroundRequest() {
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("widget", "Widget", NotificationManager.IMPORTANCE_MIN))
            val n = Notification.Builder(this, "widget")
                .setSmallIcon(R.drawable.ic_w_note)
                .setContentTitle("Alfa Music")
                .build()
            ServiceCompat.startForeground(this, 7, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
        if (player.mediaItemCount == 0) stopSelf()
    }

    /** Le cuenta al widget qué está sonando. */
    private fun publishWidget(stopping: Boolean = false) {
        runCatching {
            val item = player.currentMediaItem
            val station = item?.takeIf { it.isStation }?.let { Stations.byMediaId(this, it.mediaId) }
            val art = station?.logo ?: item?.takeIf { !it.isStation }?.toSong()?.let { it.thumb ?: it.art }
            Widget.nowPlaying(
                this,
                title = item?.mediaMetadata?.title?.toString().orEmpty(),
                subtitle = item?.mediaMetadata?.artist?.toString().orEmpty(),
                art = art,
                playing = !stopping && isActive(),
                hasQueue = item != null,
                station = item?.isStation == true,
            )
        }
    }

    private val queueState by lazy { QueueState(this) }
    private var restoring = false

    /** Recupera la última cola de este teléfono, en pausa, donde había quedado. */
    private fun restoreQueue() {
        val saved = queueState.load() ?: return
        restoring = true
        val items = saved.songs.mapNotNull { (song, radio) ->
            if (song.id.startsWith("emisora:")) Stations.byMediaId(this, song.id)?.toMediaItem()
            else song.toMediaItem(radio)
        }
        if (items.isEmpty()) {
            restoring = false
            return
        }
        val stations = items.all { it.isStation }
        player.setMediaItems(
            items,
            saved.index.coerceIn(0, items.size - 1),
            if (stations) 0 else saved.positionMs,
        )
        player.shuffleModeEnabled = saved.shuffle && !stations
        if (stations) player.repeatMode = Player.REPEAT_MODE_ALL
        lastCount = player.mediaItemCount
        // No se llama a prepare(): el audio se carga recién cuando el usuario toca Play.
        restoring = false
        saveQueue()
    }

    /**
     * Mueve un tema dentro de la cola tal como se ve (el orden en que va a sonar).
     * Con aleatorio se cambia ese orden; sin aleatorio, la lista misma.
     */
    private fun moveInPlayOrder(from: Int, to: Int) {
        val t = player.currentTimeline
        if (t.isEmpty || from == to) return
        val order = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(player.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && order.size < t.windowCount) {
            order += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
        }
        if (from !in order.indices || to !in order.indices) return
        if (!player.shuffleModeEnabled) {
            player.moveMediaItem(order[from], order[to])
            return
        }
        order.add(to, order.removeAt(from))
        lastCount = player.mediaItemCount
        player.setShuffleOrder(DefaultShuffleOrder(order.toIntArray(), System.nanoTime()))
    }

    private fun saveQueue() {
        if (restoring) return
        val songs = List(player.mediaItemCount) {
            val item = player.getMediaItemAt(it)
            item.toSong() to item.isRadio
        }
        queueState.save(
            songs = songs,
            index = player.currentMediaItemIndex.coerceAtLeast(0),
            positionMs = player.currentPosition.coerceAtLeast(0),
            shuffle = player.shuffleModeEnabled,
        )
    }

    // Al pasar por la app, Android puede quitar la URI de cada canción: la reconstruimos.
    private val callback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
            .setAvailableSessionCommands(
                MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                    .add(SessionCommand(CMD_MOVE, Bundle.EMPTY))
                    .build()
            )
            .build()

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == CMD_MOVE) {
                moveInPlayOrder(args.getInt(ARG_FROM), args.getInt(ARG_TO))
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return super.onCustomCommand(session, controller, customCommand, args)
        }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(
            mediaItems.map {
                Stations.byMediaId(this@PlaybackService, it.mediaId)?.toMediaItem()
                    ?: it.buildUpon().setUri("$SCHEME://${it.mediaId}").build()
            }.toMutableList()
        )
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!restoring) publishWidget()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            if (restoring) return
            retriedId = null // cada canción o emisora nueva tiene su propio reintento
            mediaItem?.let { played += it.mediaId }
            // La última emisora que sonó queda como la radio del widget.
            mediaItem?.takeIf { it.isStation }?.let { Stations.byMediaId(this@PlaybackService, it.mediaId) }
                ?.let { prefs.lastStation = it.id }
            extendRadio()
            saveQueue()
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (!isPlaying) saveQueue() // guarda la posición al pausar
            // Tiempo real: mientras suena, avisa cada minuto que la app está en uso.
            presenceJob?.cancel()
            if (isPlaying) presenceJob = scope.launch {
                while (true) {
                    sendPresence()
                    kotlinx.coroutines.delay(60_000)
                }
            }
        }

        override fun onPlaybackStateChanged(state: Int) {
            if (state == Player.STATE_ENDED) extendRadio()
        }

        override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
            if (restoring) return
            if (shuffleModeEnabled) reshuffle(keepPlayed = false)
            extendRadio()
            saveQueue()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            // Se agregaron canciones (radio o "+"): se reparten entre las que faltan sonar,
            // nunca antes de la actual, para que no se salteen.
            if (restoring) return
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED &&
                player.mediaItemCount > lastCount
            ) {
                reshuffle(keepPlayed = true)
            }
            lastCount = player.mediaItemCount
            if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) saveQueue()
        }

        // La radio dice qué tema suena (ICY en las transmisiones comunes, ID3 en las HLS):
        // se pone como «artista» de la emisora, así se ve en la app, la notificación y el reloj.
        override fun onMetadata(metadata: androidx.media3.common.Metadata) {
            val item = player.currentMediaItem ?: return
            if (!item.isStation) return
            var title: String? = null
            var artist: String? = null
            var icy: String? = null
            for (i in 0 until metadata.length()) {
                when (val e = metadata.get(i)) {
                    is androidx.media3.extractor.metadata.icy.IcyInfo -> icy = e.title
                    is androidx.media3.extractor.metadata.id3.TextInformationFrame -> when (e.id) {
                        "TIT2" -> title = e.values.firstOrNull()
                        "TPE1" -> artist = e.values.firstOrNull()
                    }
                }
            }
            val raw = icy ?: listOfNotNull(artist, title).filter { it.isNotBlank() }.joinToString(" - ").ifBlank { null }
            val station = Stations.byMediaId(this@PlaybackService, item.mediaId) ?: return
            val text = cleanOnAir(raw, station.name)
            if (text == item.onAir) return
            val extras = android.os.Bundle(item.mediaMetadata.extras ?: android.os.Bundle.EMPTY).apply { putString(EXTRA_ONAIR, text) }
            val updated = item.buildUpon().setMediaMetadata(
                item.mediaMetadata.buildUpon()
                    .setArtist(text?.let { "🎵 $it" } ?: "${station.dial} · En vivo")
                    .setExtras(extras)
                    .build()
            ).build()
            // Mismo audio, solo cambian los datos: el reproductor no corta la transmisión.
            player.replaceMediaItem(player.currentMediaItemIndex, updated)
        }

        override fun onPlayerError(error: PlaybackException) {
            val item = player.currentMediaItem ?: return
            val id = item.mediaId
            val title = item.mediaMetadata.title?.toString().orEmpty()
            val station = item.isStation
            val detail = ErrorLog.describe(error.cause ?: error)
            val at = player.currentPosition.coerceAtLeast(0) / 1000
            fun report(what: String) = ErrorLog.report(
                if (station) "Reproducir radio" else "Reproducir",
                "«$title» ($id) · ${error.errorCodeName} · a los ${at / 60}:${"%02d".format(at % 60)} · $what · $detail",
            )
            Repo.invalidate(id)
            // Sin internet no se saltea nada: se queda en pausa hasta que el usuario reintente.
            if (error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
                error.errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
            ) {
                retriedId = null
                return
            }
            // Video borrado o bloqueado en el país: reintentar no sirve, se pasa al siguiente.
            val unavailable = !station && (
                "ContentNotAvailable" in detail || "UNPLAYABLE" in detail || "not available" in detail)
            if (unavailable) {
                report("no disponible, salteada")
                skip()
                return
            }
            if (retriedId != id) {
                // Primer fallo: se pide un enlace nuevo y se reintenta desde el mismo punto.
                // No se anota: casi siempre se arregla solo. Una emisora se reintenta igual.
                retriedId = id
                player.prepare()
                player.play()
                return
            }
            if (station) {
                // La emisora sigue sin responder: queda en pausa (con ⏮ ⏭ se pasa a otra).
                report("sin respuesta")
                return
            }
            report("falló dos veces, salteada")
            skip()
        }

        private fun skip() {
            if (!player.hasNextMediaItem()) return
            player.seekToNextMediaItem()
            player.prepare()
            player.play()
        }
    }

    /**
     * Arma el orden aleatorio: la canción actual primero y el resto mezclado.
     * Con [keepPlayed], las que ya sonaron quedan antes (para el botón "anterior").
     */
    private fun reshuffle(keepPlayed: Boolean) {
        if (!player.shuffleModeEnabled) return
        val count = player.mediaItemCount
        if (count == 0) return
        val current = player.currentMediaItemIndex.coerceIn(0, count - 1)
        val prefix = mutableListOf<Int>()
        if (keepPlayed) {
            val t = player.currentTimeline
            var i = t.getFirstWindowIndex(true)
            while (i != C.INDEX_UNSET && i != current && prefix.size < count) {
                if (player.getMediaItemAt(i).mediaId in played) prefix += i
                i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, true)
            }
        }
        val rest = (0 until count).filter { it != current && it !in prefix }.shuffled()
        lastCount = count // evita que el cambio de orden vuelva a disparar esto
        player.setShuffleOrder(
            DefaultShuffleOrder((prefix + current + rest).toIntArray(), System.nanoTime())
        )
    }

    /** Cuántas canciones quedan por sonar después de la actual (máximo 2, no hace falta más). */
    private fun remaining(): Int {
        val t = player.currentTimeline
        if (t.isEmpty) return 0
        var n = 0
        var i = player.currentMediaItemIndex
        while (n < 2) {
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, player.shuffleModeEnabled)
            if (i == C.INDEX_UNSET) break
            n++
        }
        return n
    }

    /** Radio automática: cuando quedan menos de 2 canciones por sonar, agrega relacionadas. */
    private fun extendRadio() {
        if (player.mediaItemCount == 0) return
        if (remaining() >= 2) return
        // En karaoke no se agregan canciones automáticas: suena solo lo que se eligió.
        if (player.currentMediaItem?.karaokeQuery != null) return
        // Con emisoras de radio en vivo tampoco.
        if (player.currentMediaItem?.isStation == true) return
        val seed = player.currentMediaItem?.mediaId ?: return
        if (seed == radioSeed) return
        radioSeed = seed

        scope.launch {
            val songs = withContext(Dispatchers.IO) { Repo.related(seed) }
            val inQueue = (0 until player.mediaItemCount)
                .map { player.getMediaItemAt(it).mediaId }.toSet()
            val fresh = songs
                .filter { it.id !in inQueue && it.id !in played }
                .take(8)
            if (fresh.isEmpty()) return@launch

            val wasEnded = player.playbackState == Player.STATE_ENDED
            player.addMediaItems(fresh.map { it.toMediaItem(radio = true) })
            if (wasEnded) {
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            }
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        saveQueue()
        // Si se cierra la app desde recientes sin estar sonando, se detiene el servicio.
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        remote?.stop()
        saveQueue()
        publishWidget(stopping = true)
        scope.cancel()
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }
}
