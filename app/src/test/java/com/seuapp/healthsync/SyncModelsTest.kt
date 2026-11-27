package com.seuapp.healthsync

import com.google.gson.Gson
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

class SyncModelsTest {

    @Test
    fun `toIsoUtcString formats instant as UTC ISO-8601 seconds`() {
        val instant = Instant.parse("2026-11-27T11:00:00.456Z")
        assertEquals("2026-11-27T11:00:00Z", instant.toIsoUtcString())
    }

    @Test
    fun `SyncBatchPayload serializes to expected JSON contract`() {
        val payload = SyncBatchPayload(
            syncedAt = "2026-11-27T11:00:00Z",
            sleeps = listOf(
                SleepPayload(
                    uid = "sleep-1",
                    startTime = "2026-11-26T23:30:00Z",
                    endTime = "2026-11-27T07:15:00Z",
                    durationMinutes = 465,
                    sleepScore = 84
                )
            ),
            exercises = listOf(
                ExercisePayload(
                    uid = "ex-1",
                    exerciseType = "RUNNING",
                    startTime = "2026-11-27T07:40:00Z",
                    endTime = "2026-11-27T08:25:00Z",
                    durationMinutes = 45,
                    caloriesKcal = 420.5,
                    distanceMeters = 5200.0
                )
            )
        )

        val json = Gson().toJson(payload)
        val root = JsonParser.parseString(json).asJsonObject

        assertEquals("android-samsung-health", root.get("device").asString)
        assertEquals("2026-11-27T11:00:00Z", root.get("syncedAt").asString)

        val sleepObj = root.getAsJsonArray("sleeps")[0].asJsonObject
        assertEquals("sleep-1", sleepObj.get("uid").asString)
        assertEquals(465L, sleepObj.get("durationMinutes").asLong)
        assertEquals(84, sleepObj.get("sleepScore").asInt)

        val exObj = root.getAsJsonArray("exercises")[0].asJsonObject
        assertEquals("ex-1", exObj.get("uid").asString)
        assertEquals("RUNNING", exObj.get("exerciseType").asString)
        assertEquals(45L, exObj.get("durationMinutes").asLong)
        assertEquals(420.5, exObj.get("caloriesKcal").asDouble, 0.001)
        assertEquals(5200.0, exObj.get("distanceMeters").asDouble, 0.001)
    }
}
