package uy.eco.musica

import android.content.Context
import android.util.Base64
import dalvik.system.DexClassLoader
import org.json.JSONObject
import uy.eco.musica.api.API_VERSION
import uy.eco.musica.api.Motor
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * Carga el «motor» (el extractor de YouTube). La app trae uno incluido; cuando YouTube cambia
 * algo, publicamos un motor nuevo y la app lo descarga sola y lo usa sin reinstalar.
 * Seguridad: solo se acepta un motor firmado con nuestra clave.
 * Si un motor descargado falla al cargarse o al usarse, se marca como malo y se vuelve al incluido.
 */
object MotorHost {

    private const val BASE = "https://github.com/alfonsocarabajal-pixel/Alfa-music/releases/download/motor/"
    private const val PUBLIC_KEY =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEhTmFZpF0+tfXyHHxlpqoBan7VM70gp06NQhCKF5C8OEzhJ6ZgZZp2rIGnoXmyptBCkvl2AONKFZu+tCXZhljhg=="
    private const val CHECK_EVERY_MS = 6 * 60 * 60 * 1000L

    private lateinit var ctx: Context
    private val sp by lazy { ctx.getSharedPreferences("motor", Context.MODE_PRIVATE) }
    private val dir by lazy { File(ctx.noBackupFilesDir, "motor").apply { mkdirs() } }

    @Volatile private var motor: Motor? = null

    /** Versión del motor en uso, por ejemplo "v0.27.2+120 (descargado)". */
    @Volatile var description = ""
        private set
    @Volatile private var usingDownloaded = false

    fun init(context: Context) {
        ctx = context.applicationContext
    }

    val bundledVersion: String by lazy {
        runCatching { ctx.assets.open("motor/motor-version.txt").bufferedReader().use { it.readText().trim() } }
            .getOrDefault("")
    }

    /** El motor en uso (lo carga la primera vez). */
    private fun current(): Motor = motor ?: synchronized(this) { motor ?: loadBest().also { motor = it } }

    private fun loadBest(): Motor {
        val downloaded = sp.getString("actual", "").orEmpty()
        val file = File(dir, "$downloaded.jar")
        if (downloaded.isNotBlank() && file.exists() && newer(downloaded, bundledVersion) && !isBad(downloaded)) {
            runCatching { return load(file, downloaded, true) }
                .onFailure { markBad(downloaded, it) }
        }
        return load(bundledFile(), bundledVersion, false)
    }

    private fun bundledFile(): File {
        val f = File(dir, "incluido-${BuildConfig.VERSION_CODE}.jar")
        if (!f.exists()) {
            dir.listFiles()?.filter { it.name.startsWith("incluido-") }?.forEach { it.setWritable(true); it.delete() }
            val tmp = File(dir, "incluido.tmp")
            ctx.assets.open("motor/motor.jar").use { input -> tmp.outputStream().use { input.copyTo(it) } }
            tmp.renameTo(f)
        }
        f.setReadOnly() // Android 14 exige que el código cargado sea de solo lectura
        return f
    }

    private fun load(file: File, version: String, downloaded: Boolean): Motor {
        file.setReadOnly()
        val loader = ChildFirstLoader(file.absolutePath, ctx.codeCacheDir.absolutePath, MotorHost::class.java.classLoader!!)
        val m = loader.loadClass("uy.eco.musica.motor.MotorImpl").getDeclaredConstructor().newInstance() as Motor
        m.init("es", "UY")
        usingDownloaded = downloaded
        description = "$version (${if (downloaded) "descargado" else "incluido"})"
        return m
    }

    /** Usa el motor. Si uno descargado falla por incompatibilidad, vuelve al incluido y reintenta. */
    fun <T> call(block: (Motor) -> T): T {
        val m = current()
        return try {
            block(m)
        } catch (e: LinkageError) {
            fallBack(e); block(current())
        } catch (e: ClassCastException) {
            fallBack(e); block(current())
        } catch (e: ReflectiveOperationException) {
            fallBack(e); block(current())
        }
    }

    private fun fallBack(e: Throwable) {
        if (!usingDownloaded) throw e
        markBad(sp.getString("actual", "").orEmpty(), e)
        synchronized(this) { motor = load(bundledFile(), bundledVersion, false) }
    }

    private fun isBad(v: String) = sp.getStringSet("malos", emptySet())!!.contains(v)

    private fun markBad(v: String, e: Throwable) {
        if (v.isBlank()) return
        sp.edit().putStringSet("malos", sp.getStringSet("malos", emptySet())!! + v).apply()
        ErrorLog.report("Motor", "Se descartó el motor $v · ${ErrorLog.describe(e)}")
    }

    // ---- Actualización del motor (en segundo plano) ----

    /** Revisa si hay un motor nuevo publicado; si lo hay, lo descarga, lo verifica y lo empieza a usar. Bloquea. */
    fun checkForUpdate(force: Boolean = false) {
        if (!force && System.currentTimeMillis() - sp.getLong("revisado", 0) < CHECK_EVERY_MS) return
        try {
            val info = JSONObject(get(BASE + "motor.json").toString(Charsets.UTF_8))
            sp.edit().putLong("revisado", System.currentTimeMillis()).apply()
            if (info.optInt("api") != API_VERSION) return
            val version = info.getString("version")
            val inUse = sp.getString("actual", "").orEmpty().ifBlank { bundledVersion }
            if (!newer(version, inUse) || !newer(version, bundledVersion) || isBad(version)) return
            val bytes = get(BASE + "motor.jar")
            val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            if (sha != info.getString("sha256")) throw SecurityException("El motor descargado no coincide (sha256)")
            if (!verify(bytes, info.getString("firma"))) throw SecurityException("Firma del motor inválida")
            val file = File(dir, "$version.jar")
            if (file.exists()) { file.setWritable(true); file.delete() }
            file.writeBytes(bytes)
            file.setReadOnly()
            // Se prueba cargarlo antes de adoptarlo.
            val fresh = load(file, version, true)
            synchronized(this) { motor = fresh }
            val old = sp.getString("actual", "").orEmpty()
            sp.edit().putString("actual", version).apply()
            if (old.isNotBlank() && old != version) File(dir, "$old.jar").let { it.setWritable(true); it.delete() }
        } catch (e: Exception) {
            if (e is SecurityException) ErrorLog.report("Motor", ErrorLog.describe(e))
        } catch (e: LinkageError) {
            ErrorLog.report("Motor", "No se pudo cargar el motor nuevo · ${ErrorLog.describe(e)}")
        }
    }

    private fun verify(data: ByteArray, signatureB64: String): Boolean = runCatching {
        val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(PUBLIC_KEY, Base64.DEFAULT)))
        Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(data)
            verify(Base64.decode(signatureB64, Base64.DEFAULT))
        }
    }.getOrDefault(false)

    private fun get(url: String): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            if (conn.responseCode != 200) throw java.io.IOException("Error ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** "v0.27.3+130" es más nuevo que "v0.27.2+125": se compara el extractor y después el número de armado. */
    internal fun newer(a: String, b: String): Boolean {
        if (b.isBlank()) return a.isNotBlank()
        fun parts(v: String): List<Int> {
            val (ver, build) = v.split('+').let { it[0] to it.getOrElse(1) { "0" } }
            return ver.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }.let { it + List(4 - it.size.coerceAtMost(4)) { 0 } } +
                (build.toIntOrNull() ?: 0)
        }
        val pa = parts(a); val pb = parts(b)
        for (i in 0 until minOf(pa.size, pb.size)) if (pa[i] != pb[i]) return pa[i] > pb[i]
        return false
    }
}

/**
 * Carga primero las clases del motor (extractor, Kotlin, etc.) y solo pide a la app las de
 * Android, Java y el contrato. Así el motor trae sus propias versiones de todo.
 */
private class ChildFirstLoader(path: String, optDir: String, private val app: ClassLoader) :
    DexClassLoader(path, optDir, null, app) {

    private val fromApp = listOf(
        "java.", "javax.", "android.", "dalvik.", "libcore.", "sun.", "org.w3c.", "org.xml.", "org.json.",
        "uy.eco.musica.api.",
    )

    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        if (fromApp.any { name.startsWith(it) }) return super.loadClass(name, resolve)
        synchronized(this) {
            findLoadedClass(name)?.let { return it }
            return try {
                findClass(name)
            } catch (e: ClassNotFoundException) {
                super.loadClass(name, resolve)
            }
        }
    }
}
