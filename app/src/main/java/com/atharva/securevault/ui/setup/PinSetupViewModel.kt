package com.atharva.securevault.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.security.crypto.HashAlgorithm
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class SetupStep {
    CREATE,
    CONFIRM
}

data class PinSetupUiState(
    val step: SetupStep = SetupStep.CREATE,
    val enteredPin: String = "",
    val isSaving: Boolean = false,
    val isError: Boolean = false,
    val errorMessage: String? = null
)

class PinSetupViewModel(
    private val savePin: (String) -> Unit,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.Default
) : ViewModel() {

    private var firstPin: String = ""

    private val _uiState = MutableStateFlow(PinSetupUiState())
    val uiState: StateFlow<PinSetupUiState> = _uiState.asStateFlow()

    private val _setupCompleted = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val setupCompleted: SharedFlow<Unit> = _setupCompleted.asSharedFlow()

    fun onKeyPress(digit: String) {
        val current = _uiState.value
        if (current.isSaving) return

        if (digit == "⌫") {
            if (current.enteredPin.isNotEmpty()) {
                _uiState.update {
                    it.copy(
                        enteredPin = it.enteredPin.dropLast(1),
                        isError = false,
                        errorMessage = null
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
                errorMessage = null
            )
        }

        if (newPin.length == 4) {
            when (current.step) {
                SetupStep.CREATE -> {
                    firstPin = newPin
                    _uiState.update {
                        it.copy(
                            step = SetupStep.CONFIRM,
                            enteredPin = "",
                            isError = false,
                            errorMessage = null
                        )
                    }
                }
                SetupStep.CONFIRM -> {
                    if (newPin == firstPin) {
                        persistPin(newPin)
                    } else {
                        firstPin = ""
                        _uiState.update {
                            it.copy(
                                step = SetupStep.CREATE,
                                enteredPin = "",
                                isError = true,
                                errorMessage = "PINs did not match. Please try again."
                            )
                        }
                    }
                }
            }
        }
    }

    private fun persistPin(pin: String) {
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            withContext(ioDispatcher) {
                savePin(pin)
            }
            firstPin = ""
            _uiState.update { it.copy(isSaving = false, enteredPin = "") }
            _setupCompleted.tryEmit(Unit)
        }
    }

    companion object {
        fun factory(pinStore: LabPinStore): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return PinSetupViewModel(
                    savePin = { pin -> pinStore.savePin(pin, HashAlgorithm.PBKDF2_HMAC_SHA256) }
                ) as T
            }
        }
    }
}
