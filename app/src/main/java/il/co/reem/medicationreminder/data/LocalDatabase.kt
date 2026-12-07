package il.co.reem.medicationreminder.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "dose_slots")
data class DoseSlotRow(
    @PrimaryKey val id: String,
    val label: String,
    val localTime: String,
    val zoneId: String,
    val enabled: Boolean,
    val snoozeMinutes: Int,
    val graceMinutes: Int,
    val version: Int,
    val monitorCiphertext: String?,
)

@Entity(tableName = "occurrences", primaryKeys = ["id"])
data class OccurrenceRow(
    val id: String,
    val slotId: String,
    val slotVersion: Int,
    val label: String,
    val scheduledAtMillis: Long,
    val localDate: String,
    val graceDeadlineMillis: Long,
    val reportExpiryMillis: Long,
    val status: String = "SCHEDULED",
    val confirmedAtMillis: Long? = null,
    val method: String? = null,
    val photoPath: String? = null,
    val helpRequestedAtMillis: Long? = null,
)

@Entity(tableName = "outbox", primaryKeys = ["id"])
data class OutboxRow(
    val id: String,
    val occurrenceId: String,
    val slotId: String,
    val slotVersion: Int,
    val type: String,
    val state: String = "PENDING",
    val attemptCount: Int = 0,
    val nextAttemptAtMillis: Long,
    val expiryMillis: Long,
    val lastError: String? = null,
)

@Dao
interface ReminderDao {
    @Query("SELECT * FROM dose_slots ORDER BY localTime") fun observeSlots(): Flow<List<DoseSlotRow>>
    @Query("SELECT * FROM dose_slots ORDER BY localTime") suspend fun allSlots(): List<DoseSlotRow>
    @Query("SELECT * FROM dose_slots WHERE id = :id LIMIT 1") suspend fun slot(id: String): DoseSlotRow?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSlot(slot: DoseSlotRow)
    @Query("DELETE FROM dose_slots WHERE id = :id") suspend fun deleteSlot(id: String)

    @Query("SELECT * FROM occurrences WHERE id = :id LIMIT 1") suspend fun occurrence(id: String): OccurrenceRow?
    @Query("SELECT * FROM occurrences WHERE slotId = :slotId AND status != 'CONFIRMED'") suspend fun outstandingForSlot(slotId: String): List<OccurrenceRow>
    @Query("SELECT * FROM occurrences WHERE localDate = :date ORDER BY scheduledAtMillis")
    fun observeOccurrences(date: String): Flow<List<OccurrenceRow>>
    @Query("SELECT * FROM occurrences WHERE scheduledAtMillis >= :sinceMillis ORDER BY scheduledAtMillis DESC LIMIT 500")
    fun observeHistory(sinceMillis: Long): Flow<List<OccurrenceRow>>
    @Query("SELECT * FROM occurrences WHERE scheduledAtMillis <= :now AND status != 'CONFIRMED' ORDER BY scheduledAtMillis")
    suspend fun dueOrOverdue(now: Long): List<OccurrenceRow>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertOccurrence(occurrence: OccurrenceRow): Long
    @Query("UPDATE occurrences SET status = 'DUE' WHERE id = :id AND status = 'SCHEDULED'") suspend fun setDue(id: String)
    @Query("UPDATE occurrences SET status = 'OVERDUE_UNCONFIRMED' WHERE status IN ('SCHEDULED','DUE','SNOOZED') AND graceDeadlineMillis < :now") suspend fun markOverdue(now: Long)
    @Query("UPDATE occurrences SET status = 'SNOOZED' WHERE id = :id AND status IN ('DUE','OVERDUE_UNCONFIRMED')") suspend fun snooze(id: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertOutbox(event: OutboxRow): Long
    @Query("SELECT * FROM outbox WHERE id = :id LIMIT 1") suspend fun outbox(id: String): OutboxRow?
    @Query("SELECT * FROM outbox WHERE state = 'PENDING' AND nextAttemptAtMillis <= :now ORDER BY nextAttemptAtMillis") suspend fun pendingOutbox(now: Long): List<OutboxRow>
    @Query("UPDATE outbox SET state = :state, attemptCount = attemptCount + 1, lastError = :error WHERE id = :id AND state = 'PENDING'") suspend fun markOutbox(id: String, state: String, error: String?)
    @Query("UPDATE outbox SET nextAttemptAtMillis = :whenMillis, attemptCount = attemptCount + 1, lastError = :error WHERE id = :id AND state = 'PENDING'") suspend fun retryOutbox(id: String, whenMillis: Long, error: String?)
    @Query("UPDATE outbox SET state = 'EXPIRED' WHERE state = 'PENDING' AND expiryMillis <= :now") suspend fun expireOldOutbox(now: Long)

    @Transaction
    suspend fun confirm(occurrenceId: String, at: Long, method: String, photoPath: String?, expiryMillis: Long): Boolean {
        val current = occurrence(occurrenceId) ?: return false
        val activeSlot = slot(current.slotId) ?: return false
        if (!activeSlot.enabled || activeSlot.version != current.slotVersion) return false
        if (current.status == "CONFIRMED" || at < current.scheduledAtMillis) return false
        val changed = setConfirmed(occurrenceId, at, method, photoPath)
        if (changed == 0) return false
        insertOutbox(OutboxRow(
            id = "$occurrenceId:SUCCESS", occurrenceId = occurrenceId, slotId = current.slotId,
            slotVersion = current.slotVersion, type = "SUCCESS", nextAttemptAtMillis = at,
            expiryMillis = expiryMillis,
        ))
        return true
    }

    @Query("UPDATE occurrences SET status = 'CONFIRMED', confirmedAtMillis = :at, method = :method, photoPath = :photoPath WHERE id = :id AND status != 'CONFIRMED'")
    suspend fun setConfirmed(id: String, at: Long, method: String, photoPath: String?): Int

    @Query("UPDATE occurrences SET status = 'HELP_REQUESTED', helpRequestedAtMillis = :at WHERE id = :id AND status != 'CONFIRMED'")
    suspend fun markHelp(id: String, at: Long): Int

    @Transaction
    suspend fun requestHelp(id: String, at: Long): Boolean {
        val current = occurrence(id) ?: return false
        val activeSlot = slot(current.slotId) ?: return false
        if (!activeSlot.enabled || activeSlot.version != current.slotVersion) return false
        if (at < current.scheduledAtMillis || at >= current.reportExpiryMillis || current.status == "CONFIRMED") return false
        if (markHelp(id, at) == 0) return false
        insertOutbox(OutboxRow(
            id = "$id:FAIL_HELP", occurrenceId = id, slotId = current.slotId, slotVersion = current.slotVersion,
            type = "FAIL_HELP", nextAttemptAtMillis = at, expiryMillis = current.reportExpiryMillis,
        ))
        return true
    }

    @Query("DELETE FROM occurrences WHERE scheduledAtMillis < :before") suspend fun pruneHistory(before: Long)
}

@Database(entities = [DoseSlotRow::class, OccurrenceRow::class, OutboxRow::class], version = 1, exportSchema = true)
abstract class LocalDatabase : RoomDatabase() {
    abstract fun reminderDao(): ReminderDao
    companion object {
        @Volatile private var INSTANCE: LocalDatabase? = null
        fun get(context: Context): LocalDatabase = INSTANCE ?: synchronized(this) {
            INSTANCE ?: Room.databaseBuilder(context, LocalDatabase::class.java, "reminders.db")
                .build().also { INSTANCE = it }
        }
    }
}
