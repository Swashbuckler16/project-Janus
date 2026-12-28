package com.atharva.securevault.vault

import android.content.Context
import com.atharva.securevault.vault.crypto.AndroidKeyStoreKeyWrapper
import com.atharva.securevault.vault.crypto.SharedPreferencesDekStorage
import com.atharva.securevault.vault.crypto.VaultCryptoEngine
import com.atharva.securevault.vault.model.EncryptedVaultRecord
import com.atharva.securevault.vault.model.PasswordHistoryEntry
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import com.atharva.securevault.vault.storage.SqliteVaultRecordStore
import com.atharva.securevault.vault.storage.VaultRecordStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Zero-knowledge encrypted vault repository backed by envelope encryption
 * (Android Keystore KEK + random 256-bit AES-GCM DEK with per-record AAD binding).
 *
 * Supports automatic password history archival, favorites, tags, and a 30-day
 * encrypted soft-delete Trash Bin.
 */
class EncryptedVaultRepository(
    private val cryptoEngine: VaultCryptoEngine,
    private val recordStore: VaultRecordStore
) {
    companion object {
        const val MAX_PASSWORD_HISTORY = 10
        const val TRASH_RETENTION_MS = 30L * 24L * 60L * 60L * 1000L
    }

    constructor(context: Context) : this(
        cryptoEngine = VaultCryptoEngine(
            keyWrapper = AndroidKeyStoreKeyWrapper(),
            dekStorage = SharedPreferencesDekStorage(context)
        ),
        recordStore = SqliteVaultRecordStore(context)
    )

    private val lock = Any()

    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items: StateFlow<List<VaultItem>> = _items.asStateFlow()

    private val _trashedItems = MutableStateFlow<List<VaultItem>>(emptyList())
    val trashedItems: StateFlow<List<VaultItem>> = _trashedItems.asStateFlow()

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    /**
     * Unwraps the vault DEK, purges expired (>30 days) Trash items, and decrypts all items into memory.
     */
    fun unlockVault(nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            cryptoEngine.unlock()
            _isUnlocked.value = true
            purgeExpiredTrashLocked(nowMs)
            refreshFlowsLocked()
        }
    }

    /**
     * Wipes the in-memory DEK and clears all decrypted items from reactive state.
     */
    fun lockVault() {
        synchronized(lock) {
            cryptoEngine.lock()
            _isUnlocked.value = false
            _items.value = emptyList()
            _trashedItems.value = emptyList()
        }
    }

    /**
     * Encrypts and persists a new or updated [VaultItem].
     * Automatically archives the previous password into [VaultItem.passwordHistory] when a Login's password changes.
     */
    fun saveItem(item: VaultItem, nowMs: Long = System.currentTimeMillis()): VaultItem {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked before saving items" }

            val existing = loadAllDecryptedLocked().firstOrNull { it.id == item.id }
            val updatedHistory = if (
                existing != null &&
                item.category == VaultCategory.PASSWORD &&
                existing.secret.isNotBlank() &&
                existing.secret != item.secret
            ) {
                (listOf(PasswordHistoryEntry(existing.secret, nowMs)) + existing.passwordHistory)
                    .take(MAX_PASSWORD_HISTORY)
            } else if (existing != null && item.passwordHistory.isEmpty()) {
                existing.passwordHistory
            } else {
                item.passwordHistory.take(MAX_PASSWORD_HISTORY)
            }

            val normalized = item.copy(
                title = item.title.trim(),
                tags = item.tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct(),
                passwordHistory = updatedHistory,
                updatedAtMs = nowMs
            )

            upsertEncryptedLocked(normalized)
            refreshFlowsLocked()
            return normalized
        }
    }

    fun toggleFavorite(id: String): VaultItem? {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked" }
            val existing = loadAllDecryptedLocked().firstOrNull { it.id == id } ?: return null
            val updated = existing.copy(
                isFavorite = !existing.isFavorite,
                updatedAtMs = System.currentTimeMillis()
            )
            upsertEncryptedLocked(updated)
            refreshFlowsLocked()
            return updated
        }
    }

    fun moveToTrash(id: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked" }
            val existing = loadAllDecryptedLocked().firstOrNull { it.id == id } ?: return false
            val trashed = existing.copy(deletedAtMs = nowMs, updatedAtMs = nowMs)
            upsertEncryptedLocked(trashed)
            refreshFlowsLocked()
            return true
        }
    }

    fun restoreFromTrash(id: String): Boolean {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked" }
            val existing = loadAllDecryptedLocked().firstOrNull { it.id == id } ?: return false
            val restored = existing.copy(deletedAtMs = null, updatedAtMs = System.currentTimeMillis())
            upsertEncryptedLocked(restored)
            refreshFlowsLocked()
            return true
        }
    }

    fun emptyTrash(): Int {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked" }
            val trashed = loadAllDecryptedLocked().filter { it.isTrashed }
            var removed = 0
            for (item in trashed) {
                if (recordStore.deleteById(item.id)) removed++
            }
            refreshFlowsLocked()
            return removed
        }
    }

    /**
     * Permanently deletes a vault item by [id].
     */
    fun deleteItem(id: String): Boolean {
        synchronized(lock) {
            val removed = recordStore.deleteById(id)
            if (removed && cryptoEngine.isUnlocked()) {
                refreshFlowsLocked()
            }
            return removed
        }
    }

    /**
     * Emergency cryptographic wipe: deletes all persisted encrypted rows, zeroes the active DEK,
     * destroys the wrapped DEK, and clears all in-memory StateFlows.
     */
    fun wipeAllVaultData(): Int {
        synchronized(lock) {
            val records = recordStore.getAll()
            var removed = 0
            for (record in records) {
                if (recordStore.deleteById(record.id)) removed++
            }
            cryptoEngine.destroyKeys()
            _isUnlocked.value = false
            _items.value = emptyList()
            _trashedItems.value = emptyList()
            return removed
        }
    }

    private fun purgeExpiredTrashLocked(nowMs: Long) {
        val all = loadAllDecryptedLocked()
        for (item in all) {
            val deletedAt = item.deletedAtMs ?: continue
            if (nowMs - deletedAt >= TRASH_RETENTION_MS) {
                recordStore.deleteById(item.id)
            }
        }
    }

    private fun upsertEncryptedLocked(item: VaultItem) {
        val payloadJson = serializePayload(item).toByteArray(Charsets.UTF_8)
        val aad = buildAad(item.id, item.category)
        val encryptedBlob = cryptoEngine.encrypt(payloadJson, aad)

        recordStore.upsert(
            EncryptedVaultRecord(
                id = item.id,
                category = item.category,
                encryptedPayload = encryptedBlob,
                createdAtMs = item.createdAtMs,
                updatedAtMs = item.updatedAtMs
            )
        )
    }

    private fun refreshFlowsLocked() {
        val all = loadAllDecryptedLocked()
        _items.value = all.filter { !it.isTrashed }
            .sortedWith(compareByDescending<VaultItem> { it.isFavorite }.thenByDescending { it.updatedAtMs })
        _trashedItems.value = all.filter { it.isTrashed }
            .sortedByDescending { it.deletedAtMs ?: it.updatedAtMs }
    }

    private fun loadAllDecryptedLocked(): List<VaultItem> {
        return recordStore.getAll().mapNotNull { record ->
            runCatching {
                val aad = buildAad(record.id, record.category)
                val decryptedBytes = cryptoEngine.decrypt(record.encryptedPayload, aad)
                deserializePayload(record, String(decryptedBytes, Charsets.UTF_8))
            }.getOrNull()
        }
    }

    private fun buildAad(id: String, category: VaultCategory): ByteArray {
        return "$id|${category.name}|v1".toByteArray(Charsets.UTF_8)
    }

    private fun serializePayload(item: VaultItem): String {
        val tagsJson = JSONArray().apply { item.tags.forEach { put(it) } }
        val historyJson = JSONArray().apply {
            item.passwordHistory.forEach { entry ->
                put(
                    JSONObject().apply {
                        put("password", entry.password)
                        put("changedAtMs", entry.changedAtMs)
                    }
                )
            }
        }
        return JSONObject().apply {
            put("title", item.title)
            put("username", item.username)
            put("secret", item.secret)
            put("secondarySecret", item.secondarySecret)
            put("extraInfo", item.extraInfo)
            put("isFavorite", item.isFavorite)
            put("tags", tagsJson)
            put("passwordHistory", historyJson)
            if (item.deletedAtMs != null) {
                put("deletedAtMs", item.deletedAtMs)
            }
        }.toString()
    }

    private fun deserializePayload(record: EncryptedVaultRecord, jsonText: String): VaultItem {
        val json = JSONObject(jsonText)
        val tags = buildList {
            val arr = json.optJSONArray("tags")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val tag = arr.optString(i, "").trim()
                    if (tag.isNotEmpty()) add(tag)
                }
            }
        }
        val history = buildList {
            val arr = json.optJSONArray("passwordHistory")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val pwd = obj.optString("password", "")
                    if (pwd.isNotEmpty()) {
                        add(PasswordHistoryEntry(pwd, obj.optLong("changedAtMs", record.updatedAtMs)))
                    }
                }
            }
        }
        val deletedAt = if (json.has("deletedAtMs") && !json.isNull("deletedAtMs")) {
            json.optLong("deletedAtMs", 0L).takeIf { it > 0L }
        } else {
            null
        }
        return VaultItem(
            id = record.id,
            category = record.category,
            title = json.optString("title", "Untitled"),
            username = json.optString("username", ""),
            secret = json.optString("secret", ""),
            secondarySecret = json.optString("secondarySecret", ""),
            extraInfo = json.optString("extraInfo", ""),
            isFavorite = json.optBoolean("isFavorite", false),
            tags = tags,
            passwordHistory = history,
            deletedAtMs = deletedAt,
            createdAtMs = record.createdAtMs,
            updatedAtMs = record.updatedAtMs
        )
    }
}
