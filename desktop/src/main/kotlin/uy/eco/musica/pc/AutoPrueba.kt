package uy.eco.musica.pc

import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import org.bytedeco.javacv.FFmpegFrameGrabber
import java.io.File
import java.net.InetAddress
import java.net.URL
import javax.jmdns.JmDNS
import javax.net.ssl.HttpsURLConnection
import javax.sound.sampled.AudioSystem

/**
 * Autoprueba del instalador: la compilación abre la app ya armada con «--autoprueba» y se fija
 * que todo lo que necesita esté adentro (partes de Java, FFmpeg, conexión segura, etc.).
 * Así, si al achicar el instalador quedó algo afuera, la falla aparece en GitHub y no en la compu.
 */
object AutoPrueba {
    @Suppress("FunctionName")
    interface Kernel32 : StdCallLibrary { fun GetCurrentProcessId(): Int }

    fun run(out: File) {
        val lines = mutableListOf<String>()
        var failed = false

        fun missingPiece(e: Throwable): Boolean =
            generateSequence(e) { it.cause }.any { it is LinkageError || it is ClassNotFoundException }

        /** [must]: si falla, no se publica. Si falla por una parte que falta, tampoco (aunque no sea obligatoria). */
        fun probar(name: String, must: Boolean, block: () -> Any?) {
            val r = runCatching(block)
            r.onSuccess { lines += "OK      $name: $it" }
            r.onFailure { e ->
                val fatal = must || missingPiece(e)
                if (fatal) failed = true
                lines += (if (fatal) "FALLA   " else "AVISO   ") + "$name: $e"
            }
        }

        probar("FFmpeg", true) { FFmpegFrameGrabber.tryLoad(); "cargado" }
        probar("Conexión segura", true) {
            val c = URL("https://firestore.googleapis.com/").openConnection() as HttpsURLConnection
            c.connectTimeout = 15_000; c.readTimeout = 15_000
            "HTTP ${c.responseCode}".also { c.disconnect() }
        }
        probar("Preferencias (largas)", true) {
            val big = "x".repeat(20_000) + "fin"
            Store.put("autoprueba", big)
            val ok = Store.get("autoprueba") == big
            Store.remove("autoprueba")
            check(ok) { "no se recuperó igual" }
            "ok"
        }
        probar("Dibujo (Skia)", true) { org.jetbrains.skia.Surface.makeRasterN32Premul(8, 8).close(); "ok" }
        probar("Windows (JNA)", true) { "proceso " + Native.load("kernel32", Kernel32::class.java).GetCurrentProcessId() }
        probar("Chromecast (mensajes)", true) {
            val m = CastWire.decode(CastWire.encode("a", "b", "urn:x", "{\"type\":\"PING\"}"))
            check(m.src == "a" && m.dst == "b" && m.ns == "urn:x" && m.payload == "{\"type\":\"PING\"}") { "no coincide" }
            "ok"
        }
        probar("Buscar teles (mDNS)", false) { JmDNS.create(InetAddress.getLocalHost(), "autoprueba").use { "ok" } }
        probar("Sonido", false) { "${AudioSystem.getMixerInfo().size} salidas" }
        probar("Búsqueda en YouTube", false) { "${Motor.impl.search("Los Iracundos").size} resultados" }
        probar("Audio de YouTube", false) { Motor.impl.resolve("kJQP7kiw5Fk").url.take(30) + "…" }
        probar("Título de una radio", false) { OnAir.icyTitle("https://streamingcasazorrilla.innovanexo.com:8000/montecarlo.mp3") ?: "no informa" }
        probar("Decodificar una radio", false) {
            val g = FFmpegFrameGrabber("https://streamingcasazorrilla.innovanexo.com:8000/montecarlo.mp3")
            g.setOption("rw_timeout", "15000000")
            g.start()
            var samples = 0
            repeat(50) { g.grabSamples()?.let { samples++ } }
            g.stop(); g.release()
            "$samples bloques de audio"
        }
        out.writeText(lines.joinToString("\n") + "\n" + (if (failed) "RESULTADO: FALLA" else "RESULTADO: OK") + "\n")
    }
}
