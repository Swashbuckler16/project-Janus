package com.atharva.securevault.di

import android.content.Context
import com.atharva.securevault.authentication.PinAuthenticator
import com.atharva.securevault.defense.DefenseManager
import com.atharva.securevault.lab.LabBridge
import com.atharva.securevault.lab.createFlavorLabBridge
import com.atharva.securevault.security.LabPinStore
import com.atharva.securevault.session.VaultSessionManager

/**
 * Application-scoped dependency container surviving configuration changes.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val defenseManager: DefenseManager = DefenseManager(appContext)
    val pinStore: LabPinStore = LabPinStore(appContext)
    val pinAuthenticator: PinAuthenticator = PinAuthenticator(appContext)
    val sessionManager: VaultSessionManager = VaultSessionManager()
    val labBridge: LabBridge = createFlavorLabBridge(
        context = appContext,
        defenseManager = defenseManager,
        pinStore = pinStore
    )
}
