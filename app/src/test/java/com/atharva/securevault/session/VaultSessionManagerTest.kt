package com.atharva.securevault.session

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.atharva.securevault.defense.DefenseClock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSessionManagerTest {

    private class FakeClock(var monoMs: Long = 10_000L) : DefenseClock {
        override fun elapsedRealtimeMs(): Long = monoMs
        override fun currentTimeMillis(): Long = monoMs
    }

    private class FakeOwner : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this)
        override val lifecycle: Lifecycle get() = registry
    }

    @Test
    fun backgroundBelowTimeout_remainsUnlocked() {
        val clock = FakeClock(monoMs = 50_000L)
        val session = VaultSessionManager(clock = clock, initialAutoLockTimeoutMs = 30_000L)
        val owner = FakeOwner()

        session.unlock()
        assertTrue(session.isUnlocked.value)

        session.onStop(owner)
        clock.monoMs += 15_000L
        session.onStart(owner)

        assertTrue("Session should remain unlocked before timeout elapses", session.isUnlocked.value)
    }

    @Test
    fun backgroundAtOrAboveTimeout_autoLocksVault() {
        val clock = FakeClock(monoMs = 50_000L)
        val session = VaultSessionManager(clock = clock, initialAutoLockTimeoutMs = 30_000L)
        val owner = FakeOwner()

        session.unlock()
        session.onStop(owner)
        clock.monoMs += 30_000L
        session.onStart(owner)

        assertFalse("Session must auto-lock once background timeout elapses", session.isUnlocked.value)
    }

    @Test
    fun explicitLock_locksImmediately() {
        val session = VaultSessionManager(clock = FakeClock())
        session.unlock()
        assertTrue(session.isUnlocked.value)

        session.lock()
        assertFalse(session.isUnlocked.value)
    }
}
