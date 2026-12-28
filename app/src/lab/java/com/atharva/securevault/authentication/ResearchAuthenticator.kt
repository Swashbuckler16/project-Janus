package com.atharva.securevault.authentication

/**
 * Research-only gatekeeper compiled EXCLUSIVELY into the 'lab' Gradle flavor
 * to calibrate automated attack experiments and unlock developer telemetry on test devices.
 *
 * LAB CREDENTIAL NOTICE:
 * The hardcoded PIN ("2468") is a deliberate, documented test-bench credential created
 * exclusively for automated attack harness calibration. It is completely omitted from
 * the 'prod' build variant.
 */
class ResearchAuthenticator {

    companion object {
        const val LAB_RESEARCH_PIN = "2468"
    }

    fun verify(pin: String): Boolean {
        return pin == LAB_RESEARCH_PIN
    }
}
