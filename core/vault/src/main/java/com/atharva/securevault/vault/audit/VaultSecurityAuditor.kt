package com.atharva.securevault.vault.audit

import com.atharva.securevault.vault.crypto.PasswordGenerator
import com.atharva.securevault.vault.crypto.PasswordStrength
import com.atharva.securevault.vault.crypto.TotpGenerator
import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import java.security.MessageDigest

enum class AuditSeverity {
    CRITICAL,
    WARNING,
    INFO
}

data class VaultAuditFinding(
    val item: VaultItem,
    val severity: AuditSeverity,
    val title: String,
    val detail: String
)

data class VaultSecurityReport(
    val score: Int,
    val totalPasswords: Int,
    val weakPasswordCount: Int,
    val reusedPasswordCount: Int,
    val missing2faCount: Int,
    val findings: List<VaultAuditFinding>
)

/**
 * Offline in-memory security posture analyzer for stored vault credentials.
 * Evaluates password entropy, detects password reuse via SHA-256 digests,
 * and identifies accounts missing 2FA/TOTP protection.
 */
class VaultSecurityAuditor(
    private val passwordGenerator: PasswordGenerator = PasswordGenerator(),
    private val totpGenerator: TotpGenerator = TotpGenerator()
) {
    fun analyze(items: List<VaultItem>): VaultSecurityReport {
        val passwords = items.filter { it.category == VaultCategory.PASSWORD && it.secret.isNotBlank() }
        if (passwords.isEmpty()) {
            return VaultSecurityReport(
                score = 100,
                totalPasswords = 0,
                weakPasswordCount = 0,
                reusedPasswordCount = 0,
                missing2faCount = 0,
                findings = emptyList()
            )
        }

        val findings = mutableListOf<VaultAuditFinding>()
        var weakCount = 0
        var missing2faCount = 0

        // Group passwords by SHA-256 digest to detect reuse without comparing raw lists pairwise
        val byDigest = passwords.groupBy { sha256Hex(it.secret) }
        val reusedIds = byDigest.values
            .filter { it.size > 1 }
            .flatten()
            .map { it.id }
            .toSet()

        for (item in passwords) {
            val strength = passwordGenerator.evaluateStrength(item.secret)
            val entropy = passwordGenerator.estimateEntropyBits(item.secret).toInt()

            if (strength == PasswordStrength.WEAK || strength == PasswordStrength.FAIR) {
                weakCount++
                findings.add(
                    VaultAuditFinding(
                        item = item,
                        severity = if (strength == PasswordStrength.WEAK) AuditSeverity.CRITICAL else AuditSeverity.WARNING,
                        title = "Weak password (${strength.label}, ~$entropy bits)",
                        detail = "Replace with a generated 16-character password."
                    )
                )
            }

            if (item.id in reusedIds) {
                findings.add(
                    VaultAuditFinding(
                        item = item,
                        severity = AuditSeverity.CRITICAL,
                        title = "Reused password across accounts",
                        detail = "Credential stuffing on one service exposes all matching logins."
                    )
                )
            }

            val has2fa = item.secondarySecret.isNotBlank() || totpGenerator.isValidBase32Secret(item.secondarySecret)
            if (!has2fa) {
                missing2faCount++
                findings.add(
                    VaultAuditFinding(
                        item = item,
                        severity = AuditSeverity.INFO,
                        title = "No 2FA / TOTP configured",
                        detail = "Add a Base32 authenticator secret or recovery code."
                    )
                )
            }
        }

        val reusedCount = reusedIds.size
        val total = passwords.size.toDouble()
        val weakPenalty = (weakCount / total) * 45.0
        val reusedPenalty = (reusedCount / total) * 40.0
        val no2faPenalty = (missing2faCount / total) * 15.0
        val score = (100.0 - weakPenalty - reusedPenalty - no2faPenalty).toInt().coerceIn(0, 100)

        val sortedFindings = findings.sortedBy { it.severity.ordinal }
        return VaultSecurityReport(
            score = score,
            totalPasswords = passwords.size,
            weakPasswordCount = weakCount,
            reusedPasswordCount = reusedCount,
            missing2faCount = missing2faCount,
            findings = sortedFindings
        )
    }

    private fun sha256Hex(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
