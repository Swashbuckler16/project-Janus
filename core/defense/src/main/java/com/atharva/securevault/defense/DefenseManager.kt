package com.atharva.securevault.defense

import android.content.Context
import com.atharva.securevault.DefenseMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ArrayDeque

/**
 * Thread-safe defensive controller managing token-bucket traffic shaping,
 * true sliding-window rate limiting, and persistent multi-tier progressive lockouts
 * with monotonic clock enforcement against wall-clock tampering.
 */
class DefenseManager(
    private val persistence: DefensePersistence,
    private val tokenBucket: TokenBucket = TokenBucket(capacity = 5.0, refillRatePerSecond = 0.5),
    private val clock: DefenseClock = SystemDefenseClock()
) {
    constructor(
        context: Context,
        tokenBucket: TokenBucket = TokenBucket(capacity = 5.0, refillRatePerSecond = 0.5),
        clock: DefenseClock = SystemDefenseClock()
    ) : this(
        persistence = SharedPreferencesDefensePersistence(context),
        tokenBucket = tokenBucket,
        clock = clock
    )

    companion object {
        const val THROTTLE_DELAY_MS = 1500L
        const val BASE_LOCKOUT_SECONDS = 30L
        const val MAX_ATTEMPTS_BEFORE_CRITICAL = 10
        const val CRITICAL_LOCKOUT_SECONDS = 86_400L
        const val SLIDING_WINDOW_MS = 10_000L
        const val SLIDING_WINDOW_MAX_ATTEMPTS = 5
    }

    private val stateLock = Any()

    // True sliding window timestamps (monotonic ms)
    private val slidingWindowTimestamps = ArrayDeque<Long>()

    private var record: PersistedDefenseRecord = persistence.load()

    private val _defenseMode = MutableStateFlow(record.activeMode)
    val defenseMode: StateFlow<DefenseMode> = _defenseMode.asStateFlow()

    private val _defenseState = MutableStateFlow(computeCurrentSnapshotLocked())
    val defenseState: StateFlow<DefenseState> = _defenseState.asStateFlow()

    /**
     * Persists and activates the chosen [DefenseMode].
     */
    fun setDefenseMode(mode: DefenseMode) {
        synchronized(stateLock) {
            record = record.copy(activeMode = mode)
            persistence.save(record)
            _defenseMode.value = mode
            _defenseState.value = computeCurrentSnapshotLocked()
        }
    }

    /**
     * Recomputes the exposed [DefenseState] (e.g., after a UI cooldown timer finishes).
     */
    fun refreshState(): DefenseState {
        synchronized(stateLock) {
            val snapshot = computeCurrentSnapshotLocked()
            _defenseState.value = snapshot
            return snapshot
        }
    }

    /**
     * Evaluates whether an incoming verification request is permitted under [mode].
     */
    fun evaluateBeforeVerification(mode: DefenseMode = _defenseMode.value): DefenseState {
        synchronized(stateLock) {
            return when (mode) {
                DefenseMode.NONE -> {
                    val state = DefenseState(
                        isAllowed = true,
                        tier = LockoutTier.NORMAL,
                        failedAttempts = record.failedAttempts,
                        remainingTokens = tokenBucket.getAvailableTokens()
                    )
                    _defenseState.value = state
                    state
                }

                DefenseMode.SLIDING_WINDOW -> {
                    val nowMono = clock.elapsedRealtimeMs()
                    pruneSlidingWindowLocked(nowMono)

                    if (slidingWindowTimestamps.size >= SLIDING_WINDOW_MAX_ATTEMPTS) {
                        val oldest = slidingWindowTimestamps.peekFirst() ?: nowMono
                        val retryMs = (SLIDING_WINDOW_MS - (nowMono - oldest)).coerceAtLeast(1000L)
                        val retryAfter = ((retryMs + 999L) / 1000L).coerceAtLeast(1L)
                        val state = DefenseState(
                            isAllowed = false,
                            tier = LockoutTier.TEMPORARY_LOCKOUT,
                            failedAttempts = slidingWindowTimestamps.size,
                            remainingLockoutSeconds = retryAfter,
                            retryAfterSeconds = retryAfter,
                            reason = "Sliding window threshold exceeded (5 req / 10s)"
                        )
                        _defenseState.value = state
                        return state
                    }

                    slidingWindowTimestamps.addLast(nowMono)
                    val state = DefenseState(
                        isAllowed = true,
                        tier = LockoutTier.NORMAL,
                        failedAttempts = slidingWindowTimestamps.size
                    )
                    _defenseState.value = state
                    state
                }

                DefenseMode.ENTERPRISE_TOKEN_BUCKET -> {
                    val remainingSec = computeRemainingLockoutSecondsLocked()

                    // Check 1: Persistent Lockout Check (monotonic + cross-reboot aware)
                    if (remainingSec > 0L) {
                        val tier = calculateTier(record.failedAttempts)
                        val state = DefenseState(
                            isAllowed = false,
                            tier = tier,
                            failedAttempts = record.failedAttempts,
                            remainingLockoutSeconds = remainingSec,
                            retryAfterSeconds = remainingSec,
                            remainingTokens = tokenBucket.getAvailableTokens(),
                            reason = if (tier == LockoutTier.PERMANENT_LOCKOUT) {
                                "Vault critically locked. Security lab reset required."
                            } else {
                                "Device locked due to repeated authentication failures."
                            }
                        )
                        _defenseState.value = state
                        return state
                    }

                    // Check 2: Token Bucket Traffic Regulation
                    if (!tokenBucket.tryConsume(1.0)) {
                        val state = DefenseState(
                            isAllowed = false,
                            tier = calculateTier(record.failedAttempts),
                            failedAttempts = record.failedAttempts,
                            retryAfterSeconds = 2L,
                            remainingTokens = tokenBucket.getAvailableTokens(),
                            reason = "Request rate limit exceeded. Token bucket depleted."
                        )
                        _defenseState.value = state
                        return state
                    }

                    // Check 3: Progressive Throttling Penalty (Tier 1: 4-5 failed attempts)
                    val tier = calculateTier(record.failedAttempts)
                    val penaltyDelay = if (tier == LockoutTier.THROTTLED) THROTTLE_DELAY_MS else 0L

                    val state = DefenseState(
                        isAllowed = true,
                        tier = tier,
                        failedAttempts = record.failedAttempts,
                        penaltyDelayMs = penaltyDelay,
                        remainingTokens = tokenBucket.getAvailableTokens()
                    )
                    _defenseState.value = state
                    state
                }
            }
        }
    }

    /**
     * Records the outcome of a verification attempt, updating persistent failed counters,
     * exponential backoff timers, and lockout tiers.
     */
    fun recordAttemptResult(
        isSuccess: Boolean,
        mode: DefenseMode = _defenseMode.value
    ): DefenseState {
        synchronized(stateLock) {
            if (isSuccess) {
                record = record.copy(
                    failedAttempts = 0,
                    lockoutWallUntilMs = 0L,
                    lockoutMonoUntilMs = 0L,
                    lockoutSetWallMs = 0L,
                    lastSeenMonoMs = clock.elapsedRealtimeMs(),
                    lastBackoffSec = 0L
                )
                persistence.save(record)
                slidingWindowTimestamps.clear()
                tokenBucket.reset()

                val state = DefenseState(
                    isAllowed = true,
                    tier = LockoutTier.NORMAL,
                    failedAttempts = 0,
                    remainingTokens = tokenBucket.capacity
                )
                _defenseState.value = state
                return state
            }

            if (mode != DefenseMode.ENTERPRISE_TOKEN_BUCKET) {
                val state = when (mode) {
                    DefenseMode.NONE -> DefenseState(
                        isAllowed = true,
                        tier = LockoutTier.NORMAL,
                        failedAttempts = 0,
                        remainingTokens = tokenBucket.getAvailableTokens()
                    )
                    DefenseMode.SLIDING_WINDOW -> {
                        pruneSlidingWindowLocked(clock.elapsedRealtimeMs())
                        DefenseState(
                            isAllowed = slidingWindowTimestamps.size < SLIDING_WINDOW_MAX_ATTEMPTS,
                            tier = LockoutTier.NORMAL,
                            failedAttempts = slidingWindowTimestamps.size
                        )
                    }
                    DefenseMode.ENTERPRISE_TOKEN_BUCKET -> error("Unreachable")
                }
                _defenseState.value = state
                return state
            }

            // Increment persistent failed attempts counter (Enterprise mode only)
            val newFailed = record.failedAttempts + 1
            val tier = calculateTier(newFailed)
            val nowMono = clock.elapsedRealtimeMs()
            val nowWall = clock.currentTimeMillis()

            val lockoutSec = when (tier) {
                LockoutTier.TEMPORARY_LOCKOUT -> when (newFailed) {
                    6 -> BASE_LOCKOUT_SECONDS        // 30s
                    7 -> BASE_LOCKOUT_SECONDS * 2    // 60s
                    8 -> BASE_LOCKOUT_SECONDS * 4    // 120s
                    else -> 300L                     // 5 mins
                }
                LockoutTier.PERMANENT_LOCKOUT -> CRITICAL_LOCKOUT_SECONDS
                else -> 0L
            }

            record = if (lockoutSec > 0L) {
                val durationMs = lockoutSec * 1000L
                record.copy(
                    failedAttempts = newFailed,
                    lockoutWallUntilMs = nowWall + durationMs,
                    lockoutMonoUntilMs = nowMono + durationMs,
                    lockoutSetWallMs = nowWall,
                    lastSeenMonoMs = nowMono,
                    lastBackoffSec = lockoutSec
                )
            } else {
                record.copy(
                    failedAttempts = newFailed,
                    lastSeenMonoMs = nowMono
                )
            }
            persistence.save(record)

            val state = DefenseState(
                isAllowed = lockoutSec == 0L,
                tier = tier,
                failedAttempts = newFailed,
                remainingLockoutSeconds = lockoutSec,
                retryAfterSeconds = if (lockoutSec > 0L) lockoutSec else null,
                penaltyDelayMs = if (tier == LockoutTier.THROTTLED) THROTTLE_DELAY_MS else 0L,
                remainingTokens = tokenBucket.getAvailableTokens()
            )
            _defenseState.value = state
            return state
        }
    }

    /**
     * Resets all persistent failed counters and clears active lockouts.
     * Preserves the active [DefenseMode].
     */
    fun resetDefenseState() {
        synchronized(stateLock) {
            record = record.copy(
                failedAttempts = 0,
                lockoutWallUntilMs = 0L,
                lockoutMonoUntilMs = 0L,
                lockoutSetWallMs = 0L,
                lastSeenMonoMs = clock.elapsedRealtimeMs(),
                lastBackoffSec = 0L
            )
            persistence.save(record)
            slidingWindowTimestamps.clear()
            tokenBucket.reset()

            val state = DefenseState(
                isAllowed = true,
                tier = LockoutTier.NORMAL,
                failedAttempts = 0,
                remainingTokens = tokenBucket.capacity
            )
            _defenseState.value = state
        }
    }

    fun isLockedOut(): Boolean {
        synchronized(stateLock) {
            return computeRemainingLockoutSecondsLocked() > 0L
        }
    }

    fun getRemainingLockoutSeconds(): Long {
        synchronized(stateLock) {
            return computeRemainingLockoutSecondsLocked()
        }
    }

    fun getFailedAttempts(): Int {
        synchronized(stateLock) {
            return record.failedAttempts
        }
    }

    private fun pruneSlidingWindowLocked(nowMono: Long) {
        while (true) {
            val oldest = slidingWindowTimestamps.peekFirst() ?: break
            if (nowMono - oldest >= SLIDING_WINDOW_MS) {
                slidingWindowTimestamps.removeFirst()
            } else {
                break
            }
        }
    }

    /**
     * Calculates remaining lockout duration using monotonic time within the same boot
     * (immune to wall-clock manipulation) and falls back to wall-clock + rollback detection
     * if the device rebooted.
     */
    private fun computeRemainingLockoutSecondsLocked(): Long {
        if (record.lockoutMonoUntilMs <= 0L && record.lockoutWallUntilMs <= 0L) {
            return 0L
        }

        val nowMono = clock.elapsedRealtimeMs()
        val nowWall = clock.currentTimeMillis()

        val rebooted = nowMono < record.lastSeenMonoMs
        val remainingMs = if (!rebooted && record.lockoutMonoUntilMs > 0L) {
            // Same boot session: strictly trust monotonic clock (wall-clock jumps ignored)
            record.lockoutMonoUntilMs - nowMono
        } else {
            // Device rebooted (or legacy record without monotonic deadline):
            // Detect backward wall-clock tampering and cap against full backoff duration.
            val wallRollbackDetected = record.lockoutSetWallMs > 0L && nowWall < record.lockoutSetWallMs
            if (wallRollbackDetected && record.lastBackoffSec > 0L) {
                val reanchorMs = record.lastBackoffSec * 1000L
                record = record.copy(
                    lockoutMonoUntilMs = nowMono + reanchorMs,
                    lockoutWallUntilMs = nowWall + reanchorMs,
                    lockoutSetWallMs = nowWall,
                    lastSeenMonoMs = nowMono
                )
                persistence.save(record)
                reanchorMs
            } else {
                val wallRemaining = record.lockoutWallUntilMs - nowWall
                if (wallRemaining > 0L) {
                    // Re-anchor monotonic deadline for the new boot session
                    record = record.copy(
                        lockoutMonoUntilMs = nowMono + wallRemaining,
                        lastSeenMonoMs = nowMono
                    )
                    persistence.save(record)
                }
                wallRemaining
            }
        }

        return if (remainingMs > 0L) {
            ((remainingMs + 999L) / 1000L).coerceAtLeast(1L)
        } else {
            0L
        }
    }

    private fun calculateTier(failedAttempts: Int): LockoutTier {
        return when {
            failedAttempts >= MAX_ATTEMPTS_BEFORE_CRITICAL -> LockoutTier.PERMANENT_LOCKOUT
            failedAttempts >= 6 -> LockoutTier.TEMPORARY_LOCKOUT
            failedAttempts >= 4 -> LockoutTier.THROTTLED
            else -> LockoutTier.NORMAL
        }
    }

    private fun computeCurrentSnapshotLocked(): DefenseState {
        // NOTE: Never clear failedAttempts when a temporary lockout expires;
        // preserving failedAttempts ensures subsequent failures continue escalating.
        val remainingSec = computeRemainingLockoutSecondsLocked()
        val tier = calculateTier(record.failedAttempts)
        return DefenseState(
            isAllowed = remainingSec == 0L,
            tier = tier,
            failedAttempts = record.failedAttempts,
            remainingLockoutSeconds = remainingSec,
            retryAfterSeconds = if (remainingSec > 0L) remainingSec else null,
            penaltyDelayMs = if (tier == LockoutTier.THROTTLED) THROTTLE_DELAY_MS else 0L,
            remainingTokens = tokenBucket.getAvailableTokens()
        )
    }
}
