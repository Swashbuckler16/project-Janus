package com.atharva.securevault.vault.autofill

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import java.net.URI

/**
 * Pure-Kotlin credential matching engine for Android AutofillService.
 * Ranks saved Logins against target browser webDomain and/or Android packageName.
 */
object AutofillMatcher {

    private val genericPackageTokens = setOf(
        "com", "org", "net", "io", "co", "in", "app", "android", "mobile", "client", "www"
    )

    /**
     * Returns active [VaultCategory.PASSWORD] items ranked by relevance to [webDomain] / [packageName].
     */
    fun findMatchingLogins(
        items: List<VaultItem>,
        webDomain: String?,
        packageName: String?
    ): List<VaultItem> {
        val activeLogins = items.filter {
            !it.isTrashed && it.category == VaultCategory.PASSWORD &&
                (it.username.isNotBlank() || it.secret.isNotBlank())
        }
        if (activeLogins.isEmpty()) return emptyList()

        val targetHost = normalizeHost(webDomain)
        val targetBaseDomain = extractBaseDomain(targetHost)
        val packageTokens = extractPackageTokens(packageName)

        val scored = activeLogins.mapNotNull { item ->
            val score = scoreItem(item, targetHost, targetBaseDomain, packageTokens)
            if (score > 0) item to score else null
        }

        return scored
            .sortedWith(compareByDescending<Pair<VaultItem, Int>> { it.second }.thenByDescending { it.first.isFavorite })
            .map { it.first }
    }

    internal fun normalizeHost(raw: String?): String? {
        val text = raw?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val host = runCatching {
            val candidate = if ("://" in text) text else "https://$text"
            URI(candidate).host?.lowercase()
        }.getOrNull() ?: text.substringBefore('/').substringBefore(':')
        return host.removePrefix("www.").takeIf { it.isNotEmpty() }
    }

    internal fun extractBaseDomain(host: String?): String? {
        if (host.isNullOrBlank()) return null
        val parts = host.split('.').filter { it.isNotEmpty() }
        return if (parts.size >= 2) "${parts[parts.size - 2]}.${parts.last()}" else host
    }

    internal fun extractPackageTokens(packageName: String?): Set<String> {
        if (packageName.isNullOrBlank()) return emptySet()
        return packageName.lowercase()
            .split('.', '_', '-')
            .filter { it.length >= 3 && it !in genericPackageTokens }
            .toSet()
    }

    private fun scoreItem(
        item: VaultItem,
        targetHost: String?,
        targetBaseDomain: String?,
        packageTokens: Set<String>
    ): Int {
        var score = 0
        val titleLower = item.title.lowercase()
        val extraLower = item.extraInfo.lowercase()
        val itemHost = extractFirstHostFromText(item.extraInfo)
        val itemBaseDomain = extractBaseDomain(itemHost)

        if (targetHost != null) {
            if (itemHost == targetHost) score += 100
            else if (targetBaseDomain != null && itemBaseDomain == targetBaseDomain) score += 80
            else if (targetBaseDomain != null && (extraLower.contains(targetBaseDomain) || titleLower.contains(targetBaseDomain.substringBefore('.')))) {
                score += 60
            }
        }

        if (packageTokens.isNotEmpty()) {
            for (token in packageTokens) {
                if (itemHost != null && itemHost.contains(token)) score += 50
                else if (titleLower.contains(token) || extraLower.contains(token)) score += 40
            }
        }

        return score
    }

    private fun extractFirstHostFromText(text: String): String? {
        if (text.isBlank()) return null
        val tokens = text.split(' ', '\n', ',', ';')
        for (token in tokens) {
            val trimmed = token.trim()
            if (trimmed.contains('.') && !trimmed.contains('@')) {
                val host = normalizeHost(trimmed)
                if (host != null && host.contains('.')) return host
            }
        }
        return null
    }
}
