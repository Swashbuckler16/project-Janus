package com.atharva.securevault.session

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.atharva.securevault.defense.DefenseClock
import com.atharva.securevault.defense.SystemDefenseClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Process-scoped vault session manager enforcing automatic background lock
 * via [androidx.lifecycle.ProcessLifecycleOwner] and monotonic clock measurement.
 */
class VaultSessionManager(
    private val clock: DefenseClock = SystemDefenseClock(),
    initialAutoLockTimeoutMs: Long = DEFAULT_AUTO_LOCK_TIMEOUT_MS,
    private val onLocked: () -> Unit = {}
) : DefaultLifecycleObserver {

    companion object {
        const val DEFAULT_AUTO_LOCK_TIMEOUT_MS = 30_000L
    }

    @Volatile
    private var autoLockTimeoutMs: Long = initialAutoLockTimeoutMs

    @Volatile
    private var backgroundedAtMonoMs: Long? = null

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    fun unlock() {
        backgroundedAtMonoMs = null
        _isUnlocked.value = true
    }

    fun lock() {
        backgroundedAtMonoMs = null
        _isUnlocked.value = false
        onLocked()
    }

    fun setAutoLockTimeoutMs(timeoutMs: Long) {
        autoLockTimeoutMs = timeoutMs.coerceAtLeast(0L)
    }

    override fun onStop(owner: LifecycleOwner) {
        if (_isUnlocked.value) {
            backgroundedAtMonoMs = clock.elapsedRealtimeMs()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        val bgTime = backgroundedAtMonoMs ?: return
        backgroundedAtMonoMs = null
        if (_isUnlocked.value && (clock.elapsedRealtimeMs() - bgTime) >= autoLockTimeoutMs) {
            _isUnlocked.value = false
            onLocked()
        }
    }
}
