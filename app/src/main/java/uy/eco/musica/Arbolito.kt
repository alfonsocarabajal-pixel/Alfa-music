package uy.eco.musica

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Las fiestas: del 24 de diciembre al 1.º de enero inclusive. */
fun isChristmas(day: LocalDate = LocalDate.now()) =
    (day.monthValue == 12 && day.dayOfMonth >= 24) || (day.monthValue == 1 && day.dayOfMonth == 1)

/** Un arbolito de Navidad con luces que titilan y la estrella arriba. */
@Composable
fun ChristmasTree(size: Dp = 30.dp, onClick: () -> Unit) {
    val t = rememberInfiniteTransition(label = "luces")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1600, easing = LinearEasing), RepeatMode.Restart), label = "fase")
    val lights = listOf(Color(0xFFFF4D6D), Color(0xFFFFD60A), Color(0xFF4CC9F0), Color(0xFFFF9F1C), Color(0xFFB5FF6B))
    Canvas(Modifier.size(size).clickable(onClick = onClick)) {
        val w = this.size.width
        val h = this.size.height
        // Tronco
        drawRect(Color(0xFF7A4A2A), topLeft = Offset(w * 0.44f, h * 0.84f), size = androidx.compose.ui.geometry.Size(w * 0.12f, h * 0.14f))
        // Tres pisos de ramas
        val green = listOf(Color(0xFF1E7A44), Color(0xFF239152), Color(0xFF2BA85F))
        for (i in 0 until 3) {
            val top = h * (0.12f + i * 0.2f)
            val bottom = h * (0.48f + i * 0.18f)
            val half = w * (0.22f + i * 0.12f)
            val p = Path().apply { moveTo(w / 2, top); lineTo(w / 2 - half, bottom); lineTo(w / 2 + half, bottom); close() }
            drawPath(p, green[i])
        }
        // Luces que titilan (cada una a su ritmo)
        val spots = listOf(0.42f to 0.38f, 0.58f to 0.5f, 0.38f to 0.6f, 0.62f to 0.7f, 0.45f to 0.78f, 0.3f to 0.8f, 0.7f to 0.82f)
        spots.forEachIndexed { i, (x, y) ->
            val a = 0.35f + 0.65f * ((sin(2 * PI * (phase + i / spots.size.toFloat())) + 1) / 2).toFloat()
            drawCircle(lights[i % lights.size].copy(alpha = a), radius = w * 0.05f, center = Offset(w * x, h * y))
        }
        // Estrella
        val cx = w / 2
        val cy = h * 0.1f
        val r = w * 0.11f
        val star = Path()
        for (k in 0 until 10) {
            val rad = if (k % 2 == 0) r else r * 0.45f
            val ang = -PI / 2 + k * PI / 5
            val px = cx + (rad * cos(ang)).toFloat()
            val py = cy + (rad * sin(ang)).toFloat()
            if (k == 0) star.moveTo(px, py) else star.lineTo(px, py)
        }
        star.close()
        drawPath(star, Color(0xFFFFD60A))
    }
}
