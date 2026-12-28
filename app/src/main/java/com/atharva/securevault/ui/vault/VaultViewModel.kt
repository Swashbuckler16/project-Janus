package com.atharva.securevault.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atharva.securevault.session.AutoLockOption
import com.atharva.securevault.session.VaultSessionManager
import com.atharva.securevault.session.VaultSettingsStore
import com.atharva.securevault.util.SecureClipboardManager
import com.atharva.securevault.vault.EncryptedVaultRepository
import com.atharva.securevault.vault.audit.AuditChainStatus
import com.atharva.securevault.vault.audit.SecurityAuditEntry
import com.atharva.securevault.vault.audit.SecurityAuditLog
import com.atharva.securevault.vault.audit.SecurityEventType
import com.atharva.securevault.vault.audit.VaultSecurityAuditor
import com.atharva.securevault.vault.audit.VaultSecurityReport
import com.atharva.securevault.vault.backup.CsvCredentialImporter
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

enum class VaultSortOrder(val label: String) {
    FAVORITES_RECENT("Recent"),
    NAME_ASC("A–Z"),
    CATEGORY("Type")
}

data class VaultUiState(
    val items: List<VaultItem> = emptyList(),
    val trashedItems: List<VaultItem> = emptyList(),
    val totalCount: Int = 0,
    val favoriteCount: Int = 0,
    val totpCount: Int = 0,
    val countsByCategory: Map<VaultCategory, Int> = emptyMap(),
    val selectedCategory: VaultCategory? = null,
    val favoritesOnly: Boolean = false,
    val sortOrder: VaultSortOrder = VaultSortOrder.FAVORITES_RECENT,
    val searchQuery: String = "",
    val isHardwareBacked: Boolean = false,
    val securityReport: VaultSecurityReport = VaultSecurityReport(100, 0, 0, 0, 0, emptyList()),
    val autoLockOption: AutoLockOption = AutoLockOption.SECONDS_30,
    val selfDestructEnabled: Boolean = false,
    val auditEntries: List<SecurityAuditEntry> = emptyList(),
    val auditChainStatus: AuditChainStatus = AuditChainStatus(isIntact = true, totalEntries = 0),
    val isBackupBusy: Boolean = false
)

private data class SecurityPreferencesSnapshot(
    val autoLockOption: AutoLockOption,
    val selfDestructEnabled: Boolean,
    val auditEntries: List<SecurityAuditEntry>,
    val auditChainStatus: AuditChainStatus,
    val isBackupBusy: Boolean
)

private data class FilterCriteria(
    val query: String,
    val category: VaultCategory?,
    val favoritesOnly: Boolean,
    val sortOrder: VaultSortOrder
)

class VaultViewModel(
    private val repository: EncryptedVaultRepository,
    private val passwordGenerator: PasswordGenerator,
    private val totpGenerator: TotpGenerator,
    private val backupManager: VaultBackupManager,
    private val securityAuditor: VaultSecurityAuditor,
    private val auditLog: SecurityAuditLog,
    private val clipboardManager: SecureClipboardManager,
    private val settingsStore: VaultSettingsStore,
    private val sessionManager: VaultSessionManager,
    private val isHardwareBacked: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow<VaultCategory?>(null)
    private val favoritesOnly = MutableStateFlow(false)
    private val sortOrder = MutableStateFlow(VaultSortOrder.FAVORITES_RECENT)
    private val isBackupBusy = MutableStateFlow(false)

    private val _uiState = MutableStateFlow(VaultUiState(isHardwareBacked = isHardwareBacked))
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        val criteriaFlow = combine(
            searchQuery,
            selectedCategory,
            favoritesOnly,
            sortOrder
        ) { query, cat, favOnly, sort ->
            FilterCriteria(query, cat, favOnly, sort)
        }

        val securityFlow = combine(
            settingsStore.autoLockOption,
            settingsStore.selfDestructEnabled,
            auditLog.entries,
            auditLog.chainStatus,
            isBackupBusy
        ) { lockOpt, selfDestruct, entries, chain, busy ->
            SecurityPreferencesSnapshot(lockOpt, selfDestruct, entries, chain, busy)
        }

        viewModelScope.launch {
            combine(
                repository.items,
                repository.trashedItems,
                criteriaFlow,
                securityFlow
            ) { allItems, trashed, criteria, sec ->
                val counts = VaultCategory.entries.associateWith { cat ->
                    allItems.count { it.category == cat }
                }
                val trimmed = criteria.query.trim()
                val filtered = allItems.filter { item ->
                    val matchesFav = !criteria.favoritesOnly || item.isFavorite
                    val matchesCat = criteria.category == null || item.category == criteria.category
                    val matchesQuery = trimmed.isEmpty() ||
                        item.title.contains(trimmed, ignoreCase = true) ||
                        item.username.contains(trimmed, ignoreCase = true) ||
                        item.extraInfo.contains(trimmed, ignoreCase = true) ||
                        item.tags.any { it.contains(trimmed, ignoreCase = true) }
                    matchesFav && matchesCat && matchesQuery
                }

                val sorted = when (criteria.sortOrder) {
                    VaultSortOrder.FAVORITES_RECENT -> filtered.sortedWith(
                        compareByDescending<VaultItem> { it.isFavorite }.thenByDescending { it.updatedAtMs }
                    )
                    VaultSortOrder.NAME_ASC -> filtered.sortedWith(
                        compareByDescending<VaultItem> { it.isFavorite }.thenBy { it.title.lowercase() }
                    )
                    VaultSortOrder.CATEGORY -> filtered.sortedWith(
                        compareBy<VaultItem> { it.category.ordinal }.thenBy { it.title.lowercase() }
                    )
                }

                VaultUiState(
                    items = sorted,
                    trashedItems = trashed,
                    totalCount = allItems.size,
                    favoriteCount = allItems.count { it.isFavorite },
                    totpCount = allItems.count { it.secondarySecret.isNotBlank() && totpGenerator.isValidTotpInput(it.secondarySecret) },
                    countsByCategory = counts,
                    selectedCategory = criteria.category,
                    favoritesOnly = criteria.favoritesOnly,
                    sortOrder = criteria.sortOrder,
                    searchQuery = criteria.query,
                    isHardwareBacked = isHardwareBacked,
                    securityReport = securityAuditor.analyze(allItems),
                    autoLockOption = sec.autoLockOption,
                    selfDestructEnabled = sec.selfDestructEnabled,
                    auditEntries = sec.auditEntries,
                    auditChainStatus = sec.auditChainStatus,
                    isBackupBusy = sec.isBackupBusy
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
        favoritesOnly.value = false
        selectedCategory.value = category
    }

    fun toggleFavoritesFilter() {
        val next = !favoritesOnly.value
        favoritesOnly.value = next
        if (next) selectedCategory.value = null
    }

    fun cycleSortOrder() {
        val all = VaultSortOrder.entries
        sortOrder.value = all[(sortOrder.value.ordinal + 1) % all.size]
    }

    fun setAutoLockOption(option: AutoLockOption) {
        settingsStore.setAutoLockOption(option)
        sessionManager.setAutoLockTimeoutMs(option.timeoutMs)
        _messages.tryEmit("Auto-lock updated to ${option.label}")
    }

    fun setSelfDestructEnabled(enabled: Boolean) {
        settingsStore.setSelfDestructEnabled(enabled)
        _messages.tryEmit(
            if (enabled) "Self-destruct armed (wipes vault on 10 failed attempts)"
            else "Self-destruct policy disabled"
        )
    }

    fun saveItem(item: VaultItem) {
        viewModelScope.launch {
            val saved = withContext(ioDispatcher) {
                repository.saveItem(item)
            }
            auditLog.record(SecurityEventType.ITEM_SAVED, "${saved.category.shortLabel}: ${saved.title}")
            _messages.tryEmit("Encrypted & saved \"${saved.title}\"")
        }
    }

    fun toggleFavorite(item: VaultItem) {
        viewModelScope.launch {
            val updated = withContext(ioDispatcher) {
                repository.toggleFavorite(item.id)
            }
            if (updated != null) {
                _messages.tryEmit(
                    if (updated.isFavorite) "Pinned \"${updated.title}\" to Favorites"
                    else "Removed \"${updated.title}\" from Favorites"
                )
            }
        }
    }

    fun moveToTrash(item: VaultItem) {
        viewModelScope.launch {
            val moved = withContext(ioDispatcher) {
                repository.moveToTrash(item.id)
            }
            if (moved) {
                auditLog.record(SecurityEventType.ITEM_TRASHED, item.title)
                _messages.tryEmit("Moved \"${item.title}\" to Trash (30-day recovery)")
            }
        }
    }

    fun restoreFromTrash(item: VaultItem) {
        viewModelScope.launch {
            val restored = withContext(ioDispatcher) {
                repository.restoreFromTrash(item.id)
            }
            if (restored) {
                _messages.tryEmit("Restored \"${item.title}\"")
            }
        }
    }

    fun permanentlyDelete(item: VaultItem) {
        viewModelScope.launch {
            val removed = withContext(ioDispatcher) {
                repository.deleteItem(item.id)
            }
            if (removed) {
                _messages.tryEmit("Permanently wiped \"${item.title}\"")
            }
        }
    }

    fun emptyTrash() {
        viewModelScope.launch {
            val count = withContext(ioDispatcher) {
                repository.emptyTrash()
            }
            _messages.tryEmit("Permanently wiped $count trashed items")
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

    fun generatePassphrase(wordCount: Int = 4): String {
        return passwordGenerator.generatePassphrase(wordCount = wordCount)
    }

    fun evaluatePasswordStrength(password: String): Pair<PasswordStrength, Double> {
        return passwordGenerator.evaluateStrength(password) to
            passwordGenerator.estimateEntropyBits(password)
    }

    fun isTotpSecret(secret: String): Boolean = totpGenerator.isValidTotpInput(secret)

    fun generateTotp(secret: String, timestampMs: Long = System.currentTimeMillis()): TotpCode? {
        return totpGenerator.generateFromInput(secret, timestampMs)
    }

    fun prepareEncryptedExport(
        passphrase: String,
        onEncryptedJsonReady: (String) -> Unit
    ) {
        viewModelScope.launch {
            isBackupBusy.value = true
            try {
                val count = repository.items.value.size
                val encryptedJson = withContext(ioDispatcher) {
                    backupManager.exportEncryptedBackup(repository.items.value, passphrase)
                }
                auditLog.record(SecurityEventType.BACKUP_EXPORTED, "$count items (.janusvault)")
                onEncryptedJsonReady(encryptedJson)
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Backup encryption failed")
            } finally {
                isBackupBusy.value = false
            }
        }
    }

    fun importEncryptedBackup(backupJson: String, passphrase: String) {
        viewModelScope.launch {
            isBackupBusy.value = true
            try {
                val importedCount = withContext(ioDispatcher) {
                    val items = backupManager.importEncryptedBackup(backupJson, passphrase)
                    items.forEach { repository.saveItem(it) }
                    items.size
                }
                auditLog.record(SecurityEventType.BACKUP_IMPORTED, "$importedCount items restored")
                _messages.tryEmit("Restored $importedCount encrypted items")
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "Import failed")
            } finally {
                isBackupBusy.value = false
            }
        }
    }

    fun importCsvCredentials(csvContent: String) {
        viewModelScope.launch {
            isBackupBusy.value = true
            try {
                val result = withContext(ioDispatcher) {
                    val parsed = CsvCredentialImporter.parseCsv(csvContent, repository.items.value)
                    parsed.items.forEach { repository.saveItem(it) }
                    parsed
                }
                auditLog.record(
                    SecurityEventType.CSV_IMPORTED,
                    "${result.items.size} imported (${result.skippedDuplicates} duplicates skipped)"
                )
                _messages.tryEmit(
                    "Imported ${result.items.size} logins" +
                        if (result.skippedDuplicates > 0) " (${result.skippedDuplicates} duplicates skipped)" else ""
                )
            } catch (e: Exception) {
                _messages.tryEmit(e.message ?: "CSV import failed")
            } finally {
                isBackupBusy.value = false
            }
        }
    }

    fun emergencyWipeVault(onCompleted: () -> Unit) {
        viewModelScope.launch {
            val wipedCount = withContext(ioDispatcher) {
                repository.wipeAllVaultData()
            }
            auditLog.record(SecurityEventType.SELF_DESTRUCT_WIPED, "Manual wipe ($wipedCount records destroyed)")
            onCompleted()
        }
    }

    fun verifyAuditChain() {
        auditLog.verifyIntegrity()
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
            auditLog: SecurityAuditLog,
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
                    auditLog = auditLog,
                    clipboardManager = clipboardManager,
                    settingsStore = settingsStore,
                    sessionManager = sessionManager,
                    isHardwareBacked = isHardwareBacked
                ) as T
            }
        }
    }
}
