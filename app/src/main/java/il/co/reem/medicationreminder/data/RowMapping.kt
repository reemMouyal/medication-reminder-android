package il.co.reem.medicationreminder.data

import il.co.reem.medicationreminder.domain.DoseOccurrence
import java.time.LocalDate
import java.time.ZoneId

fun DoseOccurrence.toRow() = OccurrenceRow(
    id = id,
    slotId = slotId,
    slotVersion = slotVersion,
    label = label,
    scheduledAtMillis = scheduledAt.toInstant().toEpochMilli(),
    localDate = scheduledAt.toLocalDate().toString(),
    graceDeadlineMillis = graceDeadline.toInstant().toEpochMilli(),
    reportExpiryMillis = reportExpiry.toInstant().toEpochMilli(),
    status = status.name,
)

fun OccurrenceRow.toDisplayTime(zone: ZoneId): String =
    java.time.Instant.ofEpochMilli(scheduledAtMillis).atZone(zone).toLocalTime().toString().take(5)
