package com.atharva.securevault.vault.crypto

import java.net.URLDecoder

data class OtpAuthConfig(
    val secret: String,
    val issuer: String = "",
    val account: String = "",
    val algorithm: String = "HmacSHA1",
    val algorithmLabel: String = "SHA1",
    val digits: Int = TotpGenerator.DEFAULT_DIGITS,
    val periodSeconds: Int = TotpGenerator.DEFAULT_PERIOD_SECONDS
)

/**
 * Pure-Kotlin parser for standard `otpauth://totp/...` provisioning URIs
 * (Google Authenticator / Key URI Format). Supports SHA1, SHA256, SHA512, 6 or 8 digits,
 * and custom period intervals.
 */
object OtpAuthUriParser {

    private val totpHelper = TotpGenerator()

    fun isOtpAuthUri(input: String): Boolean {
        return input.trim().startsWith("otpauth://totp/", ignoreCase = true)
    }

    /**
     * Parses an `otpauth://totp/<label>?secret=...&issuer=...&algorithm=...&digits=...&period=...` URI.
     * Returns null if malformed or if the secret is not valid Base32.
     */
    fun parse(uriText: String): OtpAuthConfig? {
        val trimmed = uriText.trim()
        if (!isOtpAuthUri(trimmed)) return null

        val afterScheme = trimmed.substring("otpauth://totp/".length)
        val queryIndex = afterScheme.indexOf('?')
        if (queryIndex < 0) return null

        val rawLabel = urlDecode(afterScheme.substring(0, queryIndex)).trim('/')
        val rawQuery = afterScheme.substring(queryIndex + 1)

        val params = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            if (pair.isEmpty()) continue
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = urlDecode(pair.substring(0, eqIdx)).lowercase()
            val value = urlDecode(pair.substring(eqIdx + 1))
            params[key] = value
        }

        val secret = params["secret"]?.trim().orEmpty()
        if (!totpHelper.isValidBase32Secret(secret)) return null

        val colonIndex = rawLabel.indexOf(':')
        val labelIssuer = if (colonIndex >= 0) rawLabel.substring(0, colonIndex).trim() else ""
        val labelAccount = if (colonIndex >= 0) rawLabel.substring(colonIndex + 1).trim() else rawLabel.trim()
        val issuer = params["issuer"]?.trim().orEmpty().ifEmpty { labelIssuer }

        val algoRaw = params["algorithm"]?.trim()?.uppercase() ?: "SHA1"
        val (hmacAlgo, algoLabel) = when (algoRaw) {
            "SHA1", "HMACSHA1" -> "HmacSHA1" to "SHA1"
            "SHA256", "HMACSHA256" -> "HmacSHA256" to "SHA256"
            "SHA512", "HMACSHA512" -> "HmacSHA512" to "SHA512"
            else -> return null
        }

        val digits = params["digits"]?.toIntOrNull() ?: TotpGenerator.DEFAULT_DIGITS
        if (digits != 6 && digits != 8) return null

        val period = params["period"]?.toIntOrNull() ?: TotpGenerator.DEFAULT_PERIOD_SECONDS
        if (period !in 10..300) return null

        return OtpAuthConfig(
            secret = secret,
            issuer = issuer,
            account = labelAccount,
            algorithm = hmacAlgo,
            algorithmLabel = algoLabel,
            digits = digits,
            periodSeconds = period
        )
    }

    private fun urlDecode(value: String): String {
        return runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
    }
}
