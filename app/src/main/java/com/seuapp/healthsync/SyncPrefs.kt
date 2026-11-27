package com.seuapp.healthsync

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Wrapper around [SharedPreferences] for sync configuration, deduplication state, and status logs.
 */
class SyncPrefs internal constructor(
    private val prefs: SharedPreferences,
    private val gson: Gson = Gson()
) {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    )

    var endpointUrl: String
        get() = prefs.getString(KEY_ENDPOINT_URL, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_ENDPOINT_URL, value.trim()).apply()
        }

    var authHeader: String
        get() = prefs.getString(KEY_AUTH_HEADER, "")?.trim().orEmpty()
        set(value) {
            prefs.edit().putString(KEY_AUTH_HEADER, value.trim()).apply()
        }

    var lastSyncEpochMs: Long
        get() = prefs.getLong(KEY_LAST_SYNC_EPOCH_MS, 0L)
        set(value) {
            prefs.edit().putLong(KEY_LAST_SYNC_EPOCH_MS, value).apply()
        }

    var periodicSyncEnabled: Boolean
        get() = prefs.getBoolean(KEY_PERIODIC_SYNC_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PERIODIC_SYNC_ENABLED, value).apply()
        }

    var lastStatusLog: String
        get() = prefs.getString(KEY_LAST_STATUS_LOG, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_LAST_STATUS_LOG, value).apply()
        }

    /**
     * Returns a copy of already-synced UIDs in insertion order.
     */
    fun getSyncedUids(): Set<String> = LinkedHashSet(readOrderedUids())

    /**
     * Appends [newUids] and retains at most the latest [MAX_SYNCED_UIDS] entries.
     */
    fun addSyncedUids(newUids: Collection<String>) {
        val cleaned = newUids.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (cleaned.isEmpty()) return

        // Re-inserting existing UIDs moves them to the tail so recent items are preserved on trim.
        val ordered = LinkedHashSet(readOrderedUids())
        for (uid in cleaned) {
            ordered.remove(uid)
            ordered.add(uid)
        }
        val trimmed = ordered.toList().takeLast(MAX_SYNCED_UIDS)
        prefs.edit().putString(KEY_SYNCED_UIDS_JSON, gson.toJson(trimmed)).apply()
    }

    private fun readOrderedUids(): List<String> {
        val raw = prefs.getString(KEY_SYNCED_UIDS_JSON, null) ?: return emptyList()
        return try {
            val type = object : TypeToken<List<String>>() {}.type
            gson.fromJson<List<String>>(raw, type).orEmpty()
        } catch (_: Exception) {
            emptyList()
        }
    }

    companion object {
        private const val PREFS_NAME = "health_sync_prefs"
        private const val KEY_ENDPOINT_URL = "endpoint_url"
        private const val KEY_AUTH_HEADER = "auth_header"
        private const val KEY_LAST_SYNC_EPOCH_MS = "last_sync_epoch_ms"
        private const val KEY_PERIODIC_SYNC_ENABLED = "periodic_sync_enabled"
        private const val KEY_LAST_STATUS_LOG = "last_status_log"
        private const val KEY_SYNCED_UIDS_JSON = "synced_uids_json"
        const val MAX_SYNCED_UIDS = 200
    }
}
