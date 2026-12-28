package com.atharva.securevault.security

import android.content.Context
import com.atharva.securevault.security.crypto.HashAlgorithm
import com.atharva.securevault.security.storage.SecurePinStore

/**
 * High-level PIN configuration store backed by [SecurePinStore]
 * with hardware-backed AES-256-GCM encryption.
 */
class LabPinStore(context: Context) {

    private val secureStore = SecurePinStore(context)

    fun savePin(
        pin: String,
        algorithm: HashAlgorithm = HashAlgorithm.PBKDF2_HMAC_SHA256,
        persistPlaintextForLab: Boolean = false
    ) {
        secureStore.savePin(pin, algorithm, persistPlaintextForLab)
    }

    fun getActiveAlgorithm(): HashAlgorithm {
        return secureStore.getActiveAlgorithm()
    }

    fun isConfigured(): Boolean {
        return secureStore.isConfigured()
    }

    fun getConfiguredPin(): String? {
        return secureStore.getConfiguredPin()
    }

    fun isHardwareProtected(): Boolean {
        return secureStore.isHardwareProtected()
    }
}
