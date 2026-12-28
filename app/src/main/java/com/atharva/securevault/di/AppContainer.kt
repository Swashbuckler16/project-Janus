package com.atharva.securevault.di

import android.content.Context
import com.atharva.securevault.auth.BiometricPromptController
import com.atharva.securevault.authentication.PinAuthenticator
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.lab.LabBridge
import com.atharva.securevault.lab.createFlavorLabBridge
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.session.VaultSessionManager
import com.atharva.securevault.session.VaultSettingsStore
import com.atharva.securevault.util.SecureClipboardManager
import com.atharva.securevault.vault.EncryptedVaultRepository
import com.atharva.securevault.vault.audit.SecurityAuditLog
import com.atharva.securevault.vault.audit.SecurityEventType
import com.atharva.securevault.vault.audit.VaultSecurityAuditor
import com.atharva.securevault.vault.backup.VaultBackupManager
import com.atharva.securevault.vault.crypto.PasswordGenerator
import com.atharva.securevault.vault.crypto.TotpGenerator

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
    val totpGenerator: TotpGenerator = TotpGenerator()
    val backupManager: VaultBackupManager = VaultBackupManager()
    val securityAuditor: VaultSecurityAuditor = VaultSecurityAuditor(passwordGenerator, totpGenerator)
    val auditLog: SecurityAuditLog = SecurityAuditLog(appContext)
    val clipboardManager: SecureClipboardManager = SecureClipboardManager(appContext)
    val biometricController: BiometricPromptController = BiometricPromptController(appContext)
    val settingsStore: VaultSettingsStore = VaultSettingsStore(appContext)

    val sessionManager: VaultSessionManager = VaultSessionManager(
        initialAutoLockTimeoutMs = settingsStore.autoLockOption.value.timeoutMs,
        onLocked = {
            vaultRepository.lockVault()
            clipboardManager.clearIfStillOwned()
            auditLog.record(SecurityEventType.VAULT_LOCKED, "DEK zeroed & state evicted")
        }
    )

    val labBridge: LabBridge = createFlavorLabBridge(
        context = appContext,
        defenseManager = defenseManager,
        pinStore = pinStore
    )
}
