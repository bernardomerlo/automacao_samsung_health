package com.seuapp.healthsync

import com.google.gson.annotations.SerializedName
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Sleep record payload serialized to the configured REST API.
 */
data class SleepPayload(
    @SerializedName("uid") val uid: String,
    @SerializedName("startTime") val startTime: String,
    @SerializedName("endTime") val endTime: String,
    @SerializedName("durationMinutes") val durationMinutes: Long,
    @SerializedName("sleepScore") val sleepScore: Int? = null
)

/**
 * Exercise record payload serialized to the configured REST API.
 */
data class ExercisePayload(
    @SerializedName("uid") val uid: String,
    @SerializedName("exerciseType") val exerciseType: String,
    @SerializedName("startTime") val startTime: String,
    @SerializedName("endTime") val endTime: String,
    @SerializedName("durationMinutes") val durationMinutes: Long,
    @SerializedName("caloriesKcal") val caloriesKcal: Double? = null,
    @SerializedName("distanceMeters") val distanceMeters: Double? = null
)

/**
 * Batch payload posted to the remote endpoint.
 */
data class SyncBatchPayload(
    @SerializedName("device") val device: String = DEFAULT_DEVICE,
    @SerializedName("syncedAt") val syncedAt: String,
    @SerializedName("sleeps") val sleeps: List<SleepPayload>,
    @SerializedName("exercises") val exercises: List<ExercisePayload>
) {
    companion object {
        const val DEFAULT_DEVICE = "android-samsung-health"
    }
}

internal fun Instant.toIsoUtcString(): String =
    DateTimeFormatter.ISO_INSTANT.format(this.truncatedTo(ChronoUnit.SECONDS))
