package com.atharva.securevault.di

import android.content.Context
import com.atharva.securevault.auth.BiometricPromptController
import com.atharva.securevault.authentication.PinAuthenticator
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.lab.LabBridge
import com.atharva.securevault.lab.createFlavorLabBridge
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.session.VaultSessionManager
import com.atharva.securevault.util.SecureClipboardManager
import com.atharva.securevault.vault.EncryptedVaultRepository
import com.atharva.securevault.vault.crypto.PasswordGenerator

/**
 * Application-scoped dependency container surviving configuration changes.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val defenseManager: DefenseManager = DefenseManager(appContext)
    val pinStore: LabPinStore = LabPinStore(appContext)
    val pinAuthenticator: PinAuthenticator = PinAuthenticator(appContext)
    val vaultRepository: EncryptedVaultRepository = EncryptedVaultRepository(appContext)
    val passwordGenerator: PasswordGenerator = PasswordGenerator()
    val clipboardManager: SecureClipboardManager = SecureClipboardManager(appContext)
    val biometricController: BiometricPromptController = BiometricPromptController(appContext)

    val sessionManager: VaultSessionManager = VaultSessionManager(
        onLocked = {
            vaultRepository.lockVault()
            clipboardManager.clearIfStillOwned()
        }
    )

    val labBridge: LabBridge = createFlavorLabBridge(
        context = appContext,
        defenseManager = defenseManager,
        pinStore = pinStore
    )
}
