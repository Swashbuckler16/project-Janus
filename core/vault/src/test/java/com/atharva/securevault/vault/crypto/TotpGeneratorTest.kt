package com.atharva.securevault.vault.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Validates RFC 6238 (TOTP) & RFC 4226 (HOTP) against official IETF Appendix B test vectors.
 */
class TotpGeneratorTest {

    private val generator = TotpGenerator()

    // Base32("12345678901234567890")
    private val rfcTestSecretBase32 = "GEZDGNBVGY3TQOJQGEZDGNBVGY3TQOJQ"

    @Test
    fun rfc6238_officialSha1Vectors_8digits() {
        assertEquals("94287082", generator.generate(rfcTestSecretBase32, 59_000L, digits = 8)?.code)
        assertEquals("07081804", generator.generate(rfcTestSecretBase32, 1_111_111_109_000L, digits = 8)?.code)
        assertEquals("89005924", generator.generate(rfcTestSecretBase32, 1_234_567_890_000L, digits = 8)?.code)
        assertEquals("69279037", generator.generate(rfcTestSecretBase32, 2_000_000_000_000L, digits = 8)?.code)
    }

    @Test
    fun rfc6238_6digitCodesAndRemainingWindowCalculation() {
        val result = generator.generate(rfcTestSecretBase32, 59_000L, digits = 6)
        assertNotNull(result)
        assertEquals("287082", result!!.code)
        assertEquals(1, result.remainingSeconds)
        assertEquals(30, result.periodSeconds)
    }

    @Test
    fun secretValidation_handlesSpacesDashesAndRejectsInvalidStrings() {
        assertTrue(generator.isValidBase32Secret("JBSW Y3DP EHPK 3PXP"))
        assertTrue(generator.isValidBase32Secret("jbsw-y3dp-ehpk-3pxp"))
        assertFalse(generator.isValidBase32Secret("SHORT"))
        assertFalse(generator.isValidBase32Secret("NOT_VALID_BASE32_0189!"))
        assertNull(generator.generate("INVALID_0189!"))
    }
}
