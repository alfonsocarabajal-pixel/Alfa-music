package uy.eco.musica.pc

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

/** Alfa Music para Windows. */
fun main() {
    // Arranca el motor de YouTube en segundo plano (así la primera búsqueda es rápida).
    Thread({ runCatching { Motor.impl } }, "motor").apply { isDaemon = true }.start()
    // Se fija si hay una versión nueva de la app de PC (y la baja en segundo plano).
    PcUpdater.start()
    // Cada minuto: «usando la app» (para el administrador) y dedicatorias nuevas.
    Background.start()
    application {
        val state = rememberWindowState(size = DpSize(1100.dp, 760.dp))
        Window(
            onCloseRequest = { Player.engine.stop(); exitApplication() },
            state = state,
            title = "Alfa Music",
            icon = painterResource("alfa.png"),
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                when {
                    // Teclas multimedia del teclado (con la ventana activa).
                    e.key == Key.MediaPlayPause -> { Player.toggle(); true }
                    e.key == Key.MediaNext -> { Player.next(); true }
                    e.key == Key.MediaPrevious -> { Player.previous(); true }
                    e.key == Key.MediaStop -> { Player.stop(); true }
                    // Ctrl + espacio / flechas: controles.
                    e.isCtrlPressed && e.key == Key.Spacebar -> { Player.toggle(); true }
                    e.isCtrlPressed && e.key == Key.DirectionRight -> { Player.next(); true }
                    e.isCtrlPressed && e.key == Key.DirectionLeft -> { Player.previous(); true }
                    else -> false
                }
            },
        ) {
            App()
        }
    }
}
