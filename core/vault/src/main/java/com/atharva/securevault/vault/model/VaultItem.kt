package com.atharva.securevault.vault.model

import java.util.UUID

enum class VaultCategory(val displayName: String, val shortLabel: String) {
    PASSWORD("Logins", "Login"),
    CARD("Cards", "Card"),
    IDENTITY("Identities", "ID"),
    API_KEY("API Keys", "API"),
    NOTE("Notes", "Note")
}

data class PasswordHistoryEntry(
    val password: String,
    val changedAtMs: Long
)

/**
 * Decrypted in-memory representation of a user's vault entry.
 * All sensitive fields (including title, username, secrets, tags, password history,
 * favorite flag, and soft-delete timestamp) are encrypted inside an AES-256-GCM blob at rest.
 */
data class VaultItem(
    val id: String = UUID.randomUUID().toString(),
    val category: VaultCategory,
    val title: String,
    val username: String = "",
    val secret: String = "",
    val secondarySecret: String = "",
    val extraInfo: String = "",
    val isFavorite: Boolean = false,
    val tags: List<String> = emptyList(),
    val passwordHistory: List<PasswordHistoryEntry> = emptyList(),
    val deletedAtMs: Long? = null,
    val createdAtMs: Long = System.currentTimeMillis(),
    val updatedAtMs: Long = System.currentTimeMillis()
) {
    val isTrashed: Boolean
        get() = deletedAtMs != null
}

/**
 * Encrypted database row representation.
 * Contains zero plaintext user metadata or secret content.
 */
data class EncryptedVaultRecord(
    val id: String,
    val category: VaultCategory,
    val encryptedPayload: ByteArray,
    val createdAtMs: Long,
    val updatedAtMs: Long
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedVaultRecord) return false
        return id == other.id &&
            category == other.category &&
            encryptedPayload.contentEquals(other.encryptedPayload) &&
            createdAtMs == other.createdAtMs &&
            updatedAtMs == other.updatedAtMs
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + category.hashCode()
        result = 31 * result + encryptedPayload.contentHashCode()
        result = 31 * result + createdAtMs.hashCode()
        result = 31 * result + updatedAtMs.hashCode()
        return result
    }
}
