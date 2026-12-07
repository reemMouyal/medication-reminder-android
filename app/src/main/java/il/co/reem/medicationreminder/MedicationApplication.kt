package il.co.reem.medicationreminder

import android.app.Application
import il.co.reem.medicationreminder.data.LocalDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class MedicationApplication : Application() {
    val database by lazy { LocalDatabase.get(this) }
    val coordinator by lazy { ReminderCoordinator(this, database.reminderDao()) }

    override fun onCreate() {
        super.onCreate()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { coordinator.restoreAndReconcile() }
    }
}
