package il.co.reem.medicationreminder.monitoring

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.Constraints
import androidx.work.NetworkType
import il.co.reem.medicationreminder.data.LocalDatabase
import il.co.reem.medicationreminder.data.OutboxRow
import il.co.reem.medicationreminder.security.SecretVault
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.RequestBody.Companion.toRequestBody
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

class MonitorWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val eventId = inputData.getString(KEY_EVENT) ?: return@withContext Result.failure()
        val dao = LocalDatabase.get(applicationContext).reminderDao()
        val event = dao.outbox(eventId) ?: return@withContext Result.success()
        if (event.state != "PENDING") return@withContext Result.success()
        val now = System.currentTimeMillis()
        if (now >= event.expiryMillis) {
            dao.markOutbox(event.id, "EXPIRED", "delivery window expired")
            return@withContext Result.success()
        }
        if (now < event.nextAttemptAtMillis) return@withContext Result.retry()
        val slot = dao.slot(event.slotId) ?: run {
            dao.markOutbox(event.id, "PERMANENT_FAILURE", "slot removed")
            return@withContext Result.failure()
        }
        if (slot.version != event.slotVersion) {
            dao.markOutbox(event.id, "EXPIRED", "schedule changed")
            return@withContext Result.success()
        }
        val occurrence = dao.occurrence(event.occurrenceId) ?: return@withContext Result.failure()
        if (event.type == "SUCCESS" && occurrence.status != "CONFIRMED") return@withContext Result.success()
        if (event.type == "FAIL_HELP" && occurrence.status != "HELP_REQUESTED") {
            dao.markOutbox(event.id, "EXPIRED", "help request was superseded")
            return@withContext Result.success()
        }
        val encrypted = slot.monitorCiphertext ?: run {
            dao.markOutbox(event.id, "PERMANENT_FAILURE", "monitor not configured")
            return@withContext Result.failure()
        }
        val urlText = runCatching { SecretVault().decrypt(encrypted) }.getOrNull()
        if (urlText == null) {
            dao.markOutbox(event.id, "PERMANENT_FAILURE", "monitor secret unavailable")
            return@withContext Result.failure()
        }
        val url = urlText.toHttpUrlOrNull()
        if (url == null || url.scheme != "https" || url.host != "hc-ping.com" || url.port != 443 ||
            url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null ||
            url.pathSegments.size != 1 || !UUID_PATH.matches(url.pathSegments.single()) ||
            url.encodedPath != "/${url.pathSegments.singleOrNull().orEmpty()}") {
            dao.markOutbox(event.id, "PERMANENT_FAILURE", "invalid monitor URL")
            return@withContext Result.failure()
        }
        val endpoint = if (event.type == "FAIL_HELP") url.newBuilder().addPathSegment("fail").build() else url
        val current = dao.occurrence(event.occurrenceId)
        val latestSlot = dao.slot(event.slotId)
        val remainingMillis = event.expiryMillis - System.currentTimeMillis()
        if ((event.type == "SUCCESS" && current?.status != "CONFIRMED") ||
            (event.type == "FAIL_HELP" && current?.status != "HELP_REQUESTED") ||
            latestSlot?.version != event.slotVersion || remainingMillis <= 1_000L) {
            dao.markOutbox(event.id, "EXPIRED", "event no longer reportable")
            return@withContext Result.success()
        }
        val client = OkHttpClient.Builder()
            .callTimeout(minOf(10_000L, remainingMillis - 500L), TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .connectTimeout(5, TimeUnit.SECONDS).readTimeout(5, TimeUnit.SECONDS).writeTimeout(5, TimeUnit.SECONDS)
            .followRedirects(false).followSslRedirects(false).build()
        val request = Request.Builder().url(endpoint).post(ByteArray(0).toRequestBody()).build()
        try {
            client.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    dao.markOutbox(event.id, "SENT", null)
                    Result.success()
                } else if ((response.code == 429 || response.code >= 500) && now + retryDelay(response, event.attemptCount) < event.expiryMillis) {
                    dao.retryOutbox(event.id, now + retryDelay(response, event.attemptCount), "HTTP ${response.code}")
                    Result.retry()
                } else {
                    dao.markOutbox(event.id, "PERMANENT_FAILURE", "HTTP ${response.code}")
                    Result.failure()
                }
            }
        } catch (_: Exception) {
            if (now + backoff(event.attemptCount) < event.expiryMillis) {
                dao.retryOutbox(event.id, now + backoff(event.attemptCount), "network error")
                Result.retry()
            } else {
                dao.markOutbox(event.id, "EXPIRED", "network unavailable before expiry")
                Result.success()
            }
        }
    }

    private fun backoff(attempt: Int) = minOf(60_000L * (1L shl attempt.coerceIn(0, 5)), 30 * 60_000L)
    private fun retryDelay(response: okhttp3.Response, attempt: Int): Long {
        val header = response.header("Retry-After")
        val serverDelay = header?.toLongOrNull()?.times(1_000L) ?: header?.let {
            runCatching { ZonedDateTime.parse(it, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() - System.currentTimeMillis() }.getOrNull()
        }
        return serverDelay?.coerceIn(1_000L, 60 * 60_000L) ?: backoff(attempt)
    }
    companion object {
        const val KEY_EVENT = "outbox_event_id"
        private val UUID_PATH = Regex("(?i)[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
        fun enqueue(context: Context, event: OutboxRow) {
            val work = OneTimeWorkRequestBuilder<MonitorWorker>().setInputData(
                androidx.work.workDataOf(KEY_EVENT to event.id),
            ).setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .setBackoffCriteria(androidx.work.BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES).build()
            WorkManager.getInstance(context).enqueueUniqueWork("monitor:${event.id}", ExistingWorkPolicy.KEEP, work)
        }
    }
}
