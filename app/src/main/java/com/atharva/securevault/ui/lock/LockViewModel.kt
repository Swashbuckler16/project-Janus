package com.atharva.securevault.ui.lock

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atharva.securevault.DefenseMode
import com.atharva.securevault.authentication.PinAuthenticator
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.defense.LockoutTier
import com.atharva.securevault.vault.audit.SecurityAuditLog
import com.atharva.securevault.vault.audit.SecurityEventType
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LockUiState(
    val enteredPin: String = "",
    val isVerifying: Boolean = false,
    val isError: Boolean = false,
    val feedbackMessage: String? = null,
    val remainingCooldownSeconds: Long = 0L,
    val tier: LockoutTier = LockoutTier.NORMAL,
    val defenseMode: DefenseMode = DefenseMode.ENTERPRISE_TOKEN_BUCKET,
    val isPermanentlyLocked: Boolean = false
) {
    val isLockedOut: Boolean
        get() = (defenseMode == DefenseMode.ENTERPRISE_TOKEN_BUCKET || defenseMode == DefenseMode.SLIDING_WINDOW) &&
            (remainingCooldownSeconds > 0L || (defenseMode == DefenseMode.ENTERPRISE_TOKEN_BUCKET && isPermanentlyLocked))

    val isKeypadEnabled: Boolean
        get() = !isLockedOut && !isVerifying

    val statusText: String
        get() = when {
            isLockedOut && remainingCooldownSeconds > 0L -> "Locked out • Try again in ${remainingCooldownSeconds}s"
            isLockedOut -> "Vault critically locked • Recovery required"
            isVerifying -> feedbackMessage ?: "Verifying..."
            feedbackMessage != null -> feedbackMessage
            else -> "Enter your 4-digit PIN to unlock"
        }
}

class LockViewModel(
    private val defenseManager: DefenseManager,
    private val verifyPin: (String) -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val auditLog: SecurityAuditLog? = null,
    private val isSelfDestructEnabled: () -> Boolean = { false },
    private val onSelfDestructTriggered: () -> Unit = {}
) : ViewModel() {

    private val _uiState = MutableStateFlow(LockUiState())
    val uiState: StateFlow<LockUiState> = _uiState.asStateFlow()

    private val _unlockEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val unlockEvents: SharedFlow<Unit> = _unlockEvents.asSharedFlow()

    private var cooldownJob: Job? = null

    init {
        viewModelScope.launch {
            defenseManager.defenseMode.collect { mode ->
                _uiState.update { it.copy(defenseMode = mode) }
            }
        }
        viewModelScope.launch {
            defenseManager.defenseState.collect { defenseState ->
                _uiState.update {
                    it.copy(
                        tier = defenseState.tier,
                        isPermanentlyLocked = defenseState.tier == LockoutTier.PERMANENT_LOCKOUT && !defenseState.isAllowed
                    )
                }
                startOrUpdateCooldown(defenseState.remainingLockoutSeconds)
            }
        }
    }

    fun onKeyPress(digit: String) {
        val current = _uiState.value
        if (!current.isKeypadEnabled) return

        if (digit == "⌫") {
            if (current.enteredPin.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        enteredPin = it.enteredPin.dropLast(1),
                        isError = false,
                        feedbackMessage = null
                    )
                }
            }
            return
        }

        if (digit.length != 1 || !digit[0].isDigit() || current.enteredPin.length >= 4) return

        val newPin = current.enteredPin + digit
        _uiState.update {
            it.copy(
                enteredPin = newPin,
                isError = false,
                feedbackMessage = null
            )
        }

        if (newPin.length == 4) {
            submitPin(newPin)
        }
    }

    private fun submitPin(candidatePin: String) {
        val activeMode = defenseManager.defenseMode.value
        val defenseCheck = defenseManager.evaluateBeforeVerification(activeMode)
        if (!defenseCheck.isAllowed) {
            _uiState.update {
                it.copy(
                    enteredPin = "",
                    isError = true,
                    feedbackMessage = defenseCheck.reason ?: "Rate limit active. Please wait."
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                isVerifying = true,
                feedbackMessage = if (defenseCheck.penaltyDelayMs > 0L) "Throttled: verifying..." else "Verifying..."
            )
        }

        viewModelScope.launch {
            if (defenseCheck.penaltyDelayMs > 0L) {
                delay(defenseCheck.penaltyDelayMs)
            }
            val isCorrect = withContext(ioDispatcher) {
                verifyPin(candidatePin)
            }
            val outcome = defenseManager.recordAttemptResult(isCorrect, activeMode)

            if (isCorrect) {
                _uiState.update {
                    it.copy(
                        enteredPin = "",
                        isVerifying = false,
                        isError = false,
                        feedbackMessage = null
                    )
                }
                _unlockEvents.tryEmit(Unit)
            } else {
                val triggeredWipe = outcome.tier == LockoutTier.PERMANENT_LOCKOUT && isSelfDestructEnabled()
                if (triggeredWipe) {
                    withContext(ioDispatcher) { onSelfDestructTriggered() }
                    auditLog?.record(
                        SecurityEventType.SELF_DESTRUCT_WIPED,
                        "Auto-wiped after ${outcome.failedAttempts} consecutive failures"
                    )
                } else if (outcome.remainingLockoutSeconds > 0L) {
                    auditLog?.record(
                        SecurityEventType.LOCKOUT_TRIGGERED,
                        "${outcome.tier.displayName} (${outcome.remainingLockoutSeconds}s)"
                    )
                } else {
                    auditLog?.record(
                        SecurityEventType.UNLOCK_FAILED,
                        "Failed attempt #${outcome.failedAttempts}"
                    )
                }

                _uiState.update {
                    it.copy(
                        enteredPin = "",
                        isVerifying = false,
                        isError = true,
                        feedbackMessage = when {
                            triggeredWipe -> "Critical threshold reached • Vault self-destructed"
                            outcome.remainingLockoutSeconds > 0L -> "Locked out for ${outcome.remainingLockoutSeconds}s"
                            else -> "Incorrect PIN, please try again"
                        }
                    )
                }
            }
        }
    }

    private fun startOrUpdateCooldown(seconds: Long) {
        cooldownJob?.cancel()
        _uiState.update { it.copy(remainingCooldownSeconds = seconds.coerceAtLeast(0L)) }
        if (seconds <= 0L) return

        cooldownJob = viewModelScope.launch {
            var remaining = seconds
            while (remaining > 0L) {
                delay(1000L)
                remaining = (remaining - 1L).coerceAtLeast(0L)
                _uiState.update { it.copy(remainingCooldownSeconds = remaining) }
            }
            defenseManager.refreshState()
        }
    }

    companion object {
        fun factory(
            defenseManager: DefenseManager,
            pinAuthenticator: PinAuthenticator,
            auditLog: SecurityAuditLog? = null,
            isSelfDestructEnabled: () -> Boolean = { false },
            onSelfDestructTriggered: () -> Unit = {}
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return LockViewModel(
                    defenseManager = defenseManager,
                    verifyPin = pinAuthenticator::verify,
                    auditLog = auditLog,
                    isSelfDestructEnabled = isSelfDestructEnabled,
                    onSelfDestructTriggered = onSelfDestructTriggered
                ) as T
            }
        }
    }
}
