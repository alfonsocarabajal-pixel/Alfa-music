package uy.eco.musica.pc

import java.io.File
import java.time.LocalDateTime
import javax.swing.SwingUtilities

/** Errores inesperados: se anotan en %TEMP%\AlfaMusic\errores.txt y se avisa sin cerrar la app. */
object Fallas {
    fun report(e: Throwable) {
        runCatching {
            val dir = File(System.getProperty("java.io.tmpdir"), "AlfaMusic").apply { mkdirs() }
            val f = File(dir, "errores.txt")
            if (f.length() > 500_000) f.delete()
            f.appendText("${LocalDateTime.now()} · versión ${Config.VERSION}\n${e.stackTraceToString().take(4000)}\n\n")
        }
        SwingUtilities.invokeLater { runCatching { Toast.show("Algo falló, pero la app sigue andando (${e.javaClass.simpleName})") } }
    }
}
