package uy.eco.musica.pc

import org.json.JSONObject
import uy.eco.musica.pc.Nube.str
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

/**
 * Acceso con el mismo código de invitación del celular.
 * El código queda atado a un teléfono («dispositivo») y a una compu («pc»), cada uno la primera vez.
 * Con la clave de administrador se entra como Denis.
 */
object Acceso {

    sealed interface Result {
        data object Ok : Result
        data class Rejected(val message: String) : Result
        data object Offline : Result
    }

    /** Identificador de esta compu (se crea una vez). */
    val pcId: String
        get() = Store.get("pc_id").ifBlank { UUID.randomUUID().toString().also { Store.put("pc_id", it) } }

    private val model: String get() = "PC " + (System.getenv("COMPUTERNAME") ?: System.getProperty("os.name"))

    var code: String
        get() = Store.get("codigo")
        private set(v) = Store.put("codigo", v)

    var adminKey: String
        get() = Store.get("admin")
        private set(v) = Store.put("admin", v)

    var name: String
        get() = Store.get("nombre")
        private set(v) = Store.put("nombre", v)

    var userId: String
        get() = Store.get("usuario")
        private set(v) {
            Store.put("usuario", v)
            Nube.userId = v
        }

    val isAdmin get() = adminKey.isNotBlank()
    val activated get() = !Nube.enabled || code.isNotBlank() || isAdmin

    init {
        Nube.userId = userId
    }

    private fun normalize(s: String) = s.uppercase().filter { it in 'A'..'Z' || it in '0'..'9' }

    fun adminUserId(key: String): String =
        "adm-" + MessageDigest.getInstance("SHA-256").digest("alfa:$key".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private fun invitePath(c: String) = "${Nube.groupPath}/invitaciones/$c"
    private const val API = "https://firestore.googleapis.com/v1/"

    private class Invite(val name: String, val pc: String)

    private fun getInvite(c: String): Invite? = try {
        val f = JSONObject(Nube.http("GET", API + invitePath(c))).optJSONObject("fields")
        Invite(f?.str("nombre").orEmpty(), f?.str("pc").orEmpty())
    } catch (e: HttpError) {
        if (e.code == 404) null else throw e
    }

    private fun checkAdmin(key: String) {
        Nube.http("GET", "$API${Nube.groupPath}/admins/$key/emitidas?pageSize=1")
    }

    /** Activa la compu con un código o la clave de administrador. Bloquea. */
    fun activate(input: String): Result {
        val c = normalize(input)
        return try {
            if (c.startsWith("ADMIN")) {
                checkAdmin(c)
                adminKey = c
                name = "Denis"
                userId = adminUserId(c)
                Result.Ok
            } else {
                if (c.length !in 3..16) return Result.Rejected("Revisá el código: es una palabra con dos números, como LUNA27.")
                val inv = getInvite(c) ?: return Result.Rejected("Ese código no existe o fue bloqueado.")
                when (inv.pc) {
                    pcId -> Unit
                    "" -> claim(c)
                    else -> return Result.Rejected("Ese código ya se usó en otra compu. Pedile ayuda a Denis.")
                }
                code = c
                name = inv.name
                userId = resolveUser(c, inv.name)
                runCatching { reportUse() }
                Result.Ok
            }
        } catch (e: HttpError) {
            when (e.code) {
                403 -> Result.Rejected("El servidor no dio permiso (error 403). Revisá la fecha y hora de la compu.")
                404 -> Result.Rejected("Ese código no existe o fue bloqueado.")
                else -> Result.Rejected("No se pudo activar (error ${e.code}). Probá de nuevo en un rato.")
            }
        } catch (e: IOException) {
            Result.Offline
        }
    }

    /** Al abrir: false solo si el acceso fue revocado. Sin internet, deja pasar. */
    fun stillValid(): Boolean = try {
        when {
            !Nube.enabled -> true
            isAdmin -> { checkAdmin(adminKey); true }
            code.isBlank() -> false
            else -> {
                val inv = getInvite(code)
                if (inv != null && inv.pc == pcId) {
                    if (inv.name.isNotBlank() && inv.name != name) name = inv.name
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

    fun logout() {
        val id = pcId
        Store.clear()
        Store.put("pc_id", id)
        Nube.userId = ""
    }

    private fun claim(c: String) {
        val fields = JSONObject()
            .put("pc", Nube.str(pcId))
            .put("pc_modelo", Nube.str(model))
            .put("pc_activada", Nube.int(System.currentTimeMillis()))
        Nube.commit(
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(c)).put("fields", fields))
                .put("updateMask", Nube.mask("pc", "pc_modelo", "pc_activada"))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    private fun reportUse() {
        val fields = JSONObject()
            .put("pc_version", Nube.int(Config.BUILD.toLong()))
            .put("pc_visto", Nube.int(System.currentTimeMillis()))
        Nube.commit(
            JSONObject()
                .put("update", JSONObject().put("name", invitePath(code)).put("fields", fields))
                .put("updateMask", Nube.mask("pc_version", "pc_visto"))
                .put("currentDocument", JSONObject().put("exists", true))
        )
    }

    /** La persona del código (la misma que en su celular). Si todavía no existe, se crea. */
    private fun resolveUser(c: String, name: String): String {
        val path = "${Nube.groupPath}/cuentas/$c"
        val existing = try {
            JSONObject(Nube.http("GET", API + path)).optJSONObject("fields")?.str("usuario")
        } catch (e: HttpError) {
            if (e.code == 404) null else throw e
        }
        if (!existing.isNullOrBlank()) return existing
        val u = Nube.newId(16)
        Nube.commit(
            JSONObject().put("update", JSONObject().put("name", "${Nube.groupPath}/usuarios/$u")
                .put("fields", JSONObject().put("nombre", Nube.str(name.ifBlank { "Sin nombre" })).put("activo", Nube.bool(true)))),
            JSONObject().put("update", JSONObject().put("name", path).put("fields", JSONObject().put("usuario", Nube.str(u)))),
        )
        return u
    }
}
