package uy.eco.musica

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

/**
 * Error HTTP del servidor (404 = no existe, 403 = sin permiso).
 * [detail] es lo que explicó el servidor (por ejemplo "PERMISSION_DENIED: Missing or insufficient permissions").
 */
class HttpError(val code: Int, val detail: String = "") :
    IOException("Error $code del servidor" + if (detail.isNotBlank()) " ($detail)" else "")

/** Una persona que usa la app (para compartir playlists). */
data class AppUser(val id: String, val name: String, val active: Boolean = true)

/**
 * Playlists en Firebase Firestore, mediante su API REST (sin SDK: así la app pesa muy poco).
 * Cada playlist tiene dueño y la ven quienes están en «participantes»; la editan los «editores».
 * Las de Alfa Music («oficiales») las ven todos.
 * Todas las funciones bloquean: llamarlas fuera del hilo principal.
 */
object Cloud {

    private val project = BuildConfig.FS_PROJECT
    private val group = BuildConfig.FS_GROUP

    val enabled: Boolean get() = project.isNotBlank() && group.isNotBlank()

    internal val docsRoot get() = "projects/$project/databases/(default)/documents"
    internal val groupPath get() = "$docsRoot/grupos/$group"
    internal const val API = "https://firestore.googleapis.com/v1/"

    /** El usuario de este teléfono. Lo fija [Access]. */
    @Volatile var userId: String = ""
    @Volatile var userName: String = ""

    private val listsPath get() = "$groupPath/listas"
    private val officialPath get() = "$groupPath/oficiales"
    internal val usersPath get() = "$groupPath/usuarios"
    internal val accountsPath get() = "$groupPath/cuentas"

    // ---- Lectura ----

    /** Las playlists que ve este usuario (suyas y compartidas con él). */
    fun listMine(): List<Playlist> {
        if (userId.isBlank()) return emptyList()
        val q = JSONObject().put(
            "structuredQuery", JSONObject()
                .put("from", JSONArray().put(JSONObject().put("collectionId", "listas")))
                .put(
                    "where", JSONObject().put(
                        "fieldFilter", JSONObject()
                            .put("field", JSONObject().put("fieldPath", "participantes"))
                            .put("op", "ARRAY_CONTAINS")
                            .put("value", str(userId))
                    )
                )
        )
        val res = JSONArray(http("POST", "$API$groupPath:runQuery", q.toString()))
        val out = mutableListOf<Playlist>()
        for (i in 0 until res.length()) res.optJSONObject(i)?.optJSONObject("document")?.let { parse(it) }?.let(out::add)
        return out.sortedByDescending { it.updated }
    }

    /** Todas las playlists de todos (solo el administrador). */
    fun listAll(): List<Playlist> = listCollection(listsPath).sortedByDescending { it.updated }

    /** Las playlists de Alfa Music, que ven todos. */
    fun listOfficial(): List<Playlist> =
        listCollection(officialPath).map { it.copy(official = true) }.sortedBy { it.name.lowercase() }

    private fun listCollection(path: String): List<Playlist> {
        val out = mutableListOf<Playlist>()
        var token: String? = null
        do {
            val url = buildString {
                append(API).append(path).append("?pageSize=300")
                token?.let { append("&pageToken=").append(URLEncoder.encode(it, "UTF-8")) }
            }
            val res = try {
                JSONObject(http("GET", url))
            } catch (e: HttpError) {
                if (e.code == 404) return out else throw e
            }
            res.optJSONArray("documents")?.let { docs ->
                for (i in 0 until docs.length()) parse(docs.getJSONObject(i))?.let(out::add)
            }
            token = res.optString("nextPageToken").ifBlank { null }
        } while (token != null)
        return out
    }

    /** Una playlist tal como está ahora en el servidor (null si ya no existe). */
    fun get(id: String): Playlist? = try {
        parse(JSONObject(http("GET", "$API$listsPath/$id")))
    } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

    /** Las personas que usan la app, por nombre. */
    fun users(): List<AppUser> {
        val res = try {
            JSONObject(http("GET", "$API$usersPath?pageSize=300"))
        } catch (e: HttpError) {
            if (e.code == 404) return emptyList() else throw e
        }
        val docs = res.optJSONArray("documents") ?: return emptyList()
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.getJSONObject(i)
            val f = d.optJSONObject("fields") ?: return@mapNotNull null
            AppUser(
                id = d.optString("name").substringAfterLast('/'),
                name = f.str("nombre").ifBlank { "Sin nombre" },
                active = f.optJSONObject("activo")?.optBoolean("booleanValue") != false,
            )
        }.sortedBy { it.name.lowercase() }
    }

    // ---- Escritura ----

    /** Crea la playlist (si no tiene id, como propia y privada) o reemplaza la existente. */
    fun save(p: Playlist): Playlist {
        require(!p.official) { "Las playlists de Alfa Music no se modifican desde la app" }
        val isNew = p.id.isBlank()
        val owner = p.owner.ifBlank { userId }
        val saved = p.copy(
            id = p.id.ifBlank { newId() },
            name = p.name.trim().take(80).ifBlank { "Sin nombre" },
            author = p.author.trim().take(40).ifBlank { userName },
            updated = System.currentTimeMillis(),
            songs = p.songs.distinctBy { it.id }.take(500),
            owner = owner,
            members = if (isNew) listOf(owner) else (p.members + owner).distinct(),
            editors = if (isNew) listOf(owner) else (p.editors + owner).distinct(),
        )
        commit(JSONObject().put("update", JSONObject().put("name", "$listsPath/${saved.id}").put("fields", fields(saved))))
        return saved
    }

    /**
     * Comparte la playlist con [user]. Solo toca quién la ve y quién la edita, así no pisa
     * canciones que otro haya agregado mientras tanto.
     */
    fun share(p: Playlist, user: String, canEdit: Boolean): Playlist {
        val fresh = get(p.id) ?: throw IOException("La playlist ya no existe")
        val members = (fresh.members + user).distinct()
        val editors = if (canEdit) (fresh.editors + user).distinct() else fresh.editors - user
        setAccess(fresh.id, members, editors)
        return fresh.copy(members = members, editors = editors)
    }

    /** Deja de compartirla con [user] (o, si [user] soy yo, la quito de mi lista). */
    fun unshare(p: Playlist, user: String): Playlist {
        val fresh = get(p.id) ?: return p.copy(members = p.members - user, editors = p.editors - user)
        val members = fresh.members - user
        val editors = fresh.editors - user
        setAccess(fresh.id, members, editors)
        return fresh.copy(members = members, editors = editors)
    }

    private fun setAccess(id: String, members: List<String>, editors: List<String>) {
        commit(
            JSONObject()
                .put(
                    "update", JSONObject().put("name", "$listsPath/$id").put(
                        "fields", JSONObject()
                            .put("participantes", strArray(members))
                            .put("editores", strArray(editors))
                    )
                )
                .put("updateMask", JSONObject().put("fieldPaths", JSONArray(listOf("participantes", "editores"))))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    fun delete(id: String) {
        commit(JSONObject().put("delete", "$listsPath/$id"))
    }

    // ---- Formato de Firestore ----

    internal fun str(v: String) = JSONObject().put("stringValue", v)
    internal fun int(v: Long) = JSONObject().put("integerValue", v.toString())
    internal fun bool(v: Boolean) = JSONObject().put("booleanValue", v)
    internal fun map(f: JSONObject) = JSONObject().put("mapValue", JSONObject().put("fields", f))
    internal fun strArray(v: List<String>) =
        JSONObject().put("arrayValue", JSONObject().put("values", JSONArray().apply { v.forEach { put(str(it)) } }))

    private fun fields(p: Playlist): JSONObject {
        val songs = JSONArray()
        p.songs.forEach { s ->
            songs.put(
                map(
                    JSONObject()
                        .put("id", str(s.id))
                        .put("t", str(s.title))
                        .put("a", str(s.artist))
                        .put("d", int(s.durationSec))
                        .put("th", str(s.thumb.orEmpty()))
                        .put("art", str(s.art.orEmpty()))
                )
            )
        }
        return JSONObject()
            .put("nombre", str(p.name))
            .put("autor", str(p.author))
            .put("actualizada", int(p.updated))
            .put("canciones", JSONObject().put("arrayValue", JSONObject().put("values", songs)))
            .put("duenio", str(p.owner))
            .put("participantes", strArray(p.members))
            .put("editores", strArray(p.editors))
    }

    internal fun JSONObject.str(key: String): String =
        optJSONObject(key)?.optString("stringValue").orEmpty()

    internal fun JSONObject.long(key: String): Long =
        optJSONObject(key)?.let { it.optString("integerValue").toLongOrNull() ?: it.optLong("doubleValue") } ?: 0L

    internal fun JSONObject.strList(key: String): List<String> {
        val values = optJSONObject(key)?.optJSONObject("arrayValue")?.optJSONArray("values") ?: return emptyList()
        return (0 until values.length()).mapNotNull { values.optJSONObject(it)?.optString("stringValue")?.ifBlank { null } }
    }

    internal fun parse(doc: JSONObject): Playlist? {
        val id = doc.optString("name").substringAfterLast('/').ifBlank { return null }
        val f = doc.optJSONObject("fields") ?: return null
        val values = f.optJSONObject("canciones")?.optJSONObject("arrayValue")?.optJSONArray("values")
        val songs = buildList {
            if (values != null) for (i in 0 until values.length()) {
                val s = values.optJSONObject(i)?.optJSONObject("mapValue")?.optJSONObject("fields") ?: continue
                val songId = s.str("id").takeIf { it.length == 11 } ?: continue
                add(
                    Song(
                        id = songId,
                        title = s.str("t"),
                        artist = s.str("a"),
                        durationSec = s.long("d"),
                        thumb = s.str("th").ifBlank { null },
                        art = s.str("art").ifBlank { null },
                    )
                )
            }
        }
        return Playlist(
            id = id,
            name = f.str("nombre").ifBlank { "Sin nombre" },
            author = f.str("autor"),
            updated = f.long("actualizada"),
            songs = songs,
            owner = f.str("duenio"),
            members = f.strList("participantes"),
            editors = f.strList("editores"),
        )
    }

    // ---- Red ----

    // ---- Karaoke: sincronización compartida de cada versión ----

    private val karaokePath get() = "$groupPath/karaoke"

    /** Los campos guardados de una karaoke, o null si nadie la sincronizó todavía. */
    fun karaokeGet(id: String): JSONObject? = try {
        JSONObject(http("GET", "$API$karaokePath/$id")).optJSONObject("fields")
    } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

    fun karaokeSave(
        id: String, lagMs: Long, ratio: Double, lyricsDurSec: Long, ok: Boolean, manual: Boolean,
        version: Int, title: String, detail: String,
    ) {
        val f = JSONObject()
            .put("lag", int(lagMs))
            .put("ritmo", JSONObject().put("doubleValue", ratio))
            .put("dur", int(lyricsDurSec))
            .put("ok", bool(ok))
            .put("manual", bool(manual))
            .put("version", int(version.toLong()))
            .put("titulo", str(title.take(100)))
            .put("detalle", str(detail.take(1500)))
            .put("actualizada", int(System.currentTimeMillis()))
        http("PATCH", "$API$karaokePath/$id", JSONObject().put("fields", f).toString())
    }

    internal fun commit(vararg writes: JSONObject) {
        val arr = JSONArray()
        writes.forEach { arr.put(it) }
        http("POST", "$API$docsRoot:commit", JSONObject().put("writes", arr).toString())
    }

    internal fun http(method: String, url: String, body: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 20_000
            conn.requestMethod = method
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                conn.outputStream.use { it.write(body.toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code >= 400) conn.errorStream else conn.inputStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code >= 400) throw HttpError(code, serverMessage(text))
            return text
        } finally {
            conn.disconnect()
        }
    }

    /** El motivo que da Firebase en una respuesta de error: "ESTADO: mensaje". */
    private fun serverMessage(body: String): String = runCatching {
        val e = JSONObject(body).getJSONObject("error")
        listOf(e.optString("status"), e.optString("message")).filter { it.isNotBlank() }
            .joinToString(": ").take(300)
    }.getOrDefault(body.take(150).trim())

    internal val random = SecureRandom()
    private const val CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"

    internal fun newId(n: Int = 20): String = String(CharArray(n) { CHARS[random.nextInt(CHARS.length)] })
}
