package com.atharva.securevault.defense

import android.os.SystemClock

/**
 * Abstraction over system clocks for monotonic tamper-resistant lockout tracking
 * and deterministic unit testing.
 */
interface DefenseClock {
    /**
     * Monotonic milliseconds since boot (immune to user wall-clock changes).
     */
    fun elapsedRealtimeMs(): Long

    /**
     * Wall-clock epoch milliseconds (used as a cross-reboot reference).
     */
    fun currentTimeMillis(): Long
}

class SystemDefenseClock : DefenseClock {
    override fun elapsedRealtimeMs(): Long = SystemClock.elapsedRealtime()
    override fun currentTimeMillis(): Long = System.currentTimeMillis()
}
