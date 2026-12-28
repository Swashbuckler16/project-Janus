package com.atharva.securevault.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atharva.securevault.session.AutoLockOption
import com.atharva.securevault.session.VaultSessionManager
import com.atharva.securevault.session.VaultSettingsStore
import com.atharva.securevault.util.SecureClipboardManager
import com.atharva.securevault.vault.EncryptedVaultRepository
import com.atharva.securevault.vault.audit.VaultSecurityAuditor
import com.atharva.securevault.vault.audit.VaultSecurityReport
import com.atharva.securevault.vault.backup.VaultBackupManager
import com.atharva.securevault.vault.crypto.PasswordConfig
import com.atharva.securevault.vault.crypto.PasswordGenerator
import com.atharva.securevault.vault.crypto.PasswordStrength
import com.atharva.securevault.vault.crypto.TotpCode
import com.atharva.securevault.vault.crypto.TotpGenerator
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VaultUiState(
    val items: List<VaultItem> = emptyList(),
    val totalCount: Int = 0,
    val countsByCategory: Map<VaultCategory, Int> = emptyMap(),
    val selectedCategory: VaultCategory? = null,
    val searchQuery: String = "",
    val isHardwareBacked: Boolean = false,
    val securityReport: VaultSecurityReport = VaultSecurityReport(100, 0, 0, 0, 0, emptyList()),
    val autoLockOption: AutoLockOption = AutoLockOption.SECONDS_30,
    val isBackupBusy: Boolean = false
)

class VaultViewModel(
    private val repository: EncryptedVaultRepository,
    private val passwordGenerator: PasswordGenerator,
    private val totpGenerator: TotpGenerator,
    private val backupManager: VaultBackupManager,
    private val securityAuditor: VaultSecurityAuditor,
    private val clipboardManager: SecureClipboardManager,
    private val settingsStore: VaultSettingsStore,
    private val sessionManager: VaultSessionManager,
    private val isHardwareBacked: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow<VaultCategory?>(null)
    private val isBackupBusy = MutableStateFlow(false)

    private val _uiState = MutableStateFlow(VaultUiState(isHardwareBacked = isHardwareBacked))
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.items,
                searchQuery,
                selectedCategory,
                settingsStore.autoLockOption,
                isBackupBusy
            ) { allItems, query, category, lockOption, busy ->
                val counts = VaultCategory.entries.associateWith { cat ->
                    allItems.count { it.category == cat }
                }
                val filtered = allItems.filter { item ->
                    val matchesCat = category == null || item.category == category
                    val trimmed = query.trim()
                    val matchesQuery = trimmed.isEmpty() ||
                        item.title.contains(trimmed, ignoreCase = true) ||
                        item.username.contains(trimmed, ignoreCase = true) ||
                        item.extraInfo.contains(trimmed, ignoreCase = true)
                    matchesCat && matchesQuery
                }
                val report = securityAuditor.analyze(allItems)
                VaultUiState(
                    items = filtered,
                    totalCount = allItems.size,
                    countsByCategory = counts,
                    selectedCategory = category,
                    searchQuery = query,
                    isHardwareBacked = isHardwareBacked,
                    securityReport = report,
                    autoLockOption = lockOption,
                    isBackupBusy = busy
                )
            }.collect { state ->
                _uiState.value = state
            }
        }
    }

    fun onSearchQueryChange(query: String) {
        searchQuery.value = query
    }

    fun onCategorySelected(category: VaultCategory?) {
        selectedCategory.value = category
    }

    fun setAutoLockOption(option: AutoLockOption) {
        settingsStore.setAutoLockOption(option)
        sessionManager.setAutoLockTimeoutMs(option.timeoutMs)
        _messages.tryEmit("Auto-lock updated to ${option.label}")
    }

    fun saveItem(item: VaultItem) {
        viewModelScope.launch {
            val saved = withContext(ioDispatcher) {
                repository.saveItem(item)
            }
            _messages.tryEmit("Encrypted & saved \"${saved.title}\"")
        }
    }

    fun deleteItem(item: VaultItem) {
        viewModelScope.launch {
            val removed = withContext(ioDispatcher) {
                repository.deleteItem(item.id)
            }
            if (removed) {
                _messages.tryEmit("Deleted \"${item.title}\"")
            }
        }
    }

    fun copySecret(label: String, value: String) {
        if (value.isBlank()) return
        clipboardManager.copySecret(value)
        _messages.tryEmit("$label copied • Clipboard auto-clears in 30s")
    }

    fun generatePassword(length: Int = 16): String {
        return passwordGenerator.generate(PasswordConfig(length = length))
    }

    fun evaluatePasswordStrength(password: String): Pair<PasswordStrength, Double> {
        return passwordGenerator.evaluateStrength(password) to
            passwordGenerator.estimateEntropyBits(password)
    }

    fun isTotpSecret(secret: String): Boolean = totpGenerator.isValidBase32Secret(secret)

    fun generateTotp(secret: String, timestampMs: Long = System.currentTimeMillis()): TotpCode? {
        return totpGenerator.generate(secret, timestampMs)
    }

    /**
     * Encrypts all current vault items with [passphrase] (210k PBKDF2 + AES-256-GCM)
     * and invokes [onEncryptedJsonReady] on Main to write via SAF.
     */
    fun prepareEncryptedExport(
        passphrase: String,
        onEncryptedJsonReady: (String) -> Unit
    ) {
        viewModelScope.launch {
            isBackupBusy.value = true
            try {
                val encryptedJson = withContext(ioDispatcher) {
                    backupManager.exportEncryptedBackup(repository.items.value, passphrase)
                }
                onEncryptedJsonReady(encryptedJson)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Backup encryption failed")
            } finally {
                isBackupBusy.value = false
            }
        }
    }

    /**
     * Decrypts a `.janusvault` JSON payload using [passphrase] and imports items into the local vault.
     */
    fun importEncryptedBackup(backupJson: String, passphrase: String) {
        viewModelScope.launch {
            isBackupBusy.value = true
            try {
                val importedCount = withContext(ioDispatcher) {
                    val items = backupManager.importEncryptedBackup(backupJson, passphrase)
                    items.forEach { repository.saveItem(it) }
                    items.size
                }
                _messages.tryEmit("Restored $importedCount encrypted items")
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Import failed")
            } finally {
                isBackupBusy.value = false
            }
        }
    }

    fun notifyMessage(message: String) {
        _messages.tryEmit(message)
    }

    companion object {
        fun factory(
            repository: EncryptedVaultRepository,
            passwordGenerator: PasswordGenerator,
            totpGenerator: TotpGenerator,
            backupManager: VaultBackupManager,
            securityAuditor: VaultSecurityAuditor,
            clipboardManager: SecureClipboardManager,
            settingsStore: VaultSettingsStore,
            sessionManager: VaultSessionManager,
            isHardwareBacked: Boolean
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return VaultViewModel(
                    repository = repository,
                    passwordGenerator = passwordGenerator,
                    totpGenerator = totpGenerator,
                    backupManager = backupManager,
                    securityAuditor = securityAuditor,
                    clipboardManager = clipboardManager,
                    settingsStore = settingsStore,
                    sessionManager = sessionManager,
                    isHardwareBacked = isHardwareBacked
                ) as T
            }
        }
    }
}
