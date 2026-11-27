package com.seuapp.healthsync

import android.content.SharedPreferences
import androidx.work.ListenableWorker
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

class HealthSyncCoordinatorTest {

    private lateinit var server: MockWebServer
    private lateinit var prefs: SyncPrefs
    private val fixedInstant = Instant.parse("2026-11-27T11:00:00Z")
    private val fixedClock = Clock.fixed(fixedInstant, ZoneOffset.UTC)

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        prefs = SyncPrefs(TestPrefsStorage()).apply {
            endpointUrl = server.url("/sync").toString()
        }
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `computeLookbackStart returns 3 days when never synced and respects 24h overlap`() {
        val now = LocalDateTime.of(2026, 11, 27, 11, 0)
        val initial = HealthSyncCoordinator.computeLookbackStart(now, 0L, ZoneOffset.UTC)
        assertEquals(LocalDateTime.of(2026, 11, 24, 11, 0), initial)

        // Synced 1 hour ago -> still looks back 3 days
        val recentSyncMs = Instant.parse("2026-11-27T10:00:00Z").toEpochMilli()
        val recent = HealthSyncCoordinator.computeLookbackStart(now, recentSyncMs, ZoneOffset.UTC)
        assertEquals(LocalDateTime.of(2026, 11, 24, 11, 0), recent)

        // Synced 5 days ago -> looks back 6 days (5d + 24h overlap)
        val olderSyncMs = Instant.parse("2026-11-22T11:00:00Z").toEpochMilli()
        val older = HealthSyncCoordinator.computeLookbackStart(now, olderSyncMs, ZoneOffset.UTC)
        assertEquals(LocalDateTime.of(2026, 11, 21, 11, 0), older)
    }

    @Test
    fun `skips HTTP POST and returns success when all records already synced`() = runTest {
        prefs.addSyncedUids(listOf("sleep-1", "ex-1"))
        val reader = FakeHealthDataReader(
            sleeps = listOf(SleepPayload("sleep-1", "2026-11-26T23:00:00Z", "2026-11-27T07:00:00Z", 480, 82)),
            exercises = listOf(ExercisePayload("ex-1", "RUNNING", "2026-11-27T08:00:00Z", "2026-11-27T08:30:00Z", 30, 300.0, 4000.0))
        )

        val result = HealthSyncCoordinator(prefs, reader, ApiClient(), fixedClock).executeSync()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `posts only new records and persists UIDs after 2xx`() = runTest {
        prefs.addSyncedUids(listOf("sleep-old"))
        server.enqueue(MockResponse().setResponseCode(200))
        val reader = FakeHealthDataReader(
            sleeps = listOf(
                SleepPayload("sleep-old", "2026-11-25T23:00:00Z", "2026-11-26T07:00:00Z", 480, 75),
                SleepPayload("sleep-new", "2026-11-26T23:00:00Z", "2026-11-27T07:00:00Z", 480, 88)
            ),
            exercises = listOf(
                ExercisePayload("ex-new", "WALKING", "2026-11-27T09:00:00Z", "2026-11-27T09:30:00Z", 30, 120.0, 2100.0)
            )
        )

        val result = HealthSyncCoordinator(prefs, reader, ApiClient(), fixedClock).executeSync()

        assertEquals(ListenableWorker.Result.success(), result)
        assertEquals(1, server.requestCount)
        val body = server.takeRequest().body.readUtf8()
        assertFalse(body.contains("sleep-old"))
        assertTrue(body.contains("sleep-new"))
        assertTrue(body.contains("ex-new"))
        assertTrue("sleep-new" in prefs.getSyncedUids())
        assertTrue("ex-new" in prefs.getSyncedUids())
        assertEquals(fixedInstant.toEpochMilli(), prefs.lastSyncEpochMs)
    }

    @Test
    fun `returns retry on 5xx without marking UIDs as synced`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))
        val reader = FakeHealthDataReader(
            sleeps = listOf(SleepPayload("sleep-1", "2026-11-26T23:00:00Z", "2026-11-27T07:00:00Z", 480, 80)),
            exercises = emptyList()
        )

        val result = HealthSyncCoordinator(prefs, reader, ApiClient(), fixedClock).executeSync()

        assertEquals(ListenableWorker.Result.retry(), result)
        assertFalse("sleep-1" in prefs.getSyncedUids())
        assertEquals(0L, prefs.lastSyncEpochMs)
    }

    @Test
    fun `returns failure on 4xx without marking UIDs as synced`() = runTest {
        server.enqueue(MockResponse().setResponseCode(400).setBody("Bad Request"))
        val reader = FakeHealthDataReader(
            sleeps = listOf(SleepPayload("sleep-1", "2026-11-26T23:00:00Z", "2026-11-27T07:00:00Z", 480, 80)),
            exercises = emptyList()
        )

        val result = HealthSyncCoordinator(prefs, reader, ApiClient(), fixedClock).executeSync()

        assertEquals(ListenableWorker.Result.failure(), result)
        assertFalse("sleep-1" in prefs.getSyncedUids())
        assertEquals(0L, prefs.lastSyncEpochMs)
    }

    @Test
    fun `returns failure when permissions are missing`() = runTest {
        val reader = FakeHealthDataReader(hasPermissions = false)
        val result = HealthSyncCoordinator(prefs, reader, ApiClient(), fixedClock).executeSync()
        assertEquals(ListenableWorker.Result.failure(), result)
        assertEquals(0, server.requestCount)
    }

    private class FakeHealthDataReader(
        private val hasPermissions: Boolean = true,
        private val sleeps: List<SleepPayload> = emptyList(),
        private val exercises: List<ExercisePayload> = emptyList()
    ) : HealthDataReader {
        override suspend fun hasPermissions(): Boolean = hasPermissions
        override suspend fun readRecentSleeps(since: LocalDateTime): List<SleepPayload> = sleeps
        override suspend fun readRecentExercises(since: LocalDateTime): List<ExercisePayload> = exercises
    }

    private class TestPrefsStorage : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false
            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values?.toSet() }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) pending[key] = null }
            override fun clear() = apply { clear = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (clear) targetMap().clear()
                pending.forEach { (k, v) -> if (v == null) targetMap().remove(k) else targetMap()[k] = v }
            }
            private fun targetMap() = data
        }
        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
