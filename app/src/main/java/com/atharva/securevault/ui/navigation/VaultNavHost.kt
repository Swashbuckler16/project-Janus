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
import com.atharva.securevault.ui.authenticator.AuthenticatorScreen
import com.atharva.securevault.ui.lock.LockScreen
import com.atharva.securevault.ui.lock.LockViewModel
import com.atharva.securevault.ui.setup.PinSetupScreen
import com.atharva.securevault.ui.setup.PinSetupViewModel
import com.atharva.securevault.ui.vault.VaultHomeScreen
import com.atharva.securevault.ui.vault.VaultViewModel
import com.atharva.securevault.vault.audit.SecurityEventType

object VaultRoutes {
    const val ONBOARDING_SETUP = "onboarding_setup"
    const val CHANGE_PIN = "change_pin"
    const val LOCK = "lock"
    const val HOME = "home"
    const val AUTHENTICATOR = "authenticator"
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
        if (!isUnlocked && (currentRoute == VaultRoutes.HOME ||
                currentRoute == VaultRoutes.CHANGE_PIN ||
                currentRoute == VaultRoutes.AUTHENTICATOR)
        ) {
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

    fun unlockVaultAndNavigateHome(popUpToRoute: String? = null) {
        container.vaultRepository.unlockVault()
        container.sessionManager.unlock()
        navController.navigate(VaultRoutes.HOME) {
            if (popUpToRoute != null) {
                popUpTo(popUpToRoute) { inclusive = true }
            } else {
                popUpTo(0) { inclusive = true }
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
                    unlockVaultAndNavigateHome(VaultRoutes.ONBOARDING_SETUP)
                }
            )
        }

        composable(VaultRoutes.LOCK) {
            val lockViewModel: LockViewModel = viewModel(
                factory = LockViewModel.factory(
                    defenseManager = container.defenseManager,
                    pinAuthenticator = container.pinAuthenticator,
                    auditLog = container.auditLog,
                    isSelfDestructEnabled = { container.settingsStore.selfDestructEnabled.value },
                    onSelfDestructTriggered = { container.vaultRepository.wipeAllVaultData() }
                )
            )
            LockScreen(
                viewModel = lockViewModel,
                isLabAvailable = container.labBridge.isLabAvailable,
                biometricController = container.biometricController,
                onUnlocked = {
                    container.auditLog.record(SecurityEventType.VAULT_UNLOCKED, "PIN verified")
                    container.labBridge.clearLabSession()
                    unlockVaultAndNavigateHome(VaultRoutes.LOCK)
                },
                onBiometricUnlocked = {
                    container.defenseManager.recordAttemptResult(isSuccess = true)
                    container.auditLog.record(SecurityEventType.BIOMETRIC_UNLOCKED, "Hardware CryptoObject verified")
                    container.labBridge.clearLabSession()
                    unlockVaultAndNavigateHome(VaultRoutes.LOCK)
                },
                onOpenLab = {
                    if (container.labBridge.isLabAvailable) {
                        navController.navigate(LabRoutes.RESEARCH_GATE)
                    }
                }
            )
        }

        composable(VaultRoutes.HOME) {
            val vaultViewModel: VaultViewModel = viewModel(
                factory = VaultViewModel.factory(
                    repository = container.vaultRepository,
                    passwordGenerator = container.passwordGenerator,
                    totpGenerator = container.totpGenerator,
                    backupManager = container.backupManager,
                    securityAuditor = container.securityAuditor,
                    auditLog = container.auditLog,
                    clipboardManager = container.clipboardManager,
                    settingsStore = container.settingsStore,
                    sessionManager = container.sessionManager,
                    isHardwareBacked = container.pinStore.isHardwareProtected()
                )
            )
            VaultHomeScreen(
                viewModel = vaultViewModel,
                biometricController = container.biometricController,
                onOpenAuthenticator = {
                    navController.navigate(VaultRoutes.AUTHENTICATOR)
                },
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

        composable(VaultRoutes.AUTHENTICATOR) {
            val vaultViewModel: VaultViewModel = viewModel(
                factory = VaultViewModel.factory(
                    repository = container.vaultRepository,
                    passwordGenerator = container.passwordGenerator,
                    totpGenerator = container.totpGenerator,
                    backupManager = container.backupManager,
                    securityAuditor = container.securityAuditor,
                    auditLog = container.auditLog,
                    clipboardManager = container.clipboardManager,
                    settingsStore = container.settingsStore,
                    sessionManager = container.sessionManager,
                    isHardwareBacked = container.pinStore.isHardwareProtected()
                )
            )
            AuthenticatorScreen(
                viewModel = vaultViewModel,
                onBack = { navController.popBackStack() }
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
                unlockVaultAndNavigateHome()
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
