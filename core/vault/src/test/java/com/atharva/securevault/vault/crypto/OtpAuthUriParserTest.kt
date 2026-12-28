package com.atharva.securevault.vault.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OtpAuthUriParserTest {

    private val generator = TotpGenerator()

    @Test
    fun parse_standardTotpUri_extractsIssuerAccountSecretAndParams() {
        val uri = "otpauth://totp/GitHub:atharva%40example.com?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&issuer=GitHub&algorithm=SHA256&digits=8&period=30"
        val cfg = OtpAuthUriParser.parse(uri)

        assertNotNull(cfg)
        assertEquals("GitHub", cfg!!.issuer)
        assertEquals("atharva@example.com", cfg.account)
        assertEquals("GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ", cfg.secret)
        assertEquals("HmacSHA256", cfg.algorithm)
        assertEquals("SHA256", cfg.algorithmLabel)
        assertEquals(8, cfg.digits)
        assertEquals(30, cfg.periodSeconds)
    }

    @Test
    fun generateFromInput_matchesRfc6238VectorForOtpAuthUri() {
        val uri = "otpauth://totp/Test:user?secret=GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ&algorithm=SHA1&digits=6&period=30"
        assertTrue(generator.isValidTotpInput(uri))

        val code = generator.generateFromInput(uri, 59_000L)
        assertNotNull(code)
        assertEquals("287082", code!!.code)
        assertEquals("SHA1", code.algorithmLabel)
    }

    @Test
    fun parse_rejectsUnsupportedSchemesInvalidAlgorithmsAndBadSecrets() {
        assertNull(OtpAuthUriParser.parse("otpauth://hotp/Test?secret=GEZDGNBVGY3TQOJQ"))
        assertNull(OtpAuthUriParser.parse("https://example.com?secret=GEZDGNBVGY3TQOJQ"))
        assertNull(OtpAuthUriParser.parse("otpauth://totp/Test?secret=GEZDGNBVGY3TQOJQ&algorithm=MD5"))
        assertNull(OtpAuthUriParser.parse("otpauth://totp/Test?secret=GEZDGNBVGY3TQOJQ&digits=7"))
        assertNull(OtpAuthUriParser.parse("otpauth://totp/Test?secret=BAD!SECRET"))
        assertFalse(generator.isValidTotpInput("otpauth://totp/Test?secret=SHORT"))
    }
}
