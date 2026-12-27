package uy.eco.musica.pc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

/** Pantalla de efectos de la PC (se abre con ✨ en la barra de abajo). */
object Fx {
    var open by mutableStateOf(false)
}

/** Efectos al ritmo de la música, en toda la ventana. ◀ ▶ o clic cambian; Esc cierra. */
@Composable
fun PcEffects() {
    var index by remember { mutableIntStateOf(runCatching { Effect.valueOf(Store.get("efecto", "BARRAS")) }.getOrDefault(Effect.BARRAS).ordinal) }
    val effect = Effect.entries[index]
    var info by remember { mutableIntStateOf(0) }
    var showInfo by remember { mutableStateOf(true) }
    LaunchedEffect(info) { showInfo = true; delay(4000); showInfo = false }
    DisposableEffect(Unit) {
        Sound.active = true
        onDispose { Sound.active = false; Sound.clear() }
    }
    fun change(d: Int) {
        index = (index + d + Effect.entries.size) % Effect.entries.size
        Store.put("efecto", Effect.entries[index].name)
        info++
    }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Box(
        Modifier.fillMaxSize().background(Color.Black)
            .focusRequester(focus).focusable()
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyUp) return@onKeyEvent false
                when (e.key) {
                    Key.DirectionRight -> { change(1); true }
                    Key.DirectionLeft -> { change(-1); true }
                    Key.Escape -> { Fx.open = false; true }
                    Key.Spacebar -> { Player.toggle(); true }
                    else -> false
                }
            }
            .clickable { change(1) }
    ) {
        EffectCanvas(effect, Modifier.fillMaxSize())
        IconButton(onClick = { Fx.open = false }, modifier = Modifier.align(Alignment.TopEnd).padding(12.dp)) {
            Icon(Icons.Default.Close, "Cerrar", tint = Color.White.copy(alpha = 0.7f))
        }
        AnimatedVisibility(showInfo, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Box(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                    .padding(start = 40.dp, end = 40.dp, top = 50.dp, bottom = 28.dp)
            ) {
                val item = Player.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item?.song?.title.orEmpty(), color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item?.song?.artist.orEmpty(), color = Color.White.copy(alpha = 0.75f), fontSize = 15.sp, maxLines = 1)
                    }
                    Text("◀  ${effect.title}  ▶   ·   clic o flechas para cambiar, Esc para salir",
                        color = Color.White.copy(alpha = 0.85f), fontSize = 15.sp)
                }
            }
        }
    }
}
