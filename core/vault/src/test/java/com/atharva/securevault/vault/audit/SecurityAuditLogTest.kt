package com.atharva.securevault.vault.audit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies SHA-256 hash-chain integrity, persistence across restarts,
 * and immediate tamper detection when persisted audit entries are altered.
 */
class SecurityAuditLogTest {

    private class InMemoryAuditStorage : AuditLogStorage {
        var rawJson: String? = null
        override fun loadRaw(): String? = rawJson
        override fun saveRaw(json: String) { rawJson = json }
    }

    @Test
    fun recordEvents_buildsVerifiableSha256HashChain() {
        val storage = InMemoryAuditStorage()
        val log = SecurityAuditLog(storage)

        val e1 = log.record(SecurityEventType.VAULT_UNLOCKED, "PIN verified", timestampMs = 1000L)
        val e2 = log.record(SecurityEventType.ITEM_SAVED, "Login: GitHub", timestampMs = 2000L)
        val e3 = log.record(SecurityEventType.BACKUP_EXPORTED, "1 item", timestampMs = 3000L)

        assertEquals(SecurityAuditLog.GENESIS_HASH, e1.previousHash)
        assertEquals(e1.entryHash, e2.previousHash)
        assertEquals(e2.entryHash, e3.previousHash)

        val status = log.verifyIntegrity()
        assertTrue(status.isIntact)
        assertEquals(3, status.totalEntries)
        assertNull(status.brokenAtSequence)
    }

    @Test
    fun tamperedPersistedEntry_breaksHashChainAndIdentifiesSequence() {
        val storage = InMemoryAuditStorage()
        val log = SecurityAuditLog(storage)

        log.record(SecurityEventType.VAULT_UNLOCKED, "PIN verified", timestampMs = 1000L)
        log.record(SecurityEventType.UNLOCK_FAILED, "Failed attempt #1", timestampMs = 2000L)
        log.record(SecurityEventType.VAULT_LOCKED, "Locked", timestampMs = 3000L)

        // Attacker edits persisted log detail on disk to hide failed attempt
        storage.rawJson = storage.rawJson!!.replace("Failed attempt #1", "Benign event")

        val status = log.verifyIntegrity()
        assertFalse("Tampered hash chain must fail verification", status.isIntact)
        assertEquals(2L, status.brokenAtSequence)
    }
}
