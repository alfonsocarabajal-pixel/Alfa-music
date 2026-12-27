package uy.eco.musica

import android.view.KeyEvent as AndroidKey
import androidx.activity.compose.BackHandler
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
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay

object Effects {
    private fun sp(c: android.content.Context) = c.applicationContext.getSharedPreferences("alfa", android.content.Context.MODE_PRIVATE)
    fun last(c: android.content.Context) = runCatching { Effect.valueOf(sp(c).getString("efecto", "BARRAS")!!) }.getOrDefault(Effect.BARRAS)
    fun save(c: android.content.Context, e: Effect) = sp(c).edit().putString("efecto", e.name).apply()
}

/**
 * Efectos a pantalla completa (tele). ◀ ▶ cambian de efecto; las teclas de música siguen manejando
 * la música; cualquier otra tecla (o tocar) cierra.
 */
@Composable
fun EffectsScreen(ui: PlayerUi, onExit: () -> Unit) {
    val context = LocalContext.current
    var index by remember { mutableIntStateOf(Effects.last(context).ordinal) }
    val effect = Effect.entries[index]
    var showInfo by remember { mutableStateOf(true) }
    var infoKey by remember { mutableIntStateOf(0) }
    LaunchedEffect(infoKey) { showInfo = true; delay(4000); showInfo = false }
    DisposableEffect(Unit) {
        Sound.active = true
        Sound.latencyMs = 300
        onDispose { Sound.active = false; Sound.clear() }
    }
    BackHandler(onBack = onExit)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    fun change(d: Int) {
        index = (index + d + Effect.entries.size) % Effect.entries.size
        Effects.save(context, Effect.entries[index])
        infoKey++
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .clickable { change(1) } // en el celular: tocar cambia de efecto
            .onPreviewKeyEvent { e ->
                val up = e.nativeKeyEvent.action == AndroidKey.ACTION_UP
                when (e.nativeKeyEvent.keyCode) {
                    AndroidKey.KEYCODE_DPAD_RIGHT -> { if (up) change(1); true }
                    AndroidKey.KEYCODE_DPAD_LEFT -> { if (up) change(-1); true }
                    AndroidKey.KEYCODE_DPAD_UP, AndroidKey.KEYCODE_DPAD_DOWN, AndroidKey.KEYCODE_DPAD_CENTER, AndroidKey.KEYCODE_ENTER -> {
                        if (up) infoKey++; true
                    }
                    AndroidKey.KEYCODE_MEDIA_PLAY_PAUSE, AndroidKey.KEYCODE_MEDIA_PLAY, AndroidKey.KEYCODE_MEDIA_PAUSE,
                    AndroidKey.KEYCODE_MEDIA_NEXT, AndroidKey.KEYCODE_MEDIA_PREVIOUS,
                    AndroidKey.KEYCODE_CHANNEL_UP, AndroidKey.KEYCODE_CHANNEL_DOWN,
                    AndroidKey.KEYCODE_VOLUME_UP, AndroidKey.KEYCODE_VOLUME_DOWN, AndroidKey.KEYCODE_VOLUME_MUTE -> false
                    else -> { if (up) onExit(); true }
                }
            }
    ) {
        EffectCanvas(effect, Modifier.fillMaxSize())
        AnimatedVisibility(showInfo, enter = fadeIn(), exit = fadeOut(), modifier = Modifier.align(Alignment.BottomCenter)) {
            Box(
                Modifier.fillMaxWidth()
                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.7f))))
                    .padding(start = 48.dp, end = 48.dp, top = 60.dp, bottom = 32.dp)
            ) {
                val item = ui.current
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item?.mediaMetadata?.title?.toString().orEmpty(), color = Color.White, fontSize = 24.sp,
                            fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(item?.mediaMetadata?.artist?.toString().orEmpty(), color = Color.White.copy(alpha = 0.75f), fontSize = 16.sp, maxLines = 1)
                    }
                    Text("◀  ${effect.title}  ▶", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
