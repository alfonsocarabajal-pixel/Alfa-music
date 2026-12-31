package uy.eco.musica.pc

import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.api.Song
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.util.prefs.Preferences

/** Error HTTP del servidor (404 = no existe, 403 = sin permiso). */
class HttpError(val code: Int, val detail: String = "") :
    IOException("Error $code del servidor" + if (detail.isNotBlank()) " ($detail)" else "")

/** Una playlist (la misma estructura que en el celular). */
data class Playlist(
    val id: String,
    val name: String,
    val author: String,
    val updated: Long,
    val songs: List<Song>,
    val owner: String = "",
    val members: List<String> = emptyList(),
    val editors: List<String> = emptyList(),
    val official: Boolean = false,
)

/** Lo que se guarda en la compu (en el registro de Windows, por usuario). */
object Store {
    private val p: Preferences = Preferences.userRoot().node("uy/eco/musica/pc")
    // Windows guarda cada valor con un máximo de 8192 letras: lo más largo (la cola) va en pedazos.
    private const val PIECE = 8000
    private const val PIECES = "\u0001pedazos:"

    fun get(key: String, def: String = ""): String {
        val v = p.get(key, null) ?: return def
        if (!v.startsWith(PIECES)) return v
        val n = v.removePrefix(PIECES).toIntOrNull() ?: return def
        return (1..n).joinToString("") { p.get("$key#$it", "") }
    }

    @Synchronized fun put(key: String, value: String) {
        runCatching {
            dropPieces(key)
            if (value.length <= PIECE) p.put(key, value)
            else {
                val parts = value.chunked(PIECE)
                parts.forEachIndexed { i, part -> p.put("$key#${i + 1}", part) }
                p.put(key, PIECES + parts.size)
            }
            p.flush()
        }
    }

    @Synchronized fun remove(key: String) { runCatching { dropPieces(key); p.remove(key); p.flush() } }

    private fun dropPieces(key: String) {
        val v = p.get(key, null) ?: return
        if (v.startsWith(PIECES)) (1..(v.removePrefix(PIECES).toIntOrNull() ?: 0)).forEach { p.remove("$key#$it") }
    }
    fun clear() { runCatching { p.clear(); p.flush() } }
}

/**
 * Firebase Firestore por su API REST, igual que la app del celular.
 * Todas las funciones bloquean: llamarlas fuera del hilo de la interfaz.
 */
object Nube {
    private const val API = "https://firestore.googleapis.com/v1/"
    val enabled: Boolean get() = Config.FS_PROJECT.isNotBlank() && Config.FS_GROUP.isNotBlank()
    val docsRoot get() = "projects/${Config.FS_PROJECT}/databases/(default)/documents"
    val groupPath get() = "$docsRoot/grupos/${Config.FS_GROUP}"

    @Volatile var userId: String = ""

    // ---- Playlists ----

    fun listMine(): List<Playlist> {
        if (userId.isBlank()) return emptyList()
        val q = JSONObject().put(
            "structuredQuery", JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "listas")))
                .put("where", JSONObject().put("fieldFilter", JSONObject()
                    .put("field", JSONObject().put("fieldPath", "participantes"))
                    .put("op", "ARRAY_CONTAINS")
                    .put("value", str(userId))))
        )
        val res = JSONArray(http("POST", "$API$groupPath:runQuery", q.toString()))
        return (0 until res.length()).mapNotNull { res.optJSONObject(it)?.optJSONObject("document")?.let(::parse) }
            .sortedByDescending { it.updated }
    }

    fun listOfficial(): List<Playlist> = listCollection("$groupPath/oficiales").map { it.copy(official = true) }
        .sortedBy { it.name.lowercase() }

    private fun listCollection(path: String): List<Playlist> {
        val out = mutableListOf<Playlist>()
        var token: String? = null
        do {
            val url = "$API$path?pageSize=300" + (token?.let { "&pageToken=" + URLEncoder.encode(it, "UTF-8") } ?: "")
            val res = try { JSONObject(http("GET", url)) } catch (e: HttpError) { if (e.code == 404) return out else throw e }
            res.optJSONArray("documents")?.let { d -> for (i in 0 until d.length()) parse(d.getJSONObject(i))?.let(out::add) }
            token = res.optString("nextPageToken").ifBlank { null }
        } while (token != null)
        return out
    }

    /** Guarda la playlist (la crea si no tiene id). */
    fun save(p: Playlist): Playlist {
        val owner = p.owner.ifBlank { userId }
        val saved = p.copy(
            id = p.id.ifBlank { newId() },
            owner = owner,
            members = (p.members + owner).distinct(),
            editors = (p.editors + owner).distinct(),
            updated = System.currentTimeMillis(),
        )
        http("PATCH", "$API$groupPath/listas/${saved.id}", JSONObject().put("fields", fields(saved)).toString())
        return saved
    }

    fun parse(doc: JSONObject): Playlist? {
        val id = doc.optString("name").substringAfterLast('/').ifBlank { return null }
        val f = doc.optJSONObject("fields") ?: return null
        val values = f.optJSONObject("canciones")?.optJSONObject("arrayValue")?.optJSONArray("values")
        val songs = buildList {
            if (values != null) for (i in 0 until values.length()) {
                val s = values.optJSONObject(i)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: continue
                val sid = s.str("id").takeIf { it.length == 11 } ?: continue
                add(Song(sid, s.str("t"), s.str("a"), s.long("d"), s.str("th").ifBlank { null }, s.str("art").ifBlank { null }))
            }
        }
        return Playlist(
            id = id, name = f.str("nombre").ifBlank { "Sin nombre" }, author = f.str("autor"),
            updated = f.long("actualizada"), songs = songs, owner = f.str("duenio"),
            members = f.strList("participantes"), editors = f.strList("editores"),
        )
    }

    private fun fields(p: Playlist): JSONObject {
        val songs = JSONArray()
        p.songs.forEach { s ->
            songs.put(JSONObject().put("mapValue", JSONObject().put("fields", JSONObject()
                .put("id", str(s.id)).put("t", str(s.title)).put("a", str(s.artist))
                .put("d", int(s.durationSec)).put("th", str(s.thumb.orEmpty())).put("art", str(s.art.orEmpty())))))
        }
        return JSONObject()
            .put("nombre", str(p.name)).put("autor", str(p.author)).put("actualizada", int(p.updated))
            .put("canciones", JSONObject().put("arrayValue", JSONObject().put("values", songs)))
            .put("duenio", str(p.owner)).put("participantes", strArray(p.members)).put("editores", strArray(p.editors))
    }

    // ---- Personas, compartir y borrar ----

    data class Person(val id: String, val name: String, val active: Boolean)

    /** Las personas que usan la app. */
    fun users(): List<Person> {
        val res = try { JSONObject(http("GET", "$API$groupPath/usuarios?pageSize=300")) } catch (e: HttpError) {
            if (e.code == 404) return emptyList() else throw e
        }
        val docs = res.optJSONArray("documents") ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            val f = d.optJSONObject("fields") ?: return@mapNotNull null
            Person(d.optString("name").substringAfterLast('/'), f.str("nombre").ifBlank { "Sin nombre" },
                f.optJSONObject("activo")?.optBoolean("booleanValue") != false)
        }.sortedBy { it.name.lowercase() }
    }

    fun get(id: String): Playlist? = try { parse(JSONObject(http("GET", "$API$groupPath/listas/$id"))) } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

    /** Comparte (o deja de compartir) una playlist: quién la ve y quién puede cambiarla. */
    fun setAccess(id: String, members: List<String>, editors: List<String>) {
        commit(JSONObject()
            .put("update", JSONObject().put("name", "$groupPath/listas/$id").put("fields", JSONObject()
                .put("participantes", strArray(members)).put("editores", strArray(editors))))
            .put("updateMask", mask("participantes", "editores"))
            .put("currentDocument", JSONObject().put("exists", true)))
    }

    fun delete(id: String) = commit(JSONObject().put("delete", "$groupPath/listas/$id"))

    // ---- Dedicatorias ----

    data class Dedication(val id: String, val fromName: String, val song: Song, val text: String, val created: Long, val to: String = "")

    fun dedicate(to: String, song: Song, text: String, fromName: String) {
        val now = System.currentTimeMillis()
        val cancion = JSONObject().put("mapValue", JSONObject().put("fields", JSONObject()
            .put("id", str(song.id)).put("t", str(song.title.take(150))).put("a", str(song.artist.take(100)))
            .put("d", int(song.durationSec)).put("th", str(song.thumb.orEmpty())).put("art", str(song.art.orEmpty()))))
        commit(JSONObject()
            .put("update", JSONObject().put("name", "$groupPath/dedicatorias/${newId()}").put("fields", JSONObject()
                .put("de", str(userId)).put("deNombre", str(fromName.ifBlank { "Alguien" }.take(40)))
                .put("para", str(to)).put("cancion", cancion).put("texto", str(text.trim().take(140)))
                .put("creada", int(now))))
            .put("currentDocument", JSONObject().put("exists", false)))
    }

    /** Las que me dedicaron en el último mes, la más nueva primero. */
    fun dedicationsForMe(): List<Dedication> = dedications("para")

    /** Las que dedicué yo en el último mes. */
    fun dedicationsByMe(): List<Dedication> = dedications("de")

    private fun dedications(field: String): List<Dedication> {
        if (userId.isBlank()) return emptyList()
        val q = JSONObject().put("structuredQuery", JSONObject()
            .put("from", JSONArray().put(JSONObject().put("collectionId", "dedicatorias")))
            .put("where", JSONObject().put("fieldFilter", JSONObject()
                .put("field", JSONObject().put("fieldPath", field)).put("op", "EQUAL").put("value", str(userId)))))
        val res = JSONArray(http("POST", "$API$groupPath:runQuery", q.toString()))
        val cutoff = System.currentTimeMillis() - 30L * 24 * 60 * 60 * 1000
        return (0 until res.length()).mapNotNull { i ->
            val d = res.optJSONObject(i)?.optJSONObject("document") ?: return@mapNotNull null
            val f = d.optJSONObject("fields") ?: return@mapNotNull null
            val c = f.optJSONObject("cancion")?.optJSONObject("mapValue")?.optJSONObject("fields") ?: return@mapNotNull null
            val sid = c.str("id").takeIf { it.length == 11 } ?: return@mapNotNull null
            val created = f.long("creada")
            if (created < cutoff) return@mapNotNull null
            Dedication(d.optString("name").substringAfterLast('/'), f.str("deNombre").ifBlank { "Alguien" },
                Song(sid, c.str("t"), c.str("a"), c.long("d"), c.str("th").ifBlank { null }, c.str("art").ifBlank { null }),
                f.str("texto"), created, f.str("para"))
        }.sortedByDescending { it.created }
    }

    // ---- Tiempo real (lo ve solo el administrador) ----

    fun publishPresence(name: String) {
        if (userId.isBlank()) return
        commit(JSONObject().put("update", JSONObject().put("name", "$groupPath/presencia/$userId").put("fields", JSONObject()
            .put("nombre", str(name.ifBlank { "Sin nombre" }.take(40))).put("equipo", str("compu"))
            .put("actualizado", int(System.currentTimeMillis())))))
    }

    // ---- Contenido (radios) ----

    /** Un documento de contenido (radios, saludos…): su JSON, o null. */
    fun content(doc: String): String? = runCatching {
        JSONObject(http("GET", "$API$groupPath/contenido/$doc")).optJSONObject("fields")?.str("json")?.ifBlank { null }
    }.getOrNull()

    // ---- Karaoke: memoria compartida con los celulares ----

    fun karaokeGet(id: String): JSONObject? = try {
        JSONObject(http("GET", "$API$groupPath/karaoke/$id")).optJSONObject("fields")
    } catch (e: HttpError) { if (e.code == 404) null else throw e }

    fun karaokeSave(id: String, lagMs: Long, ratio: Double, lyricsDur: Long, ok: Boolean, manual: Boolean, version: Int, title: String, detail: String) {
        val f = JSONObject()
            .put("lag", int(lagMs)).put("ritmo", JSONObject().put("doubleValue", ratio)).put("dur", int(lyricsDur))
            .put("ok", bool(ok)).put("manual", bool(manual)).put("version", int(version.toLong()))
            .put("titulo", str(title.take(100))).put("detalle", str(("PC · " + detail).take(1500)))
            .put("actualizada", int(System.currentTimeMillis()))
        http("PATCH", "$API$groupPath/karaoke/$id", JSONObject().put("fields", f).toString())
    }

    // ---- Utilidades ----

    fun str(v: String): JSONObject = JSONObject().put("stringValue", v)
    fun int(v: Long): JSONObject = JSONObject().put("integerValue", v.toString())
    fun bool(v: Boolean): JSONObject = JSONObject().put("booleanValue", v)
    fun strArray(v: List<String>): JSONObject =
        JSONObject().put("arrayValue", JSONObject().put("values", JSONArray().apply { v.forEach { put(str(it)) } }))
    fun mask(vararg f: String): JSONObject = JSONObject().put("fieldPaths", JSONArray(f.toList()))

    fun JSONObject.str(key: String): String = optJSONObject(key)?.optString("stringValue").orEmpty()
    fun JSONObject.long(key: String): Long =
        optJSONObject(key)?.let { it.optString("integerValue").toLongOrNull() ?: it.optLong("doubleValue") } ?: 0L
    fun JSONObject.strList(key: String): List<String> {
        val v = optJSONObject(key)?.optJSONObject("arrayValue")?.optJSONArray("values") ?: return emptyList()
        return (0 until v.length()).mapNotNull { v.optJSONObject(it)?.optString("stringValue")?.ifBlank { null } }
    }

    fun commit(vararg writes: JSONObject) {
        http("POST", "$API$docsRoot:commit", JSONObject().put("writes", JSONArray(writes.toList())).toString())
    }

    private val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private val random = java.security.SecureRandom()
    fun newId(n: Int = 20) = String(CharArray(n) { chars[random.nextInt(chars.length)] })

    fun http(method: String, url: String, body: String? = null): String {
        val c = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            // HttpURLConnection no acepta PATCH: se manda como POST con la cabecera que entiende Google.
            if (method == "PATCH") {
                c.requestMethod = "POST"
                c.setRequestProperty("X-HTTP-Method-Override", "PATCH")
            } else c.requestMethod = method
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code >= 400) c.errorStream else c.inputStream)?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw HttpError(code, runCatching {
                JSONObject(text).getJSONObject("error").let { listOf(it.optString("status"), it.optString("message")).joinToString(": ") }.take(300)
            }.getOrDefault(text.take(150)))
            return text
        } finally {
            c.disconnect()
        }
    }
}
