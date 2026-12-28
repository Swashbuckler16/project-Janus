package com.atharva.securevault.vault.crypto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {

    private val generator = PasswordGenerator()

    @Test
    fun generate_respectsLengthAndAllSelectedCharacterClasses() {
        val password = generator.generate(
            PasswordConfig(
                length = 20,
                includeUppercase = true,
                includeLowercase = true,
                includeDigits = true,
                includeSymbols = true
            )
        )

        assertEquals(20, password.length)
        assertTrue(password.any { it.isUpperCase() })
        assertTrue(password.any { it.isLowerCase() })
        assertTrue(password.any { it.isDigit() })
        assertTrue(password.any { !it.isLetterOrDigit() })
    }

    @Test
    fun generate_producesDistinctPasswordsAndHighEntropy() {
        val p1 = generator.generate(PasswordConfig(length = 16))
        val p2 = generator.generate(PasswordConfig(length = 16))

        assertNotEquals(p1, p2)
        assertEquals(PasswordStrength.VERY_STRONG, generator.evaluateStrength(p1))
        assertTrue(generator.estimateEntropyBits(p1) >= 80.0)
    }

    @Test
    fun evaluateStrength_classifiesWeakPasswords() {
        assertEquals(PasswordStrength.WEAK, generator.evaluateStrength("1234"))
    }

    @Test
    fun generatePassphrase_producesDicewareFormatWithConfiguredWords() {
        val phrase1 = generator.generatePassphrase(wordCount = 4, separator = "-", capitalize = true, includeNumber = true)
        val phrase2 = generator.generatePassphrase(wordCount = 4, separator = "-", capitalize = true, includeNumber = true)

        val parts = phrase1.split("-")
        assertEquals(5, parts.size) // 4 words + 2-digit number
        assertTrue(parts.last().all { it.isDigit() })
        assertTrue(parts.first()[0].isUpperCase())
        assertNotEquals(phrase1, phrase2)
    }
}
