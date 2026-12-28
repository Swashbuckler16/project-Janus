package com.atharva.securevault.vault.backup

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * Verifies `.janusvault` zero-knowledge backup encryption, wrong-passphrase rejection,
 * header AAD tampering rejection, and KDF downgrade protection.
 */
class VaultBackupManagerTest {

    private val backupManager = VaultBackupManager(
        defaultIterations = 10_000, // Fast iteration count for unit tests; production uses 210,000
        base64Encode = { Base64.getEncoder().encodeToString(it) },
        base64Decode = { Base64.getDecoder().decode(it) }
    )

    private val sampleItems = listOf(
        VaultItem(
            id = "item-1",
            category = VaultCategory.PASSWORD,
            title = "GitHub",
            username = "atharva",
            secret = "Sup3rStr0ng!Pass",
            secondarySecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ",
            extraInfo = "https://github.com"
        ),
        VaultItem(
            id = "item-2",
            category = VaultCategory.NOTE,
            title = "SSH Recovery",
            secret = "private-recovery-key-body"
        )
    )

    @Test
    fun exportAndImport_roundtripsItemsWithZeroPlaintextInFile() {
        val exported = backupManager.exportEncryptedBackup(sampleItems, "CorrectHorseBatteryStaple")

        assertFalse(exported.contains("Sup3rStr0ng!Pass"))
        assertFalse(exported.contains("GitHub"))
        assertFalse(exported.contains("private-recovery-key-body"))

        val restored = backupManager.importEncryptedBackup(exported, "CorrectHorseBatteryStaple")
        assertEquals(2, restored.size)
        assertEquals("GitHub", restored[0].title)
        assertEquals("Sup3rStr0ng!Pass", restored[0].secret)
        assertEquals("private-recovery-key-body", restored[1].secret)
    }

    @Test
    fun import_withWrongPassphrase_throwsVaultBackupException() {
        val exported = backupManager.exportEncryptedBackup(sampleItems, "RightPassphrase123")

        try {
            backupManager.importEncryptedBackup(exported, "WrongPassphrase123")
            fail("Expected VaultBackupException for wrong passphrase")
        } catch (_: VaultBackupException) {
            // Expected
        }
    }

    @Test
    fun import_withTamperedHeaderIterationsAad_throwsVaultBackupException() {
        val exported = backupManager.exportEncryptedBackup(sampleItems, "StrongPassphrase!")
        val json = JSONObject(exported)
        // Tamper with header metadata (bound via GCM AAD)
        json.put("iterations", 10_001)

        try {
            backupManager.importEncryptedBackup(json.toString(), "StrongPassphrase!")
            fail("Expected VaultBackupException when header AAD is tampered")
        } catch (_: VaultBackupException) {
            // Expected
        }
    }

    @Test
    fun import_withDowngradedUnsafeIterations_isRejectedBeforeDecryption() {
        val exported = backupManager.exportEncryptedBackup(sampleItems, "StrongPassphrase!")
        val json = JSONObject(exported)
        json.put("iterations", 1)

        try {
            backupManager.importEncryptedBackup(json.toString(), "StrongPassphrase!")
            fail("Expected VaultBackupException for unsafe iteration count")
        } catch (_: VaultBackupException) {
            // Expected
        }
    }
}
