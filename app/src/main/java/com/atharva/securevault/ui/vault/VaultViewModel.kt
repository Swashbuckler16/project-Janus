package com.atharva.securevault.ui.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.atharva.securevault.util.SecureClipboardManager
import com.atharva.securevault.vault.EncryptedVaultRepository
import com.atharva.securevault.vault.crypto.PasswordConfig
import com.atharva.securevault.vault.crypto.PasswordGenerator
import com.atharva.securevault.vault.crypto.PasswordStrength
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class VaultUiState(
    val items: List<VaultItem> = emptyList(),
    val totalCount: Int = 0,
    val countsByCategory: Map<VaultCategory, Int> = emptyMap(),
    val selectedCategory: VaultCategory? = null,
    val searchQuery: String = "",
    val isHardwareBacked: Boolean = false
)

class VaultViewModel(
    private val repository: EncryptedVaultRepository,
    private val passwordGenerator: PasswordGenerator,
    private val clipboardManager: SecureClipboardManager,
    private val isHardwareBacked: Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) : ViewModel() {

    private val searchQuery = MutableStateFlow("")
    private val selectedCategory = MutableStateFlow<VaultCategory?>(null)

    private val _uiState = MutableStateFlow(VaultUiState(isHardwareBacked = isHardwareBacked))
    val uiState: StateFlow<VaultUiState> = _uiState.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    init {
        viewModelScope.launch {
            combine(
                repository.items,
                searchQuery,
                selectedCategory
            ) { allItems, query, category ->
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
                VaultUiState(
                    items = filtered,
                    totalCount = allItems.size,
                    countsByCategory = counts,
                    selectedCategory = category,
                    searchQuery = query,
                    isHardwareBacked = isHardwareBacked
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

    companion object {
        fun factory(
            repository: EncryptedVaultRepository,
            passwordGenerator: PasswordGenerator,
            clipboardManager: SecureClipboardManager,
            isHardwareBacked: Boolean
        ): ViewModelProvider.Factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T {
                return VaultViewModel(
                    repository = repository,
                    passwordGenerator = passwordGenerator,
                    clipboardManager = clipboardManager,
                    isHardwareBacked = isHardwareBacked
                ) as T
            }
        }
    }
}
