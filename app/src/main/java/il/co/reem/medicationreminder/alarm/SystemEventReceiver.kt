package il.co.reem.medicationreminder.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import il.co.reem.medicationreminder.data.LocalDatabase
import il.co.reem.medicationreminder.data.toRow
import il.co.reem.medicationreminder.domain.DoseLogic
import il.co.reem.medicationreminder.monitoring.MonitorWorker
import java.time.LocalDate

class SystemEventReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED -> Unit
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val dao = LocalDatabase.get(context).reminderDao()
                dao.allSlots().forEach { row ->
                    val slot = row.toDomain()
                    if (slot.enabled) {
                        dao.insertOccurrence(DoseLogic.occurrenceForToday(slot, LocalDate.now(slot.zoneId)).toRow())
                        AlarmPlanner(context).scheduleNext(row)
                    }
                }
                dao.markOverdue(System.currentTimeMillis())
                dao.expireOldOutbox(System.currentTimeMillis())
                dao.pendingOutbox(System.currentTimeMillis()).forEach { MonitorWorker.enqueue(context, it) }
            } finally { pending.finish() }
        }
    }
}
