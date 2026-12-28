package com.atharva.securevault.vault.crypto

import android.content.Context
import android.util.Base64
import com.atharva.securevault.security.keystore.KeyStoreManager
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Wraps and unwraps the 256-bit Data Encryption Key (DEK) using a Key Encryption Key (KEK).
 */
interface KeyWrappingProvider {
    fun wrap(dek: ByteArray): ByteArray
    fun unwrap(wrappedDek: ByteArray): ByteArray
}

class AndroidKeyStoreKeyWrapper(
    private val keyStoreManager: KeyStoreManager = KeyStoreManager()
) : KeyWrappingProvider {
    override fun wrap(dek: ByteArray): ByteArray = keyStoreManager.encrypt(dek)
    override fun unwrap(wrappedDek: ByteArray): ByteArray = keyStoreManager.decrypt(wrappedDek)
}

/**
 * Persistence contract for storing the wrapped (encrypted) DEK.
 */
interface DekStorage {
    fun loadWrappedDek(): ByteArray?
    fun saveWrappedDek(wrappedDek: ByteArray)
    fun clearWrappedDek() {}
}

class SharedPreferencesDekStorage(context: Context) : DekStorage {
    companion object {
        private const val PREFS_NAME = "project_janus_vault_envelope"
        private const val KEY_WRAPPED_DEK = "wrapped_dek_v1"
    }

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )

    override fun loadWrappedDek(): ByteArray? {
        val encoded = prefs.getString(KEY_WRAPPED_DEK, null) ?: return null
        return runCatching { Base64.decode(encoded, Base64.NO_WRAP) }.getOrNull()
    }

    override fun saveWrappedDek(wrappedDek: ByteArray) {
        val encoded = Base64.encodeToString(wrappedDek, Base64.NO_WRAP)
        prefs.edit().putString(KEY_WRAPPED_DEK, encoded).commit()
    }

    override fun clearWrappedDek() {
        prefs.edit().remove(KEY_WRAPPED_DEK).commit()
    }
}

/**
 * Envelope encryption engine for vault items:
 * - Hardware-backed Android Keystore KEK wraps a random 256-bit DEK.
 * - Each vault record is encrypted with the DEK using AES-256-GCM, a fresh 96-bit random IV,
 *   and Additional Authenticated Data (AAD) bound to the record ID & category.
 * - Locking the vault explicitly zeroes the in-memory DEK byte array.
 */
class VaultCryptoEngine(
    private val keyWrapper: KeyWrappingProvider,
    private val dekStorage: DekStorage
) {
    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val DEK_SIZE_BYTES = 32 // 256-bit AES
        private const val GCM_IV_LENGTH_BYTES = 12
        private const val GCM_TAG_LENGTH_BITS = 128
    }

    private val lock = Any()
    private val secureRandom = SecureRandom()
    private var activeDek: ByteArray? = null

    fun isUnlocked(): Boolean = synchronized(lock) { activeDek != null }

    /**
     * Unwraps the persisted DEK into memory, or generates and wraps a fresh 256-bit DEK on first use.
     */
    fun unlock() {
        synchronized(lock) {
            if (activeDek != null) return

            val wrapped = dekStorage.loadWrappedDek()
            activeDek = if (wrapped != null) {
                keyWrapper.unwrap(wrapped)
            } else {
                val freshDek = ByteArray(DEK_SIZE_BYTES)
                secureRandom.nextBytes(freshDek)
                val wrappedFresh = keyWrapper.wrap(freshDek)
                dekStorage.saveWrappedDek(wrappedFresh)
                freshDek
            }
        }
    }

    /**
     * Zeroes the in-memory DEK bytes and locks cryptographic operations.
     */
    fun lock() {
        synchronized(lock) {
            activeDek?.fill(0)
            activeDek = null
        }
    }

    /**
     * Cryptographically destroys the active DEK and wipes the persisted wrapped DEK.
     */
    fun destroyKeys() {
        synchronized(lock) {
            activeDek?.fill(0)
            activeDek = null
            dekStorage.clearWrappedDek()
        }
    }

    /**
     * Encrypts [plaintext] using AES-256-GCM with a fresh random 12-byte IV and [aad].
     * Returns [12-byte IV || ciphertext + 16-byte GCM auth tag].
     */
    fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray {
        synchronized(lock) {
            val dek = activeDek ?: throw IllegalStateException("Vault is locked")
            val iv = ByteArray(GCM_IV_LENGTH_BYTES)
            secureRandom.nextBytes(iv)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keySpec = SecretKeySpec(dek, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }

            val ciphertext = cipher.doFinal(plaintext)
            val output = ByteArray(iv.size + ciphertext.size)
            System.arraycopy(iv, 0, output, 0, iv.size)
            System.arraycopy(ciphertext, 0, output, iv.size, ciphertext.size)
            return output
        }
    }

    /**
     * Decrypts [payload] produced by [encrypt], verifying GCM tag and [aad].
     * Throws [javax.crypto.AEADBadTagException] if ciphertext, IV, or AAD was tampered with.
     */
    fun decrypt(payload: ByteArray, aad: ByteArray): ByteArray {
        synchronized(lock) {
            val dek = activeDek ?: throw IllegalStateException("Vault is locked")
            require(payload.size > GCM_IV_LENGTH_BYTES) { "Invalid encrypted payload length" }

            val iv = ByteArray(GCM_IV_LENGTH_BYTES)
            val ciphertextLen = payload.size - GCM_IV_LENGTH_BYTES
            val ciphertext = ByteArray(ciphertextLen)
            System.arraycopy(payload, 0, iv, 0, GCM_IV_LENGTH_BYTES)
            System.arraycopy(payload, GCM_IV_LENGTH_BYTES, ciphertext, 0, ciphertextLen)

            val cipher = Cipher.getInstance(TRANSFORMATION)
            val keySpec = SecretKeySpec(dek, "AES")
            val gcmSpec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
            if (aad.isNotEmpty()) {
                cipher.updateAAD(aad)
            }

            return cipher.doFinal(ciphertext)
        }
    }
}
