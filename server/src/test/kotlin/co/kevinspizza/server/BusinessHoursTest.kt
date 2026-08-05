package co.kevinspizza.server

import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BusinessHoursTest {
    private val config = BusinessHoursConfig(
        schedule = mapOf(
            "MONDAY" to emptyList(),
            "SATURDAY" to listOf(OpeningPeriod("18:00", "23:00")),
        ),
        holidaySchedule = listOf(OpeningPeriod("18:00", "23:00")),
    )

    @Test
    fun `sabados abre de seis de la tarde a once de la noche`() {
        assertFalse(isBusinessOpen(config, time("2026-08-08T17:59:00-05:00")))
        assertTrue(isBusinessOpen(config, time("2026-08-08T18:00:00-05:00")))
        assertFalse(isBusinessOpen(config, time("2026-08-08T23:00:00-05:00")))
    }

    @Test
    fun `festivos colombianos usan el horario especial`() {
        assertTrue(isColombianHoliday(time("2026-07-20T12:00:00-05:00").toLocalDate()))
        assertFalse(isBusinessOpen(config, time("2026-07-20T12:00:00-05:00")))
        assertTrue(isBusinessOpen(config, time("2026-07-20T18:30:00-05:00")))
    }

    @Test
    fun `de lunes a viernes permanece cerrado si no es festivo`() {
        assertFalse(isBusinessOpen(config, time("2026-08-03T19:00:00-05:00")))
    }

    private fun time(value: String) = ZonedDateTime.parse(value)
}
