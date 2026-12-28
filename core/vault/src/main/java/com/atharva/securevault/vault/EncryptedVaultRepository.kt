package com.atharva.securevault.vault

import android.content.Context
import com.atharva.securevault.vault.crypto.AndroidKeyStoreKeyWrapper
import com.atharva.securevault.vault.crypto.SharedPreferencesDekStorage
import com.atharva.securevault.vault.crypto.VaultCryptoEngine
import com.atharva.securevault.vault.model.EncryptedVaultRecord
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import com.atharva.securevault.vault.storage.SqliteVaultRecordStore
import com.atharva.securevault.vault.storage.VaultRecordStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject

/**
 * Zero-knowledge encrypted vault repository backed by envelope encryption
 * (Android Keystore KEK + random 256-bit AES-GCM DEK with per-record AAD binding).
 */
class EncryptedVaultRepository(
    private val cryptoEngine: VaultCryptoEngine,
    private val recordStore: VaultRecordStore
) {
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

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    /**
     * Unwraps the vault DEK and decrypts all stored items into memory.
     */
    fun unlockVault() {
        synchronized(lock) {
            cryptoEngine.unlock()
            _isUnlocked.value = true
            _items.value = loadAndDecryptAllLocked()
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
        }
    }

    /**
     * Encrypts and persists a new or updated [VaultItem].
     */
    fun saveItem(item: VaultItem): VaultItem {
        synchronized(lock) {
            check(cryptoEngine.isUnlocked()) { "Vault must be unlocked before saving items" }

            val now = System.currentTimeMillis()
            val normalized = item.copy(
                title = item.title.trim(),
                updatedAtMs = now
            )

            val payloadJson = serializePayload(normalized).toByteArray(Charsets.UTF_8)
            val aad = buildAad(normalized.id, normalized.category)
            val encryptedBlob = cryptoEngine.encrypt(payloadJson, aad)

            recordStore.upsert(
                EncryptedVaultRecord(
                    id = normalized.id,
                    category = normalized.category,
                    encryptedPayload = encryptedBlob,
                    createdAtMs = normalized.createdAtMs,
                    updatedAtMs = normalized.updatedAtMs
                )
            )

            _items.value = loadAndDecryptAllLocked()
            return normalized
        }
    }

    /**
     * Permanently deletes a vault item by [id].
     */
    fun deleteItem(id: String): Boolean {
        synchronized(lock) {
            val removed = recordStore.deleteById(id)
            if (removed && cryptoEngine.isUnlocked()) {
                _items.value = loadAndDecryptAllLocked()
            }
            return removed
        }
    }

    private fun loadAndDecryptAllLocked(): List<VaultItem> {
        return recordStore.getAll().mapNotNull { record ->
            runCatching {
                val aad = buildAad(record.id, record.category)
                val decryptedBytes = cryptoEngine.decrypt(record.encryptedPayload, aad)
                deserializePayload(record, String(decryptedBytes, Charsets.UTF_8))
            }.getOrNull()
        }.sortedByDescending { it.updatedAtMs }
    }

    private fun buildAad(id: String, category: VaultCategory): ByteArray {
        return "$id|${category.name}|v1".toByteArray(Charsets.UTF_8)
    }

    private fun serializePayload(item: VaultItem): String {
        return JSONObject().apply {
            put("title", item.title)
            put("username", item.username)
            put("secret", item.secret)
            put("secondarySecret", item.secondarySecret)
            put("extraInfo", item.extraInfo)
        }.toString()
    }

    private fun deserializePayload(record: EncryptedVaultRecord, jsonText: String): VaultItem {
        val json = JSONObject(jsonText)
        return VaultItem(
            id = record.id,
            category = record.category,
            title = json.optString("title", "Untitled"),
            username = json.optString("username", ""),
            secret = json.optString("secret", ""),
            secondarySecret = json.optString("secondarySecret", ""),
            extraInfo = json.optString("extraInfo", ""),
            createdAtMs = record.createdAtMs,
            updatedAtMs = record.updatedAtMs
        )
    }
}
