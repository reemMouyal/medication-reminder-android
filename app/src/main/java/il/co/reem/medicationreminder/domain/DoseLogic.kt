package il.co.reem.medicationreminder.domain

import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

enum class ConfirmationMethod { BUTTON, PHOTO }

data class DoseSlot(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val localTime: LocalTime,
    val zoneId: ZoneId = ZoneId.of("Asia/Jerusalem"),
    val enabled: Boolean = true,
    val snoozeMinutes: Int = 10,
    val graceMinutes: Int = 30,
    val version: Int = 1,
    val monitorCiphertext: String? = null,
)

data class DoseOccurrence(
    val id: String,
    val slotId: String,
    val slotVersion: Int,
    val label: String,
    val scheduledAt: ZonedDateTime,
    val graceDeadline: ZonedDateTime,
    val reportExpiry: ZonedDateTime,
    val status: OccurrenceStatus = OccurrenceStatus.SCHEDULED,
    val confirmedAt: ZonedDateTime? = null,
    val method: ConfirmationMethod? = null,
)

enum class OccurrenceStatus { SCHEDULED, DUE, SNOOZED, OVERDUE_UNCONFIRMED, CONFIRMED, HELP_REQUESTED }

object DoseLogic {
    fun nextOccurrence(slot: DoseSlot, now: ZonedDateTime): DoseOccurrence {
        require(slot.enabled)
        val zone = slot.zoneId
        val localNow = now.withZoneSameInstant(zone)
        var date = localNow.toLocalDate()
        var scheduled = resolve(date, slot.localTime, zone)
        if (!scheduled.isAfter(localNow)) {
            date = date.plusDays(1)
            scheduled = resolve(date, slot.localTime, zone)
        }
        return makeOccurrence(slot, date, scheduled)
    }

    fun occurrenceForToday(slot: DoseSlot, date: LocalDate): DoseOccurrence =
        makeOccurrence(slot, date, resolve(date, slot.localTime, slot.zoneId))

    private fun makeOccurrence(slot: DoseSlot, date: LocalDate, scheduled: ZonedDateTime): DoseOccurrence {
        val grace = scheduled.plusMinutes(slot.graceMinutes.toLong())
        val next = resolve(date.plusDays(1), slot.localTime, slot.zoneId)
        val conservativeExpiry = scheduled.plusMinutes(maxOf(slot.graceMinutes, 120).toLong())
            .coerceBefore(next.minusMinutes(5))
        return DoseOccurrence(
            id = "${slot.id}:${slot.version}:$date",
            slotId = slot.id,
            slotVersion = slot.version,
            label = slot.label,
            scheduledAt = scheduled,
            graceDeadline = grace,
            reportExpiry = conservativeExpiry,
        )
    }

    /** DST gaps move to the first valid local time; overlaps use the earlier offset. */
    private fun resolve(date: LocalDate, time: LocalTime, zone: ZoneId): ZonedDateTime {
        val local = date.atTime(time)
        val rules = zone.rules
        val offsets = rules.getValidOffsets(local)
        return when {
            offsets.size == 1 -> ZonedDateTime.ofLocal(local, zone, offsets[0])
            offsets.isEmpty() -> {
                val transition = rules.getTransition(local)
                ZonedDateTime.ofLocal(local.plus(transition.duration), zone, transition.offsetAfter)
            }
            else -> ZonedDateTime.ofLocal(local, zone, offsets.first())
        }
    }

    fun canReport(occurrence: DoseOccurrence, now: ZonedDateTime): Boolean =
        !now.isBefore(occurrence.scheduledAt) && now.isBefore(occurrence.reportExpiry)

    fun isLate(occurrence: DoseOccurrence, now: ZonedDateTime): Boolean = now.isAfter(occurrence.graceDeadline)

    fun validateLabel(label: String): String? = when {
        label.isBlank() -> "יש להזין שם לתזכורת"
        label.trim().length > 40 -> "השם יכול להכיל עד 40 תווים"
        else -> null
    }

    fun validateMonitorUrl(url: String): String? {
        val parsed = runCatching { java.net.URI(url.trim()) }.getOrNull()
            ?: return "כתובת הניטור אינה תקינה"
        val token = parsed.rawPath?.removePrefix("/").orEmpty()
        if (parsed.scheme != "https" || parsed.host?.equals("hc-ping.com", ignoreCase = true) != true ||
            parsed.port !in listOf(-1, 443) || parsed.userInfo != null || parsed.query != null ||
            parsed.fragment != null || parsed.rawPath != "/$token" || !UUID_REGEX.matches(token)) {
            return "יש להזין כתובת HTTPS תקינה של Healthchecks.io"
        }
        return null
    }

    private val UUID_REGEX = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
    private fun ZonedDateTime.coerceBefore(other: ZonedDateTime) = if (isBefore(other)) this else other
}
