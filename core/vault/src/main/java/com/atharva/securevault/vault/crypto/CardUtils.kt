package com.atharva.securevault.vault.crypto

enum class CardNetwork(val displayName: String) {
    VISA("Visa"),
    MASTERCARD("Mastercard"),
    AMEX("Amex"),
    DISCOVER("Discover"),
    RUPAY("RuPay"),
    UNKNOWN("Card")
}

/**
 * Pure-Kotlin payment card network detection and Mod-10 Luhn checksum validation.
 */
object CardUtils {

    fun digitsOnly(cardNumber: String): String = cardNumber.filter { it.isDigit() }

    fun detectNetwork(cardNumber: String): CardNetwork {
        val digits = digitsOnly(cardNumber)
        if (digits.length < 4) return CardNetwork.UNKNOWN

        val prefix2 = digits.take(2).toIntOrNull() ?: 0
        val prefix4 = digits.take(4).toIntOrNull() ?: 0

        return when {
            digits.startsWith("4") -> CardNetwork.VISA
            prefix2 in 51..55 || prefix4 in 2221..2720 -> CardNetwork.MASTERCARD
            prefix2 == 34 || prefix2 == 37 -> CardNetwork.AMEX
            // Check more-specific RuPay prefixes before generic Discover 65xx
            digits.startsWith("6521") || digits.startsWith("6522") ||
                prefix2 in 81..82 || digits.startsWith("508") || prefix4 in 6061..6089 -> CardNetwork.RUPAY
            digits.startsWith("6011") || digits.startsWith("65") || prefix4 in 6440..6499 -> CardNetwork.DISCOVER
            digits.startsWith("60") -> CardNetwork.RUPAY
            else -> CardNetwork.UNKNOWN
        }
    }

    /**
     * Validates a payment card number using the ISO/IEC 7812 Luhn (Mod-10) algorithm.
     */
    fun isValidLuhn(cardNumber: String): Boolean {
        val digits = digitsOnly(cardNumber)
        if (digits.length !in 13..19) return false

        var sum = 0
        var shouldDouble = false
        for (i in digits.lastIndex downTo 0) {
            var n = digits[i] - '0'
            if (shouldDouble) {
                n *= 2
                if (n > 9) n -= 9
            }
            sum += n
            shouldDouble = !shouldDouble
        }
        return sum % 10 == 0
    }

    fun formatMaskedSummary(cardNumber: String): String {
        val digits = digitsOnly(cardNumber)
        if (digits.length < 4) return "Encrypted card"
        val network = detectNetwork(digits).displayName
        return "$network •••• ${digits.takeLast(4)}"
    }
}
