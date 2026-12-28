package com.atharva.securevault

import android.app.Application
import androidx.lifecycle.ProcessLifecycleOwner
import com.atharva.securevault.di.AppContainer

class SecureVaultApplication : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(container.sessionManager)
        container.labBridge.onAppStart()
    }

    override fun onTerminate() {
        container.labBridge.onAppStop()
        super.onTerminate()
    }
}
