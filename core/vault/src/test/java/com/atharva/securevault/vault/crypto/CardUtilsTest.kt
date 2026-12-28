package com.atharva.securevault.vault.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CardUtilsTest {

    @Test
    fun detectNetwork_identifiesMajorCardSchemes() {
        assertEquals(CardNetwork.VISA, CardUtils.detectNetwork("4111 1111 1111 1111"))
        assertEquals(CardNetwork.MASTERCARD, CardUtils.detectNetwork("5500 0000 0000 0004"))
        assertEquals(CardNetwork.AMEX, CardUtils.detectNetwork("378282246310005"))
        assertEquals(CardNetwork.DISCOVER, CardUtils.detectNetwork("6011111111111117"))
        assertEquals(CardNetwork.RUPAY, CardUtils.detectNetwork("6521 1234 5678 9012"))
    }

    @Test
    fun isValidLuhn_validatesStandardTestVectorsAndRejectsCorruptedDigits() {
        assertTrue(CardUtils.isValidLuhn("4111 1111 1111 1111"))
        assertTrue(CardUtils.isValidLuhn("378282246310005"))
        assertTrue(CardUtils.isValidLuhn("6011111111111117"))
        assertFalse(CardUtils.isValidLuhn("4111 1111 1111 1112"))
        assertFalse(CardUtils.isValidLuhn("1234"))
    }

    @Test
    fun formatMaskedSummary_showsNetworkAndLastFourOnly() {
        assertEquals("Visa •••• 4242", CardUtils.formatMaskedSummary("4242 4242 4242 4242"))
    }
}
