package uy.eco.musica

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Una playlist compartida por el grupo. [id] vacío = todavía no se guardó. */
data class Playlist(
    val id: String,
    val name: String,
    val author: String,
    val updated: Long,
    val songs: List<Song>,
    /** Usuario dueño (vacío en las de Alfa Music). */
    val owner: String = "",
    /** Quiénes la ven en su lista (incluye al dueño). */
    val members: List<String> = emptyList(),
    /** Quiénes la pueden modificar (incluye al dueño). */
    val editors: List<String> = emptyList(),
    /** Las de Alfa Music: las ven todos y no se modifican desde la app. */
    val official: Boolean = false,
) {
    fun canEdit(user: String, admin: Boolean = false) = !official && (admin || user in editors || owner == user)
    fun isOwner(user: String, admin: Boolean = false) = !official && (admin || owner == user)
    val shared: Boolean get() = members.size > 1
}

/** Formato compacto para guardar canciones en el teléfono. */
fun Song.toJson(): JSONObject = JSONObject()
    .put("id", id)
    .put("t", title)
    .put("a", artist)
    .put("d", durationSec)
    .put("th", thumb ?: "")
    .put("art", art ?: "")

fun songFromJson(o: JSONObject): Song? {
    val id = o.optString("id").takeIf { it.length == 11 } ?: return null
    return Song(
        id = id,
        title = o.optString("t"),
        artist = o.optString("a"),
        durationSec = o.optLong("d"),
        thumb = o.optString("th").ifBlank { null },
        art = o.optString("art").ifBlank { null },
    )
}

/** Preferencias simples guardadas en el teléfono. */
class Prefs(context: Context) {
    private val app = context.applicationContext
    private val sp = app.getSharedPreferences("alfa", Context.MODE_PRIVATE)
    internal val appContext: Context get() = app

    // ── Lo último que se escuchó (para los accesos del widget) ──

    val lastPlaylistId: String get() = sp.getString("ult_pl_id", "").orEmpty()
    val lastPlaylistName: String get() = sp.getString("ult_pl_nombre", "").orEmpty()

    /** Copia de las canciones de la última playlist, para que el widget la reproduzca sin internet de por medio. */
    val lastPlaylistSongs: List<Song>
        get() = runCatching {
            val arr = JSONArray(sp.getString("ult_pl_canciones", null) ?: return emptyList())
            (0 until arr.length()).mapNotNull { songFromJson(arr.getJSONObject(it)) }
        }.getOrDefault(emptyList())

    fun setLastPlaylist(p: Playlist?) {
        val e = sp.edit()
        if (p == null || p.songs.isEmpty()) e.remove("ult_pl_id").remove("ult_pl_nombre").remove("ult_pl_canciones")
        else {
            val arr = JSONArray()
            p.songs.forEach { arr.put(it.toJson()) }
            e.putString("ult_pl_id", p.id).putString("ult_pl_nombre", p.name).putString("ult_pl_canciones", arr.toString())
        }
        e.apply()
        Widget.refresh(app)
    }

    /** El último tema que elegiste vos (desde Buscar). */
    var lastSong: Song?
        get() = sp.getString("ult_tema", null)?.let { runCatching { songFromJson(JSONObject(it)) }.getOrNull() }
        set(v) {
            sp.edit().putString("ult_tema", v?.toJson()?.toString()).apply()
            Widget.refresh(app)
        }

    /** La última emisora que sonó (su id, sin el prefijo). */
    var lastStation: String
        get() = sp.getString("ult_radio", "").orEmpty()
        set(v) {
            if (v == lastStation) return
            sp.edit().putString("ult_radio", v).apply()
            Widget.refresh(app)
        }

    /** Nombre con el que firmás las playlists. */
    var author: String
        get() = sp.getString("autor", "").orEmpty()
        set(v) = sp.edit().putString("autor", v.trim()).apply()

    /** La playlist compartida que está cargada en la cola (para poder actualizarla). */
    var loadedId: String
        get() = sp.getString("pl_id", "").orEmpty()
        set(v) = sp.edit().putString("pl_id", v).apply()

    var loadedName: String
        get() = sp.getString("pl_nombre", "").orEmpty()
        set(v) = sp.edit().putString("pl_nombre", v).apply()

    var loadedAuthor: String
        get() = sp.getString("pl_autor", "").orEmpty()
        set(v) = sp.edit().putString("pl_autor", v).apply()
}

/** La última cola de este teléfono, para recuperarla al abrir la app. */
class QueueState(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("cola", Context.MODE_PRIVATE)

    class Saved(
        val songs: List<Pair<Song, Boolean>>, val index: Int, val positionMs: Long, val shuffle: Boolean,
        val playlistId: String = "", val playlistName: String = "",
    )

    /**
     * Lo que se estaba escuchando en streaming justo antes de poner una radio: se guarda aparte
     * para que la pestaña Música lo siga mostrando y se pueda volver a eso.
     */
    fun saveMusic(player: androidx.media3.common.Player, playlistId: String, playlistName: String) {
        if (player.mediaItemCount == 0 || player.currentMediaItem?.isStation == true) return
        val arr = JSONArray()
        for (i in 0 until player.mediaItemCount) {
            val item = player.getMediaItemAt(i)
            arr.put(item.toSong().toJson().put("r", item.isRadio))
        }
        val o = JSONObject()
            .put("canciones", arr)
            .put("i", player.currentMediaItemIndex.coerceAtLeast(0))
            .put("pos", player.currentPosition.coerceAtLeast(0))
            .put("aleatorio", player.shuffleModeEnabled)
            .put("pl_id", playlistId)
            .put("pl_nombre", playlistName)
        sp.edit().putString("musica", o.toString()).apply()
    }

    fun loadMusic(): Saved? = parse(sp.getString("musica", null))

    fun saveMusic(m: Saved) {
        val arr = JSONArray()
        m.songs.forEach { (s, radio) -> arr.put(s.toJson().put("r", radio)) }
        val o = JSONObject().put("canciones", arr).put("i", m.index).put("pos", m.positionMs)
            .put("aleatorio", m.shuffle).put("pl_id", m.playlistId).put("pl_nombre", m.playlistName)
        sp.edit().putString("musica", o.toString()).apply()
    }

    fun clearMusic() = sp.edit().remove("musica").apply()

    fun save(songs: List<Pair<Song, Boolean>>, index: Int, positionMs: Long, shuffle: Boolean) {
        val arr = JSONArray()
        songs.forEach { (s, radio) -> arr.put(s.toJson().put("r", radio)) }
        val o = JSONObject()
            .put("canciones", arr)
            .put("i", index)
            .put("pos", positionMs)
            .put("aleatorio", shuffle)
        sp.edit().putString("estado", o.toString()).apply()
    }

    fun load(): Saved? = parse(sp.getString("estado", null))

    private fun parse(text: String?): Saved? = runCatching {
        val o = JSONObject(text ?: return null)
        val arr = o.getJSONArray("canciones")
        val songs = (0 until arr.length()).mapNotNull { i ->
            val j = arr.getJSONObject(i)
            // Las emisoras de radio también se recuperan (su id empieza con "emisora:").
            (songFromJson(j) ?: j.optString("id").takeIf { it.startsWith("emisora:") }
                ?.let { Song(it, j.optString("t"), j.optString("a"), 0, null, null) })
                ?.let { it to j.optBoolean("r") }
        }
        if (songs.isEmpty()) return null
        Saved(
            songs = songs,
            index = o.optInt("i").coerceIn(0, songs.size - 1),
            positionMs = o.optLong("pos").coerceAtLeast(0),
            shuffle = o.optBoolean("aleatorio"),
            playlistId = o.optString("pl_id"),
            playlistName = o.optString("pl_nombre"),
        )
    }.getOrNull()
}
