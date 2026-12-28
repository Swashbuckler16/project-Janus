package com.atharva.securevault.security

import com.atharva.securevault.security.crypto.CryptoService
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.storage.PinPayloadCipher
import com.atharva.securevault.security.storage.PinPreferencesStore
import com.atharva.securevault.security.storage.SecurePinStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class PinVerifierTest {

    private class FakeCipher : PinPayloadCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray = plaintext.copyOf()
        override fun decrypt(ciphertext: ByteArray): ByteArray = ciphertext.copyOf()
        override fun isHardwareBacked(): Boolean = true
    }

    private class InMemoryPrefs : PinPreferencesStore {
        private var record: String? = null
        private var algo: String? = null
        private var legacy: String? = null

        override fun getEncryptedRecord(): String? = record
        override fun getActiveAlgorithmName(): String? = algo
        override fun saveEncryptedRecord(encodedPayload: String, algorithmName: String) {
            record = encodedPayload
            algo = algorithmName
        }

        override fun hasEncryptedRecord(): Boolean = record != null
        override fun getLegacyHashHex(): String? = legacy
        override fun saveLegacyHashHex(hex: String) { legacy = hex }
        override fun removeLegacyHashHex() { legacy = null }
        override fun hasLegacyHashHex(): Boolean = legacy != null
    }

    private fun createStoreAndVerifier(): Pair<SecurePinStore, PinVerifier> {
        val store = SecurePinStore(
            prefsStore = InMemoryPrefs(),
            payloadCipher = FakeCipher(),
            cryptoService = CryptoService(),
            base64Encode = { Base64.getEncoder().encodeToString(it) },
            base64Decode = { Base64.getDecoder().decode(it) }
        )
        return store to PinVerifier(pinStore = store)
    }

    @Test
    fun unconfiguredStore_returnsFailureWithErrorMessage() {
        val (_, verifier) = createStoreAndVerifier()

        val result = verifier.verifyWithTelemetry("1234")
        assertFalse(result.isSuccess)
        assertNotNull(result.errorMessage)
    }

    @Test
    fun pbkdf2Mode_verifiesCorrectAndRejectsWrongPin_withConstantTimeFlag() {
        val (store, verifier) = createStoreAndVerifier()
        store.savePin("7391", HashAlgorithm.PBKDF2_HMAC_SHA256)

        val good = verifier.verifyWithTelemetry("7391")
        assertTrue(good.isSuccess)
        assertEquals(HashAlgorithm.PBKDF2_HMAC_SHA256, good.algorithm)
        assertTrue(good.isConstantTime)
        assertTrue(good.isHardwareBacked)
        assertTrue(good.executionTimeNanos > 0L)

        val bad = verifier.verifyWithTelemetry("0000")
        assertFalse(bad.isSuccess)
        assertTrue(bad.isConstantTime)
    }

    @Test
    fun legacySha256Mode_verifiesWithNonConstantTimeFlag() {
        val (store, verifier) = createStoreAndVerifier()
        store.savePin("0042", HashAlgorithm.LEGACY_SHA256)

        val good = verifier.verifyWithTelemetry("0042")
        assertTrue(good.isSuccess)
        assertEquals(HashAlgorithm.LEGACY_SHA256, good.algorithm)
        assertFalse(good.isConstantTime)

        val bad = verifier.verifyWithTelemetry("0043")
        assertFalse(bad.isSuccess)
        assertFalse(bad.isConstantTime)
    }
}
