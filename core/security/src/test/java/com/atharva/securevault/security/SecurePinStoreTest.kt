package com.atharva.securevault.security

import com.atharva.securevault.security.crypto.CryptoService
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.storage.PinPayloadCipher
import com.atharva.securevault.security.storage.PinPreferencesStore
import com.atharva.securevault.security.storage.SecurePinStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

/**
 * Verifies SecurePinStore encryption at rest, strictly one-way prod PIN storage,
 * and the Zero-Persistence Legacy Policy (migration-shim purge fix).
 */
class SecurePinStoreTest {

    private class FakePayloadCipher : PinPayloadCipher {
        override fun encrypt(plaintext: ByteArray): ByteArray =
            ByteArray(plaintext.size) { i -> (plaintext[i].toInt() xor 0x42).toByte() }

        override fun decrypt(ciphertext: ByteArray): ByteArray = encrypt(ciphertext)
        override fun isHardwareBacked(): Boolean = true
    }

    private class InMemoryPinPrefs : PinPreferencesStore {
        private var storedEncryptedRecord: String? = null
        private var storedAlgorithmName: String? = null
        private var storedLegacyHashHex: String? = null

        override fun getEncryptedRecord(): String? = storedEncryptedRecord
        override fun getActiveAlgorithmName(): String? = storedAlgorithmName
        override fun saveEncryptedRecord(encodedPayload: String, algorithmName: String) {
            storedEncryptedRecord = encodedPayload
            storedAlgorithmName = algorithmName
        }

        override fun hasEncryptedRecord(): Boolean = storedEncryptedRecord != null
        override fun getLegacyHashHex(): String? = storedLegacyHashHex
        override fun saveLegacyHashHex(hex: String) { storedLegacyHashHex = hex }
        override fun removeLegacyHashHex() { storedLegacyHashHex = null }
        override fun hasLegacyHashHex(): Boolean = storedLegacyHashHex != null
    }

    private fun createStore(prefs: InMemoryPinPrefs = InMemoryPinPrefs()): SecurePinStore {
        return SecurePinStore(
            prefsStore = prefs,
            payloadCipher = FakePayloadCipher(),
            cryptoService = CryptoService(),
            base64Encode = { Base64.getEncoder().encodeToString(it) },
            base64Decode = { Base64.getDecoder().decode(it) }
        )
    }

    @Test
    fun savePin_defaultProdMode_storesStrictlyOneWayHashWithoutPlaintextPin() {
        val prefs = InMemoryPinPrefs()
        val store = createStore(prefs)

        store.savePin("8421", HashAlgorithm.PBKDF2_HMAC_SHA256)

        assertTrue(store.isConfigured())
        assertEquals(HashAlgorithm.PBKDF2_HMAC_SHA256, store.getActiveAlgorithm())
        assertNull("Plaintext PIN must NOT be persisted in default prod mode", store.getConfiguredPin())

        val record = store.getStoredRecord()
        assertNotNull(record)
        assertEquals(CryptoService.DEFAULT_PBKDF2_ITERATIONS, record!!.iterations)
        assertEquals(CryptoService.SALT_LENGTH_BYTES, record.salt.size)
        assertNull(record.pin)
    }

    @Test
    fun savePin_hardenedMode_purgesLegacyUnsaltedHashMigrationShim() {
        val prefs = InMemoryPinPrefs()
        val crypto = CryptoService()
        // Simulate pre-existing legacy prototype hash on disk
        prefs.saveLegacyHashHex(crypto.toHex(crypto.hashSha256("1234")))
        assertTrue(prefs.hasLegacyHashHex())

        val store = createStore(prefs)
        store.savePin("5678", HashAlgorithm.PBKDF2_HMAC_SHA256)

        assertFalse(
            "Upgrading to PBKDF2 must actively purge legacy unsalted SHA-256 hash",
            prefs.hasLegacyHashHex()
        )
        assertNull(prefs.getLegacyHashHex())
    }

    @Test
    fun savePin_labOptInMode_retainsPlaintextForResearchConsole() {
        val prefs = InMemoryPinPrefs()
        val store = createStore(prefs)

        store.savePin("0042", HashAlgorithm.PBKDF2_HMAC_SHA256, persistPlaintextForLab = true)

        assertEquals("0042", store.getConfiguredPin())
    }

    @Test
    fun legacyRecordFallback_readsUnmigratedLegacyHash() {
        val prefs = InMemoryPinPrefs()
        val crypto = CryptoService()
        prefs.saveLegacyHashHex(crypto.toHex(crypto.hashSha256("1234")))

        val store = createStore(prefs)
        assertTrue(store.isConfigured())

        val record = store.getStoredRecord()
        assertNotNull(record)
        assertEquals(HashAlgorithm.LEGACY_SHA256, record!!.algorithm)
        assertEquals(1, record.iterations)
    }
}
