package com.atharva.securevault.auth

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.atharva.securevault.security.keystore.BiometricCipherResult
import com.atharva.securevault.security.keystore.BiometricCryptoManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Orchestrates Class 3 (BIOMETRIC_STRONG) Android BiometricPrompt bound to a
 * hardware-backed Keystore [BiometricPrompt.CryptoObject].
 */
class BiometricPromptController(
    context: Context,
    private val cryptoManager: BiometricCryptoManager = BiometricCryptoManager(context)
) {
    private val appContext = context.applicationContext

    private val _isEnabled = MutableStateFlow(cryptoManager.isBiometricEnabled())
    val isEnabled: StateFlow<Boolean> = _isEnabled.asStateFlow()

    fun isStrongBiometricAvailable(): Boolean {
        val biometricManager = BiometricManager.from(appContext)
        return biometricManager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }

    fun canUnlockWithBiometrics(): Boolean {
        return _isEnabled.value && isStrongBiometricAvailable()
    }

    fun disableBiometrics() {
        cryptoManager.disableBiometrics()
        _isEnabled.value = false
    }

    fun promptToEnroll(
        activity: FragmentActivity,
        onResult: (enabled: Boolean, message: String) -> Unit
    ) {
        if (!isStrongBiometricAvailable()) {
            onResult(false, "No strong biometric hardware enrolled on this device")
            return
        }

        val cipherResult = cryptoManager.prepareEnrollmentCipher()
        if (cipherResult !is BiometricCipherResult.Ready) {
            val msg = (cipherResult as? BiometricCipherResult.Error)?.message
                ?: "Unable to initialize biometric key"
            onResult(false, msg)
            return
        }

        val executor = ContextCompat.getMainExecutor(activity)
        val prompt = BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    val saved = cryptoManager.finalizeEnrollment(result.cryptoObject?.cipher)
                    _isEnabled.value = saved
                    if (saved) {
                        onResult(true, "Hardware biometric unlock enabled")
                    } else {
                        onResult(false, "Biometric key binding failed")
                    }
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                        errorCode != BiometricPrompt.ERROR_USER_CANCELED
                    ) {
                        onResult(false, errString.toString())
                    }
                }
            }
        )

        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Enable Biometric Unlock")
            .setSubtitle("Bind vault unlock to hardware Keystore biometrics")
            .setNegativeButtonText("Cancel")
            .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
            .build()

        prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipherResult.cipher))
    }

    fun promptToUnlock(
        activity: FragmentActivity,
        onSuccess: () -> Unit,
        onError: (String) -> Unit
    ) {
        when (val cipherResult = cryptoManager.prepareUnlockCipher()) {
            is BiometricCipherResult.KeyInvalidated -> {
                _isEnabled.value = false
                onError("Biometrics changed on device. Unlock with PIN and re-enable.")
                return
            }
            is BiometricCipherResult.Error -> {
                onError(cipherResult.message)
                return
            }
            is BiometricCipherResult.Ready -> {
                val executor = ContextCompat.getMainExecutor(activity)
                val prompt = BiometricPrompt(
                    activity,
                    executor,
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val verified = cryptoManager.verifyUnlockCipher(result.cryptoObject?.cipher)
                            if (verified) {
                                onSuccess()
                            } else {
                                onError("Hardware biometric verification failed")
                            }
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (errorCode != BiometricPrompt.ERROR_NEGATIVE_BUTTON &&
                                errorCode != BiometricPrompt.ERROR_USER_CANCELED
                            ) {
                                onError(errString.toString())
                            }
                        }
                    }
                )

                val promptInfo = BiometricPrompt.PromptInfo.Builder()
                    .setTitle("Unlock SecureVault")
                    .setSubtitle("Verify with hardware biometrics")
                    .setNegativeButtonText("Use PIN")
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                    .build()

                prompt.authenticate(promptInfo, BiometricPrompt.CryptoObject(cipherResult.cipher))
            }
        }
    }
}
