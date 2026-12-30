package uy.eco.musica

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Actualizaciones dentro de la app: busca la última versión publicada en GitHub,
 * la descarga y la instala encima, sin perder nada.
 * La primera vez Android pide permitir que la app instale; después, cada
 * actualización se confirma con un toque en el instalador de Android.
 */
object Updater {

    private const val LATEST =
        "https://api.github.com/repos/alfonsocarabajal-pixel/Alfa-music/releases/latest"

    data class Release(val version: Int, val apkUrl: String)

    /**
     * Versiones de prueba (solo el administrador, desde Preferencias): además de las publicadas,
     * el teléfono o la tele del administrador reciben solos los instaladores «prueba-N».
     */
    @Volatile var testChannel = false

    fun loadTestChannel(c: Context) { testChannel = prefs(c).getBoolean("pruebas", false) }
    fun setTestChannel(c: Context, v: Boolean) {
        testChannel = v
        prefs(c).edit().putBoolean("pruebas", v).apply()
    }

    /** La más nueva entre las publicadas y las de prueba. Bloquea. */
    private fun checkWithTests(): Release? {
        val conn = URL("https://api.github.com/repos/alfonsocarabajal-pixel/Alfa-music/releases?per_page=15").openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null
            val arr = org.json.JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            (0 until arr.length()).mapNotNull { i ->
                val r = arr.getJSONObject(i)
                val tag = r.optString("tag_name")
                val v = (tag.removePrefix("v").toIntOrNull() ?: tag.removePrefix("prueba-").toIntOrNull()) ?: return@mapNotNull null
                if (!tag.startsWith("v") && !tag.startsWith("prueba-")) return@mapNotNull null
                val assets = r.optJSONArray("assets") ?: return@mapNotNull null
                val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                    .firstOrNull { it.optString("name").endsWith(".apk") }
                    ?.optString("browser_download_url")?.ifBlank { null } ?: return@mapNotNull null
                Release(v, apk)
            }.maxByOrNull { it.version }?.takeIf { it.version > BuildConfig.VERSION_CODE }
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Devuelve la versión nueva si hay una más reciente que la instalada. Bloquea. */
    fun check(): Release? {
        if (testChannel) return checkWithTests()
        val conn = URL(LATEST).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return null
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val version = json.optString("tag_name").removePrefix("v").toIntOrNull() ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk") }
                ?.optString("browser_download_url")?.ifBlank { null } ?: return null
            if (version > BuildConfig.VERSION_CODE) Release(version, apk) else null
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** Número de la última versión publicada (null si no se pudo consultar). Bloquea. */
    fun latestVersion(): Int? {
        val conn = URL(LATEST).openConnection() as HttpURLConnection
        return try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 10_000
            if (conn.responseCode != 200) return null
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                .optString("tag_name").removePrefix("v").toIntOrNull()
        } catch (e: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    /** ¿Android ya le permite a la app instalar actualizaciones? */
    fun canInstall(context: Context): Boolean = context.packageManager.canRequestPackageInstalls()

    /** Abre el ajuste de Android para permitir que Alfa Music instale actualizaciones. */
    fun openInstallPermission(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /**
     * Descarga el APK al almacenamiento interno de la app. [onProgress] recibe de 0 a 1.
     * Bloquea: llamar fuera del hilo principal. Devuelve el archivo descargado.
     */
    /** Una sola descarga a la vez (la automática y la del cartel no se pisan). */
    private val lock = Any()

    /** El APK está entero y es de la versión que dice ser. */
    private fun valid(context: Context, file: File, version: Int): Boolean = runCatching {
        if (!file.exists() || file.length() < 100_000) return false
        val info = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0) ?: return false
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode.toInt() else info.versionCode
        info.packageName == context.packageName && code == version
    }.getOrDefault(false)

    fun download(context: Context, release: Release, onProgress: (Float) -> Unit): File = synchronized(lock) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val file = File(dir, "AlfaMusic-${release.version}.apk")
        // Si ya se bajó entera (por ejemplo, sola en segundo plano), no se baja de nuevo.
        if (valid(context, file, release.version)) { onProgress(1f); return file }
        dir.listFiles()?.forEach { it.delete() } // descargas viejas o a medias
        val part = File(dir, "AlfaMusic-${release.version}.part")
        val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != 200) throw IOException("Error ${conn.responseCode} al descargar")
            val total = conn.contentLengthLong
            var done = 0L
            conn.inputStream.use { input ->
                part.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) onProgress(done.toFloat() / total)
                    }
                }
            }
            if (total > 0 && done != total) throw IOException("La descarga quedó incompleta")
            if (!part.renameTo(file)) throw IOException("No se pudo guardar la descarga")
            if (!valid(context, file, release.version)) throw IOException("El archivo descargado no es la versión ${release.version}")
        } catch (e: Exception) {
            part.delete()
            file.delete()
            throw e
        } finally {
            conn.disconnect()
        }
        return file
    }

    /**
     * Abre el instalador estándar de Android con el APK descargado (el mismo que se usa al
     * instalar desde el navegador). Funciona también en teléfonos Xiaomi, que bloquean
     * el método de instalación silenciosa.
     */
    fun openInstaller(context: Context, file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.updates", file)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    // ---- Instalación sin pasos (Android 12+) ----

    private fun prefs(c: Context) = c.applicationContext.getSharedPreferences("actualizacion", Context.MODE_PRIVATE)

    /** La actualización ya descargada y lista para instalar (null si no hay). */
    fun ready(context: Context, version: Int? = null): Pair<Release, File>? {
        val p = prefs(context)
        val v = p.getInt("version", 0)
        val f = File(p.getString("archivo", "").orEmpty())
        if (v <= BuildConfig.VERSION_CODE || (version != null && v != version)) return null
        return if (valid(context, f, v)) Release(v, "") to f else null
    }

    /**
     * Descarga en segundo plano la versión nueva, si hay. Bloquea.
     * Siempre la ÚLTIMA: si había una descargada de antes y salió otra, se baja la nueva
     * (antes se instalaba la vieja y después volvía a aparecer el cartel).
     */
    fun prepare(context: Context): Pair<Release, File>? {
        val r = check() ?: return ready(context)
        ready(context, r.version)?.let { return it }
        val f = download(context, r) {}
        prefs(context).edit().putInt("version", r.version).putString("archivo", f.absolutePath).apply()
        return r to f
    }

    /**
     * Los Xiaomi (MIUI/HyperOS: Xiaomi, Redmi, POCO) cortan la instalación por sesión con
     * «INSTALL_FAILED_ABORTED: Permission denied». Ahí se usa directo el instalador común.
     * También queda anotado si falló así en cualquier otro teléfono.
     */
    fun sessionBlocked(context: Context): Boolean {
        val brand = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return listOf("xiaomi", "redmi", "poco").any { it in brand } || prefs(context).getBoolean("sin_sesion", false)
    }

    internal fun markSessionBlocked(context: Context) = prefs(context).edit().putBoolean("sin_sesion", true).apply()

    /** ¿Android nos deja actualizar sin preguntar? (Android 12+ y si la app ya se actualizó sola antes). */
    fun canInstallSilently(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || !canInstall(context) || sessionBlocked(context)) return false
        return runCatching {
            context.packageManager.getInstallSourceInfo(context.packageName).installingPackageName == context.packageName
        }.getOrDefault(false)
    }

    /**
     * Instala el APK. En Android 12+ usa el instalador de sesiones (sin preguntar si se puede,
     * o con un solo toque); si falla (algunos Xiaomi), abre el instalador común.
     * [auto]: instalación automática en segundo plano: si Android pide confirmación, no molesta.
     */
    fun install(context: Context, file: File, auto: Boolean = false) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !sessionBlocked(context)) {
            val ok = runCatching { sessionInstall(context, file, auto) }
                .onFailure { ErrorLog.report("Actualizar", "Instalación por sesión · ${ErrorLog.describe(it)}") }
                .isSuccess
            if (ok) return
        }
        if (!auto) openInstaller(context, file)
    }

    private fun sessionInstall(context: Context, file: File, auto: Boolean) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("base.apk", 0, file.length()).use { out ->
                file.inputStream().use { it.copyTo(out) }
                session.fsync(out)
            }
            val intent = Intent(context, InstallReceiver::class.java)
                .putExtra("auto", auto).putExtra("archivo", file.absolutePath)
            val pi = PendingIntent.getBroadcast(
                context, id, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )
            session.commit(pi.intentSender)
        }
    }
}

/** Recibe el resultado de la instalación por sesión. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val auto = intent.getBooleanExtra("auto", false)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                // Android pide un toque de confirmación: solo si la persona tocó «Actualizar».
                if (!auto) {
                    @Suppress("DEPRECATION")
                    (intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))?.let {
                        context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()
                // El teléfono no deja instalar por sesión: de ahora en más, directo el instalador común.
                // (Xiaomi: «Permission denied»; Samsung: «Self update is blocked by unknown source package».)
                if ("Permission denied" in msg || "blocked" in msg.lowercase()) Updater.markSessionBlocked(context)
                ErrorLog.report("Actualizar", "La instalación falló ($status) $msg".trim())
                if (!auto) {
                    val f = File(intent.getStringExtra("archivo").orEmpty())
                    if (f.exists()) runCatching { Updater.openInstaller(context, f) }
                }
            }
        }
    }
}
