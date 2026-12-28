package com.atharva.securevault.ui.lock

import com.atharva.securevault.DefenseMode
import com.atharva.securevault.defense.DefenseClock
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.defense.DefensePersistence
import com.atharva.securevault.defense.PersistedDefenseRecord
import com.atharva.securevault.defense.TokenBucket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LockViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private class FakeClock(var monoMs: Long = 50_000L) : DefenseClock {
        override fun elapsedRealtimeMs(): Long = monoMs
        override fun currentTimeMillis(): Long = 1_700_000_000_000L + monoMs
    }

    private class InMemoryPersistence : DefensePersistence {
        private var record = PersistedDefenseRecord(activeMode = DefenseMode.ENTERPRISE_TOKEN_BUCKET)
        override fun load(): PersistedDefenseRecord = record
        override fun save(record: PersistedDefenseRecord) { this.record = record }
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createDefenseManager(): DefenseManager {
        return DefenseManager(
            persistence = InMemoryPersistence(),
            tokenBucket = TokenBucket(capacity = 50.0, refillRatePerSecond = 50.0),
            clock = FakeClock()
        )
    }

    @Test
    fun enteringCorrectPin_emitsUnlockEventAndClearsEnteredPin() = runTest(testDispatcher) {
        val manager = createDefenseManager()
        val viewModel = LockViewModel(
            defenseManager = manager,
            verifyPin = { it == "4242" },
            ioDispatcher = testDispatcher
        )

        var unlocked = false
        val job = launch { viewModel.unlockEvents.collect { unlocked = true } }

        "4242".forEach { viewModel.onKeyPress(it.toString()) }
        advanceUntilIdle()

        assertTrue(unlocked)
        assertEquals("", viewModel.uiState.value.enteredPin)
        assertFalse(viewModel.uiState.value.isError)
        job.cancel()
    }

    @Test
    fun enteringWrongPin_setsErrorStateAndIncrementsFailedAttempts() = runTest(testDispatcher) {
        val manager = createDefenseManager()
        val viewModel = LockViewModel(
            defenseManager = manager,
            verifyPin = { it == "4242" },
            ioDispatcher = testDispatcher
        )

        "9999".forEach { viewModel.onKeyPress(it.toString()) }
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isError)
        assertEquals("", viewModel.uiState.value.enteredPin)
        assertEquals(1, manager.getFailedAttempts())
    }

    @Test
    fun backspace_removesLastEnteredDigit() = runTest(testDispatcher) {
        val viewModel = LockViewModel(
            defenseManager = createDefenseManager(),
            verifyPin = { false },
            ioDispatcher = testDispatcher
        )

        viewModel.onKeyPress("1")
        viewModel.onKeyPress("2")
        viewModel.onKeyPress("⌫")

        assertEquals("1", viewModel.uiState.value.enteredPin)
    }

    @Test
    fun activeLockout_disablesKeypadAndIgnoresInput() = runTest(testDispatcher) {
        val manager = createDefenseManager()
        repeat(6) { manager.recordAttemptResult(false, DefenseMode.ENTERPRISE_TOKEN_BUCKET) }

        val viewModel = LockViewModel(
            defenseManager = manager,
            verifyPin = { true },
            ioDispatcher = testDispatcher
        )
        testDispatcher.scheduler.runCurrent()

        assertTrue(viewModel.uiState.value.isLockedOut)
        assertFalse(viewModel.uiState.value.isKeypadEnabled)

        viewModel.onKeyPress("4")
        assertEquals("", viewModel.uiState.value.enteredPin)
    }
}
