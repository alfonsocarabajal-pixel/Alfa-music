package uy.eco.musica

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/**
 * El fondo del widget.
 *  - Mientras suena un tema: su carátula, difuminada y oscurecida (como la pantalla bloqueada).
 *  - Si no suena nada (o es una radio): un fondo del momento, dibujado acá mismo (sin bajar nada):
 *    el de una fecha especial si hoy es una, o si no, según la estación y la hora (y notitas el finde).
 */
object WidgetLook {

    /** Un tema de fondo. [label]: lo que se muestra en el widget (solo en fechas especiales). */
    class Theme(
        val key: String,
        val label: String?,
        val colors: IntArray,
        val accents: IntArray,
        val motif: String,
        val extraMotif: String? = null,
    )

    class DateRule(val id: String, val rule: String, val label: String, val colors: IntArray, val accents: IntArray, val motif: String)

    // ── Fechas especiales (en assets/fondos.json; Firebase puede mandar una lista nueva) ──

    @Volatile private var dates: List<DateRule>? = null

    fun reset() {
        dates = null
        cache.clear()
    }

    private fun dates(context: Context): List<DateRule> = dates ?: synchronized(this) {
        dates ?: (Content.cachedBackgrounds(context)?.let { runCatching { parseDates(it) }.getOrNull() }?.takeIf { it.isNotEmpty() }
            ?: runCatching { parseDates(context.assets.open("fondos.json").bufferedReader().use { it.readText() }) }.getOrDefault(emptyList()))
            .also { dates = it }
    }

    fun parseDates(json: String): List<DateRule> {
        val arr = JSONObject(json).getJSONArray("fechas")
        fun colors(o: JSONObject, k: String): IntArray {
            val a = o.getJSONArray(k)
            return IntArray(a.length()) { Color.parseColor(a.getString(it)) }
        }
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            DateRule(o.getString("id"), o.getString("regla"), o.getString("nombre"), colors(o, "colores"), colors(o, "acentos"), o.optString("motivo", "luces"))
        }
    }

    /** ¿La regla de fecha incluye [day]? */
    fun matches(rule: String, day: LocalDate): Boolean = runCatching {
        val p = rule.split(":")
        when {
            p[0] == "pascua" -> {
                val e = easter(day.year)
                val from = e.plusDays(p[1].toLong())
                val to = e.plusDays(p.getOrElse(2) { p[1] }.toLong())
                !day.isBefore(from) && !day.isAfter(to)
            }
            p[0] == "domingo" -> {
                val month = p[1].toInt()
                val n = p[2].toInt()
                day == LocalDate.of(day.year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, DayOfWeek.SUNDAY))
            }
            else -> {
                val from = MonthDay.parse("--" + p[0])
                val to = MonthDay.parse("--" + p.getOrElse(1) { p[0] })
                val d = MonthDay.from(day)
                // Puede cruzar el año (31/12 al 1/1).
                if (!from.isAfter(to)) !d.isBefore(from) && !d.isAfter(to) else !d.isBefore(from) || !d.isAfter(to)
            }
        }
    }.getOrDefault(false)

    /** Domingo de Pascua (algoritmo gregoriano). */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    // ── Días comunes: estación (hemisferio sur) y momento del día ──

    private fun season(day: LocalDate): String {
        val md = MonthDay.from(day)
        return when {
            !md.isBefore(MonthDay.of(12, 21)) || md.isBefore(MonthDay.of(3, 21)) -> "verano"
            md.isBefore(MonthDay.of(6, 21)) -> "otonio"
            md.isBefore(MonthDay.of(9, 21)) -> "invierno"
            else -> "primavera"
        }
    }

    private fun part(hour: Int) = when (hour) {
        in 0..5 -> "madrugada"
        in 6..11 -> "manana"
        in 12..18 -> "tarde"
        else -> "noche"
    }

    private fun c(vararg hex: String) = IntArray(hex.size) { Color.parseColor(hex[it]) }

    private val BASE: Map<String, Map<String, IntArray>> = mapOf(
        "verano" to mapOf(
            "madrugada" to c("#0B1D3A", "#1E3A5F"), "manana" to c("#1C6E8C", "#E0904A"),
            "tarde" to c("#C2502E", "#6A2650"), "noche" to c("#1A1446", "#4B1D5E"),
        ),
        "otonio" to mapOf(
            "madrugada" to c("#1B1424", "#3A2A3F"), "manana" to c("#6B4E2E", "#B07A34"),
            "tarde" to c("#8C3B1F", "#3E2723"), "noche" to c("#20141A", "#4A2C2A"),
        ),
        "invierno" to mapOf(
            "madrugada" to c("#0A1628", "#1B2B44"), "manana" to c("#2E4A6B", "#7891B0"),
            "tarde" to c("#33415C", "#5E4F8A"), "noche" to c("#0D1B2A", "#1B263B"),
        ),
        "primavera" to mapOf(
            "madrugada" to c("#141A2E", "#2C3E50"), "manana" to c("#2E7D5B", "#7FB89A"),
            "tarde" to c("#3F7D6E", "#C27A90"), "noche" to c("#1B2A3A", "#3E3360"),
        ),
    )

    /** El tema de este momento. */
    fun current(context: Context, now: LocalDateTime = LocalDateTime.now()): Theme {
        val day = now.toLocalDate()
        dates(context).firstOrNull { matches(it.rule, day) }?.let {
            return Theme("fecha-${it.id}", it.label, it.colors, it.accents, it.motif)
        }
        val s = season(day)
        val p = part(now.hour)
        val weekend = day.dayOfWeek == DayOfWeek.SATURDAY || day.dayOfWeek == DayOfWeek.SUNDAY
        val motif = when (p) {
            "madrugada" -> "luna"
            "manana" -> "sol"
            "tarde" -> "atardecer"
            else -> "estrellas"
        }
        return Theme(
            key = "$s-$p" + if (weekend) "-finde" else "",
            label = null,
            colors = BASE.getValue(s).getValue(p),
            accents = c("#FFFFFF", "#FFE29A"),
            motif = motif,
            extraMotif = if (weekend) "notas" else null,
        )
    }

    // ── Dibujo ──

    private val cache = java.util.concurrent.ConcurrentHashMap<String, Bitmap>()

    /** Las esquinas solo hace falta redondearlas a mano en Android 11 o anterior (después lo hace el sistema). */
    private val roundCorners get() = Build.VERSION.SDK_INT < 31

    fun themeBitmap(context: Context, theme: Theme, w: Int, h: Int): Bitmap =
        cache.getOrPut("${theme.key}-${LocalDate.now()}-$w-$h") {
            if (cache.size > 12) cache.clear()
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val cv = Canvas(bmp)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), theme.colors[0], theme.colors.last(), Shader.TileMode.CLAMP)
            cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
            p.shader = null
            // La misma «semilla» todo el día: el dibujo no salta cada vez que se actualiza.
            val rnd = Random((theme.key + LocalDate.now()).hashCode())
            drawMotif(context, cv, theme.motif, theme.accents, w, h, rnd)
            theme.extraMotif?.let { drawMotif(context, cv, it, theme.accents, w, h, rnd) }
            scrim(cv, w, h, 0.18f)
            finish(bmp)
        }

    /** La carátula difuminada (se agranda una versión chiquita: queda suave, como la pantalla bloqueada). */
    fun artBitmap(art: Bitmap, w: Int, h: Int): Bitmap {
        val tiny = Bitmap.createScaledBitmap(art, 12, maxOf(4, 12 * h / w), true)
        val mid = Bitmap.createScaledBitmap(tiny, 48, maxOf(16, 48 * h / w), true)
        val bmp = Bitmap.createScaledBitmap(mid, w, h, true).copy(Bitmap.Config.ARGB_8888, true)
        scrim(Canvas(bmp), w, h, 0.42f)
        return finish(bmp)
    }

    /** Oscurece (más abajo, donde van los botones) para que el texto blanco siempre se lea. */
    private fun scrim(cv: Canvas, w: Int, h: Int, alpha: Float) {
        val p = Paint()
        p.shader = LinearGradient(
            0f, 0f, 0f, h.toFloat(),
            Color.argb((alpha * 255).toInt(), 0, 0, 0), Color.argb(((alpha + 0.2f) * 255).toInt().coerceAtMost(255), 0, 0, 0),
            Shader.TileMode.CLAMP,
        )
        cv.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    }

    private fun finish(bmp: Bitmap): Bitmap {
        // Sin transparencia ocupa la mitad (las esquinas las redondea el sistema).
        if (!roundCorners) return bmp.copy(Bitmap.Config.RGB_565, false)
        val out = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = min(bmp.width, bmp.height) * 0.16f
        cv.drawRoundRect(RectF(0f, 0f, bmp.width.toFloat(), bmp.height.toFloat()), r, r, p)
        p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        cv.drawBitmap(bmp, 0f, 0f, p)
        return out
    }

    private fun alpha(color: Int, a: Float) = Color.argb((a * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

    private fun glow(cv: Canvas, x: Float, y: Float, r: Float, color: Int, a: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = RadialGradient(x, y, r, alpha(color, a), alpha(color, 0f), Shader.TileMode.CLAMP)
        cv.drawCircle(x, y, r, p)
    }

    private fun star(cv: Canvas, x: Float, y: Float, r: Float, color: Int) {
        val path = Path()
        for (i in 0 until 10) {
            val rad = if (i % 2 == 0) r else r * 0.45f
            val ang = -PI / 2 + i * PI / 5
            val px = x + (rad * cos(ang)).toFloat()
            val py = y + (rad * sin(ang)).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
        cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun heart(cv: Canvas, x: Float, y: Float, s: Float, color: Int) {
        val path = Path()
        path.moveTo(x, y + s * 0.35f)
        path.cubicTo(x - s, y - s * 0.3f, x - s * 0.35f, y - s, x, y - s * 0.35f)
        path.cubicTo(x + s * 0.35f, y - s, x + s, y - s * 0.3f, x, y + s * 0.35f)
        cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
    }

    private fun drawMotif(context: Context, cv: Canvas, motif: String, acc: IntArray, w: Int, h: Int, rnd: Random) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val u = min(w, h).toFloat()
        fun pick() = acc[rnd.nextInt(acc.size)]
        when (motif) {
            "luces" -> repeat(18) {
                glow(cv, rnd.nextFloat() * w, rnd.nextFloat() * h, u * (0.08f + rnd.nextFloat() * 0.22f), pick(), 0.25f + rnd.nextFloat() * 0.3f)
            }
            "arbol" -> {
                repeat(12) { glow(cv, rnd.nextFloat() * w, rnd.nextFloat() * h, u * (0.06f + rnd.nextFloat() * 0.16f), pick(), 0.3f) }
                // Arbolito a la derecha, con estrella y luces.
                val cx = w * 0.84f
                val base = h * 0.98f
                val th = h * 0.8f
                p.color = alpha(Color.parseColor("#2D6A4F"), 0.85f)
                for (i in 0 until 3) {
                    val top = base - th + i * th * 0.22f
                    val half = th * (0.22f + i * 0.09f)
                    val path = Path().apply { moveTo(cx, top); lineTo(cx - half, top + th * 0.42f); lineTo(cx + half, top + th * 0.42f); close() }
                    cv.drawPath(path, p)
                }
                star(cv, cx, base - th, u * 0.07f, Color.parseColor("#F4D35E"))
                repeat(9) {
                    val yy = base - th * (0.15f + rnd.nextFloat() * 0.7f)
                    val spread = (yy - (base - th)) / th * th * 0.4f
                    cv.drawCircle(cx + (rnd.nextFloat() * 2 - 1) * spread, yy, u * 0.018f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = pick() })
                }
            }
            "fuegos" -> repeat(4) {
                val x = w * (0.15f + rnd.nextFloat() * 0.8f)
                val y = h * (0.15f + rnd.nextFloat() * 0.5f)
                val r = u * (0.2f + rnd.nextFloat() * 0.25f)
                val col = pick()
                glow(cv, x, y, r, col, 0.25f)
                p.color = alpha(col, 0.8f)
                p.strokeWidth = u * 0.012f
                p.strokeCap = Paint.Cap.ROUND
                for (k in 0 until 14) {
                    val a = k * 2 * PI / 14
                    cv.drawLine(x + (r * 0.35f * cos(a)).toFloat(), y + (r * 0.35f * sin(a)).toFloat(), x + (r * cos(a)).toFloat(), y + (r * sin(a)).toFloat(), p)
                }
            }
            "estrellas" -> repeat(40) {
                val col = alpha(pick(), 0.4f + rnd.nextFloat() * 0.6f)
                val x = rnd.nextFloat() * w
                val y = rnd.nextFloat() * h
                if (rnd.nextInt(6) == 0) star(cv, x, y, u * (0.02f + rnd.nextFloat() * 0.025f), col)
                else cv.drawCircle(x, y, u * (0.004f + rnd.nextFloat() * 0.008f), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col })
            }
            "corazones" -> repeat(14) {
                heart(cv, rnd.nextFloat() * w, rnd.nextFloat() * h, u * (0.05f + rnd.nextFloat() * 0.1f), alpha(pick(), 0.25f + rnd.nextFloat() * 0.35f))
            }
            "confeti" -> repeat(60) {
                p.color = alpha(pick(), 0.6f + rnd.nextFloat() * 0.4f)
                val x = rnd.nextFloat() * w
                val y = rnd.nextFloat() * h
                cv.save()
                cv.rotate(rnd.nextFloat() * 180, x, y)
                cv.drawRect(x, y, x + u * 0.035f, y + u * 0.015f, p)
                cv.restore()
            }
            "bandera" -> {
                // Franjas y Sol de Mayo, suaves (no tapan el texto).
                val stripe = h / 9f
                p.color = alpha(Color.WHITE, 0.14f)
                for (i in 0 until 9 step 2) cv.drawRect(0f, i * stripe, w.toFloat(), (i + 1) * stripe, p)
                val sx = w * 0.88f
                val sy = h * 0.3f
                val sr = u * 0.16f
                glow(cv, sx, sy, sr * 2.2f, Color.parseColor("#FCD116"), 0.35f)
                p.color = alpha(Color.parseColor("#FCD116"), 0.85f)
                p.strokeWidth = u * 0.012f
                for (k in 0 until 16) {
                    val a = k * 2 * PI / 16
                    cv.drawLine(sx + (sr * cos(a)).toFloat(), sy + (sr * sin(a)).toFloat(), sx + (sr * 1.7f * cos(a)).toFloat(), sy + (sr * 1.7f * sin(a)).toFloat(), p)
                }
                cv.drawCircle(sx, sy, sr * 0.9f, p)
            }
            "vinilo" -> {
                // Un disco que asoma a la derecha y luces de boliche.
                repeat(10) { glow(cv, rnd.nextFloat() * w, rnd.nextFloat() * h, u * (0.08f + rnd.nextFloat() * 0.2f), pick(), 0.3f) }
                val cx = w * 0.95f
                val cy = h * 0.5f
                val r = h * 0.62f
                cv.drawCircle(cx, cy, r, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(Color.BLACK, 0.55f) })
                val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = u * 0.006f; color = alpha(Color.WHITE, 0.12f) }
                var rr = r * 0.4f
                while (rr < r) { cv.drawCircle(cx, cy, rr, ring); rr += r * 0.08f }
                cv.drawCircle(cx, cy, r * 0.28f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(acc[0], 0.8f) })
            }
            "notas" -> {
                val d = androidx.core.content.ContextCompat.getDrawable(context, R.drawable.ic_w_note)?.mutate() ?: return
                repeat(7) {
                    val s = (u * (0.12f + rnd.nextFloat() * 0.12f)).toInt()
                    val x = (rnd.nextFloat() * (w - s)).toInt()
                    val y = (rnd.nextFloat() * (h - s)).toInt()
                    d.setBounds(x, y, x + s, y + s)
                    d.setTint(alpha(Color.WHITE, 0.12f + rnd.nextFloat() * 0.12f))
                    d.draw(cv)
                }
            }
            "sol" -> {
                glow(cv, w * 0.85f, h * 0.15f, u * 0.9f, Color.parseColor("#FFE29A"), 0.45f)
                glow(cv, w * 0.85f, h * 0.15f, u * 0.25f, Color.WHITE, 0.4f)
            }
            "atardecer" -> {
                glow(cv, w * 0.78f, h * 1.0f, u * 1.1f, Color.parseColor("#FFB15C"), 0.5f)
                glow(cv, w * 0.78f, h * 1.0f, u * 0.35f, Color.parseColor("#FFE29A"), 0.55f)
            }
            "luna" -> {
                drawMotif(context, cv, "estrellas", intArrayOf(Color.WHITE), w, h, rnd)
                val mx = w * 0.86f
                val my = h * 0.28f
                val mr = u * 0.14f
                glow(cv, mx, my, mr * 3, Color.WHITE, 0.18f)
                cv.drawCircle(mx, my, mr, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(Color.parseColor("#F5F3CE"), 0.9f) })
                // Media luna: se «muerde» con el color del cielo.
                cv.drawCircle(mx - mr * 0.45f, my - mr * 0.2f, mr * 0.9f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = alpha(Color.parseColor("#0B1D3A"), 0.92f) })
            }
        }
    }
}
