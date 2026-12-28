package uy.eco.musica.pc

import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.win32.StdCallLibrary
import javax.swing.SwingUtilities

/**
 * Teclas multimedia del teclado (⏯ ⏭ ⏮ ⏹) aunque la app esté minimizada o en otra ventana.
 * Se registran como «teclas rápidas» de Windows: la app no mira ninguna otra tecla.
 * Si otro programa ya las tomó (por ejemplo Spotify abierto), siguen andando con la ventana activa.
 */
object MediaKeys {
    /** Las teclas que Windows nos dio (esas la ventana no las vuelve a atender, para no hacer doble pausa). */
    @Volatile private var taken: Set<Int> = emptySet()

    fun playPause() = 1 in taken
    fun nextKey() = 2 in taken
    fun previousKey() = 3 in taken
    fun stopKey() = 4 in taken

    private const val WM_HOTKEY = 0x0312
    private const val MOD_NOREPEAT = 0x4000
    private val keys = mapOf(
        1 to 0xB3, // reproducir / pausa
        2 to 0xB0, // siguiente
        3 to 0xB1, // anterior
        4 to 0xB2, // detener
    )

    @Suppress("FunctionName")
    interface User32 : StdCallLibrary {
        fun RegisterHotKey(hWnd: Pointer?, id: Int, fsModifiers: Int, vk: Int): Boolean
        fun GetMessageW(msg: Msg, hWnd: Pointer?, min: Int, max: Int): Int
    }

    @Structure.FieldOrder("hWnd", "message", "wParam", "lParam", "time", "x", "y", "lPrivate")
    class Msg : Structure() {
        @JvmField var hWnd: Pointer? = null
        @JvmField var message: Int = 0
        @JvmField var wParam: Long = 0
        @JvmField var lParam: Long = 0
        @JvmField var time: Int = 0
        @JvmField var x: Int = 0
        @JvmField var y: Int = 0
        @JvmField var lPrivate: Int = 0
    }

    fun start() {
        if (!System.getProperty("os.name").orEmpty().startsWith("Windows")) return
        // Las teclas quedan atadas al hilo que las registra: ese mismo hilo espera los avisos.
        Thread({
            runCatching {
                val u = Native.load("user32", User32::class.java)
                // Si alguna no se pudo tomar (otro programa la tiene), esa la sigue atendiendo la ventana.
                taken = keys.filter { (id, vk) -> u.RegisterHotKey(null, id, MOD_NOREPEAT, vk) }.keys
                if (taken.isEmpty()) return@runCatching
                val msg = Msg()
                while (u.GetMessageW(msg, null, 0, 0) > 0) {
                    if (msg.message != WM_HOTKEY) continue
                    val id = msg.wParam.toInt()
                    SwingUtilities.invokeLater {
                        when (id) {
                            1 -> Player.toggle()
                            2 -> Player.next()
                            3 -> Player.previous()
                            4 -> Player.stop()
                        }
                    }
                }
            }
        }, "teclas-multimedia").apply { isDaemon = true }.start()
    }
}
