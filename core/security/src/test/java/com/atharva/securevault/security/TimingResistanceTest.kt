package com.atharva.securevault.security

import com.atharva.securevault.security.crypto.CryptoService
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Validates cryptographic side-channel resistance both functionally and statistically
 * (Dudect-inspired interleaved timing comparison using Welch's t-test).
 */
class TimingResistanceTest {

    private lateinit var cryptoService: CryptoService

    @Before
    fun setUp() {
        cryptoService = CryptoService()
    }

    @Test
    fun constantTimeEquals_validatesAccurately() {
        val target = "CorrectMasterHashValue123456789".toByteArray()
        val candidateGood = "CorrectMasterHashValue123456789".toByteArray()
        val candidateBadFirstByte = "XorrectMasterHashValue123456789".toByteArray()
        val candidateBadLastByte = "CorrectMasterHashValue12345678X".toByteArray()

        assertTrue(cryptoService.constantTimeEquals(target, candidateGood))
        assertFalse(cryptoService.constantTimeEquals(target, candidateBadFirstByte))
        assertFalse(cryptoService.constantTimeEquals(target, candidateBadLastByte))
    }

    @Test
    fun vulnerableEarlyExit_detectsDifference() {
        val target = "CorrectMasterHashValue123456789".toByteArray()
        val candidateBad = "XorrectMasterHashValue123456789".toByteArray()

        assertFalse(cryptoService.vulnerableEarlyExitEquals(target, candidateBad))
    }

    @Test
    fun statisticalTiming_earlyExitLeaksSignificantlyMoreThanConstantTime() {
        // Use 8 KB buffers so early-exit (byte 0 mismatch) vs late-exit (byte 8191 mismatch)
        // creates an unmistakable, reproducible timing gap even on noisy CI VMs.
        val size = 8192
        val target = ByteArray(size) { 0x5A }
        val mismatchFirst = target.copyOf().apply { this[0] = 0x00 }
        val mismatchLast = target.copyOf().apply { this[size - 1] = 0x00 }

        // JIT warmup
        repeat(2000) {
            cryptoService.vulnerableEarlyExitEquals(target, mismatchFirst)
            cryptoService.vulnerableEarlyExitEquals(target, mismatchLast)
            cryptoService.constantTimeEquals(target, mismatchFirst)
            cryptoService.constantTimeEquals(target, mismatchLast)
        }

        val samples = 150
        val innerReps = 100
        val earlyFirst = DoubleArray(samples)
        val earlyLast = DoubleArray(samples)
        val constFirst = DoubleArray(samples)
        val constLast = DoubleArray(samples)

        // Interleaved measurements cancel CPU frequency scaling and GC jitter
        for (i in 0 until samples) {
            val t0 = System.nanoTime()
            repeat(innerReps) { cryptoService.vulnerableEarlyExitEquals(target, mismatchFirst) }
            earlyFirst[i] = (System.nanoTime() - t0).toDouble()

            val t1 = System.nanoTime()
            repeat(innerReps) { cryptoService.vulnerableEarlyExitEquals(target, mismatchLast) }
            earlyLast[i] = (System.nanoTime() - t1).toDouble()

            val t2 = System.nanoTime()
            repeat(innerReps) { cryptoService.constantTimeEquals(target, mismatchFirst) }
            constFirst[i] = (System.nanoTime() - t2).toDouble()

            val t3 = System.nanoTime()
            repeat(innerReps) { cryptoService.constantTimeEquals(target, mismatchLast) }
            constLast[i] = (System.nanoTime() - t3).toDouble()
        }

        val earlyRatio = earlyLast.average() / earlyFirst.average().coerceAtLeast(1.0)
        val earlyT = abs(welchT(earlyFirst, earlyLast))
        val constRatio = constLast.average() / constFirst.average().coerceAtLeast(1.0)

        assertTrue(
            "Early-exit comparison must exhibit a measurable timing leak (ratio=$earlyRatio, |t|=$earlyT)",
            earlyRatio > 2.0 && earlyT > 4.5
        )
        assertTrue(
            "Constant-time comparison must stay balanced across mismatch positions (ratio=$constRatio)",
            constRatio in 0.5..2.0
        )
    }

    private fun welchT(a: DoubleArray, b: DoubleArray): Double {
        val meanA = a.average()
        val meanB = b.average()
        val varA = a.sumOf { (it - meanA) * (it - meanA) } / (a.size - 1)
        val varB = b.sumOf { (it - meanB) * (it - meanB) } / (b.size - 1)
        val denom = sqrt(varA / a.size + varB / b.size)
        return if (denom == 0.0) 0.0 else (meanA - meanB) / denom
    }
}
