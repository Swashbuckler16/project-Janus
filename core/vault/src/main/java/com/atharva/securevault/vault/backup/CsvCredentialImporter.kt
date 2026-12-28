package com.atharva.securevault.vault.backup

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem

data class CsvImportResult(
    val items: List<VaultItem>,
    val skippedDuplicates: Int,
    val skippedInvalid: Int
)

/**
 * RFC 4180 compliant CSV credential importer supporting:
 * - Google Chrome / Edge / Brave exports (`name,url,username,password,note`)
 * - Bitwarden CSV exports (`folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp`)
 * - Generic password manager CSVs (`title,username,password,url,totp,notes`)
 */
object CsvCredentialImporter {

    fun parseCsv(csvContent: String, existingItems: List<VaultItem> = emptyList()): CsvImportResult {
        val cleaned = csvContent.removePrefix("\uFEFF")
        val rows = parseRfc4180Rows(cleaned)
        if (rows.size < 2) {
            return CsvImportResult(emptyList(), skippedDuplicates = 0, skippedInvalid = 0)
        }

        val headers = rows.first().map { it.trim().lowercase() }
        val titleIdx = findColumn(headers, "name", "title", "service", "site")
        val urlIdx = findColumn(headers, "login_uri", "url", "uri", "website")
        val userIdx = findColumn(headers, "login_username", "username", "email", "login")
        val passIdx = findColumn(headers, "login_password", "password", "secret")
        val totpIdx = findColumn(headers, "login_totp", "totp", "otp", "2fa")
        val noteIdx = findColumn(headers, "notes", "note", "comment")
        val favIdx = findColumn(headers, "favorite", "starred")
        val folderIdx = findColumn(headers, "folder", "tag", "tags")

        val existingKeys = existingItems
            .filter { !it.isTrashed && it.category == VaultCategory.PASSWORD }
            .map { duplicateKey(it.title, it.username, it.secret) }
            .toMutableSet()

        val imported = mutableListOf<VaultItem>()
        var skippedDuplicates = 0
        var skippedInvalid = 0

        for (i in 1 until rows.size) {
            val row = rows[i]
            if (row.all { it.isBlank() }) continue

            val rawTitle = cell(row, titleIdx)
            val url = cell(row, urlIdx)
            val username = cell(row, userIdx)
            val password = cell(row, passIdx)
            val totp = cell(row, totpIdx)
            val note = cell(row, noteIdx)
            val favorite = cell(row, favIdx).lowercase() in setOf("1", "true", "yes")
            val folder = cell(row, folderIdx)

            val resolvedTitle = rawTitle.ifBlank {
                url.removePrefix("https://").removePrefix("http://").substringBefore('/').trim()
            }

            if (resolvedTitle.isBlank() || (username.isBlank() && password.isBlank())) {
                skippedInvalid++
                continue
            }

            val dedupKey = duplicateKey(resolvedTitle, username, password)
            if (dedupKey in existingKeys) {
                skippedDuplicates++
                continue
            }
            existingKeys.add(dedupKey)

            val extra = listOf(url, note).filter { it.isNotBlank() }.joinToString(" • ")
            val tags = buildList {
                add("imported")
                if (folder.isNotBlank()) add(folder.lowercase().replace(" ", "-"))
            }

            imported.add(
                VaultItem(
                    category = VaultCategory.PASSWORD,
                    title = resolvedTitle,
                    username = username,
                    secret = password,
                    secondarySecret = totp,
                    extraInfo = extra,
                    isFavorite = favorite,
                    tags = tags
                )
            )
        }

        return CsvImportResult(
            items = imported,
            skippedDuplicates = skippedDuplicates,
            skippedInvalid = skippedInvalid
        )
    }

    private fun findColumn(headers: List<String>, vararg names: String): Int {
        for (name in names) {
            val idx = headers.indexOf(name)
            if (idx >= 0) return idx
        }
        return -1
    }

    private fun cell(row: List<String>, index: Int): String {
        return if (index in row.indices) row[index].trim() else ""
    }

    private fun duplicateKey(title: String, username: String, password: String): String {
        return "${title.trim().lowercase()}|${username.trim().lowercase()}|$password"
    }

    internal fun parseRfc4180Rows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }
}
