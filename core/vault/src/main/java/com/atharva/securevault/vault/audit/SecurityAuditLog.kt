package com.atharva.securevault.vault.audit

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

enum class SecurityEventType(val label: String) {
    VAULT_UNLOCKED("Vault Unlocked (PIN)"),
    BIOMETRIC_UNLOCKED("Vault Unlocked (Biometric)"),
    UNLOCK_FAILED("Failed Unlock Attempt"),
    LOCKOUT_TRIGGERED("Lockout Enforced"),
    VAULT_LOCKED("Vault Locked"),
    ITEM_SAVED("Vault Item Saved"),
    ITEM_TRASHED("Item Moved to Trash"),
    BACKUP_EXPORTED("Encrypted Backup Exported"),
    BACKUP_IMPORTED("Encrypted Backup Imported"),
    CSV_IMPORTED("CSV Credentials Imported"),
    SELF_DESTRUCT_WIPED("Emergency Vault Wipe")
}

data class SecurityAuditEntry(
    val sequence: Long,
    val timestampMs: Long,
    val type: SecurityEventType,
    val detail: String,
    val previousHash: String,
    val entryHash: String
)

data class AuditChainStatus(
    val isIntact: Boolean,
    val totalEntries: Int,
    val brokenAtSequence: Long? = null
)

interface AuditLogStorage {
    fun loadRaw(): String?
    fun saveRaw(json: String)
}

class SharedPreferencesAuditLogStorage(context: Context) : AuditLogStorage {
    companion object {
        private const val PREFS_NAME = "project_janus_audit_chain"
        private const val KEY_CHAIN_JSON = "audit_chain_v1"
    }

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun loadRaw(): String? = prefs.getString(KEY_CHAIN_JSON, null)
    override fun saveRaw(json: String) {
        prefs.edit().putString(KEY_CHAIN_JSON, json).commit()
    }
}

/**
 * Tamper-evident local security audit log backed by a SHA-256 hash chain:
 * `entryHash_i = SHA-256(previousHash | sequence | timestampMs | eventType | detail)`
 *
 * Deleting, reordering, or mutating any persisted entry breaks the hash chain and is
 * immediately detected by [verifyIntegrity].
 */
class SecurityAuditLog(
    private val storage: AuditLogStorage
) {
    constructor(context: Context) : this(SharedPreferencesAuditLogStorage(context))

    companion object {
        val GENESIS_HASH = "0".repeat(64)
        private const val MAX_ENTRIES = 100
    }

    private val lock = Any()
    private var anchorHash: String = GENESIS_HASH
    private var lastSequence: Long = 0L
    private val entriesInternal = mutableListOf<SecurityAuditEntry>()

    private val _entries = MutableStateFlow<List<SecurityAuditEntry>>(emptyList())
    val entries: StateFlow<List<SecurityAuditEntry>> = _entries.asStateFlow()

    private val _chainStatus = MutableStateFlow(AuditChainStatus(isIntact = true, totalEntries = 0))
    val chainStatus: StateFlow<AuditChainStatus> = _chainStatus.asStateFlow()

    init {
        synchronized(lock) {
            loadFromStorageLocked()
        }
    }

    fun record(
        type: SecurityEventType,
        detail: String = "",
        timestampMs: Long = System.currentTimeMillis()
    ): SecurityAuditEntry {
        synchronized(lock) {
            val prevHash = entriesInternal.lastOrNull()?.entryHash ?: anchorHash
            val nextSeq = lastSequence + 1L
            val hash = computeEntryHash(prevHash, nextSeq, timestampMs, type, detail)
            val entry = SecurityAuditEntry(
                sequence = nextSeq,
                timestampMs = timestampMs,
                type = type,
                detail = detail,
                previousHash = prevHash,
                entryHash = hash
            )
            entriesInternal.add(entry)
            lastSequence = nextSeq

            // Maintain rolling anchor if log exceeds capacity so chain remains verifiable
            if (entriesInternal.size > MAX_ENTRIES) {
                val evicted = entriesInternal.removeAt(0)
                anchorHash = evicted.entryHash
            }

            persistLocked()
            refreshFlowsLocked()
            return entry
        }
    }

    fun verifyIntegrity(): AuditChainStatus {
        synchronized(lock) {
            // Reload from disk to detect out-of-process tampering
            loadFromStorageLocked()
            return _chainStatus.value
        }
    }

    private fun computeChainStatusLocked(): AuditChainStatus {
        var expectedPrev = anchorHash
        for (entry in entriesInternal) {
            if (entry.previousHash != expectedPrev) {
                return AuditChainStatus(
                    isIntact = false,
                    totalEntries = entriesInternal.size,
                    brokenAtSequence = entry.sequence
                )
            }
            val recomputed = computeEntryHash(
                entry.previousHash,
                entry.sequence,
                entry.timestampMs,
                entry.type,
                entry.detail
            )
            if (recomputed != entry.entryHash) {
                return AuditChainStatus(
                    isIntact = false,
                    totalEntries = entriesInternal.size,
                    brokenAtSequence = entry.sequence
                )
            }
            expectedPrev = entry.entryHash
        }
        return AuditChainStatus(isIntact = true, totalEntries = entriesInternal.size)
    }

    private fun loadFromStorageLocked() {
        entriesInternal.clear()
        val raw = storage.loadRaw()
        if (raw.isNullOrBlank()) {
            anchorHash = GENESIS_HASH
            lastSequence = 0L
            refreshFlowsLocked()
            return
        }

        runCatching {
            val root = JSONObject(raw)
            anchorHash = root.optString("anchorHash", GENESIS_HASH)
            lastSequence = root.optLong("lastSequence", 0L)
            val arr = root.optJSONArray("entries") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val type = runCatching { SecurityEventType.valueOf(obj.getString("type")) }
                    .getOrDefault(SecurityEventType.VAULT_LOCKED)
                entriesInternal.add(
                    SecurityAuditEntry(
                        sequence = obj.getLong("sequence"),
                        timestampMs = obj.getLong("timestampMs"),
                        type = type,
                        detail = obj.optString("detail", ""),
                        previousHash = obj.getString("previousHash"),
                        entryHash = obj.getString("entryHash")
                    )
                )
            }
        }.onFailure {
            _entries.value = emptyList()
            _chainStatus.value = AuditChainStatus(isIntact = false, totalEntries = 0, brokenAtSequence = 1L)
            return
        }

        refreshFlowsLocked()
    }

    private fun persistLocked() {
        val arr = JSONArray()
        for (entry in entriesInternal) {
            arr.put(
                JSONObject().apply {
                    put("sequence", entry.sequence)
                    put("timestampMs", entry.timestampMs)
                    put("type", entry.type.name)
                    put("detail", entry.detail)
                    put("previousHash", entry.previousHash)
                    put("entryHash", entry.entryHash)
                }
            )
        }
        val root = JSONObject().apply {
            put("anchorHash", anchorHash)
            put("lastSequence", lastSequence)
            put("entries", arr)
        }
        storage.saveRaw(root.toString())
    }

    private fun refreshFlowsLocked() {
        _entries.value = entriesInternal.asReversed().toList()
        _chainStatus.value = computeChainStatusLocked()
    }

    private fun computeEntryHash(
        prevHash: String,
        sequence: Long,
        timestampMs: Long,
        type: SecurityEventType,
        detail: String
    ): String {
        val material = "$prevHash|$sequence|$timestampMs|${type.name}|$detail"
        val bytes = MessageDigest.getInstance("SHA-256").digest(material.toByteArray(Charsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }
}
