package com.atharva.securevault.session

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AutoLockOption(val label: String, val timeoutMs: Long) {
    IMMEDIATE("Immediate", 0L),
    SECONDS_30("30 seconds", 30_000L),
    MINUTE_1("1 minute", 60_000L),
    MINUTES_5("5 minutes", 300_000L)
}

/**
 * Persists user-configured vault security preferences (auto-lock timeout & opt-in self-destruct).
 */
class VaultSettingsStore(context: Context) {

    companion object {
        private const val PREFS_NAME = "project_janus_vault_settings"
        private const val KEY_AUTO_LOCK_OPTION = "auto_lock_option"
        private const val KEY_SELF_DESTRUCT = "self_destruct_on_critical_lockout"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _autoLockOption = MutableStateFlow(loadAutoLockOption())
    val autoLockOption: StateFlow<AutoLockOption> = _autoLockOption.asStateFlow()

    private val _selfDestructEnabled = MutableStateFlow(prefs.getBoolean(KEY_SELF_DESTRUCT, false))
    val selfDestructEnabled: StateFlow<Boolean> = _selfDestructEnabled.asStateFlow()

    fun setAutoLockOption(option: AutoLockOption) {
        prefs.edit { putString(KEY_AUTO_LOCK_OPTION, option.name) }
        _autoLockOption.value = option
    }

    fun setSelfDestructEnabled(enabled: Boolean) {
        prefs.edit { putBoolean(KEY_SELF_DESTRUCT, enabled) }
        _selfDestructEnabled.value = enabled
    }

    private fun loadAutoLockOption(): AutoLockOption {
        val stored = prefs.getString(KEY_AUTO_LOCK_OPTION, null) ?: return AutoLockOption.SECONDS_30
        return runCatching { AutoLockOption.valueOf(stored) }.getOrDefault(AutoLockOption.SECONDS_30)
    }
}
