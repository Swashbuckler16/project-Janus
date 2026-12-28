package com.atharva.securevault.vault.backup

import android.util.Base64
import com.atharva.securevault.vault.model.PasswordHistoryEntry
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

class VaultBackupException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Portable zero-knowledge encrypted backup engine (.janusvault format).
 *
 * Format specification (v1):
 * - Key derivation: PBKDF2-HMAC-SHA256 (210,000 iterations, OWASP recommended) + 128-bit random salt.
 * - Authenticated encryption: AES-256-GCM with random 96-bit IV and AAD bound to header metadata
 *   (`format|kdf|iterations`) to prevent KDF downgrade or metadata tampering.
 */
class VaultBackupManager(
    private val defaultIterations: Int = OWASP_PBKDF2_ITERATIONS,
    private val base64Encode: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    private val base64Decode: (String) -> ByteArray = { Base64.decode(it, Base64.NO_WRAP) }
) {
    companion object {
        const val FORMAT_VERSION = "janus-backup-v1"
        const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
        const val OWASP_PBKDF2_ITERATIONS = 210_000
        private const val MIN_ITERATIONS = 10_000
        private const val SALT_BYTES = 16
        private const val IV_BYTES = 12
        private const val KEY_BITS = 256
        private const val GCM_TAG_BITS = 128
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }

    private val secureRandom = SecureRandom()

    /**
     * Encrypts [items] into a self-contained `.janusvault` JSON string protected by [passphrase].
     */
    fun exportEncryptedBackup(items: List<VaultItem>, passphrase: String): String {
        require(passphrase.length >= 6) { "Backup passphrase must be at least 6 characters" }

        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val derivedKey = deriveKey(passphrase, salt, defaultIterations)

        return try {
            val plaintextBytes = serializeItems(items).toByteArray(Charsets.UTF_8)
            val aad = buildAad(FORMAT_VERSION, KDF_ALGORITHM, defaultIterations)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val ciphertext = cipher.doFinal(plaintextBytes)

            JSONObject().apply {
                put("format", FORMAT_VERSION)
                put("kdf", KDF_ALGORITHM)
                put("iterations", defaultIterations)
                put("salt", base64Encode(salt))
                put("iv", base64Encode(iv))
                put("ciphertext", base64Encode(ciphertext))
                put("exportedAtMs", System.currentTimeMillis())
            }.toString(2)
        } finally {
            derivedKey.fill(0)
        }
    }

    /**
     * Decrypts and validates a `.janusvault` JSON backup string using [passphrase].
     * Throws [VaultBackupException] if the passphrase is wrong or the file was tampered with.
     */
    fun importEncryptedBackup(backupJson: String, passphrase: String): List<VaultItem> {
        if (passphrase.isEmpty()) {
            throw VaultBackupException("Backup passphrase is required")
        }

        val root = try {
            JSONObject(backupJson)
        } catch (e: Exception) {
            throw VaultBackupException("Invalid backup file format", e)
        }

        val format = root.optString("format", "")
        if (format != FORMAT_VERSION) {
            throw VaultBackupException("Unsupported backup format: $format")
        }

        val kdf = root.optString("kdf", "")
        if (kdf != KDF_ALGORITHM) {
            throw VaultBackupException("Unsupported KDF algorithm: $kdf")
        }

        val iterations = root.optInt("iterations", 0)
        if (iterations < MIN_ITERATIONS) {
            throw VaultBackupException("Rejected backup with unsafe KDF iteration count: $iterations")
        }

        val salt = decodeBase64Field(root, "salt")
        val iv = decodeBase64Field(root, "iv")
        val ciphertext = decodeBase64Field(root, "ciphertext")

        val derivedKey = deriveKey(passphrase, salt, iterations)
        return try {
            val aad = buildAad(format, kdf, iterations)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(derivedKey, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            cipher.updateAAD(aad)
            val plaintextBytes = cipher.doFinal(ciphertext)
            deserializeItems(String(plaintextBytes, Charsets.UTF_8))
        } catch (e: AEADBadTagException) {
            throw VaultBackupException("Incorrect passphrase or tampered backup file", e)
        } catch (e: VaultBackupException) {
            throw e
        } catch (e: Exception) {
            throw VaultBackupException("Failed to decrypt backup file", e)
        } finally {
            derivedKey.fill(0)
        }
    }

    private fun deriveKey(passphrase: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(passphrase.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    private fun buildAad(format: String, kdf: String, iterations: Int): ByteArray {
        return "$format|$kdf|$iterations".toByteArray(Charsets.UTF_8)
    }

    private fun decodeBase64Field(root: JSONObject, key: String): ByteArray {
        val raw = root.optString(key, "")
        if (raw.isEmpty()) throw VaultBackupException("Missing required backup field: $key")
        return try {
            base64Decode(raw)
        } catch (e: Exception) {
            throw VaultBackupException("Corrupted Base64 field: $key", e)
        }
    }

    private fun serializeItems(items: List<VaultItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            val tagsArr = JSONArray().apply { item.tags.forEach { put(it) } }
            val histArr = JSONArray().apply {
                item.passwordHistory.forEach { h ->
                    put(JSONObject().put("password", h.password).put("changedAtMs", h.changedAtMs))
                }
            }
            array.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("category", item.category.name)
                    put("title", item.title)
                    put("username", item.username)
                    put("secret", item.secret)
                    put("secondarySecret", item.secondarySecret)
                    put("extraInfo", item.extraInfo)
                    put("isFavorite", item.isFavorite)
                    put("tags", tagsArr)
                    put("passwordHistory", histArr)
                    if (item.deletedAtMs != null) put("deletedAtMs", item.deletedAtMs)
                    put("createdAtMs", item.createdAtMs)
                    put("updatedAtMs", item.updatedAtMs)
                }
            )
        }
        return JSONObject().put("items", array).toString()
    }

    private fun deserializeItems(jsonText: String): List<VaultItem> {
        val payload = JSONObject(jsonText)
        val array = payload.getJSONArray("items")
        return buildList(array.length()) {
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val category = runCatching { VaultCategory.valueOf(obj.getString("category")) }
                    .getOrDefault(VaultCategory.NOTE)
                val tags = buildList {
                    val arr = obj.optJSONArray("tags")
                    if (arr != null) {
                        for (j in 0 until arr.length()) {
                            val t = arr.optString(j, "").trim()
                            if (t.isNotEmpty()) add(t)
                        }
                    }
                }
                val history = buildList {
                    val arr = obj.optJSONArray("passwordHistory")
                    if (arr != null) {
                        for (j in 0 until arr.length()) {
                            val h = arr.optJSONObject(j) ?: continue
                            val pwd = h.optString("password", "")
                            if (pwd.isNotEmpty()) {
                                add(PasswordHistoryEntry(pwd, h.optLong("changedAtMs", 0L)))
                            }
                        }
                    }
                }
                val deletedAt = if (obj.has("deletedAtMs") && !obj.isNull("deletedAtMs")) {
                    obj.optLong("deletedAtMs", 0L).takeIf { it > 0L }
                } else {
                    null
                }
                add(
                    VaultItem(
                        id = obj.getString("id"),
                        category = category,
                        title = obj.optString("title", "Untitled"),
                        username = obj.optString("username", ""),
                        secret = obj.optString("secret", ""),
                        secondarySecret = obj.optString("secondarySecret", ""),
                        extraInfo = obj.optString("extraInfo", ""),
                        isFavorite = obj.optBoolean("isFavorite", false),
                        tags = tags,
                        passwordHistory = history,
                        deletedAtMs = deletedAt,
                        createdAtMs = obj.optLong("createdAtMs", System.currentTimeMillis()),
                        updatedAtMs = obj.optLong("updatedAtMs", System.currentTimeMillis())
                    )
                )
            }
        }
    }
}
