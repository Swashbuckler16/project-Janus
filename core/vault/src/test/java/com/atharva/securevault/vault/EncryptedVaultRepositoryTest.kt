package com.atharva.securevault.vault

import com.atharva.securevault.vault.crypto.DekStorage
import com.atharva.securevault.vault.crypto.KeyWrappingProvider
import com.atharva.securevault.vault.crypto.VaultCryptoEngine
import com.atharva.securevault.vault.model.EncryptedVaultRecord
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import com.atharva.securevault.vault.storage.VaultRecordStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies zero-knowledge at-rest storage, CRUD operations, and active memory clearing on lock.
 */
class EncryptedVaultRepositoryTest {

    private class FakeKeyWrapper : KeyWrappingProvider {
        override fun wrap(dek: ByteArray): ByteArray = dek.map { (it.toInt() xor 0x3C).toByte() }.toByteArray()
        override fun unwrap(wrappedDek: ByteArray): ByteArray = wrap(wrappedDek)
    }

    private class InMemoryDekStorage : DekStorage {
        private var wrapped: ByteArray? = null
        override fun loadWrappedDek(): ByteArray? = wrapped?.copyOf()
        override fun saveWrappedDek(wrappedDek: ByteArray) { wrapped = wrappedDek.copyOf() }
    }

    private class InMemoryRecordStore : VaultRecordStore {
        private val map = LinkedHashMap<String, EncryptedVaultRecord>()
        override fun getAll(): List<EncryptedVaultRecord> = map.values.toList()
        override fun upsert(record: EncryptedVaultRecord) { map[record.id] = record }
        override fun deleteById(id: String): Boolean = map.remove(id) != null
        override fun count(): Int = map.size
    }

    @Test
    fun saveItem_encryptsAllMetadataAndSecretsAtRest() {
        val store = InMemoryRecordStore()
        val engine = VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage())
        val repo = EncryptedVaultRepository(engine, store)

        repo.unlockVault()
        val saved = repo.saveItem(
            VaultItem(
                category = VaultCategory.PASSWORD,
                title = "GitHub Enterprise",
                username = "atharva@example.com",
                secret = "UltraSecretPass!9876",
                extraInfo = "https://github.com"
            )
        )

        // Verify raw persisted blob contains zero plaintext sensitive strings
        val rawRecords = store.getAll()
        assertEquals(1, rawRecords.size)
        val rawText = String(rawRecords[0].encryptedPayload, Charsets.ISO_8859_1)
        assertFalse("Title must not appear in plaintext on disk", rawText.contains("GitHub Enterprise"))
        assertFalse("Username must not appear in plaintext on disk", rawText.contains("atharva@example.com"))
        assertFalse("Secret must not appear in plaintext on disk", rawText.contains("UltraSecretPass!9876"))

        // Verify decrypted StateFlow exposes complete item
        assertEquals(1, repo.items.value.size)
        assertEquals(saved.title, repo.items.value[0].title)
        assertEquals("UltraSecretPass!9876", repo.items.value[0].secret)
    }

    @Test
    fun lockVault_evictsDecryptedItemsFromState_andUnlockRestoresThem() {
        val store = InMemoryRecordStore()
        val engine = VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage())
        val repo = EncryptedVaultRepository(engine, store)

        repo.unlockVault()
        repo.saveItem(
            VaultItem(
                category = VaultCategory.NOTE,
                title = "Seed Phrase",
                secret = "alpha bravo charlie delta"
            )
        )
        assertEquals(1, repo.items.value.size)

        // Locking must immediately evict decrypted secrets from UI state
        repo.lockVault()
        assertFalse(repo.isUnlocked.value)
        assertTrue(repo.items.value.isEmpty())

        // Unlocking decrypts records cleanly again
        repo.unlockVault()
        assertTrue(repo.isUnlocked.value)
        assertEquals(1, repo.items.value.size)
        assertEquals("alpha bravo charlie delta", repo.items.value[0].secret)
    }

    @Test
    fun updateAndDeleteItem_persistCorrectly() {
        val store = InMemoryRecordStore()
        val engine = VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage())
        val repo = EncryptedVaultRepository(engine, store)
        repo.unlockVault()

        val created = repo.saveItem(
            VaultItem(
                category = VaultCategory.CARD,
                title = "Corporate Amex",
                secret = "378282246310005",
                secondarySecret = "1234"
            )
        )

        repo.saveItem(created.copy(title = "Updated Amex", secondarySecret = "9876"))
        assertEquals(1, repo.items.value.size)
        assertEquals("Updated Amex", repo.items.value[0].title)
        assertEquals("9876", repo.items.value[0].secondarySecret)

        assertTrue(repo.deleteItem(created.id))
        assertTrue(repo.items.value.isEmpty())
        assertEquals(0, store.count())
    }

    @Test
    fun updatingLoginPassword_automaticallyArchivesPasswordHistory() {
        val store = InMemoryRecordStore()
        val repo = EncryptedVaultRepository(VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage()), store)
        repo.unlockVault()

        val initial = repo.saveItem(
            VaultItem(category = VaultCategory.PASSWORD, title = "Gmail", secret = "OldPass#111")
        )
        assertTrue(initial.passwordHistory.isEmpty())

        val updated = repo.saveItem(initial.copy(secret = "NewPass#222"))
        assertEquals(1, updated.passwordHistory.size)
        assertEquals("OldPass#111", updated.passwordHistory[0].password)

        val updatedAgain = repo.saveItem(updated.copy(secret = "FinalPass#333"))
        assertEquals(2, updatedAgain.passwordHistory.size)
        assertEquals("NewPass#222", updatedAgain.passwordHistory[0].password)
        assertEquals("OldPass#111", updatedAgain.passwordHistory[1].password)
    }

    @Test
    fun favoritesAndSoftDeleteTrash_restoreAndAutoPurgeAfter30Days() {
        val store = InMemoryRecordStore()
        val repo = EncryptedVaultRepository(VaultCryptoEngine(FakeKeyWrapper(), InMemoryDekStorage()), store)
        val t0 = 1_700_000_000_000L
        repo.unlockVault(nowMs = t0)

        val apiKey = repo.saveItem(
            VaultItem(
                category = VaultCategory.API_KEY,
                title = "Stripe Prod",
                secret = "sk_live_test_123",
                tags = listOf("prod", "payments")
            ),
            nowMs = t0
        )
        val identity = repo.saveItem(
            VaultItem(category = VaultCategory.IDENTITY, title = "Passport", secret = "P9876543"),
            nowMs = t0 + 1000L
        )

        // Pin API key to Favorites -> should sort before newer Identity
        repo.toggleFavorite(apiKey.id)
        assertEquals(apiKey.id, repo.items.value.first().id)

        // Move Identity to Trash -> removed from active items, present in trashedItems
        assertTrue(repo.moveToTrash(identity.id, nowMs = t0 + 2000L))
        assertEquals(1, repo.items.value.size)
        assertEquals(1, repo.trashedItems.value.size)

        // Restore from Trash
        assertTrue(repo.restoreFromTrash(identity.id))
        assertEquals(2, repo.items.value.size)
        assertTrue(repo.trashedItems.value.isEmpty())

        // Trash again and simulate unlock 31 days later -> auto-purged!
        assertTrue(repo.moveToTrash(identity.id, nowMs = t0 + 3000L))
        repo.lockVault()
        repo.unlockVault(nowMs = t0 + EncryptedVaultRepository.TRASH_RETENTION_MS + 10_000L)
        assertEquals(1, repo.items.value.size)
        assertTrue(repo.trashedItems.value.isEmpty())

        // Emergency wipe destroys all stored rows and wrapped DEK
        val wiped = repo.wipeAllVaultData()
        assertEquals(1, wiped)
        assertEquals(0, store.count())
        assertFalse(repo.isUnlocked.value)
        assertTrue(repo.items.value.isEmpty())
    }
}
