package com.atharva.securevault.security.storage

import android.content.Context
import android.util.Base64
import com.atharva.securevault.security.crypto.CryptoService
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.keystore.KeyStoreManager
import org.json.JSONObject

/**
 * Encrypted data model representing the stored verification credentials.
 */
data class StoredPinRecord(
    val algorithm: HashAlgorithm,
    val salt: ByteArray,
    val hash: ByteArray,
    val iterations: Int,
    val pin: String? = null
)

/**
 * Encryption abstraction for [SecurePinStore], enabling deterministic JVM unit testing
 * without requiring an Android Keystore runtime.
 */
interface PinPayloadCipher {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
    fun isHardwareBacked(): Boolean
}

class KeyStorePinPayloadCipher(
    private val keyStoreManager: KeyStoreManager = KeyStoreManager()
) : PinPayloadCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray = keyStoreManager.encrypt(plaintext)
    override fun decrypt(ciphertext: ByteArray): ByteArray = keyStoreManager.decrypt(ciphertext)
    override fun isHardwareBacked(): Boolean = keyStoreManager.isHardwareBacked()
}

/**
 * Key-value persistence abstraction for primary encrypted records and legacy migration prefs.
 */
interface PinPreferencesStore {
    fun getEncryptedRecord(): String?
    fun getActiveAlgorithmName(): String?
    fun saveEncryptedRecord(encodedPayload: String, algorithmName: String)
    fun hasEncryptedRecord(): Boolean

    fun getLegacyHashHex(): String?
    fun saveLegacyHashHex(hex: String)
    fun removeLegacyHashHex()
    fun hasLegacyHashHex(): Boolean
}

class SharedPreferencesPinStore(context: Context) : PinPreferencesStore {
    companion object {
        private const val PREFS_NAME = "project_janus_secure_store"
        private const val KEY_ENCRYPTED_RECORD = "encrypted_pin_record"
        private const val KEY_ACTIVE_ALGORITHM = "active_algorithm"
        private const val LEGACY_PREFS_NAME = "secure_vault_lab"
        private const val LEGACY_VERIFIER_KEY = "pin_verifier"
    }

    private val preferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val legacyPrefs = context.applicationContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)

    override fun getEncryptedRecord(): String? = preferences.getString(KEY_ENCRYPTED_RECORD, null)
    override fun getActiveAlgorithmName(): String? = preferences.getString(KEY_ACTIVE_ALGORITHM, null)

    override fun saveEncryptedRecord(encodedPayload: String, algorithmName: String) {
        preferences.edit()
            .putString(KEY_ENCRYPTED_RECORD, encodedPayload)
            .putString(KEY_ACTIVE_ALGORITHM, algorithmName)
            .commit()
    }

    override fun hasEncryptedRecord(): Boolean = preferences.contains(KEY_ENCRYPTED_RECORD)
    override fun getLegacyHashHex(): String? = legacyPrefs.getString(LEGACY_VERIFIER_KEY, null)

    override fun saveLegacyHashHex(hex: String) {
        legacyPrefs.edit().putString(LEGACY_VERIFIER_KEY, hex).commit()
    }

    override fun removeLegacyHashHex() {
        legacyPrefs.edit().remove(LEGACY_VERIFIER_KEY).commit()
    }

    override fun hasLegacyHashHex(): Boolean = legacyPrefs.contains(LEGACY_VERIFIER_KEY)
}

/**
 * Manages secure persistence of authentication credentials.
 * Protects credential records at rest using hardware-backed AES-256-GCM encryption
 * and enforces a Zero-Persistence Legacy Policy (purging legacy unsalted SHA-256 on upgrade).
 */
class SecurePinStore(
    private val prefsStore: PinPreferencesStore,
    private val payloadCipher: PinPayloadCipher,
    private val cryptoService: CryptoService = CryptoService(),
    private val base64Encode: (ByteArray) -> String = { Base64.encodeToString(it, Base64.NO_WRAP) },
    private val base64Decode: (String) -> ByteArray = { Base64.decode(it, Base64.NO_WRAP) }
) {
    constructor(
        context: Context,
        keyStoreManager: KeyStoreManager = KeyStoreManager(),
        cryptoService: CryptoService = CryptoService()
    ) : this(
        prefsStore = SharedPreferencesPinStore(context),
        payloadCipher = KeyStorePinPayloadCipher(keyStoreManager),
        cryptoService = cryptoService
    )

    /**
     * Stores a new PIN with the selected key derivation algorithm.
     *
     * By default ([persistPlaintextForLab] = false), storage is strictly ONE-WAY:
     * only the salt, iteration count, and derived hash are encrypted and persisted.
     * Plaintext PIN retention is opt-in solely for the 'lab' research console.
     */
    fun savePin(
        pin: String,
        algorithm: HashAlgorithm = HashAlgorithm.PBKDF2_HMAC_SHA256,
        persistPlaintextForLab: Boolean = false
    ) {
        val (salt, hash, iterations) = when (algorithm) {
            HashAlgorithm.PBKDF2_HMAC_SHA256 -> {
                val saltBytes = cryptoService.generateSalt()
                val hashBytes = cryptoService.derivePbkdf2(
                    pin = pin,
                    salt = saltBytes,
                    iterations = CryptoService.DEFAULT_PBKDF2_ITERATIONS
                )
                Triple(saltBytes, hashBytes, CryptoService.DEFAULT_PBKDF2_ITERATIONS)
            }
            HashAlgorithm.LEGACY_SHA256 -> {
                val hashBytes = cryptoService.hashSha256(pin)
                Triple(ByteArray(0), hashBytes, 1)
            }
        }

        val json = JSONObject().apply {
            put("algorithm", algorithm.name)
            put("salt", base64Encode(salt))
            put("hash", base64Encode(hash))
            put("iterations", iterations)
            if (persistPlaintextForLab) {
                put("pin", pin)
            }
        }

        val plaintextBytes = json.toString().toByteArray(Charsets.UTF_8)
        val encryptedBytes = payloadCipher.encrypt(plaintextBytes)
        val encodedPayload = base64Encode(encryptedBytes)

        prefsStore.saveEncryptedRecord(encodedPayload, algorithm.name)

        // Zero-Persistence Legacy Policy:
        // In hardened mode, actively purge legacy unsalted SHA-256 credentials.
        if (algorithm == HashAlgorithm.LEGACY_SHA256) {
            prefsStore.saveLegacyHashHex(cryptoService.toHex(cryptoService.hashSha256(pin)))
        } else {
            prefsStore.removeLegacyHashHex()
        }
    }

    /**
     * Retrieves and decrypts the stored verification record.
     */
    fun getStoredRecord(): StoredPinRecord? {
        val encryptedPayload = prefsStore.getEncryptedRecord()
        if (encryptedPayload != null) {
            return try {
                val cipherBytes = base64Decode(encryptedPayload)
                val decryptedBytes = payloadCipher.decrypt(cipherBytes)
                val json = JSONObject(String(decryptedBytes, Charsets.UTF_8))

                val algoName = json.optString("algorithm", HashAlgorithm.PBKDF2_HMAC_SHA256.name)
                val algorithm = runCatching { HashAlgorithm.valueOf(algoName) }
                    .getOrDefault(HashAlgorithm.PBKDF2_HMAC_SHA256)

                val salt = base64Decode(json.getString("salt"))
                val hash = base64Decode(json.getString("hash"))
                val iterations = json.optInt("iterations", CryptoService.DEFAULT_PBKDF2_ITERATIONS)
                val pin = json.optString("pin", "").takeIf { it.isNotEmpty() }

                StoredPinRecord(algorithm, salt, hash, iterations, pin)
            } catch (e: Exception) {
                null
            }
        }

        // Backward compatibility: Read legacy prototype SharedPreferences if found
        val legacyHashHex = prefsStore.getLegacyHashHex()
        if (legacyHashHex != null) {
            val hashBytes = cryptoService.fromHex(legacyHashHex)
            return StoredPinRecord(
                algorithm = HashAlgorithm.LEGACY_SHA256,
                salt = ByteArray(0),
                hash = hashBytes,
                iterations = 1
            )
        }

        return null
    }

    fun getActiveAlgorithm(): HashAlgorithm {
        val storedName = prefsStore.getActiveAlgorithmName() ?: return HashAlgorithm.PBKDF2_HMAC_SHA256
        return runCatching { HashAlgorithm.valueOf(storedName) }
            .getOrDefault(HashAlgorithm.PBKDF2_HMAC_SHA256)
    }

    fun isConfigured(): Boolean {
        return prefsStore.hasEncryptedRecord() || prefsStore.hasLegacyHashHex()
    }

    fun getConfiguredPin(): String? {
        return getStoredRecord()?.pin
    }

    fun isHardwareProtected(): Boolean {
        return payloadCipher.isHardwareBacked()
    }
}
