package com.atharva.securevault.vault.audit

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultSecurityAuditorTest {

    private val auditor = VaultSecurityAuditor()

    @Test
    fun strongUniquePasswordsWith2fa_score100WithZeroFindings() {
        val items = listOf(
            VaultItem(
                category = VaultCategory.PASSWORD,
                title = "GitHub",
                secret = "X9#kL2!mPq7@vR4w",
                secondarySecret = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"
            ),
            VaultItem(
                category = VaultCategory.PASSWORD,
                title = "AWS Root",
                secret = "N4\$tB8&zYc3*fH6j",
                secondarySecret = "JBSWY3DPEHPK3PXP"
            )
        )

        val report = auditor.analyze(items)
        assertEquals(100, report.score)
        assertEquals(0, report.weakPasswordCount)
        assertEquals(0, report.reusedPasswordCount)
        assertEquals(0, report.missing2faCount)
        assertTrue(report.findings.isEmpty())
    }

    @Test
    fun weakAndReusedPasswordsWithout2fa_reduceScoreAndEmitOrderedFindings() {
        val items = listOf(
            VaultItem(category = VaultCategory.PASSWORD, title = "Email", secret = "password123"),
            VaultItem(category = VaultCategory.PASSWORD, title = "Bank", secret = "password123"),
            VaultItem(category = VaultCategory.NOTE, title = "Ignored Note", secret = "short")
        )

        val report = auditor.analyze(items)
        assertEquals(2, report.totalPasswords)
        assertEquals(2, report.reusedPasswordCount)
        assertEquals(2, report.missing2faCount)
        assertTrue(report.weakPasswordCount >= 1)
        assertTrue("Score must drop significantly for weak reused passwords", report.score < 50)
        assertEquals(AuditSeverity.CRITICAL, report.findings.first().severity)
    }
}
