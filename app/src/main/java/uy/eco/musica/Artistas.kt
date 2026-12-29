package uy.eco.musica

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.Cloud.long
import uy.eco.musica.Cloud.str
import uy.eco.musica.api.Song

/*
 * Pestaña Artistas: cada persona arma su lista de artistas y elige qué discos de cada uno.
 * Los discos se guardan con sus canciones (en el orden original) en Firebase, en
 * grupos/G/artistas/{usuario}_{artista}: así abren al instante y no dependen de YouTube Music.
 */

/** Un disco guardado. [kind]: album, vivo, recopilatorio, ep o single. */
data class Disco(
    val id: String,
    val title: String,
    val kind: String,
    val year: String,
    val art: String?,
    val songs: List<Song>,
) {
    val durationSec: Long get() = songs.sumOf { it.durationSec }
}

data class ArtistaGuardado(
    val id: String,
    val name: String,
    val photo: String?,
    val discos: List<Disco>,
    val updated: Long,
)

/** Un disco tal como lo muestra YouTube Music (antes de agregarlo). */
data class DiscoDisponible(val id: String, val title: String, val kind: String, val year: String, val art: String?)

object TipoDisco {
    val order = listOf("album", "vivo", "recopilatorio", "ep", "single")

    fun label(kind: String) = when (kind) {
        "vivo" -> "En vivo"
        "recopilatorio" -> "Recopilatorios"
        "ep" -> "EP"
        "single" -> "Sencillos"
        else -> "Álbumes"
    }

    fun one(kind: String) = when (kind) {
        "vivo" -> "En vivo"
        "recopilatorio" -> "Recopilatorio"
        "ep" -> "EP"
        "single" -> "Sencillo"
        else -> "Álbum"
    }

    /** Al agregar un artista vienen marcados los álbumes, los en vivo y los recopilatorios (no los sencillos ni los EP). */
    fun checkedByDefault(kind: String) = kind == "album" || kind == "vivo" || kind == "recopilatorio"

    private val live = Regex("\\b(live|en vivo|ao vivo|unplugged|in concert|en concierto|desde el|live at|live in)\\b")
    private val best = Regex(
        "(greatest hits|grandes [eé]xitos|best of|lo mejor de|the collection|colecci[oó]n|anthology|antolog[ií]a|" +
            "essential|the very best|hits|singles|[eé]xitos|grandes canciones|gold\\b|lo esencial|\\bwith the\\b|\\bstuff\\b)"
    )

    /** YouTube Music solo dice álbum / EP / sencillo; los en vivo y recopilatorios se reconocen por el nombre. */
    fun classify(type: String, title: String): String {
        if (type == "single") return "single"
        if (type == "ep") return "ep"
        val t = title.lowercase()
        if (live.containsMatchIn(t)) return "vivo"
        if (best.containsMatchIn(t)) return "recopilatorio"
        return "album"
    }
}

object ArtistasCloud {
    private val path get() = "${Cloud.groupPath}/artistas"

    fun list(user: String): List<ArtistaGuardado> {
        if (user.isBlank()) return emptyList()
        val q = JSONObject().put(
            "structuredQuery", JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "artistas")))
                .put(
                    "where", JSONObject().put(
                        "fieldFilter", JSONObject()
                            .put("field", JSONObject().put("fieldPath", "usuario"))
                            .put("op", "EQUAL")
                            .put("value", Cloud.str(user))
                    )
                )
        )
        val res = JSONArray(Cloud.http("POST", "${Cloud.API}${Cloud.groupPath}:runQuery", q.toString()))
        val out = mutableListOf<ArtistaGuardado>()
        for (i in 0 until res.length()) {
            val f = res.optJSONObject(i)?.optJSONObject("document")?.optJSONObject("fields") ?: continue
            runCatching { parse(f) }.getOrNull()?.let(out::add)
        }
        return out.sortedBy { it.name.lowercase() }
    }

    private fun parse(f: JSONObject): ArtistaGuardado {
        val arr = JSONArray(f.str("discos").ifBlank { "[]" })
        val discos = (0 until arr.length()).map { i ->
            val d = arr.getJSONObject(i)
            val s = d.optJSONArray("temas") ?: JSONArray()
            Disco(
                id = d.getString("id"),
                title = d.optString("t"),
                kind = d.optString("tipo", "album"),
                year = d.optString("anio"),
                art = d.optString("art").ifBlank { null },
                songs = (0 until s.length()).mapNotNull { songFromJson(s.getJSONObject(it)) },
            )
        }
        return ArtistaGuardado(f.str("artista"), f.str("nombre"), f.str("foto").ifBlank { null }, discos, f.long("actualizado"))
    }

    fun save(user: String, a: ArtistaGuardado) {
        val arr = JSONArray()
        a.discos.forEach { d ->
            val s = JSONArray()
            d.songs.forEach { s.put(it.toJson()) }
            arr.put(JSONObject().put("id", d.id).put("t", d.title).put("tipo", d.kind).put("anio", d.year).put("art", d.art ?: "").put("temas", s))
        }
        val fields = JSONObject()
            .put("usuario", Cloud.str(user))
            .put("artista", Cloud.str(a.id))
            .put("nombre", Cloud.str(a.name.take(120)))
            .put("foto", Cloud.str((a.photo ?: "").take(600)))
            .put("discos", Cloud.str(arr.toString()))
            .put("actualizado", Cloud.int(System.currentTimeMillis()))
        Cloud.http("PATCH", "${Cloud.API}$path/${user}_${a.id}", JSONObject().put("fields", fields).toString())
    }

    fun delete(user: String, artistId: String) {
        Cloud.http("DELETE", "${Cloud.API}$path/${user}_$artistId")
    }
}

/** Lo que pide YouTube Music (a través del motor). */
object ArtistasRepo {
    fun search(q: String): List<Triple<String, String, String?>> = MotorHost.call { m ->
        m.searchArtists(q).map { Triple(it["id"].orEmpty(), it["nombre"].orEmpty(), it["foto"]?.ifBlank { null }) }
            .filter { it.first.isNotBlank() }
    }

    fun albums(artistId: String): List<DiscoDisponible> = MotorHost.call { m ->
        m.artistAlbums(artistId).map {
            val title = it["titulo"].orEmpty()
            DiscoDisponible(it["id"].orEmpty(), title, TipoDisco.classify(it["tipo"].orEmpty(), title), it["anio"].orEmpty(), it["portada"]?.ifBlank { null })
        }.filter { it.id.isNotBlank() }
    }

    /** Las canciones de un disco, con la portada del disco en todas. */
    fun songs(d: DiscoDisponible): List<Song> = MotorHost.call { m ->
        val small = d.art?.replace(Regex("=w\\d+-h\\d+"), "=w226-h226")
        m.albumSongs(d.id).map { it.copy(thumb = small ?: it.thumb, art = d.art ?: it.art) }
    }

    /** Los motores viejos no saben de discos: hay que esperar el nuevo. */
    fun friendly(e: Throwable): String = when (e) {
        is UnsupportedOperationException, is AbstractMethodError, is NoSuchMethodError ->
            "Todavía no está listo el motor nuevo. Cerrá y abrí la app en un rato."
        else -> "No se pudo conectar con YouTube Music. Probá de nuevo."
    }
}

/** El estado de la pestaña (la lista de artistas de esta persona). */
class ArtistasState {
    var list by mutableStateOf<List<ArtistaGuardado>>(emptyList())
        private set
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var loaded = false
        private set

    /** Pedido desde «Seguir escuchando»: abrir este disco. */
    var openAlbum by mutableStateOf<String?>(null)

    suspend fun refresh() {
        loading = true
        val r = withContext(Dispatchers.IO) { runCatching { ArtistasCloud.list(Cloud.userId) } }
        loading = false
        r.onSuccess { list = it; error = null; loaded = true }
            .onFailure { error = "No se pudieron cargar tus artistas. Revisá la conexión." }
    }

    suspend fun save(a: ArtistaGuardado): Boolean {
        val r = withContext(Dispatchers.IO) { runCatching { ArtistasCloud.save(Cloud.userId, a) } }
        r.onFailure { ErrorLog.report("Guardar artista", "«${a.name}» · ${ErrorLog.describe(it)}") }
        if (r.isSuccess) list = (list.filterNot { it.id == a.id } + a).sortedBy { it.name.lowercase() }
        return r.isSuccess
    }

    suspend fun delete(a: ArtistaGuardado): Boolean {
        val r = withContext(Dispatchers.IO) { runCatching { ArtistasCloud.delete(Cloud.userId, a.id) } }
        if (r.isSuccess) list = list.filterNot { it.id == a.id }
        return r.isSuccess
    }

    fun findAlbum(id: String): Pair<ArtistaGuardado, Disco>? {
        list.forEach { a -> a.discos.firstOrNull { it.id == id }?.let { return a to it } }
        return null
    }

    companion object {
        const val PREFIX = "disco:"

        /** El disco como playlist para el reproductor (no se puede cambiar ni borrar). */
        fun asPlaylist(a: ArtistaGuardado, d: Disco) =
            Playlist(PREFIX + d.id, "${d.title} · ${a.name}", a.name, 0, d.songs, official = true)
    }
}
