package il.co.reem.medicationreminder.alarm

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import il.co.reem.medicationreminder.R
import il.co.reem.medicationreminder.data.LocalDatabase
import il.co.reem.medicationreminder.data.toRow
import il.co.reem.medicationreminder.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val slotId = intent.getStringExtra(AlarmPlanner.EXTRA_SLOT_ID) ?: return
        val occurrenceId = intent.getStringExtra(AlarmPlanner.EXTRA_OCCURRENCE_ID) ?: return
        val label = intent.getStringExtra(AlarmPlanner.EXTRA_LABEL) ?: "תזכורת"
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val db = LocalDatabase.get(context)
                val dao = db.reminderDao()
                val row = dao.slot(slotId)
                if (intent.action?.startsWith(AlarmPlanner.ACTION_TEST) == true) {
                    showNotification(context, occurrenceId, slotId, label)
                } else if (intent.action?.startsWith(AlarmPlanner.ACTION_DOSE) == true) {
                    if (row != null && row.version == intent.getIntExtra(AlarmPlanner.EXTRA_SLOT_VERSION, -1)) {
                        val slot = row.toDomain()
                        val scheduledDate = runCatching { java.time.LocalDate.parse(occurrenceId.substringAfterLast(':')) }.getOrNull()
                        val occurrence = scheduledDate?.let { il.co.reem.medicationreminder.domain.DoseLogic.occurrenceForToday(slot, it) }
                        if (occurrence != null && occurrence.id == occurrenceId) {
                            dao.insertOccurrence(occurrence.toRow())
                            dao.setDue(occurrenceId)
                            showNotification(context, occurrenceId, slotId, label)
                        }
                        dao.markOverdue(System.currentTimeMillis())
                        dao.pendingOutbox(System.currentTimeMillis()).forEach { il.co.reem.medicationreminder.monitoring.MonitorWorker.enqueue(context, it) }
                        AlarmPlanner(context).scheduleNext(row)
                    }
                } else if (intent.action?.startsWith(AlarmPlanner.ACTION_SNOOZE) == true) {
                    val occurrence = dao.occurrence(occurrenceId)
                    if (occurrence?.status != "CONFIRMED") showNotification(context, occurrenceId, slotId, label)
                }
            } finally { pending.finish() }
        }
    }

    private fun showNotification(context: Context, occurrenceId: String, slotId: String, label: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, context.getString(R.string.notification_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                description = "תזכורות מקומיות בלבד"
                setSound(android.provider.Settings.System.DEFAULT_ALARM_ALERT_URI, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ALARM).build())
                enableVibration(true)
                lockscreenVisibility = NotificationCompat.VISIBILITY_PRIVATE
            })
        }
        val open = Intent(context, MainActivity::class.java).apply {
            putExtra(AlarmPlanner.EXTRA_OCCURRENCE_ID, occurrenceId)
            putExtra(AlarmPlanner.EXTRA_SLOT_ID, slotId)
        }
        val content = PendingIntent.getActivity(context, occurrenceId.hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("הגיע הזמן לתזכורת")
            .setContentText("פתחו את האפליקציה כדי לראות את הפרטים")
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setContentIntent(content)
            .setAutoCancel(true)
            .build()
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            NotificationManagerCompat.from(context).notify(occurrenceId.hashCode(), notification)
        }
    }

    companion object { const val CHANNEL_ID = "dose-reminders" }
}
