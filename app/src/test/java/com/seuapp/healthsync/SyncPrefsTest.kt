package com.seuapp.healthsync

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncPrefsTest {

    @Test
    fun `stores and trims config properties`() {
        val prefs = SyncPrefs(InMemorySharedPreferences())
        prefs.endpointUrl = "  https://api.example.com/sync  "
        prefs.authHeader = "  Bearer secret-token  "
        prefs.lastSyncEpochMs = 1764241200000L
        prefs.periodicSyncEnabled = true
        prefs.lastStatusLog = "OK"

        assertEquals("https://api.example.com/sync", prefs.endpointUrl)
        assertEquals("Bearer secret-token", prefs.authHeader)
        assertEquals(1764241200000L, prefs.lastSyncEpochMs)
        assertTrue(prefs.periodicSyncEnabled)
        assertEquals("OK", prefs.lastStatusLog)
    }

    @Test
    fun `addSyncedUids caps at 200 preserving most recent entries`() {
        val prefs = SyncPrefs(InMemorySharedPreferences())
        val firstBatch = (1..150).map { "uid-$it" }
        val secondBatch = (151..230).map { "uid-$it" }

        prefs.addSyncedUids(firstBatch)
        prefs.addSyncedUids(secondBatch)

        val stored = prefs.getSyncedUids()
        assertEquals(SyncPrefs.MAX_SYNCED_UIDS, stored.size)
        assertFalse("Oldest UID should be evicted", "uid-1" in stored)
        assertFalse("Oldest 30 UIDs should be evicted", "uid-30" in stored)
        assertTrue("uid-31 should remain", "uid-31" in stored)
        assertTrue("Latest UID should remain", "uid-230" in stored)
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = mutableMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean =
            (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl(data)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?
        ) = Unit

        private class EditorImpl(
            private val target: MutableMap<String, Any?>
        ) : SharedPreferences.Editor {
            private val pending = mutableMapOf<String, Any?>()
            private var clear = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = values?.toSet()
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = value
            }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) pending[key] = null
            }
            override fun clear(): SharedPreferences.Editor = apply { clear = true }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clear) target.clear()
                pending.forEach { (k, v) ->
                    if (v == null) target.remove(k) else target[k] = v
                }
            }
        }
    }
}
