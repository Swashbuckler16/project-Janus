package com.atharva.securevault.defense

import com.atharva.securevault.DefenseMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * Unit tests verifying multi-tier progressive lockout escalation, restart persistence,
 * monotonic clock tamper resistance, true sliding window enforcement, and thread safety.
 */
class DefenseManagerTest {

    private class FakeClock(
        var monoMs: Long = 100_000L,
        var wallMs: Long = 1_700_000_000_000L
    ) : DefenseClock {
        override fun elapsedRealtimeMs(): Long = monoMs
        override fun currentTimeMillis(): Long = wallMs

        fun advanceMs(deltaMs: Long) {
            monoMs += deltaMs
            wallMs += deltaMs
        }
    }

    private class InMemoryPersistence(
        private var record: PersistedDefenseRecord = PersistedDefenseRecord()
    ) : DefensePersistence {
        override fun load(): PersistedDefenseRecord = record
        override fun save(record: PersistedDefenseRecord) {
            this.record = record
        }
    }

    private lateinit var clock: FakeClock
    private lateinit var persistence: InMemoryPersistence
    private lateinit var manager: DefenseManager

    @Before
    fun setUp() {
        clock = FakeClock()
        persistence = InMemoryPersistence()
        // Generous token bucket so lockout tier tests isolate lockout mechanics cleanly
        manager = DefenseManager(
            persistence = persistence,
            tokenBucket = TokenBucket(capacity = 100.0, refillRatePerSecond = 100.0),
            clock = clock
        )
    }

    @Test
    fun enterpriseMode_escalatesThroughAllLockoutTiers() {
        // Failures 1-3: Tier 0 (NORMAL), no delay
        for (i in 1..3) {
            val pre = manager.evaluateBeforeVerification(DefenseMode.ENTERPRISE_TOKEN_BUCKET)
            assertTrue(pre.isAllowed)
            assertEquals(LockoutTier.NORMAL, pre.tier)
            assertEquals(0L, pre.penaltyDelayMs)

            val post = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
            assertEquals(i, post.failedAttempts)
            assertEquals(0L, post.remainingLockoutSeconds)
        }

        // Failures 4-5: Tier 1 (THROTTLED), +1500ms delay
        val fail4 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(LockoutTier.THROTTLED, fail4.tier)
        assertEquals(DefenseManager.THROTTLE_DELAY_MS, fail4.penaltyDelayMs)

        val pre5 = manager.evaluateBeforeVerification(DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertTrue(pre5.isAllowed)
        assertEquals(LockoutTier.THROTTLED, pre5.tier)
        assertEquals(DefenseManager.THROTTLE_DELAY_MS, pre5.penaltyDelayMs)

        val fail5 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(LockoutTier.THROTTLED, fail5.tier)

        // Failure 6 -> 30s lockout
        val fail6 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(LockoutTier.TEMPORARY_LOCKOUT, fail6.tier)
        assertEquals(30L, fail6.remainingLockoutSeconds)
        assertFalse(manager.evaluateBeforeVerification(DefenseMode.ENTERPRISE_TOKEN_BUCKET).isAllowed)

        // Expire 30s -> Failure 7 -> 60s lockout
        clock.advanceMs(31_000L)
        assertTrue(manager.evaluateBeforeVerification(DefenseMode.ENTERPRISE_TOKEN_BUCKET).isAllowed)
        val fail7 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(60L, fail7.remainingLockoutSeconds)

        // Expire 60s -> Failure 8 -> 120s lockout
        clock.advanceMs(61_000L)
        val fail8 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(120L, fail8.remainingLockoutSeconds)

        // Expire 120s -> Failure 9 -> 300s lockout
        clock.advanceMs(121_000L)
        val fail9 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(300L, fail9.remainingLockoutSeconds)

        // Expire 300s -> Failure 10 -> 86,400s critical lockdown
        clock.advanceMs(301_000L)
        val fail10 = manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(LockoutTier.PERMANENT_LOCKOUT, fail10.tier)
        assertEquals(86_400L, fail10.remainingLockoutSeconds)
    }

    @Test
    fun restartDuringLockout_preservesLockoutAndAttemptCount() {
        repeat(6) {
            manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }
        assertTrue(manager.isLockedOut())

        // Simulate app restart 10 seconds later
        clock.advanceMs(10_000L)
        val restarted = DefenseManager(
            persistence = persistence,
            tokenBucket = TokenBucket(capacity = 100.0, refillRatePerSecond = 100.0),
            clock = clock
        )

        assertTrue(restarted.isLockedOut())
        assertEquals(6, restarted.getFailedAttempts())
        assertEquals(20L, restarted.getRemainingLockoutSeconds())
        assertFalse(restarted.evaluateBeforeVerification(DefenseMode.ENTERPRISE_TOKEN_BUCKET).isAllowed)
    }

    @Test
    fun restartAfterTemporaryLockoutExpires_retainsFailedAttemptsForEscalation() {
        repeat(6) {
            manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }

        // Advance past 30s lockout, then restart app
        clock.advanceMs(35_000L)
        val restarted = DefenseManager(
            persistence = persistence,
            tokenBucket = TokenBucket(capacity = 100.0, refillRatePerSecond = 100.0),
            clock = clock
        )

        assertFalse(restarted.isLockedOut())
        assertEquals(6, restarted.getFailedAttempts())

        // Next failure must escalate to 60s (attempt #7), NOT reset to attempt #1
        val fail7 = restarted.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertEquals(7, fail7.failedAttempts)
        assertEquals(60L, fail7.remainingLockoutSeconds)
    }

    @Test
    fun wallClockJumpForward_cannotBypassMonotonicLockout() {
        repeat(6) {
            manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }
        assertEquals(30L, manager.getRemainingLockoutSeconds())

        // Adversary jumps device wall clock forward by 1 hour without real time passing
        clock.wallMs += 3_600_000L

        assertTrue("Wall clock jump must not bypass monotonic lockout", manager.isLockedOut())
        assertEquals(30L, manager.getRemainingLockoutSeconds())
    }

    @Test
    fun rebootWithWallClockRollback_reanchorsLockoutConservatively() {
        repeat(6) {
            manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }

        // Simulate reboot (monotonic clock resets to 5s) + wall clock rolled back 1 hour
        clock.monoMs = 5_000L
        clock.wallMs -= 3_600_000L

        val afterReboot = DefenseManager(
            persistence = persistence,
            tokenBucket = TokenBucket(capacity = 100.0, refillRatePerSecond = 100.0),
            clock = clock
        )

        assertTrue(afterReboot.isLockedOut())
        assertEquals(30L, afterReboot.getRemainingLockoutSeconds())
    }

    @Test
    fun slidingWindow_enforcesTrueSlidingWindowWithoutPollutingEnterpriseState() {
        // 3 attempts at t=0
        repeat(3) {
            assertTrue(manager.evaluateBeforeVerification(DefenseMode.SLIDING_WINDOW).isAllowed)
            manager.recordAttemptResult(false, DefenseMode.SLIDING_WINDOW)
        }

        // Advance 6s, make 2 more attempts (total 5 in last 10s)
        clock.advanceMs(6_000L)
        repeat(2) {
            assertTrue(manager.evaluateBeforeVerification(DefenseMode.SLIDING_WINDOW).isAllowed)
            manager.recordAttemptResult(false, DefenseMode.SLIDING_WINDOW)
        }

        // 6th attempt at t=6s must be blocked
        val blocked = manager.evaluateBeforeVerification(DefenseMode.SLIDING_WINDOW)
        assertFalse(blocked.isAllowed)

        // Advance 4.1s (now t=10.1s): first 3 attempts aged out, 2 remain -> allowed again!
        clock.advanceMs(4_100L)
        assertTrue(manager.evaluateBeforeVerification(DefenseMode.SLIDING_WINDOW).isAllowed)

        // Enterprise persistent failure count must remain completely clean (0)
        assertEquals(0, manager.getFailedAttempts())
    }

    @Test
    fun successfulVerification_resetsFailedAttemptsAndLockout() {
        repeat(5) {
            manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        }
        assertEquals(5, manager.getFailedAttempts())

        val recovered = manager.recordAttemptResult(true, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        assertTrue(recovered.isAllowed)
        assertEquals(0, recovered.failedAttempts)
        assertEquals(LockoutTier.NORMAL, recovered.tier)
        assertFalse(manager.isLockedOut())
    }

    @Test
    fun defenseModeSelection_persistsAcrossRestarts() {
        manager.setDefenseMode(DefenseMode.SLIDING_WINDOW)

        val restarted = DefenseManager(persistence = persistence, clock = clock)
        assertEquals(DefenseMode.SLIDING_WINDOW, restarted.defenseMode.value)
    }

    @Test
    fun concurrentFailures_incrementCounterWithoutLostUpdates() {
        val threads = 20
        val executor = Executors.newFixedThreadPool(threads)
        val startLatch = CountDownLatch(1)
        val doneLatch = CountDownLatch(threads)

        repeat(threads) {
            executor.submit {
                try {
                    startLatch.await()
                    manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET)
                } finally {
                    doneLatch.countDown()
                }
            }
        }

        startLatch.countDown()
        doneLatch.await()
        executor.shutdown()

        assertEquals(threads, manager.getFailedAttempts())
        assertEquals(LockoutTier.PERMANENT_LOCKOUT, manager.defenseState.value.tier)
    }
}
