package com.seuapp.healthsync

import android.app.Activity
import android.content.Context
import com.samsung.android.sdk.health.data.HealthDataService
import com.samsung.android.sdk.health.data.HealthDataStore
import com.samsung.android.sdk.health.data.data.HealthDataPoint
import com.samsung.android.sdk.health.data.permission.AccessType
import com.samsung.android.sdk.health.data.permission.Permission
import com.samsung.android.sdk.health.data.request.DataType
import com.samsung.android.sdk.health.data.request.DataTypes
import com.samsung.android.sdk.health.data.request.LocalTimeFilter
import java.time.Duration
import java.time.LocalDateTime

/**
 * Abstraction over health data reads to keep [HealthSyncWorker] testable without Android runtime.
 */
interface HealthDataReader {
    suspend fun hasPermissions(): Boolean
    suspend fun readRecentSleeps(since: LocalDateTime): List<SleepPayload>
    suspend fun readRecentExercises(since: LocalDateTime): List<ExercisePayload>
}

/**
 * Repository wrapping the Samsung Health Data SDK store for permissions, sleep, and exercise reads.
 */
class HealthDataRepository(context: Context) : HealthDataReader {

    private val healthDataStore: HealthDataStore =
        HealthDataService.getStore(context.applicationContext)

    private val requiredPermissions: Set<Permission> = setOf(
        Permission.of(DataTypes.SLEEP, AccessType.READ),
        Permission.of(DataTypes.EXERCISE, AccessType.READ)
    )

    override suspend fun hasPermissions(): Boolean {
        val granted = healthDataStore.getGrantedPermissions(requiredPermissions)
        return granted.containsAll(requiredPermissions)
    }

    /**
     * Checks existing consent and launches Samsung Health's permission prompt if any are missing.
     * Callers should handle [com.samsung.android.sdk.health.data.error.ResolvablePlatformException].
     */
    suspend fun requestPermissions(activity: Activity): Boolean {
        if (hasPermissions()) return true
        val granted = healthDataStore.requestPermissions(requiredPermissions, activity)
        return granted.containsAll(requiredPermissions)
    }

    override suspend fun readRecentSleeps(since: LocalDateTime): List<SleepPayload> {
        val request = DataTypes.SLEEP.readDataRequestBuilder
            .setLocalTimeFilter(LocalTimeFilter.of(since, LocalDateTime.now()))
            .build()

        val response = healthDataStore.readData(request)
        return response.dataList.map { point -> point.toSleepPayload() }
    }

    override suspend fun readRecentExercises(since: LocalDateTime): List<ExercisePayload> {
        val request = DataTypes.EXERCISE.readDataRequestBuilder
            .setLocalTimeFilter(LocalTimeFilter.of(since, LocalDateTime.now()))
            .build()

        val response = healthDataStore.readData(request)
        return response.dataList.map { point -> point.toExercisePayload() }
    }

    private fun HealthDataPoint.toSleepPayload(): SleepPayload {
        val sessions = getValue(DataType.SleepType.SESSIONS).orEmpty()
        val resolvedEndTime = endTime
            ?: sessions.maxOfOrNull { it.endTime }
            ?: startTime

        val durationMinutes = Duration.between(startTime, resolvedEndTime)
            .toMinutes()
            .coerceAtLeast(0L)

        val sleepScore = getValue(DataType.SleepType.SLEEP_SCORE)

        return SleepPayload(
            uid = uid,
            startTime = startTime.toIsoUtcString(),
            endTime = resolvedEndTime.toIsoUtcString(),
            durationMinutes = durationMinutes,
            sleepScore = sleepScore
        )
    }

    private fun HealthDataPoint.toExercisePayload(): ExercisePayload {
        val sessions = getValue(DataType.ExerciseType.SESSIONS).orEmpty()
        val resolvedEndTime = endTime
            ?: sessions.maxOfOrNull { it.endTime }
            ?: startTime

        val exerciseType = getValue(DataType.ExerciseType.EXERCISE_TYPE)?.name
            ?: sessions.firstOrNull()?.exerciseType?.name
            ?: DEFAULT_EXERCISE_TYPE

        val sessionDurationMinutes = sessions.sumOf { it.duration.toMinutes().coerceAtLeast(0L) }
        val durationMinutes = if (sessionDurationMinutes > 0L) {
            sessionDurationMinutes
        } else {
            Duration.between(startTime, resolvedEndTime).toMinutes().coerceAtLeast(0L)
        }

        val caloriesKcal = if (sessions.isNotEmpty()) {
            sessions.sumOf { it.calories.toDouble() }
        } else {
            null
        }

        val distances = sessions.mapNotNull { it.distance?.toDouble() }
        val distanceMeters = if (distances.isNotEmpty()) distances.sum() else null

        return ExercisePayload(
            uid = uid,
            exerciseType = exerciseType,
            startTime = startTime.toIsoUtcString(),
            endTime = resolvedEndTime.toIsoUtcString(),
            durationMinutes = durationMinutes,
            caloriesKcal = caloriesKcal,
            distanceMeters = distanceMeters
        )
    }

    companion object {
        private const val DEFAULT_EXERCISE_TYPE = "OTHER"
    }
}
