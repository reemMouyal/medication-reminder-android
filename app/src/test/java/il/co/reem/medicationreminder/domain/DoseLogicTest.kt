package il.co.reem.medicationreminder.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class DoseLogicTest {
    private fun slot(time: String = "08:00", zone: String = "Asia/Jerusalem") = DoseSlot(
        id = "morning", label = "בוקר", localTime = LocalTime.parse(time), zoneId = ZoneId.of(zone),
    )

    @Test fun beforeScheduleUsesTodayAndAtScheduleUsesTomorrow() {
        val s = slot()
        val before = DoseLogic.nextOccurrence(s, ZonedDateTime.parse("2026-12-07T07:59:00+02:00[Asia/Jerusalem]"))
        val at = DoseLogic.nextOccurrence(s, ZonedDateTime.parse("2026-12-07T08:00:00+02:00[Asia/Jerusalem]"))
        assertEquals(LocalDate.parse("2026-12-07"), before.scheduledAt.toLocalDate())
        assertEquals(LocalDate.parse("2026-12-08"), at.scheduledAt.toLocalDate())
    }

    @Test fun springDstGapMovesToFirstValidLocalTime() {
        val occurrence = DoseLogic.occurrenceForToday(slot("02:30", "Europe/Berlin"), LocalDate.parse("2024-03-31"))
        assertEquals(LocalTime.parse("03:30"), occurrence.scheduledAt.toLocalTime())
    }

    @Test fun autumnDstOverlapUsesEarlierOffsetOnce() {
        val occurrence = DoseLogic.occurrenceForToday(slot("02:30", "Europe/Berlin"), LocalDate.parse("2024-10-27"))
        assertEquals("+02:00", occurrence.scheduledAt.offset.id)
        assertEquals("2024-10-27T00:30:00Z", occurrence.scheduledAt.toInstant().toString())
    }

    @Test fun reportExpiryNeverCrossesNextDailyOccurrence() {
        val occurrence = DoseLogic.occurrenceForToday(slot("23:00"), LocalDate.parse("2026-12-07"))
        assertTrue(occurrence.reportExpiry.isBefore(occurrence.scheduledAt.plusDays(1)))
        assertEquals(LocalDate.parse("2026-12-08"), occurrence.reportExpiry.toLocalDate())
        assertEquals(1, occurrence.reportExpiry.hour)
        assertEquals(0, occurrence.reportExpiry.minute)
    }

    @Test fun monitorUrlOnlyAllowsExactHealthchecksUuidPath() {
        val valid = "https://hc-ping.com/123e4567-e89b-42d3-a456-426614174000"
        assertNull(DoseLogic.validateMonitorUrl(valid))
        listOf(
            "http://hc-ping.com/123e4567-e89b-42d3-a456-426614174000",
            "https://example.com/123e4567-e89b-42d3-a456-426614174000",
            "$valid?x=1", "$valid/extra", "https://user@hc-ping.com/123e4567-e89b-42d3-a456-426614174000",
        ).forEach { assertNotNull(it, DoseLogic.validateMonitorUrl(it)) }
    }
}
