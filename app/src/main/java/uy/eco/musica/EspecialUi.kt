package uy.eco.musica

import android.media.MediaPlayer
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private val PartyColors = listOf(
    Color(0xFFFF2D95), Color(0xFFFF7A1A), Color(0xFFFFD60A), Color(0xFF16D9C5), Color(0xFF7B2FF7),
)
private val ConfettiColors = listOf(
    Color.White, Color(0xFFFFD60A), Color(0xFFFF2D95), Color(0xFF16D9C5),
    Color(0xFF7B2FF7), Color(0xFFFF7A1A), Color(0xFF3A86FF),
)
private val TitleFont = FontFamily(Font(R.font.especial_titulo))
private val Purple = Color(0xFF7B2FF7)

private class Piece(
    var x: Float, var y: Float, var vx: Float, var vy: Float,
    val w: Float, val h: Float, var r: Float, val vr: Float, val color: Color,
)

/** El cartel de la fecha especial: pantalla completa, colores que cambian, confeti y fanfarria. */
@Composable
fun EspecialOverlay(onClose: () -> Unit) {
    val context = LocalContext.current
    val (line1, line2) = remember { Especial.datos(context)?.lines ?: ("" to "") }
    BackHandler(onBack = onClose)

    // Fanfarria (una vez al abrir).
    DisposableEffect(Unit) {
        val player = runCatching { MediaPlayer.create(context, R.raw.aviso_sonido) }.getOrNull()
        player?.setOnCompletionListener { it.release() }
        runCatching { player?.start() }
        onDispose { runCatching { player?.release() } }
    }

    // Fondo: degradé de colores vivos que se desplaza.
    val shift by rememberInfiniteTransition(label = "fondo").animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(6000, easing = LinearEasing), RepeatMode.Reverse),
        label = "corrimiento",
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.linearGradient(
                    colors = PartyColors + PartyColors.first(),
                    start = Offset(-1500f * shift, -1500f * shift),
                    end = Offset(1500f + 1500f * (1 - shift), 3000f),
                )
            )
            // Bloquea los toques a la app de abajo.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
        contentAlignment = Alignment.Center,
    ) {
        Confetti()
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            PopLine(line1, 46, startMs = 300)
            Spacer(Modifier.height(6.dp))
            Pulse(startMs = 1800) { PopLine(line2, 92, startMs = 1100) }
            Spacer(Modifier.height(44.dp))
            val alpha = remember { Animatable(0f) }
            LaunchedEffect(Unit) { delay(2200); alpha.animateTo(1f, tween(400)) }
            Button(
                onClick = onClose,
                modifier = Modifier.graphicsLayer { this.alpha = alpha.value },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Purple),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 30.dp, vertical = 12.dp),
            ) { Text("¡Gracias! 🎉", fontWeight = FontWeight.ExtraBold, fontSize = 17.sp) }
        }
    }
}

/** Una línea del título: cada letra aparece con un rebote, una detrás de otra. */
@Composable
private fun PopLine(text: String, sizeSp: Int, startMs: Int) {
    val style = TextStyle(
        fontFamily = TitleFont, fontSize = sizeSp.sp, color = Color.White,
        shadow = Shadow(Purple, Offset(0f, 10f), 0f),
    )
    Row(horizontalArrangement = Arrangement.Center) {
        text.forEachIndexed { i, c ->
            val scale = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                delay((startMs + i * 80).toLong())
                scale.animateTo(1f, spring(dampingRatio = 0.45f, stiffness = 300f))
            }
            Text(
                if (c == ' ') " " else c.toString(),
                style = style,
                modifier = Modifier.graphicsLayer {
                    scaleX = scale.value; scaleY = scale.value
                    rotationZ = (1 - scale.value) * -20f
                },
            )
        }
    }
}

/** Late suavemente (para el nombre). */
@Composable
private fun Pulse(startMs: Int, content: @Composable () -> Unit) {
    val t by rememberInfiniteTransition(label = "latido").animateFloat(
        0f, 1f, infiniteRepeatable(tween(1200), RepeatMode.Reverse), label = "latido",
    )
    var started by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(startMs.toLong()); started = true }
    val k = if (started) t else 0f
    Box(Modifier.graphicsLayer { scaleX = 1f + 0.07f * k; scaleY = 1f + 0.07f * k; rotationZ = -2f * k }) {
        content()
    }
}

/** Confeti: dos ráfagas desde las esquinas de abajo y una lluvia que no para. */
@Composable
private fun Confetti() {
    val pieces = remember { ArrayList<Piece>() }
    var frame by remember { mutableLongStateOf(0L) }
    var size by remember { androidx.compose.runtime.mutableStateOf(Size.Zero) }

    fun burst(x: Float, y: Float, dir: Int, density: Float) {
        repeat(70) {
            val a = ((-90 + dir * 25 + (Random.nextFloat() - .5f) * 70) * PI / 180).toFloat()
            val v = (8 + Random.nextFloat() * 9) * density
            pieces += Piece(
                x, y, cos(a) * v, sin(a) * v,
                (6 + Random.nextFloat() * 6) * density, (9 + Random.nextFloat() * 8) * density,
                Random.nextFloat() * 6, (Random.nextFloat() - .5f) * .3f, ConfettiColors[it % ConfettiColors.size],
            )
        }
    }

    LaunchedEffect(size) {
        if (size == Size.Zero) return@LaunchedEffect
        val d = size.width / 360f
        burst(0f, size.height, 1, d); burst(size.width, size.height, -1, d)
        var second = false
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { now ->
                if (!second && now - start > 700_000_000L) {
                    second = true
                    burst(0f, size.height, 1, d); burst(size.width, size.height, -1, d)
                }
                repeat(2) {
                    pieces += Piece(
                        Random.nextFloat() * size.width, -20f, (Random.nextFloat() - .5f) * 2 * d,
                        (2 + Random.nextFloat() * 2) * d, (6 + Random.nextFloat() * 5) * d,
                        (9 + Random.nextFloat() * 6) * d, Random.nextFloat() * 6, (Random.nextFloat() - .5f) * .2f,
                        ConfettiColors[Random.nextInt(ConfettiColors.size)],
                    )
                }
                val it = pieces.iterator()
                while (it.hasNext()) {
                    val p = it.next()
                    p.vy = min(p.vy + .25f * d, 6f * d); p.vx *= .99f
                    p.x += p.vx; p.y += p.vy; p.r += p.vr
                    if (p.y > size.height + 40) it.remove()
                }
                frame = now
            }
        }
    }

    Canvas(Modifier.fillMaxSize()) {
        if (size != this.size) size = this.size
        frame // se vuelve a dibujar en cada cuadro
        for (p in pieces) {
            rotate(p.r * 57.3f, Offset(p.x, p.y)) {
                val squash = kotlin.math.abs(cos(p.r * 2))
                drawRect(
                    p.color,
                    topLeft = Offset(p.x - p.w / 2, p.y - p.h * squash / 2),
                    size = Size(p.w, p.h * squash),
                )
            }
        }
    }
}
