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
 * Cryptographically secure password & Diceware-style passphrase generator backed by [SecureRandom]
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

        // Curated 128-word memorable Diceware-style dictionary (7 bits/word)
        private val WORDLIST = listOf(
            "amber", "anchor", "apex", "atlas", "aurora", "badge", "basalt", "beacon",
            "birch", "bison", "blaze", "boulder", "breeze", "bronze", "canyon", "carbon",
            "cedar", "cipher", "citadel", "cobalt", "comet", "compass", "copper", "coral",
            "crater", "crest", "crimson", "crystal", "cypress", "dagger", "delta", "drift",
            "dusk", "echo", "eclipse", "ember", "emerald", "enigma", "falcon", "fern",
            "fjord", "flint", "forest", "forge", "fossil", "frost", "galaxy", "garnet",
            "geyser", "glacier", "granite", "griffin", "harbor", "harvest", "hawk", "hazel",
            "helium", "horizon", "indigo", "iron", "island", "ivory", "jade", "jaguar",
            "jasper", "juniper", "kestrel", "keystone", "lagoon", "lantern", "laurel", "lotus",
            "lunar", "lynx", "magnet", "maple", "marble", "matrix", "meadow", "mercury",
            "meteor", "mirage", "monarch", "mosaic", "nebula", "nectar", "nickel", "nimbus",
            "nomad", "north", "nova", "oak", "oasis", "obsidian", "ochre", "onyx",
            "opal", "orbit", "orchid", "osprey", "otter", "oxide", "panther", "pebble",
            "phoenix", "pine", "pioneer", "planet", "plasma", "prism", "pulsar", "quartz",
            "quiver", "raven", "redwood", "reef", "ridge", "river", "ruby", "saffron",
            "sierra", "silver", "slate", "solar", "spruce", "summit", "timber", "zephyr"
        )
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

        var index = 0
        for (pool in enabledPools) {
            if (index < length) {
                chars[index++] = pool[secureRandom.nextInt(pool.length)]
            }
        }

        while (index < length) {
            chars[index++] = fullPool[secureRandom.nextInt(fullPool.length)]
        }

        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        return String(chars)
    }

    /**
     * Generates a memorable Diceware-style passphrase (e.g. `Amber-Falcon-Quartz-Orbit-42`).
     */
    fun generatePassphrase(
        wordCount: Int = 4,
        separator: String = "-",
        capitalize: Boolean = true,
        includeNumber: Boolean = true
    ): String {
        val count = wordCount.coerceIn(3, 8)
        val words = MutableList(count) {
            val w = WORDLIST[secureRandom.nextInt(WORDLIST.size)]
            if (capitalize) w.replaceFirstChar { it.uppercase() } else w
        }
        if (includeNumber) {
            words.add((10 + secureRandom.nextInt(90)).toString())
        }
        return words.joinToString(separator)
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
