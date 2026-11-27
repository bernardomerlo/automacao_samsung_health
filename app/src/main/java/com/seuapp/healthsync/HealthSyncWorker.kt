package com.seuapp.healthsync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Pure sync coordinator used by [HealthSyncWorker] so deduplication, lookback, and HTTP retry rules
 * can be unit-tested independently of Android's WorkManager runtime.
 */
internal class HealthSyncCoordinator(
    private val prefs: SyncPrefs,
    private val healthDataReader: HealthDataReader,
    private val apiClient: ApiClient,
    private val clock: Clock = Clock.systemDefaultZone()
) {

    suspend fun executeSync(): androidx.work.ListenableWorker.Result {
        val endpointUrl = prefs.endpointUrl
        if (endpointUrl.isBlank()) {
            prefs.lastStatusLog = formatLog("Erro: URL do endpoint não configurada.")
            return androidx.work.ListenableWorker.Result.failure()
        }

        val hasPermissions = try {
            healthDataReader.hasPermissions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.lastStatusLog = formatLog("Erro ao verificar permissões: ${e.message ?: e.javaClass.simpleName}")
            return androidx.work.ListenableWorker.Result.failure()
        }

        if (!hasPermissions) {
            prefs.lastStatusLog = formatLog(
                "Erro: Permissões do Samsung Health pendentes. Abra o app e conceda acesso."
            )
            return androidx.work.ListenableWorker.Result.failure()
        }

        val zoneId = clock.zone
        val nowInstant = clock.instant()
        val nowLocal = LocalDateTime.ofInstant(nowInstant, zoneId)
        val since = computeLookbackStart(
            nowLocal = nowLocal,
            lastSyncEpochMs = prefs.lastSyncEpochMs,
            zoneId = zoneId
        )

        val (sleeps, exercises) = try {
            val sleepList = healthDataReader.readRecentSleeps(since)
            val exerciseList = healthDataReader.readRecentExercises(since)
            sleepList to exerciseList
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            prefs.lastStatusLog = formatLog("Erro ao ler Samsung Health: ${e.message ?: e.javaClass.simpleName}")
            return androidx.work.ListenableWorker.Result.failure()
        }

        val syncedUids = prefs.getSyncedUids()
        val newSleeps = sleeps.filter { it.uid.isNotBlank() && it.uid !in syncedUids }
        val newExercises = exercises.filter { it.uid.isNotBlank() && it.uid !in syncedUids }

        if (newSleeps.isEmpty() && newExercises.isEmpty()) {
            prefs.lastStatusLog = formatLog("Sync concluído: nenhum registro novo para enviar.")
            return androidx.work.ListenableWorker.Result.success()
        }

        val payload = SyncBatchPayload(
            syncedAt = nowInstant.toIsoUtcString(),
            sleeps = newSleeps,
            exercises = newExercises
        )

        val postResult = apiClient.postSyncBatch(
            endpointUrl = endpointUrl,
            authHeader = prefs.authHeader.ifBlank { null },
            payload = payload
        )

        return postResult.fold(
            onSuccess = {
                val sentUids = newSleeps.map { it.uid } + newExercises.map { it.uid }
                prefs.addSyncedUids(sentUids)
                prefs.lastSyncEpochMs = nowInstant.toEpochMilli()
                prefs.lastStatusLog = formatLog(
                    "Sucesso: ${newSleeps.size} sono(s) e ${newExercises.size} exercício(s) enviados."
                )
                androidx.work.ListenableWorker.Result.success()
            },
            onFailure = { error ->
                val isClientOrConfigError = error is InvalidEndpointException ||
                    (error is HttpApiException && error.statusCode in 400..499)

                if (isClientOrConfigError) {
                    prefs.lastStatusLog = formatLog("Falha permanente (${error.message ?: "4xx"}). Sync cancelado.")
                    androidx.work.ListenableWorker.Result.failure()
                } else {
                    prefs.lastStatusLog = formatLog(
                        "Erro temporário (${error.message ?: error.javaClass.simpleName}). Nova tentativa agendada."
                    )
                    androidx.work.ListenableWorker.Result.retry()
                }
            }
        )
    }

    private fun formatLog(message: String): String {
        val timestamp = LOG_TIME_FORMATTER.format(
            LocalDateTime.ofInstant(clock.instant(), clock.zone)
        )
        return "[$timestamp] $message"
    }

    companion object {
        private const val MIN_LOOKBACK_DAYS = 3L
        private const val EXTRA_OVERLAP_HOURS = 24L
        private const val MAX_LOOKBACK_DAYS = 30L
        private val LOG_TIME_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

        /**
         * Always looks back at least 3 days (to catch delayed sleep score consolidation), or
         * `lastSync - 24h` if older, capped at 30 days.
         */
        internal fun computeLookbackStart(
            nowLocal: LocalDateTime,
            lastSyncEpochMs: Long,
            zoneId: ZoneId
        ): LocalDateTime {
            val minWindowStart = nowLocal.minusDays(MIN_LOOKBACK_DAYS)
            if (lastSyncEpochMs <= 0L) return minWindowStart

            val fromLastSync = LocalDateTime
                .ofInstant(Instant.ofEpochMilli(lastSyncEpochMs), zoneId)
                .minusHours(EXTRA_OVERLAP_HOURS)

            val candidate = if (fromLastSync.isBefore(minWindowStart)) fromLastSync else minWindowStart
            val maxLookback = nowLocal.minusDays(MAX_LOOKBACK_DAYS)
            return if (candidate.isBefore(maxLookback)) maxLookback else candidate
        }
    }
}

/**
 * WorkManager worker that synchronizes recent Samsung Health sleep and exercise records to the API.
 */
class HealthSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val coordinator = HealthSyncCoordinator(
            prefs = SyncPrefs(applicationContext),
            healthDataReader = HealthDataRepository(applicationContext),
            apiClient = ApiClient()
        )
        return coordinator.executeSync()
    }

    companion object {
        const val PERIODIC_WORK_NAME = "samsung_health_periodic_sync"
        private const val PERIODIC_INTERVAL_HOURS = 1L

        fun enqueueOneTimeSync(context: Context): OneTimeWorkRequest {
            val request = OneTimeWorkRequestBuilder<HealthSyncWorker>()
                .setConstraints(connectedConstraints())
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()
            WorkManager.getInstance(context.applicationContext).enqueue(request)
            return request
        }

        fun schedulePeriodicSync(context: Context) {
            val request = PeriodicWorkRequestBuilder<HealthSyncWorker>(
                PERIODIC_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setConstraints(connectedConstraints())
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }

        fun cancelPeriodicSync(context: Context) {
            WorkManager.getInstance(context.applicationContext)
                .cancelUniqueWork(PERIODIC_WORK_NAME)
        }

        private fun connectedConstraints(): Constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
    }
}
