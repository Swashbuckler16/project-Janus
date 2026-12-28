package com.atharva.securevault.vault.backup

import com.atharva.securevault.vault.model.VaultCategory
import com.atharva.securevault.vault.model.VaultItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CsvCredentialImporterTest {

    @Test
    fun parseChromeCsv_importsLoginsAndSkipsDuplicates() {
        val chromeCsv = listOf(
            "name,url,username,password,note",
            """GitHub,https://github.com,atharva@example.com,"Pass,With,Commas",Work account""",
            "Google,https://accounts.google.com,atharva@gmail.com,\"Quoted\"\"Pass\"\"\",Personal",
            "EmptyRow,https://empty.com,,,"
        ).joinToString("\n")

        val existing = listOf(
            VaultItem(
                category = VaultCategory.PASSWORD,
                title = "GitHub",
                username = "atharva@example.com",
                secret = "Pass,With,Commas"
            )
        )

        val result = CsvCredentialImporter.parseCsv(chromeCsv, existing)
        assertEquals(1, result.items.size)
        assertEquals(1, result.skippedDuplicates)
        assertEquals(1, result.skippedInvalid)

        val google = result.items[0]
        assertEquals("Google", google.title)
        assertEquals("atharva@gmail.com", google.username)
        assertEquals("Quoted\"Pass\"", google.secret)
        assertTrue(google.extraInfo.contains("https://accounts.google.com"))
    }

    @Test
    fun parseBitwardenCsv_importsTotpFavoriteAndFolderTag() {
        val bitwardenCsv = """
            folder,favorite,type,name,notes,fields,reprompt,login_uri,login_username,login_password,login_totp
            Cloud Infra,1,login,AWS Prod,Root console,,0,https://console.aws.amazon.com,admin@corp.io,Str0ng#Pass99,otpauth://totp/AWS:admin?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ
        """.trimIndent()

        val result = CsvCredentialImporter.parseCsv(bitwardenCsv)
        assertEquals(1, result.items.size)

        val aws = result.items[0]
        assertEquals("AWS Prod", aws.title)
        assertTrue(aws.isFavorite)
        assertTrue(aws.secondarySecret.startsWith("otpauth://totp/"))
        assertTrue(aws.tags.contains("cloud-infra"))
    }
}
