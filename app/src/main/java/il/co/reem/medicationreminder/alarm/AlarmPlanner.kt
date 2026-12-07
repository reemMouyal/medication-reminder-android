package il.co.reem.medicationreminder.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import il.co.reem.medicationreminder.data.DoseSlotRow
import il.co.reem.medicationreminder.domain.DoseLogic
import il.co.reem.medicationreminder.domain.DoseSlot
import il.co.reem.medicationreminder.ui.MainActivity
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class AlarmPlanner(private val context: Context) {
    private val alarms = context.getSystemService(AlarmManager::class.java)

    fun canScheduleExact(): Boolean = Build.VERSION.SDK_INT < 31 || alarms.canScheduleExactAlarms()

    fun scheduleNext(row: DoseSlotRow) {
        val slot = row.toDomain()
        if (!slot.enabled || !canScheduleExact()) return
        val occurrence = DoseLogic.nextOccurrence(slot, ZonedDateTime.now(slot.zoneId))
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "$ACTION_DOSE:${row.id}"
            putExtra(EXTRA_SLOT_ID, row.id)
            putExtra(EXTRA_OCCURRENCE_ID, occurrence.id)
            putExtra(EXTRA_LABEL, row.label)
            putExtra(EXTRA_SLOT_VERSION, row.version)
        }
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        runCatching { alarms.setAlarmClock(AlarmManager.AlarmClockInfo(occurrence.scheduledAt.toInstant().toEpochMilli(), open), pending) }
    }

    fun scheduleSnooze(occurrenceId: String, slotId: String, label: String, atMillis: Long) {
        if (!canScheduleExact()) return
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "$ACTION_SNOOZE:$occurrenceId"
            putExtra(EXTRA_SLOT_ID, slotId)
            putExtra(EXTRA_OCCURRENCE_ID, occurrenceId)
            putExtra(EXTRA_LABEL, label)
        }
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending)
    }

    fun scheduleLocalTest() {
        if (!canScheduleExact()) return
        val testId = "test:${System.currentTimeMillis()}"
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            action = "$ACTION_TEST:$testId"
            putExtra(EXTRA_SLOT_ID, "test")
            putExtra(EXTRA_OCCURRENCE_ID, testId)
            putExtra(EXTRA_LABEL, "")
        }
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, System.currentTimeMillis() + 30_000L, pending)
    }

    fun cancel(slotId: String) {
        val intent = Intent(context, AlarmReceiver::class.java).apply { action = "$ACTION_DOSE:$slotId" }
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let(alarms::cancel)
    }

    fun cancelSnooze(occurrenceId: String) {
        val intent = Intent(context, AlarmReceiver::class.java).apply { action = "$ACTION_SNOOZE:$occurrenceId" }
        PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)?.let(alarms::cancel)
    }

    companion object {
        const val ACTION_DOSE = "il.co.reem.medicationreminder.DOSE_ALARM"
        const val ACTION_SNOOZE = "il.co.reem.medicationreminder.DOSE_SNOOZE"
        const val ACTION_TEST = "il.co.reem.medicationreminder.LOCAL_TEST"
        const val EXTRA_SLOT_ID = "slot_id"
        const val EXTRA_OCCURRENCE_ID = "occurrence_id"
        const val EXTRA_LABEL = "label"
        const val EXTRA_SLOT_VERSION = "slot_version"
    }
}

fun DoseSlotRow.toDomain() = DoseSlot(
    id = id,
    label = label,
    localTime = LocalTime.parse(localTime),
    zoneId = ZoneId.of(zoneId),
    enabled = enabled,
    snoozeMinutes = snoozeMinutes,
    graceMinutes = graceMinutes,
    version = version,
    monitorCiphertext = monitorCiphertext,
)
