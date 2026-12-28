package com.atharva.securevault.lab

import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import kotlinx.coroutines.flow.StateFlow

object LabRoutes {
    const val RESEARCH_GATE = "lab_research_gate"
    const val SECURITY_LAB = "lab_console"
    const val COMPROMISE_REPORT = "lab_compromise_report"
}

data class CompromiseSnapshot(
    val attempts: Int,
    val responseTimeMs: Long
)

/**
 * Build-flavor abstraction separating the adversarial benchmarking lab
 * (present only in the 'lab' flavor) from the offline production vault ('prod').
 */
interface LabBridge {
    val isLabAvailable: Boolean
    val compromiseSnapshot: StateFlow<CompromiseSnapshot?>
    val lastSuccessfulAttempt: StateFlow<Int>

    fun onAppStart() {}
    fun onAppStop() {}
    fun clearLabSession() {}

    fun registerLabRoutes(
        navGraphBuilder: NavGraphBuilder,
        navController: NavHostController,
        onViewVaultAfterCompromise: () -> Unit,
        onLockVault: () -> Unit
    ) {}
}
