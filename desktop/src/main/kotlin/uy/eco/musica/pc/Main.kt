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
@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    // La compilación abre la app así para revisar que el instalador tenga todo lo que hace falta.
    if (args.firstOrNull() == "--autoprueba") {
        val out = java.io.File(args.getOrElse(1) { "autoprueba.txt" })
        runCatching { AutoPrueba.run(out) }.onFailure { out.writeText("FALLA   arranque: ${it.stackTraceToString().take(3000)}\nRESULTADO: FALLA\n") }
        kotlin.system.exitProcess(0)
    }
    // Arranca el motor de YouTube en segundo plano (así la primera búsqueda es rápida).
    Thread({ runCatching { Motor.impl } }, "motor").apply { isDaemon = true }.start()
    // Se fija si hay una versión nueva de la app de PC (y la baja en segundo plano).
    PcUpdater.start()
    // Cada minuto: «usando la app» (para el administrador) y dedicatorias nuevas.
    Background.start()
    // Teclas multimedia aunque la app esté minimizada.
    MediaKeys.start()
    // Busca teles con Alfa Music y Chromecast en el wifi.
    Tele.startDiscovery()
    // El tema que está pasando la radio («¿Qué tema es?»).
    OnAir.start()
    application {
        val state = rememberWindowState(size = DpSize(1100.dp, 760.dp))
        // Si algo falla, no se cierra la app: queda anotado y se avisa abajo.
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides
                androidx.compose.ui.window.WindowExceptionHandlerFactory { _ ->
                    androidx.compose.ui.window.WindowExceptionHandler { e -> Fallas.report(e) }
                },
        ) {
        Window(
            onCloseRequest = { Player.engine.stop(); Tele.disconnect(); exitApplication() },
            state = state,
            title = "Alfa Music",
            icon = painterResource("alfa.png"),
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown) return@Window false
                when {
                    // Teclas multimedia del teclado (con la ventana activa), si Windows no nos las dio ya.
                    e.key == Key.MediaPlayPause && !MediaKeys.playPause() -> { Player.toggle(); true }
                    e.key == Key.MediaNext && !MediaKeys.nextKey() -> { Player.next(); true }
                    e.key == Key.MediaPrevious && !MediaKeys.previousKey() -> { Player.previous(); true }
                    e.key == Key.MediaStop && !MediaKeys.stopKey() -> { Player.stop(); true }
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
}
