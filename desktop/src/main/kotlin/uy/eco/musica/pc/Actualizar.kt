package uy.eco.musica.pc

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread
import kotlin.system.exitProcess

/**
 * Actualización automática de la app de PC: al abrir (y cada 6 horas) se fija en GitHub si hay
 * un instalador «pc-prueba-N» más nuevo, lo baja en segundo plano y ofrece instalarlo.
 * El instalador es «por usuario», así que Windows no pide permiso de administrador.
 */
object PcUpdater {
    class Update(val build: Int, val file: File)

    /** Listo para instalar (ya bajado). */
    var ready by mutableStateOf<Update?>(null)
    var installing by mutableStateOf(false)
    var dismissed by mutableStateOf(false)
    /** Mientras se baja la versión nueva: cuánto va (0 a 100). */
    var downloading by mutableStateOf<Int?>(null)
    var downloadingBuild by mutableStateOf(0)
    /** Lo que pasó en la última búsqueda (se ve en Preferencias). */
    var status by mutableStateOf("")

    private val lock = Any()

    private const val REPO = "alfonsocarabajal-pixel/Alfa-music"

    fun start() {
        thread(isDaemon = true, name = "actualizar") {
            while (true) {
                checkNow()
                // Cada media hora (preguntarle a GitHub es liviano; solo se baja si hay algo nuevo).
                Thread.sleep(30 * 60 * 1000L)
            }
        }
    }

    /** Desde Preferencias: «Buscar actualizaciones». */
    fun checkInBackground() = thread(isDaemon = true, name = "actualizar-ya") { checkNow() }

    private fun checkNow() = synchronized(lock) {
        runCatching { check() }.onFailure {
            ui { downloading = null; status = "No se pudo buscar la versión nueva (${it.message ?: it.javaClass.simpleName})" }
        }
    }

    private fun ui(block: () -> Unit) = javax.swing.SwingUtilities.invokeLater(block)

    private fun check() {
        ui { if (ready == null) status = "Buscando…" }
        val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
        val arr = try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) throw java.io.IOException("GitHub respondió ${conn.responseCode}")
            JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
        var best: Triple<Int, String, Long>? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val n = r.optString("tag_name").removePrefix("pc-prueba-").toIntOrNull() ?: continue
            if (!r.optString("tag_name").startsWith("pc-prueba-")) continue
            val assets = r.optJSONArray("assets") ?: continue
            val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".msi") } ?: continue
            val url = asset.optString("browser_download_url")
            if (url.isBlank()) continue
            if (n > Config.BUILD && (best == null || n > best.first)) best = Triple(n, url, asset.optLong("size"))
        }
        val (n, url, size) = best ?: run { ui { status = "Tenés la última versión (1.0.${Config.BUILD})" }; return }
        // Ya está lista la última: nada que hacer. Si salió otra más nueva, se baja esa (siempre la última).
        if ((ready?.build ?: 0) >= n) return
        val dir = File(System.getProperty("java.io.tmpdir"), "AlfaMusic").apply { mkdirs() }
        val file = File(dir, "AlfaMusic-PC-$n.msi")
        // Si quedó a medio bajar (o de otro tamaño), se baja de nuevo.
        if (!file.exists() || (size > 0 && file.length() != size) || file.length() < 1_000_000) {
            val tmp = File(dir, "descargando-$n.part")
            ui { downloadingBuild = n; downloading = 0; status = "Bajando la versión 1.0.$n…" }
            download(url, tmp, size)
            if (tmp.length() < 1_000_000 || (size > 0 && tmp.length() != size)) {
                tmp.delete()
                throw java.io.IOException("la descarga quedó incompleta")
            }
            file.delete()
            if (!tmp.renameTo(file)) throw java.io.IOException("no se pudo guardar el instalador")
        }
        // Borra instaladores viejos.
        dir.listFiles()?.filter { it.name.endsWith(".msi") && it != file }?.forEach { it.delete() }
        val u = Update(n, file)
        ui { downloading = null; ready = u; dismissed = false; status = "Versión 1.0.$n lista para instalar" }
    }

    private fun download(url: String, to: File, size: Long) {
        var u = URL(url)
        repeat(5) {
            val c = u.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 60_000
            val code = c.responseCode
            if (code in 300..399) {
                u = URL(u, c.getHeaderField("Location")); c.disconnect(); return@repeat
            }
            if (code != 200) { c.disconnect(); throw java.io.IOException("la descarga respondió $code") }
            val total = size.takeIf { it > 0 } ?: c.contentLengthLong
            c.inputStream.use { input ->
                to.outputStream().use { out ->
                    val buf = ByteArray(256 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val r = input.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        done += r
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pct != shown) { shown = pct; ui { downloading = pct } }
                    }
                }
            }
            c.disconnect()
            return
        }
    }

    /**
     * Instala la versión nueva: un script chiquito espera a que la app se cierre, corre el instalador
     * (con su barra de progreso) y vuelve a abrir Alfa Music.
     */
    fun install() {
        val u = ready ?: return
        installing = true
        val exe = System.getProperty("jpackage.app-path")
            ?: File(System.getenv("LOCALAPPDATA") ?: "", "Alfa Music\\Alfa Music.exe").path
        val script = File(u.file.parentFile, "actualizar.cmd")
        script.writeText(
            "@echo off\r\n" +
                "ping -n 3 127.0.0.1 >nul\r\n" + // espera a que la app se cierre
                "msiexec /i \"${u.file.path}\" /passive /norestart\r\n" +
                "start \"\" \"$exe\"\r\n"
        )
        ProcessBuilder("cmd", "/c", script.path)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        Player.runCatching { stop() }
        exitProcess(0)
    }
}

/** Aviso arriba: «Hay una versión nueva → Actualizar». */
@Composable
fun UpdateBanner(modifier: Modifier = Modifier) {
    PcUpdater.downloading?.let { pct ->
        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = RoundedCornerShape(16.dp), shadowElevation = 4.dp,
            modifier = modifier.padding(12.dp)) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Bajando la versión nueva (1.0.${PcUpdater.downloadingBuild})… $pct %", style = MaterialTheme.typography.bodySmall)
            }
        }
        return
    }
    val u = PcUpdater.ready ?: return
    if (PcUpdater.dismissed) return
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer,
        shape = RoundedCornerShape(16.dp),
        shadowElevation = 8.dp,
        modifier = modifier.padding(12.dp),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Hay una versión nueva de Alfa Music (1.0.${u.build})", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.width(12.dp))
            if (PcUpdater.installing) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            else {
                TextButton(onClick = { PcUpdater.dismissed = true }) { Text("Después") }
                Button(onClick = { PcUpdater.install() }) { Text("Actualizar") }
            }
        }
    }
}
