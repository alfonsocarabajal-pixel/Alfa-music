package uy.eco.musica

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import android.os.Bundle

/** Un elemento de la cola: [index] es su posición real en el reproductor. */
data class QueueEntry(val index: Int, val item: MediaItem)

/** Estado del reproductor visible para la interfaz. Refleja lo que hace el servicio. */
class PlayerUi(val prefs: Prefs) {
    private val queueState = QueueState(prefs.appContext)

    /** La música de streaming que quedó en pausa al poner una radio (null = no hay). */
    var pausedMusic by mutableStateOf(queueState.loadMusic())
        private set

    /** Se empezó a escuchar otra música: lo guardado de antes ya no sirve. */
    private fun forgetPausedMusic() {
        if (pausedMusic != null) { queueState.clearMusic(); pausedMusic = null }
    }

    /** Deja un tema esperando en la música en pausa (sigue la radio; suena al volver a la música). */
    fun enqueueAfterRadio(song: Song) {
        val m = pausedMusic
        val updated = if (m == null) QueueState.Saved(listOf(song to false), 0, 0, false)
        else {
            val list = m.songs.toMutableList()
            list.add((m.index + 1).coerceAtMost(list.size), song to false)
            QueueState.Saved(list, m.index, m.positionMs, m.shuffle, "", "") // ya no es la playlist tal cual
        }
        queueState.saveMusic(updated)
        pausedMusic = updated
    }

    /** Vuelve a lo que se estaba escuchando antes de la radio (desde [start], o donde había quedado). */
    fun resumeMusic(start: Int? = null) {
        val m = pausedMusic ?: return
        if (TvRemote.active) {
            TvRemote.playSongs(m.songs.map { it.first }, (start ?: m.index).coerceIn(0, m.songs.size - 1), playlistId = m.playlistId, playlistName = m.playlistName)
            return
        }
        val c = controller ?: return
        val items = m.songs.map { (song, radio) -> song.toMediaItem(radio) }
        if (items.isEmpty()) return
        c.shuffleModeEnabled = false
        c.repeatMode = Player.REPEAT_MODE_OFF
        val i = (start ?: m.index).coerceIn(0, items.size - 1)
        c.setMediaItems(items, i, if (start == null) m.positionMs else 0)
        if (m.shuffle) c.shuffleModeEnabled = true
        c.prepare()
        c.play()
        loadedId = m.playlistId
        loadedName = m.playlistName
        prefs.loadedId = loadedId
        prefs.loadedName = loadedName
        forgetPausedMusic()
    }

    var controller by mutableStateOf<MediaController?>(null)
        private set

    /** Playlist compartida cargada en la cola (nombre vacío = ninguna). */
    var loadedName by mutableStateOf(prefs.loadedName)
        private set
    var loadedId by mutableStateOf(prefs.loadedId)
        private set

    fun markLoaded(p: Playlist?) {
        loadedId = p?.id.orEmpty()
        loadedName = p?.name.orEmpty()
        prefs.loadedId = loadedId
        prefs.loadedName = loadedName
        prefs.loadedAuthor = p?.author.orEmpty()
        if (p != null && p.songs.isNotEmpty()) prefs.setLastPlaylist(p)
    }

    /** Se llama cuando la playlist cargada se guardó, renombró o borró. */
    fun onPlaylistChanged(p: Playlist?, deletedId: String? = null) {
        if (p != null && p.id == loadedId) markLoaded(p)
        if (deletedId != null && deletedId == loadedId) markLoaded(null)
        // La copia que usa el widget también se mantiene al día.
        if (p != null && p.id == prefs.lastPlaylistId && p.id != loadedId) prefs.setLastPlaylist(p)
        if (deletedId != null && deletedId == prefs.lastPlaylistId) prefs.setLastPlaylist(null)
    }

    /** Reproduce una playlist completa desde [start], opcionalmente en orden aleatorio. */
    fun playPlaylist(p: Playlist, start: Int = 0, shuffled: Boolean = false) {
        if (p.songs.isEmpty()) return
        if (TvRemote.active) {
            TvRemote.playSongs(p.songs, if (shuffled) p.songs.indices.random() else start.coerceIn(0, p.songs.size - 1), shuffled, p.id, p.name)
            Recientes.playlist(prefs.appContext, p)
            return
        }
        val c = controller ?: return
        val first = if (shuffled) p.songs.indices.random() else start.coerceIn(0, p.songs.size - 1)
        c.shuffleModeEnabled = false
        c.repeatMode = Player.REPEAT_MODE_OFF
        c.setMediaItems(p.songs.map { it.toMediaItem() }, first, 0)
        if (shuffled) c.shuffleModeEnabled = true
        c.prepare()
        c.play()
        markLoaded(p)
        Recientes.playlist(prefs.appContext, p)
        forgetPausedMusic()
    }

    /**
     * Las canciones a guardar en una playlist: toda la cola en su orden original,
     * menos las sugerencias de la radio que todavía no sonaron.
     */
    fun songsToSave(): List<Song> {
        val c = controller ?: return emptyList()
        if (stationsMode) return emptyList() // las emisoras de radio no se guardan en playlists
        // Si se está escuchando una playlist del grupo, las sugerencias de la radio
        // NUNCA se guardan en ella (aunque ya hayan sonado).
        if (loadedId.isNotBlank()) {
            return (0 until c.mediaItemCount)
                .map { c.getMediaItemAt(it) }
                .filterNot { it.isRadio }
                .map { it.toSong() }
        }
        // Cola armada a mano: se guardan las sugerencias que ya sonaron, no las que faltan.
        val upcoming = queue.dropWhile { it.index != c.currentMediaItemIndex }.drop(1)
            .map { it.index }.toSet()
        return (0 until c.mediaItemCount)
            .map { it to c.getMediaItemAt(it) }
            .filterNot { (i, item) -> item.isRadio && i in upcoming }
            .map { (_, item) -> item.toSong() }
    }
    var current by mutableStateOf<MediaItem?>(null)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(false)
        private set
    /** La cola en el orden en que va a sonar (respeta el modo aleatorio). */
    var queue by mutableStateOf<List<QueueEntry>>(emptyList())
        private set
    var index by mutableIntStateOf(-1)
        private set
    var shuffle by mutableStateOf(false)
        private set
    /** ¿Están sonando emisoras de radio (pestaña Radios)? */
    var stationsMode by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    fun attach(c: MediaController) {
        // El widget puede haber cambiado la playlist cargada mientras la app estaba cerrada.
        loadedId = prefs.loadedId
        loadedName = prefs.loadedName
        controller = c
        c.addListener(listener)
        refresh()
    }

    fun detach() {
        controller?.removeListener(listener)
        controller = null
    }

    private fun refresh() {
        val c = controller ?: return
        current = c.currentMediaItem
        isPlaying = c.isPlaying
        buffering = c.playbackState == Player.STATE_BUFFERING
        index = c.currentMediaItemIndex
        shuffle = c.shuffleModeEnabled
        stationsMode = c.currentMediaItem?.isStation == true
        queue = playOrder(c).map { QueueEntry(it, c.getMediaItemAt(it)) }
    }

    private fun playOrder(c: Player): List<Int> {
        val t = c.currentTimeline
        if (t.isEmpty) return emptyList()
        val order = ArrayList<Int>(t.windowCount)
        var i = t.getFirstWindowIndex(c.shuffleModeEnabled)
        while (i != C.INDEX_UNSET && order.size < t.windowCount) {
            order += i
            i = t.getNextWindowIndex(i, Player.REPEAT_MODE_OFF, c.shuffleModeEnabled)
        }
        // Por seguridad, si el orden vino incompleto, se agregan los que falten.
        if (order.size < t.windowCount) {
            (0 until t.windowCount).filterNot { it in order }.forEach { order += it }
        }
        return order
    }

    fun toggleShuffle() {
        controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
    }

    /** Toca una canción: suena ya y la radio arma el resto de la cola. */
    fun playNow(song: Song) {
        if (TvRemote.active) { TvRemote.playSongs(listOf(song), 0); return } // conectado a la tele: suena allá
        controller?.run {
            repeatMode = Player.REPEAT_MODE_OFF
            setMediaItem(song.toMediaItem())
            prepare()
            play()
        }
        prefs.lastSong = song
        markLoaded(null) // la cola nueva ya no es la playlist que estaba cargada
        forgetPausedMusic()
    }

    /** Karaoke: suena solo esa versión (sin radio automática). */
    fun playKaraoke(song: Song, query: String) {
        controller?.run {
            repeatMode = Player.REPEAT_MODE_OFF
            setMediaItem(song.toMediaItem(karaokeQuery = query))
            prepare()
            play()
        }
        markLoaded(null)
    }

    /** Karaoke: la suma al final de la cola. */
    fun enqueueKaraoke(song: Song, query: String) {
        val c = controller ?: return
        if (c.mediaItemCount == 0 || stationsMode) playKaraoke(song, query)
        else c.addMediaItem(song.toMediaItem(karaokeQuery = query))
    }

    /** "+": la agrega después de lo que ya agregaste vos, antes de las sugerencias de la radio. */
    fun enqueue(song: Song) {
        if (TvRemote.active) { TvRemote.enqueue(song); return }
        val c = controller ?: return
        // Si suenan emisoras de radio, la canción reemplaza la lista de emisoras.
        if (c.mediaItemCount == 0 || stationsMode) {
            playNow(song)
            return
        }
        val firstRadio = (c.currentMediaItemIndex + 1 until c.mediaItemCount).firstOrNull {
            c.getMediaItemAt(it).mediaMetadata.extras?.getBoolean(EXTRA_RADIO) == true
        }
        if (firstRadio != null) c.addMediaItem(firstRadio, song.toMediaItem())
        else c.addMediaItem(song.toMediaItem())
    }

    fun toggle() {
        controller?.run {
            if (isPlaying) pause()
            else {
                if (playbackState == Player.STATE_IDLE) prepare()
                play()
            }
        }
    }

    /**
     * Radios: suenan todas las emisoras de la lista, empezando por [index].
     * ⏮ ⏭ pasan de una emisora a otra y al llegar al final vuelve a la primera.
     */
    fun playStations(stations: List<Station>, index: Int) {
        if (stations.isEmpty()) return
        if (TvRemote.active) {
            TvRemote.playStations(stations, index)
            Recientes.radio(prefs.appContext, stations[index.coerceIn(0, stations.size - 1)])
            return
        }
        val c = controller ?: return
        // Lo que sonaba en streaming queda guardado: la pestaña Música lo sigue mostrando.
        if (!stationsMode) {
            queueState.saveMusic(c, loadedId, loadedName)
            pausedMusic = queueState.loadMusic()
        }
        c.shuffleModeEnabled = false
        c.repeatMode = Player.REPEAT_MODE_ALL
        c.setMediaItems(stations.map { it.toMediaItem() }, index.coerceIn(0, stations.size - 1), 0)
        c.prepare()
        c.play()
        markLoaded(null)
        Recientes.radio(prefs.appContext, stations[index.coerceIn(0, stations.size - 1)])
    }

    fun next() = controller?.seekToNextMediaItem()
    fun previous() = controller?.run {
        // En vivo no hay "volver al principio": siempre va a la emisora anterior.
        if (currentMediaItem?.isStation == true) seekToPreviousMediaItem() else seekToPrevious()
    }

    fun playAt(i: Int) {
        // Conectado a la tele: le manda la cola tal como se ve, empezando por ese tema.
        if (TvRemote.active) {
            val start = queue.indexOfFirst { it.index == i }.coerceAtLeast(0)
            if (queue.none { it.item.isStation }) TvRemote.playSongs(queue.map { it.item.toSong() }, start, playlistId = loadedId, playlistName = loadedName)
            return
        }
        controller?.run {
            seekTo(i, 0)
            play()
        }
    }

    fun remove(i: Int) = controller?.removeMediaItem(i)

    /** Mueve un tema de la cola: [from] y [to] son posiciones tal como se ve la cola. */
    fun move(from: Int, to: Int) {
        val c = controller ?: return
        if (from == to) return
        // Se muestra el nuevo orden enseguida; el servicio lo confirma al actualizar.
        queue = queue.toMutableList().apply { add(to, removeAt(from)) }
        c.sendCustomCommand(
            SessionCommand(CMD_MOVE, Bundle.EMPTY),
            Bundle().apply { putInt(ARG_FROM, from); putInt(ARG_TO, to) },
        )
    }
}
