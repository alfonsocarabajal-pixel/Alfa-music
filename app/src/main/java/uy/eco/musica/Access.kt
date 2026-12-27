package uy.eco.musica

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import uy.eco.musica.Cloud.int
import uy.eco.musica.Cloud.long
import uy.eco.musica.Cloud.str
import java.io.IOException

/** Una invitación emitida por el administrador. */
data class Invite(
    val code: String,
    val name: String,
    val created: Long,
    val revoked: Long,
    val device: String,
    val model: String,
    val activated: Long,
    val group: String = "",
    val version: Int = 0,   // versión de la app que tiene instalada (0 = todavía no informó)
    val seen: Long = 0,     // última vez que abrió la app
    val karaoke: Boolean = false, // ¿ve la pestaña Karaoke?
    val user: String = "",  // la persona (varios códigos pueden ser de la misma)
    val tv: String = "",    // la tele donde también se usa este código (además del teléfono)
    val tvModel: String = "",
    val tvSeen: Long = 0,
) {
    val pretty: String get() = code
}

/**
 * Control de acceso con códigos de invitación, guardados en Firestore. Cada invitación
 * corresponde a una persona («usuario»); varias invitaciones pueden ser de la misma persona
 * (por ejemplo, si cambió de teléfono), y así conserva sus playlists.
 * La seguridad la ponen las reglas de Firebase: solo quien conoce la clave de
 * administrador (que no está dentro de la app) puede crear, mover o revocar códigos.
 */
class Access(context: Context) {

    /** Esta app corre en una tele: el código se ata al lugar «tele» de la invitación (el teléfono sigue con el suyo). */
    private val onTv = Presences.isTv(context)

    private val sp = context.applicationContext.getSharedPreferences("acceso", Context.MODE_PRIVATE)

    @SuppressLint("HardwareIds")
    val deviceId: String = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
        ?.takeIf { it.isNotBlank() } ?: "sin-id"

    val model: String = listOf(Build.MANUFACTURER, Build.MODEL)
        .filter { !it.isNullOrBlank() }.distinct().joinToString(" ").replaceFirstChar { it.uppercase() }

    /** Código de invitación activado en este teléfono. */
    var code: String
        get() = sp.getString("codigo", "").orEmpty()
        private set(v) = sp.edit().putString("codigo", v).apply()

    /** Clave de administrador (solo en el teléfono del administrador). */
    var adminKey: String
        get() = sp.getString("admin", "").orEmpty()
        private set(v) = sp.edit().putString("admin", v).apply()

    /** La persona que usa este teléfono (sus playlists). */
    var userId: String
        get() = sp.getString("usuario", "").orEmpty()
        private set(v) {
            sp.edit().putString("usuario", v).apply()
            Cloud.userId = v
        }

    val isAdmin: Boolean get() = adminKey.isNotBlank()

    /** Si el administrador le activó el karaoke a esta persona. Se actualiza al abrir la app. */
    var karaoke by mutableStateOf(sp.getBoolean("karaoke", false))
        private set

    private fun saveKaraoke(v: Boolean) {
        sp.edit().putBoolean("karaoke", v).apply()
        karaoke = v
    }

    /** Desde dic/2026 el karaoke es para todos (antes se activaba por persona). */
    val showKaraoke: Boolean get() = true

    /** El nombre que le puso el administrador en la invitación (para el saludo). */
    var displayName by mutableStateOf(
        sp.getString("nombre", "").orEmpty().ifBlank { if (sp.getString("admin", "").isNullOrBlank()) "" else "Denis" }
    )
        private set

    private fun saveName(n: String) {
        if (n.isBlank()) return
        sp.edit().putString("nombre", n.trim()).apply()
        displayName = n.trim()
        Cloud.userName = displayName
        ErrorLog.who = displayName
    }

    /** Si Firebase no está configurado, la app no pide código. */
    val activated: Boolean get() = !Cloud.enabled || code.isNotBlank() || isAdmin

    init {
        Cloud.userId = userId
        Cloud.userName = displayName
        ErrorLog.who = displayName
    }

    fun clear() {
        sp.edit().clear().apply()
        Cloud.userId = ""
    }

    sealed interface Result {
        data object Ok : Result
        data class Rejected(val message: String) : Result
        data object Offline : Result
    }

    // ---- Activación (bloquea: llamar fuera del hilo principal) ----

    fun activate(input: String): Result {
        val norm = normalize(input)
        // Para el registro de errores: el código nunca se anota completo.
        val masked = if (norm.length <= 2) norm else norm.take(2) + "…(${norm.length} letras)"
        var step = "leer el código"
        fun reject(message: String, detail: String): Result.Rejected {
            ErrorLog.report("Activar código", "$detail · código $masked")
            return Result.Rejected(message)
        }
        return try {
            if (norm.startsWith("ADMIN")) {
                listIssued(norm) // falla con 403 si la clave no es la correcta
                adminKey = norm
                ErrorLog.who = displayName
                runCatching { ensureAdminUser() }
                Result.Ok
            } else {
                val c = norm
                if (c.length !in 3..16) return reject(
                    "Revisá el código: es una palabra con dos números, como LUNA27. Escribí solo eso, sin el resto del mensaje.",
                    "Formato inválido (${input.trim().length} caracteres escritos)",
                )
                val inv = getInvite(c) ?: return reject(
                    "Ese código no existe o fue bloqueado. Fijate que sea el último que te mandaron.",
                    "No existe o fue bloqueado",
                )
                if (onTv) {
                    // En la tele: el mismo código del celular sirve también para UNA tele.
                    when {
                        inv.device == deviceId || inv.tv == deviceId -> Unit
                        inv.tv.isEmpty() -> {
                            step = "activar el código en esta tele"
                            claimTv(c)
                        }
                        else -> return reject(
                            "Ese código ya se usó en otra tele. Pedile uno nuevo a quien te invitó.",
                            "Ya usado en otra tele",
                        )
                    }
                } else when (inv.device) {
                    deviceId -> Unit
                    "" -> {
                        step = "activar el código en este teléfono"
                        claim(c)
                    }
                    else -> return reject(
                        "Ese código ya se usó en otro teléfono. Pedile uno nuevo a quien te invitó.",
                        "Ya usado en otro teléfono",
                    )
                }
                code = c
                saveKaraoke(inv.karaoke)
                saveName(inv.name)
                step = "buscar tus playlists"
                userId = resolveUser(c, inv.name)
                ErrorLog.who = inv.name
                runCatching { reportUse() }
                Result.Ok
            }
        } catch (e: HttpError) {
            val why = ErrorLog.describe(e)
            when (e.code) {
                403 -> reject(
                    "No se pudo $step: el servidor no dio permiso (error 403). Revisá que la fecha y hora del " +
                        "teléfono estén bien y probá con datos móviles (sin wifi ni VPN). Si sigue, avisale a Denis.",
                    "Sin permiso al $step · $why",
                )
                404 -> reject("Ese código no existe o fue bloqueado.", "No encontrado al $step · $why")
                else -> reject(
                    "No se pudo $step (error ${e.code}). Probá de nuevo en un rato.",
                    "Error del servidor al $step · $why",
                )
            }
        } catch (e: IOException) {
            ErrorLog.report("Activar código", "Sin conexión al $step · ${ErrorLog.describe(e)} · código $masked")
            Result.Offline
        }
    }

    /**
     * Revisión al abrir la app: devuelve false solo si el acceso fue revocado.
     * También aplica un cambio de grupo hecho por el administrador.
     * Sin internet, deja pasar (ya estaba activado antes).
     */
    fun stillValid(): Boolean = try {
        when {
            !Cloud.enabled -> true
            isAdmin -> {
                listIssued(adminKey)
                if (userId.isBlank()) runCatching { ensureAdminUser() }
                true
            }
            code.isBlank() -> false
            else -> {
                val inv = getInvite(code)
                if (inv != null && (inv.device == deviceId || (onTv && inv.tv == deviceId))) {
                    if (inv.karaoke != karaoke) saveKaraoke(inv.karaoke)
                    if (inv.name != displayName) saveName(inv.name)
                    // Al actualizar desde una versión con grupos, o si el administrador reasignó la invitación.
                    runCatching { resolveUser(code, inv.name).let { if (it != userId) userId = it } }
                    runCatching { reportUse() }
                    true
                } else false
            }
        }
    } catch (e: HttpError) {
        !(e.code == 403 || e.code == 404)
    } catch (e: IOException) {
        true
    }

    // ---- Usuarios ----

    private fun accountPath(c: String) = "${Cloud.accountsPath}/$c"
    private fun userPath(u: String) = "${Cloud.usersPath}/$u"

    /** La persona de una invitación. Si todavía no tiene (invitación vieja), se crea. */
    private fun resolveUser(c: String, name: String): String {
        val existing = try {
            JSONObject(Cloud.http("GET", Cloud.API + accountPath(c))).optJSONObject("fields")?.str("usuario")
        } catch (e: HttpError) {
            if (e.code == 404) null else throw e
        }
        if (!existing.isNullOrBlank()) return existing
        val u = Cloud.newId(16)
        Cloud.commit(userWrite(u, name, true), accountWrite(c, u))
        return u
    }

    private fun userWrite(u: String, name: String, active: Boolean) = JSONObject()
        .put(
            "update", JSONObject().put("name", userPath(u)).put(
                "fields", JSONObject().put("nombre", str(name.trim().take(40).ifBlank { "Sin nombre" }))
                    .put("activo", Cloud.bool(active))
            )
        )

    private fun accountWrite(c: String, u: String) = JSONObject()
        .put("update", JSONObject().put("name", accountPath(c)).put("fields", JSONObject().put("usuario", str(u))))

    private fun userOf(c: String): String? = try {
        JSONObject(Cloud.http("GET", Cloud.API + accountPath(c))).optJSONObject("fields")?.str("usuario")
    } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

        /** El administrador también es un usuario (con sus propias playlists). */
    private fun ensureAdminUser() {
        val u = adminUserId(adminKey)
        Cloud.commit(
            JSONObject()
                .put("update", JSONObject().put("name", userPath(u)).put("fields", JSONObject().put("nombre", str("Denis")).put("activo", Cloud.bool(true))))
        )
        userId = u
        if (displayName.isBlank()) saveName("Denis")
    }

    private fun normalize(s: String) = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    private fun invitePath(c: String) = "${Cloud.groupPath}/invitaciones/$c"
    private fun adminPath(key: String, collection: String, id: String = "") =
        "${Cloud.groupPath}/admins/$key/$collection" + if (id.isNotBlank()) "/$id" else ""

    private fun getInvite(c: String): Invite? = try {
        parseInvite(c, JSONObject(Cloud.http("GET", Cloud.API + invitePath(c))).optJSONObject("fields"))
    } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

    private fun claim(c: String) {
        val fields = JSONObject()
            .put("dispositivo", str(deviceId))
            .put("modelo", str(model))
            .put("activada", int(System.currentTimeMillis()))
        Cloud.commit(
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(c)).put("fields", fields))
                .put("updateMask", mask("dispositivo", "modelo", "activada"))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    /** La tele toma su lugar en la invitación (el del teléfono no se toca). */
    private fun claimTv(c: String) {
        val fields = JSONObject()
            .put("tele", str(deviceId))
            .put("tele_modelo", str(model))
            .put("tele_activada", int(System.currentTimeMillis()))
        Cloud.commit(
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(c)).put("fields", fields))
                .put("updateMask", mask("tele", "tele_modelo", "tele_activada"))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    /** Anota en la invitación qué versión tiene este teléfono y cuándo abrió la app. */
    private fun reportUse() {
        if (onTv) {
            val inv = getInvite(code)
            if (inv?.device != deviceId) { // la tele usa su propio lugar
                Cloud.commit(
                    JSONObject()
                        .put("update", JSONObject().put("name", invitePath(code)).put("fields", JSONObject()
                            .put("tele_version", int(BuildConfig.VERSION_CODE.toLong()))
                            .put("tele_visto", int(System.currentTimeMillis()))))
                        .put("updateMask", mask("tele_version", "tele_visto"))
                        .put("currentDocument", JSONObject().put("exists", true))
                )
                return
            }
        }
        val fields = JSONObject()
            .put("version", int(BuildConfig.VERSION_CODE.toLong()))
            .put("visto", int(System.currentTimeMillis()))
        Cloud.commit(
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(code)).put("fields", fields))
                .put("updateMask", mask("version", "visto"))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    private fun mask(vararg fields: String) = JSONObject().put("fieldPaths", JSONArray(fields.toList()))

    private fun parseInvite(c: String, f: JSONObject?): Invite = Invite(
        code = c,
        name = f?.str("nombre").orEmpty(),
        created = f?.long("creada") ?: 0,
        revoked = f?.long("revocada") ?: 0,
        device = f?.str("dispositivo").orEmpty(),
        model = f?.str("modelo").orEmpty(),
        activated = f?.long("activada") ?: 0,
        version = (f?.long("version") ?: 0).toInt(),
        seen = f?.long("visto") ?: 0,
        karaoke = f?.optJSONObject("karaoke")?.optBoolean("booleanValue") == true,
        group = f?.str("grupo").orEmpty().ifBlank { MAIN_GROUP }, // las invitaciones viejas son del grupo principal
        tv = f?.str("tele").orEmpty(),
        tvModel = f?.str("tele_modelo").orEmpty(),
        tvSeen = f?.long("tele_visto") ?: 0,
    )

    private fun listDocs(path: String): List<Pair<String, JSONObject?>> {
        val res = JSONObject(Cloud.http("GET", Cloud.API + path + "?pageSize=300"))
        val docs = res.optJSONArray("documents") ?: return emptyList()
        return (0 until docs.length()).map { i ->
            val d = docs.getJSONObject(i)
            d.optString("name").substringAfterLast('/') to d.optJSONObject("fields")
        }
    }

    // ---- Administrador ----

    private fun listIssued(key: String): List<Invite> =
        listDocs(adminPath(key, "emitidas")).map { (id, f) -> parseInvite(id, f) }

    /**
     * Las invitaciones vigentes, con su estado de activación. Las bloqueadas no se muestran
     * (se distinguen por el código, no por el nombre: puede haber una nueva con el mismo nombre).
     * Orden: quien usó la app más recientemente arriba; las que todavía no se usaron, al final.
     */
    fun listInvites(): List<Invite> = listIssued(adminKey)
        .filter { it.revoked == 0L }
        .map { issued ->
            val live = runCatching { getInvite(issued.code) }.getOrNull()
            val u = runCatching { userOf(issued.code) }.getOrNull().orEmpty()
            if (live == null) issued.copy(user = u)
            else issued.copy(user = u,
                device = live.device, model = live.model, activated = live.activated,
                group = live.group, version = live.version, seen = live.seen, karaoke = live.karaoke,
                tv = live.tv, tvModel = live.tvModel, tvSeen = live.tvSeen,
            )
        }
        .sortedWith(
            compareByDescending<Invite> { if (it.seen > 0) it.seen else it.activated }
                .thenByDescending { it.created }
        )

    /**
     * Crea una invitación. Si [forUser] no es null, la invitación es de esa persona (que conserva
     * sus playlists, por ejemplo si cambió de teléfono); si no, es una persona nueva.
     */
    fun createInvite(name: String, forUser: AppUser? = null): Invite {
        val group = MAIN_GROUP // las versiones viejas todavía leen el grupo
        val u = forUser?.id ?: Cloud.newId(16)
        val personName = forUser?.name ?: name
        repeat(5) {
            val c = WORDS[Cloud.random.nextInt(WORDS.size)] + (10 + Cloud.random.nextInt(90))
            val now = System.currentTimeMillis()
            val n = personName.trim().take(40).ifBlank { "Sin nombre" }
            try {
                Cloud.commit(
                    JSONObject().put(
                        "update", JSONObject().put("name", adminPath(adminKey, "emitidas", c)).put(
                            "fields", JSONObject()
                                .put("nombre", str(n))
                                .put("creada", int(now))
                                .put("revocada", int(0))
                                .put("grupo", str(group))
                        )
                    ).put("currentDocument", JSONObject().put("exists", false)),
                    JSONObject().put(
                        "update", JSONObject().put("name", invitePath(c)).put(
                            "fields", JSONObject()
                                .put("nombre", str(n))
                                .put("creada", int(now))
                                .put("dispositivo", str(""))
                                .put("modelo", str(""))
                                .put("activada", int(0))
                                .put("grupo", str(group))
                        )
                    ).put("currentDocument", JSONObject().put("exists", false)),
                    userWrite(u, n, true),
                    accountWrite(c, u),
                )
                return Invite(c, n, now, 0, "", "", 0, group, user = u)
            } catch (e: HttpError) {
                if (e.code != 400 && e.code != 409) throw e // 409/400: el código ya existía, se prueba otro
            }
        }
        throw IOException("No se pudo crear el código")
    }

    /** Activa o desactiva la pestaña Karaoke para una persona. Se aplica la próxima vez que abra la app. */
    fun setKaraoke(c: String, enabled: Boolean) {
        val k = JSONObject().put("karaoke", JSONObject().put("booleanValue", enabled))
        Cloud.commit(
            JSONObject()
                .put("update", JSONObject().put("name", adminPath(adminKey, "emitidas", c)).put("fields", k))
                .put("updateMask", mask("karaoke")),
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(c)).put("fields", k))
                .put("updateMask", mask("karaoke"))
                .put("currentDocument", JSONObject().put("exists", true)),
        )
    }

    fun revoke(c: String) {
        // La persona deja de aparecer para compartirle playlists (vuelve si se le hace otra invitación).
        runCatching {
            val u = userOf(c)
            // Si la persona tiene otra invitación vigente (cambió de teléfono), sigue activa.
            val stillHasOther = !u.isNullOrBlank() && listIssued(adminKey)
                .filter { it.revoked == 0L && it.code != c }
                .any { userOf(it.code) == u }
            if (!u.isNullOrBlank() && !stillHasOther) Cloud.commit(
                JSONObject().put("update", JSONObject().put("name", userPath(u)).put("fields", JSONObject().put("activo", Cloud.bool(false))))
                    .put("updateMask", mask("activo"))
            )
        }
        Cloud.commit(
            JSONObject()
                .put(
                    "update", JSONObject().put("name", adminPath(adminKey, "emitidas", c))
                        .put("fields", JSONObject().put("revocada", int(System.currentTimeMillis())))
                )
                .put("updateMask", mask("revocada")),
            JSONObject().put("delete", invitePath(c)),
        )
    }

    companion object {
        /** Grupo que se les anota a las invitaciones (lo leen las versiones viejas). */
        const val MAIN_GROUP = "principal"

        /** El usuario del administrador: sale de su clave, sin guardar la clave en ningún lado. */
        fun adminUserId(key: String): String =
            "adm-" + java.security.MessageDigest.getInstance("SHA-256").digest(("alfa:" + key).toByteArray())
                .joinToString("") { "%02x".format(it) }.take(16)

        /** Palabras cortas y fáciles de recordar para los códigos (sin tildes ni Ñ). */
        val WORDS = listOf(
            "SOL", "LUNA", "MAR", "RIO", "NUBE", "ROCK", "JAZZ", "SALSA", "TANGO", "BLUES",
            "FUNK", "DISCO", "PIANO", "BAJO", "VOZ", "RITMO", "BAILE", "FIESTA", "PLAYA", "ISLA",
            "VIENTO", "FUEGO", "TIGRE", "LEON", "LOBO", "OSO", "GATO", "PUMA", "PANDA", "KOALA",
            "MANGO", "LIMON", "COCO", "KIWI", "MENTA", "CAFE", "MATE", "TORTA", "OLA", "DUNA",
            "SELVA", "CIELO", "ROSA", "MAGIA", "ECO", "RADIO", "BOMBO", "CUMBIA", "MURGA", "CANDOMBE",
            "TRUENO", "RAYO", "NIEVE", "LAGO", "MONTE", "PAMPA", "COMETA", "PLANETA", "ROBOT", "NINJA",
        )
    }
}
