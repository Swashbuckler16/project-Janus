package com.atharva.securevault.vault.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException

/**
 * Unit tests verifying AES-256-GCM envelope encryption, fresh IV uniqueness,
 * AAD row-swap protection, ciphertext integrity, and key zeroing on lock.
 */
class VaultCryptoEngineTest {

    private class FakeKeyWrapper : KeyWrappingProvider {
        // Simple reversible XOR transform to simulate KEK wrapping on JVM without Android Keystore
        private val mask: Byte = 0x5A
        override fun wrap(dek: ByteArray): ByteArray = ByteArray(dek.size) { i -> (dek[i].toInt() xor mask.toInt()).toByte() }
        override fun unwrap(wrappedDek: ByteArray): ByteArray = wrap(wrappedDek)
    }

    private class InMemoryDekStorage : DekStorage {
        var wrapped: ByteArray? = null
        override fun loadWrappedDek(): ByteArray? = wrapped?.copyOf()
        override fun saveWrappedDek(wrappedDek: ByteArray) {
            wrapped = wrappedDek.copyOf()
        }
    }

    @Test
    fun encryptDecrypt_roundtrip_andFreshIvPerCall() {
        val storage = InMemoryDekStorage()
        val engine = VaultCryptoEngine(FakeKeyWrapper(), storage)
        engine.unlock()

        assertNotNull("Wrapped DEK must be persisted on first unlock", storage.wrapped)

        val plaintext = "SuperSecretPassword!@#".toByteArray(Charsets.UTF_8)
        val aad = "rec-1|PASSWORD|v1".toByteArray(Charsets.UTF_8)

        val cipher1 = engine.encrypt(plaintext, aad)
        val cipher2 = engine.encrypt(plaintext, aad)

        assertFalse("Fresh random IVs must produce distinct ciphertexts", cipher1.contentEquals(cipher2))
        assertArrayEquals(plaintext, engine.decrypt(cipher1, aad))
        assertArrayEquals(plaintext, engine.decrypt(cipher2, aad))
    }

    @Test
    fun decrypt_withMismatchedAad_throwsAeadBadTag() {
        val engine = VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage())
        engine.unlock()

        val plaintext = "BankPIN:9941".toByteArray(Charsets.UTF_8)
        val cipher = engine.encrypt(plaintext, "record-A|CARD|v1".toByteArray(Charsets.UTF_8))

        try {
            // Simulate ciphertext-swapping attack into record-B
            engine.decrypt(cipher, "record-B|CARD|v1".toByteArray(Charsets.UTF_8))
            fail("Expected AEADBadTagException on AAD mismatch")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun decrypt_withTamperedCiphertext_throwsAeadBadTag() {
        val engine = VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage())
        engine.unlock()

        val aad = "rec-1|NOTE|v1".toByteArray(Charsets.UTF_8)
        val cipher = engine.encrypt("Top secret note".toByteArray(Charsets.UTF_8), aad)

        // Flip a bit in the ciphertext body
        cipher[cipher.lastIndex] = (cipher[cipher.lastIndex].toInt() xor 0x01).toByte()

        try {
            engine.decrypt(cipher, aad)
            fail("Expected AEADBadTagException on tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // Expected
        }
    }

    @Test
    fun lockAndReunlock_persistsDekAndBlocksWhileLocked() {
        val storage = InMemoryDekStorage()
        val wrapper = FakeKeyWrapper()
        val engine = VaultCryptoEngine(wrapper, storage)
        engine.unlock()

        val aad = "rec-9|PASSWORD|v1".toByteArray(Charsets.UTF_8)
        val plaintext = "PersistentSecret".toByteArray(Charsets.UTF_8)
        val cipher = engine.encrypt(plaintext, aad)

        engine.lock()
        assertFalse(engine.isUnlocked())

        try {
            engine.decrypt(cipher, aad)
            fail("Expected IllegalStateException when vault is locked")
        } catch (_: IllegalStateException) {
            // Expected
        }

        // Re-unlock in a fresh engine instance using same wrapped DEK
        val restartedEngine = VaultCryptoEngine(wrapper, storage)
        restartedEngine.unlock()
        assertTrue(restartedEngine.isUnlocked())
        assertArrayEquals(plaintext, restartedEngine.decrypt(cipher, aad))
    }
}
