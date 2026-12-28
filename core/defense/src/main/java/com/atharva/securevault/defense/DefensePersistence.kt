package com.atharva.securevault.defense

import android.content.Context
import com.atharva.securevault.DefenseMode

/**
 * Snapshot of persisted lockout and defense configuration state.
 */
data class PersistedDefenseRecord(
    val failedAttempts: Int = 0,
    val lockoutWallUntilMs: Long = 0L,
    val lockoutMonoUntilMs: Long = 0L,
    val lockoutSetWallMs: Long = 0L,
    val lastSeenMonoMs: Long = 0L,
    val lastBackoffSec: Long = 0L,
    val activeMode: DefenseMode = DefenseMode.ENTERPRISE_TOKEN_BUCKET
)

/**
 * Synchronous persistence contract for tamper-resistant defense state.
 */
interface DefensePersistence {
    fun load(): PersistedDefenseRecord
    fun save(record: PersistedDefenseRecord)
}

/**
 * SharedPreferences-backed implementation using synchronous commit() to prevent
 * state loss across abrupt process kills.
 */
class SharedPreferencesDefensePersistence(context: Context) : DefensePersistence {

    companion object {
        private const val PREFS_NAME = "project_janus_defense_state"
        private const val KEY_FAILED_ATTEMPTS = "failed_attempts"
        private const val KEY_LOCKOUT_WALL_UNTIL_MS = "lockout_until_ms"
        private const val KEY_LOCKOUT_MONO_UNTIL_MS = "lockout_mono_until_ms"
        private const val KEY_LOCKOUT_SET_WALL_MS = "lockout_set_wall_ms"
        private const val KEY_LAST_SEEN_MONO_MS = "last_seen_mono_ms"
        private const val KEY_LAST_BACKOFF_SEC = "last_backoff_sec"
        private const val KEY_ACTIVE_MODE = "active_defense_mode"
    }

    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    override fun load(): PersistedDefenseRecord {
        val modeName = preferences.getString(KEY_ACTIVE_MODE, null)
        val mode = modeName?.let {
            runCatching { DefenseMode.valueOf(it) }.getOrNull()
        } ?: DefenseMode.ENTERPRISE_TOKEN_BUCKET

        return PersistedDefenseRecord(
            failedAttempts = preferences.getInt(KEY_FAILED_ATTEMPTS, 0),
            lockoutWallUntilMs = preferences.getLong(KEY_LOCKOUT_WALL_UNTIL_MS, 0L),
            lockoutMonoUntilMs = preferences.getLong(KEY_LOCKOUT_MONO_UNTIL_MS, 0L),
            lockoutSetWallMs = preferences.getLong(KEY_LOCKOUT_SET_WALL_MS, 0L),
            lastSeenMonoMs = preferences.getLong(KEY_LAST_SEEN_MONO_MS, 0L),
            lastBackoffSec = preferences.getLong(KEY_LAST_BACKOFF_SEC, 0L),
            activeMode = mode
        )
    }

    override fun save(record: PersistedDefenseRecord) {
        preferences.edit()
            .putInt(KEY_FAILED_ATTEMPTS, record.failedAttempts)
            .putLong(KEY_LOCKOUT_WALL_UNTIL_MS, record.lockoutWallUntilMs)
            .putLong(KEY_LOCKOUT_MONO_UNTIL_MS, record.lockoutMonoUntilMs)
            .putLong(KEY_LOCKOUT_SET_WALL_MS, record.lockoutSetWallMs)
            .putLong(KEY_LAST_SEEN_MONO_MS, record.lastSeenMonoMs)
            .putLong(KEY_LAST_BACKOFF_SEC, record.lastBackoffSec)
            .putString(KEY_ACTIVE_MODE, record.activeMode.name)
            .commit()
    }
}
