package com.atharva.securevault.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.atharva.securevault.di.AppContainer
import com.atharva.securevault.lab.LabRoutes
import com.atharva.securevault.ui.lock.LockScreen
import com.atharva.securevault.ui.lock.LockViewModel
import com.atharva.securevault.ui.setup.PinSetupScreen
import com.atharva.securevault.ui.setup.PinSetupViewModel
import com.atharva.securevault.ui.vault.VaultHomeScreen

object VaultRoutes {
    const val ONBOARDING_SETUP = "onboarding_setup"
    const val CHANGE_PIN = "change_pin"
    const val LOCK = "lock"
    const val HOME = "home"
}

@Composable
fun VaultNavHost(container: AppContainer) {
    val navController = rememberNavController()
    val isUnlocked by container.sessionManager.isUnlocked.collectAsState()
    val compromiseSnapshot by container.labBridge.compromiseSnapshot.collectAsState()

    val startDestination = remember {
        when {
            !container.pinStore.isConfigured() -> VaultRoutes.ONBOARDING_SETUP
            container.sessionManager.isUnlocked.value -> VaultRoutes.HOME
            else -> VaultRoutes.LOCK
        }
    }

    // Automatically return to lock screen when background auto-lock triggers
    LaunchedEffect(isUnlocked) {
        val currentRoute = navController.currentBackStackEntry?.destination?.route
        if (!isUnlocked && (currentRoute == VaultRoutes.HOME || currentRoute == VaultRoutes.CHANGE_PIN)) {
            navController.navigate(VaultRoutes.LOCK) {
                popUpTo(0) { inclusive = true }
            }
        }
    }

    // In 'lab' flavor, navigate to CompromiseReportScreen immediately on remote PIN discovery
    LaunchedEffect(compromiseSnapshot) {
        if (compromiseSnapshot != null && container.labBridge.isLabAvailable) {
            navController.navigate(LabRoutes.COMPROMISE_REPORT) {
                launchSingleTop = true
            }
        }
    }

    NavHost(
        navController = navController,
        startDestination = startDestination
    ) {
        composable(VaultRoutes.ONBOARDING_SETUP) {
            val setupViewModel: PinSetupViewModel = viewModel(
                factory = PinSetupViewModel.factory(container.pinStore)
            )
            PinSetupScreen(
                viewModel = setupViewModel,
                isChangeFlow = false,
                onCompleted = {
                    container.sessionManager.unlock()
                    navController.navigate(VaultRoutes.HOME) {
                        popUpTo(VaultRoutes.ONBOARDING_SETUP) { inclusive = true }
                    }
                }
            )
        }

        composable(VaultRoutes.LOCK) {
            val lockViewModel: LockViewModel = viewModel(
                factory = LockViewModel.factory(
                    defenseManager = container.defenseManager,
                    pinAuthenticator = container.pinAuthenticator
                )
            )
            LockScreen(
                viewModel = lockViewModel,
                isLabAvailable = container.labBridge.isLabAvailable,
                onUnlocked = {
                    container.labBridge.clearLabSession()
                    container.sessionManager.unlock()
                    navController.navigate(VaultRoutes.HOME) {
                        popUpTo(VaultRoutes.LOCK) { inclusive = true }
                    }
                },
                onOpenLab = {
                    if (container.labBridge.isLabAvailable) {
                        navController.navigate(LabRoutes.RESEARCH_GATE)
                    }
                }
            )
        }

        composable(VaultRoutes.HOME) {
            VaultHomeScreen(
                onChangePin = {
                    navController.navigate(VaultRoutes.CHANGE_PIN)
                },
                onLock = {
                    container.sessionManager.lock()
                    container.labBridge.clearLabSession()
                    navController.navigate(VaultRoutes.LOCK) {
                        popUpTo(0) { inclusive = true }
                    }
                }
            )
        }

        composable(VaultRoutes.CHANGE_PIN) {
            val setupViewModel: PinSetupViewModel = viewModel(
                factory = PinSetupViewModel.factory(container.pinStore)
            )
            PinSetupScreen(
                viewModel = setupViewModel,
                isChangeFlow = true,
                onBack = { navController.popBackStack() },
                onCompleted = {
                    container.labBridge.clearLabSession()
                    navController.popBackStack()
                }
            )
        }

        container.labBridge.registerLabRoutes(
            navGraphBuilder = this,
            navController = navController,
            onViewVaultAfterCompromise = {
                container.sessionManager.unlock()
                navController.navigate(VaultRoutes.HOME) {
                    popUpTo(0) { inclusive = true }
                }
            },
            onLockVault = {
                container.sessionManager.lock()
                container.labBridge.clearLabSession()
                navController.navigate(VaultRoutes.LOCK) {
                    popUpTo(0) { inclusive = true }
                }
            }
        )
    }
}
