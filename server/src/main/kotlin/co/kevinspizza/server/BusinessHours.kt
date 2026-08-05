package co.kevinspizza.server

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

internal fun isBusinessOpen(config: BusinessHoursConfig, now: ZonedDateTime = ZonedDateTime.now(ZoneId.of(config.timezone))): Boolean {
    val localNow = now.withZoneSameInstant(ZoneId.of(config.timezone))
    val periods = if (isColombianHoliday(localNow.toLocalDate())) config.holidaySchedule
        else config.schedule[localNow.dayOfWeek.name].orEmpty()
    return periods.any { period ->
        val opens = LocalTime.parse(period.open)
        val closes = LocalTime.parse(period.close)
        if (closes > opens) !localNow.toLocalTime().isBefore(opens) && localNow.toLocalTime().isBefore(closes)
        else !localNow.toLocalTime().isBefore(opens) || localNow.toLocalTime().isBefore(closes)
    }
}

internal fun isColombianHoliday(date: LocalDate): Boolean {
    val year = date.year
    val easter = easterSunday(year)
    val fixed = setOf(
        LocalDate.of(year, 1, 1), LocalDate.of(year, 5, 1), LocalDate.of(year, 7, 20),
        LocalDate.of(year, 8, 7), LocalDate.of(year, 12, 8), LocalDate.of(year, 12, 25),
        easter.minusDays(3), easter.minusDays(2),
        easter.plusDays(43), easter.plusDays(64), easter.plusDays(71),
    )
    val movedToMonday = listOf(
        LocalDate.of(year, 1, 6), LocalDate.of(year, 3, 19), LocalDate.of(year, 6, 29),
        LocalDate.of(year, 8, 15), LocalDate.of(year, 10, 12), LocalDate.of(year, 11, 1), LocalDate.of(year, 11, 11),
    ).map { holiday -> holiday.plusDays(((8 - holiday.dayOfWeek.value) % 7).toLong()) }.toSet()
    return date in fixed || date in movedToMonday
}

private fun easterSunday(year: Int): LocalDate {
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
