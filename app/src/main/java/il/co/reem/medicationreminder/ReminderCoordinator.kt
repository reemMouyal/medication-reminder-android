package il.co.reem.medicationreminder

import android.content.Context
import androidx.work.WorkManager
import androidx.core.app.NotificationManagerCompat
import il.co.reem.medicationreminder.alarm.AlarmPlanner
import il.co.reem.medicationreminder.alarm.toDomain
import il.co.reem.medicationreminder.data.DoseSlotRow
import il.co.reem.medicationreminder.data.LocalDatabase
import il.co.reem.medicationreminder.data.ReminderDao
import il.co.reem.medicationreminder.data.toRow
import il.co.reem.medicationreminder.domain.DoseLogic
import il.co.reem.medicationreminder.domain.DoseSlot
import il.co.reem.medicationreminder.domain.ConfirmationMethod
import il.co.reem.medicationreminder.monitoring.MonitorWorker
import il.co.reem.medicationreminder.security.SecretVault
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

class ReminderCoordinator(private val context: Context, private val dao: ReminderDao) {
    private val alarmPlanner = AlarmPlanner(context)
    private val vault = SecretVault()

    suspend fun restoreAndReconcile() {
        dao.allSlots().forEach { row ->
            val slot = row.toDomain()
            if (slot.enabled) {
                val today = DoseLogic.occurrenceForToday(slot, LocalDate.now(slot.zoneId))
                dao.insertOccurrence(today.toRow())
                alarmPlanner.scheduleNext(row)
            }
        }
        dao.markOverdue(System.currentTimeMillis())
        dao.expireOldOutbox(System.currentTimeMillis())
        dao.pendingOutbox(System.currentTimeMillis()).forEach { MonitorWorker.enqueue(context, it) }
    }

    suspend fun saveSlot(id: String?, labelInput: String, timeInput: String, endpointInput: String, graceInput: String, snoozeInput: String): String? {
        val label = labelInput.trim()
        DoseLogic.validateLabel(label)?.let { return it }
        val time = runCatching { LocalTime.parse(timeInput) }.getOrNull() ?: return "שעת התזכורת אינה תקינה"
        val grace = graceInput.toIntOrNull()?.takeIf { it in 5..180 } ?: return "זמן החסד צריך להיות בין 5 ל־180 דקות"
        val snooze = snoozeInput.toIntOrNull()?.takeIf { it in 1..60 } ?: return "נודניק צריך להיות בין 1 ל־60 דקות"
        val old = id?.let { dao.slot(it) }
        val endpoint = endpointInput.trim()
        if (endpoint.isNotEmpty()) DoseLogic.validateMonitorUrl(endpoint)?.let { return it }
        val all = dao.allSlots()
        if (all.any { it.id != id && it.localTime == time.toString() }) return "כבר קיימת תזכורת בשעה הזו"
        if (endpoint.isNotEmpty() && all.any { row -> row.id != id && row.monitorCiphertext?.let { runCatching { vault.decrypt(it) }.getOrNull() == endpoint } == true }) {
            return "יש להשתמש בכתובת נפרדת לכל תזכורת"
        }
        val slot = DoseSlot(
            id = id ?: UUID.randomUUID().toString(), label = label, localTime = time,
            zoneId = ZoneId.of("Asia/Jerusalem"), enabled = true, snoozeMinutes = snooze,
            graceMinutes = grace, version = (old?.version ?: 0) + 1,
            monitorCiphertext = when {
                endpoint.isNotEmpty() -> runCatching { vault.encrypt(endpoint) }.getOrElse { return "לא ניתן לשמור את מפתח הניטור במכשיר" }
                old != null -> old.monitorCiphertext
                else -> null
            },
        )
        if (old != null) alarmPlanner.cancel(old.id)
        val row = DoseSlotRow(slot.id, slot.label, slot.localTime.toString(), slot.zoneId.id, true, slot.snoozeMinutes, slot.graceMinutes, slot.version, slot.monitorCiphertext)
        dao.putSlot(row)
        val next = DoseLogic.nextOccurrence(slot, ZonedDateTime.now(slot.zoneId))
        dao.insertOccurrence(next.toRow())
        alarmPlanner.scheduleNext(row)
        return null
    }

    suspend fun confirm(occurrenceId: String, method: ConfirmationMethod, photoPath: String? = null): Boolean {
        val occurrence = dao.occurrence(occurrenceId) ?: return false
        val now = System.currentTimeMillis()
        val confirmed = dao.confirm(occurrenceId, now, method.name, photoPath, occurrence.reportExpiryMillis)
        if (confirmed) {
            WorkManager.getInstance(context).cancelUniqueWork("monitor:$occurrenceId:FAIL_HELP")
            dao.outbox("$occurrenceId:SUCCESS")?.let { MonitorWorker.enqueue(context, it) }
            NotificationManagerCompat.from(context).cancel(occurrenceId.hashCode())
        }
        return confirmed
    }

    suspend fun requestHelp(occurrenceId: String): Boolean {
        val requested = dao.requestHelp(occurrenceId, System.currentTimeMillis())
        if (requested) dao.outbox("$occurrenceId:FAIL_HELP")?.let { MonitorWorker.enqueue(context, it) }
        if (requested) NotificationManagerCompat.from(context).cancel(occurrenceId.hashCode())
        return requested
    }

    suspend fun snooze(occurrenceId: String): Boolean {
        val event = dao.occurrence(occurrenceId) ?: return false
        val slot = dao.slot(event.slotId) ?: return false
        val now = System.currentTimeMillis()
        if (event.status == "CONFIRMED" || now >= event.reportExpiryMillis) return false
        dao.snooze(occurrenceId)
        NotificationManagerCompat.from(context).cancel(occurrenceId.hashCode())
        alarmPlanner.scheduleSnooze(occurrenceId, event.slotId, event.label, now + slot.snoozeMinutes * 60_000L)
        return true
    }

    suspend fun removeSlot(id: String) {
        alarmPlanner.cancel(id)
        dao.outstandingForSlot(id).forEach {
            alarmPlanner.cancelSnooze(it.id)
            NotificationManagerCompat.from(context).cancel(it.id.hashCode())
        }
        dao.deleteSlot(id)
    }
}
