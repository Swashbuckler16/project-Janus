package com.atharva.securevault.security.keystore

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

sealed class BiometricCipherResult {
    data class Ready(val cipher: Cipher) : BiometricCipherResult()
    data object KeyInvalidated : BiometricCipherResult()
    data class Error(val message: String) : BiometricCipherResult()
}

/**
 * Hardware-bound biometric authentication backed by Android Keystore AES-256-GCM.
 *
 * Unlike UI-only BiometricPrompt checks (which can be bypassed by hooking callbacks),
 * every biometric unlock cryptographically unwraps a random 256-bit verification token
 * using a Keystore key configured with [KeyGenParameterSpec.Builder.setUserAuthenticationRequired]
 * and [KeyGenParameterSpec.Builder.setInvalidatedByBiometricEnrollment].
 */
class BiometricCryptoManager(context: Context) {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val BIOMETRIC_KEY_ALIAS = "project_janus_biometric_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val TOKEN_BYTES = 32

        private const val PREFS_NAME = "project_janus_biometric_state"
        private const val KEY_ENABLED = "biometric_enabled"
        private const val KEY_ENCRYPTED_TOKEN = "biometric_encrypted_token"
        private const val KEY_IV = "biometric_token_iv"
        private const val KEY_TOKEN_DIGEST = "biometric_token_digest"
    }

    private val prefs = context.applicationContext.getSharedPreferences(
        PREFS_NAME,
        Context.MODE_PRIVATE
    )
    private val secureRandom = SecureRandom()

    fun isBiometricEnabled(): Boolean {
        return prefs.getBoolean(KEY_ENABLED, false) &&
            prefs.contains(KEY_ENCRYPTED_TOKEN) &&
            prefs.contains(KEY_IV) &&
            prefs.contains(KEY_TOKEN_DIGEST)
    }

    /**
     * Prepares an ENCRYPT_MODE [Cipher] bound to a newly generated hardware biometric key
     * to be passed inside [androidx.biometric.BiometricPrompt.CryptoObject].
     */
    fun prepareEnrollmentCipher(): BiometricCipherResult {
        return try {
            val secretKey = generateFreshBiometricKey()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            BiometricCipherResult.Ready(cipher)
        } catch (e: Exception) {
            BiometricCipherResult.Error(e.message ?: "Unable to initialize biometric hardware key")
        }
    }

    /**
     * Completes enrollment using the hardware-authorized [cipher] returned by BiometricPrompt.
     */
    fun finalizeEnrollment(cipher: Cipher?): Boolean {
        if (cipher == null) return false
        return try {
            val token = ByteArray(TOKEN_BYTES)
            secureRandom.nextBytes(token)

            val encryptedToken = cipher.doFinal(token)
            val iv = cipher.iv
            val tokenDigest = sha256(token)
            token.fill(0)

            prefs.edit()
                .putBoolean(KEY_ENABLED, true)
                .putString(KEY_ENCRYPTED_TOKEN, Base64.encodeToString(encryptedToken, Base64.NO_WRAP))
                .putString(KEY_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
                .putString(KEY_TOKEN_DIGEST, Base64.encodeToString(tokenDigest, Base64.NO_WRAP))
                .commit()
        } catch (e: Exception) {
            disableBiometrics()
            false
        }
    }

    /**
     * Prepares a DECRYPT_MODE [Cipher] initialized with the persisted IV.
     * Detects biometric enrollment changes via [KeyPermanentlyInvalidatedException].
     */
    fun prepareUnlockCipher(): BiometricCipherResult {
        if (!isBiometricEnabled()) {
            return BiometricCipherResult.Error("Biometric unlock is not enabled")
        }
        return try {
            val ivEncoded = prefs.getString(KEY_IV, null)
                ?: return BiometricCipherResult.Error("Missing biometric IV")
            val iv = Base64.decode(ivEncoded, Base64.NO_WRAP)

            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val entry = keyStore.getEntry(BIOMETRIC_KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                ?: return BiometricCipherResult.KeyInvalidated

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, entry.secretKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
            BiometricCipherResult.Ready(cipher)
        } catch (_: KeyPermanentlyInvalidatedException) {
            disableBiometrics()
            BiometricCipherResult.KeyInvalidated
        } catch (e: Exception) {
            BiometricCipherResult.Error(e.message ?: "Biometric cipher unavailable")
        }
    }

    /**
     * Cryptographically verifies biometric authentication by decrypting the stored token
     * with the hardware-authorized [cipher] and performing a constant-time digest check.
     */
    fun verifyUnlockCipher(cipher: Cipher?): Boolean {
        if (cipher == null) return false
        return try {
            val ciphertextEncoded = prefs.getString(KEY_ENCRYPTED_TOKEN, null) ?: return false
            val digestEncoded = prefs.getString(KEY_TOKEN_DIGEST, null) ?: return false

            val ciphertext = Base64.decode(ciphertextEncoded, Base64.NO_WRAP)
            val expectedDigest = Base64.decode(digestEncoded, Base64.NO_WRAP)

            val decryptedToken = cipher.doFinal(ciphertext)
            val actualDigest = sha256(decryptedToken)
            decryptedToken.fill(0)

            MessageDigest.isEqual(actualDigest, expectedDigest)
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Disables biometric unlock and deletes the hardware-bound Keystore key.
     */
    fun disableBiometrics() {
        prefs.edit().clear().commit()
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(BIOMETRIC_KEY_ALIAS)) {
                keyStore.deleteEntry(BIOMETRIC_KEY_ALIAS)
            }
        }
    }

    private fun generateFreshBiometricKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        if (keyStore.containsAlias(BIOMETRIC_KEY_ALIAS)) {
            keyStore.deleteEntry(BIOMETRIC_KEY_ALIAS)
        }

        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )

        val builder = KeyGenParameterSpec.Builder(
            BIOMETRIC_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(true)
            .setInvalidatedByBiometricEnrollment(true)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setUserAuthenticationParameters(
                0,
                KeyProperties.AUTH_BIOMETRIC_STRONG
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setUserAuthenticationValidityDurationSeconds(-1)
        }

        keyGenerator.init(builder.build())
        return keyGenerator.generateKey()
    }

    private fun sha256(bytes: ByteArray): ByteArray {
        return MessageDigest.getInstance("SHA-256").digest(bytes)
    }
}
