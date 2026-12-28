package com.atharva.securevault.vault.autofill

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutofillMatcherTest {

    private val items = listOf(
        VaultItem(
            id = "gh",
            category = VaultCategory.PASSWORD,
            title = "GitHub",
            username = "atharva",
            secret = "gh-pass",
            extraInfo = "https://github.com/login"
        ),
        VaultItem(
            id = "google",
            category = VaultCategory.PASSWORD,
            title = "Google Workspace",
            username = "atharva@google.com",
            secret = "goog-pass",
            extraInfo = "https://accounts.google.com"
        ),
        VaultItem(
            id = "trashed-gh",
            category = VaultCategory.PASSWORD,
            title = "GitHub Old",
            username = "old",
            secret = "old-pass",
            extraInfo = "https://github.com",
            deletedAtMs = 1_700_000_000_000L
        ),
        VaultItem(
            id = "note-gh",
            category = VaultCategory.NOTE,
            title = "GitHub Notes",
            secret = "not a login"
        )
    )

    @Test
    fun findMatchingLogins_matchesExactAndSubdomainWebDomains_ignoringTrashedAndNotes() {
        val ghMatches = AutofillMatcher.findMatchingLogins(items, webDomain = "www.github.com", packageName = "com.android.chrome")
        assertEquals(1, ghMatches.size)
        assertEquals("gh", ghMatches[0].id)

        val googleMatches = AutofillMatcher.findMatchingLogins(items, webDomain = "mail.google.com", packageName = "com.android.chrome")
        assertEquals(1, googleMatches.size)
        assertEquals("google", googleMatches[0].id)
    }

    @Test
    fun findMatchingLogins_matchesNativeAppPackageNames() {
        val matches = AutofillMatcher.findMatchingLogins(items, webDomain = null, packageName = "com.github.android")
        assertEquals(1, matches.size)
        assertEquals("gh", matches[0].id)
    }

    @Test
    fun findMatchingLogins_returnsEmptyWhenNoMatch() {
        val matches = AutofillMatcher.findMatchingLogins(items, webDomain = "stripe.com", packageName = "com.stripe.dashboard")
        assertTrue(matches.isEmpty())
    }
}
