package com.atharva.securevault.vault.crypto

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.pow

data class TotpCode(
    val code: String,
    val remainingSeconds: Int,
    val periodSeconds: Int
)

/**
 * Pure-Kotlin RFC 6238 (TOTP) & RFC 4226 (HOTP) generator with RFC 4648 Base32 decoding.
 */
class TotpGenerator {

    companion object {
        const val DEFAULT_PERIOD_SECONDS = 30
        const val DEFAULT_DIGITS = 6
        private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    }

    /**
     * Checks whether [secret] looks like a valid Base32-encoded TOTP key (at least 16 Base32 chars / 80 bits).
     */
    fun isValidBase32Secret(secret: String): Boolean {
        val cleaned = normalizeSecret(secret)
        if (cleaned.length < 16) return false
        return cleaned.all { it in BASE32_ALPHABET }
    }

    /**
     * Generates a TOTP code for [base32Secret] at [timestampMs].
     * Returns null if [base32Secret] is not valid Base32.
     */
    fun generate(
        base32Secret: String,
        timestampMs: Long = System.currentTimeMillis(),
        periodSeconds: Int = DEFAULT_PERIOD_SECONDS,
        digits: Int = DEFAULT_DIGITS,
        hmacAlgorithm: String = "HmacSHA1"
    ): TotpCode? {
        val keyBytes = decodeBase32(base32Secret) ?: return null
        if (keyBytes.isEmpty()) return null

        val epochSeconds = timestampMs / 1000L
        val counter = epochSeconds / periodSeconds
        val code = generateHotp(keyBytes, counter, digits, hmacAlgorithm)
        keyBytes.fill(0)

        val elapsedInStep = (epochSeconds % periodSeconds).toInt()
        val remaining = periodSeconds - elapsedInStep
        return TotpCode(
            code = code,
            remainingSeconds = remaining,
            periodSeconds = periodSeconds
        )
    }

    /**
     * Generates an RFC 4226 HOTP code from raw key bytes and 64-bit [counter].
     */
    fun generateHotp(
        keyBytes: ByteArray,
        counter: Long,
        digits: Int = DEFAULT_DIGITS,
        hmacAlgorithm: String = "HmacSHA1"
    ): String {
        val counterBytes = ByteBuffer.allocate(8).putLong(counter).array()
        val mac = Mac.getInstance(hmacAlgorithm)
        mac.init(SecretKeySpec(keyBytes, hmacAlgorithm))
        val hash = mac.doFinal(counterBytes)

        val offset = hash[hash.lastIndex].toInt() and 0x0F
        val binary =
            ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)

        val modulo = 10.0.pow(digits).toInt()
        val otp = binary % modulo
        return otp.toString().padStart(digits, '0')
    }

    fun decodeBase32(input: String): ByteArray? {
        val cleaned = normalizeSecret(input)
        if (cleaned.isEmpty()) return null

        val output = ByteArray((cleaned.length * 5) / 8)
        var buffer = 0
        var bitsLeft = 0
        var outIndex = 0

        for (ch in cleaned) {
            val value = BASE32_ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                output[outIndex++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
                bitsLeft -= 8
            }
        }
        return output.copyOf(outIndex)
    }

    private fun normalizeSecret(secret: String): String {
        return secret
            .trim()
            .uppercase()
            .replace(" ", "")
            .replace("-", "")
            .trimEnd('=')
    }
}
