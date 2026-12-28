package com.atharva.securevault.lab

import android.content.Context
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.security.LabPinStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Production flavor bridge: strictly offline with zero HTTP daemon,
 * zero hardcoded lab credentials, and zero lab UI routes compiled in.
 */
private class NoOpLabBridge : LabBridge {
    override val isLabAvailable: Boolean = false
    override val compromiseSnapshot: StateFlow<CompromiseSnapshot?> = MutableStateFlow<CompromiseSnapshot?>(null).asStateFlow()
    override val lastSuccessfulAttempt: StateFlow<Int> = MutableStateFlow(0).asStateFlow()
}

fun createFlavorLabBridge(
    context: Context,
    defenseManager: DefenseManager,
    pinStore: LabPinStore
): LabBridge = NoOpLabBridge()
