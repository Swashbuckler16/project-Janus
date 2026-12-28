package com.atharva.securevault.lab

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.network.LabServer
import com.atharva.securevault.security.LabPinStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Lab flavor bridge: runs the embedded NanoHTTPD verification server on :8080,
 * seeds a default test PIN if unconfigured, and registers the Security Lab &
 * Compromise Report routes.
 */
private class ActiveLabBridge(
    context: Context,
    defenseManager: DefenseManager,
    private val pinStore: LabPinStore
) : LabBridge {

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val labServer = LabServer(context, 8080, defenseManager)

    override val isLabAvailable: Boolean = true

    override val compromiseSnapshot: StateFlow<CompromiseSnapshot?> = combine(
        labServer.vaultUnlocked,
        labServer.attempts,
        labServer.lastResponseTime
    ) { unlocked, attempts, responseMs ->
        if (unlocked) CompromiseSnapshot(attempts = attempts, responseTimeMs = responseMs) else null
    }.stateIn(bridgeScope, SharingStarted.Eagerly, null)

    override val lastSuccessfulAttempt: StateFlow<Int> = labServer.successfulAttempt

    override fun onAppStart() {
        // Seed default test PIN only in 'lab' flavor so benchmark scripts work out of the box.
        if (!pinStore.isConfigured()) {
            pinStore.savePin("1234", pinStore.getActiveAlgorithm(), persistPlaintextForLab = true)
        }
        runCatching { labServer.start() }
            .onFailure { it.printStackTrace() }
    }

    override fun onAppStop() {
        runCatching { labServer.stop() }
    }

    override fun clearLabSession() {
        labServer.resetAttempts()
    }

    override fun registerLabRoutes(
        navGraphBuilder: NavGraphBuilder,
        navController: NavHostController,
        onViewVaultAfterCompromise: () -> Unit,
        onLockVault: () -> Unit
    ) {
        navGraphBuilder.composable(LabRoutes.RESEARCH_GATE) {
            ResearchModeScreen(
                onBack = { navController.popBackStack() },
                onAuthenticated = {
                    navController.navigate(LabRoutes.SECURITY_LAB) {
                        popUpTo(LabRoutes.RESEARCH_GATE) { inclusive = true }
                    }
                }
            )
        }

        navGraphBuilder.composable(LabRoutes.SECURITY_LAB) {
            SecurityLabScreen(
                onBack = { navController.popBackStack() },
                labServer = labServer
            )
        }

        navGraphBuilder.composable(LabRoutes.COMPROMISE_REPORT) {
            val snapshot by compromiseSnapshot.collectAsState()
            val liveAttempts by labServer.attempts.collectAsState()
            val liveResponseTime by labServer.lastResponseTime.collectAsState()
            CompromiseReportScreen(
                attempts = snapshot?.attempts ?: liveAttempts,
                responseTime = snapshot?.responseTimeMs ?: liveResponseTime,
                onViewVault = onViewVaultAfterCompromise,
                onLock = onLockVault
            )
        }
    }
}

fun createFlavorLabBridge(
    context: Context,
    defenseManager: DefenseManager,
    pinStore: LabPinStore
): LabBridge = ActiveLabBridge(context, defenseManager, pinStore)
