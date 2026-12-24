package uy.eco.musica

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.MonthDay
import java.time.temporal.TemporalAdjusters

/** Reglas de fechas especiales (sin nada de Android: sirven también para la app de escritorio). */
object SpecialDates {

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

}
