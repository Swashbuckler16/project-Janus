package com.atharva.securevault.vault.crypto

import java.security.SecureRandom
import kotlin.math.log2

data class PasswordConfig(
    val length: Int = 16,
    val includeUppercase: Boolean = true,
    val includeLowercase: Boolean = true,
    val includeDigits: Boolean = true,
    val includeSymbols: Boolean = true
)

enum class PasswordStrength(val label: String) {
    WEAK("Weak"),
    FAIR("Fair"),
    STRONG("Strong"),
    VERY_STRONG("Very Strong")
}

/**
 * Cryptographically secure password generator backed by [SecureRandom]
 * with guaranteed character-class coverage and Fisher-Yates unbiased shuffling.
 */
class PasswordGenerator(
    private val secureRandom: SecureRandom = SecureRandom()
) {
    companion object {
        private const val UPPERCASE = "ABCDEFGHJKLMNPQRSTUVWXYZ"
        private const val LOWERCASE = "abcdefghijkmnopqrstuvwxyz"
        private const val DIGITS = "23456789"
        private const val SYMBOLS = "!@#$%^&*-_=+?"
    }

    fun generate(config: PasswordConfig = PasswordConfig()): String {
        val length = config.length.coerceIn(8, 64)
        val enabledPools = buildList {
            if (config.includeUppercase) add(UPPERCASE)
            if (config.includeLowercase) add(LOWERCASE)
            if (config.includeDigits) add(DIGITS)
            if (config.includeSymbols) add(SYMBOLS)
        }.ifEmpty { listOf(LOWERCASE, DIGITS) }

        val fullPool = enabledPools.joinToString("")
        val chars = CharArray(length)

        // Guarantee at least one character from each enabled class
        var index = 0
        for (pool in enabledPools) {
            if (index < length) {
                chars[index++] = pool[secureRandom.nextInt(pool.length)]
            }
        }

        // Fill remaining positions from the combined alphabet
        while (index < length) {
            chars[index++] = fullPool[secureRandom.nextInt(fullPool.length)]
        }

        // Unbiased Fisher-Yates shuffle
        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        return String(chars)
    }

    fun estimateEntropyBits(password: String): Double {
        if (password.isEmpty()) return 0.0
        var poolSize = 0
        if (password.any { it.isLowerCase() }) poolSize += 26
        if (password.any { it.isUpperCase() }) poolSize += 26
        if (password.any { it.isDigit() }) poolSize += 10
        if (password.any { !it.isLetterOrDigit() }) poolSize += 32
        if (poolSize == 0) return 0.0
        return password.length * log2(poolSize.toDouble())
    }

    fun evaluateStrength(password: String): PasswordStrength {
        val bits = estimateEntropyBits(password)
        return when {
            bits >= 80.0 -> PasswordStrength.VERY_STRONG
            bits >= 60.0 -> PasswordStrength.STRONG
            bits >= 40.0 -> PasswordStrength.FAIR
            else -> PasswordStrength.WEAK
        }
    }
}
