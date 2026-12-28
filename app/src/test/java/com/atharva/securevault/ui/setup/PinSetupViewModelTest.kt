package com.atharva.securevault.ui.setup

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PinSetupViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun matchingCreateAndConfirmPins_savesPinAndCompletesSetup() = runTest(testDispatcher) {
        var savedPin: String? = null
        val viewModel = PinSetupViewModel(
            savePin = { savedPin = it },
            ioDispatcher = testDispatcher
        )

        var completed = false
        val job = launch { viewModel.setupCompleted.collect { completed = true } }

        "7531".forEach { viewModel.onKeyPress(it.toString()) }
        assertEquals(SetupStep.CONFIRM, viewModel.uiState.value.step)

        "7531".forEach { viewModel.onKeyPress(it.toString()) }
        advanceUntilIdle()

        assertEquals("7531", savedPin)
        assertTrue(completed)
        job.cancel()
    }

    @Test
    fun mismatchedConfirmPin_resetsToCreateStepWithErrorAndDoesNotSave() = runTest(testDispatcher) {
        var savedPin: String? = null
        val viewModel = PinSetupViewModel(
            savePin = { savedPin = it },
            ioDispatcher = testDispatcher
        )

        "7531".forEach { viewModel.onKeyPress(it.toString()) }
        assertEquals(SetupStep.CONFIRM, viewModel.uiState.value.step)

        "0000".forEach { viewModel.onKeyPress(it.toString()) }
        advanceUntilIdle()

        assertNull(savedPin)
        assertEquals(SetupStep.CREATE, viewModel.uiState.value.step)
        assertTrue(viewModel.uiState.value.isError)
        assertFalse(viewModel.uiState.value.errorMessage.isNullOrBlank())
    }
}
