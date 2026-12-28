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

    private const val REPO = "alfonsocarabajal-pixel/Alfa-music"

    fun start() {
        thread(isDaemon = true, name = "actualizar") {
            while (true) {
                runCatching { check() }
                Thread.sleep(6 * 60 * 60 * 1000L)
            }
        }
    }

    private fun check() {
        if (ready != null) return
        val conn = URL("https://api.github.com/repos/$REPO/releases?per_page=30").openConnection() as HttpURLConnection
        val arr = try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 15_000
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            if (conn.responseCode != 200) return
            JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
        var best: Pair<Int, String>? = null
        for (i in 0 until arr.length()) {
            val r = arr.getJSONObject(i)
            val n = r.optString("tag_name").removePrefix("pc-prueba-").toIntOrNull() ?: continue
            if (!r.optString("tag_name").startsWith("pc-prueba-")) continue
            val assets = r.optJSONArray("assets") ?: continue
            val url = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".msi") }?.optString("browser_download_url") ?: continue
            if (n > Config.BUILD && (best == null || n > best.first)) best = n to url
        }
        val (n, url) = best ?: return
        val dir = File(System.getProperty("java.io.tmpdir"), "AlfaMusic").apply { mkdirs() }
        val file = File(dir, "AlfaMusic-PC-$n.msi")
        if (!file.exists() || file.length() < 1_000_000) {
            val tmp = File(dir, "descargando-$n.part")
            download(url, tmp)
            if (tmp.length() < 1_000_000) { tmp.delete(); return }
            file.delete()
            tmp.renameTo(file)
        }
        // Borra instaladores viejos.
        dir.listFiles()?.filter { it.name.endsWith(".msi") && it != file }?.forEach { it.delete() }
        ready = Update(n, file)
    }

    private fun download(url: String, to: File) {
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
            c.inputStream.use { input -> to.outputStream().use { input.copyTo(it) } }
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
