package io.github.autoclean.ui

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/**
 * Application entry point.
 *
 * Strictly invokes XposedServiceHelper.registerListener() ONCE in Application.onCreate()
 * and keeps a strong reference to the listener for the full process lifetime.
 */
class AutoCleanApp : Application() {

    companion object {
        @Volatile
        lateinit var instance: AutoCleanApp
            private set
    }

    lateinit var repository: AutoCleanRepository
        private set

    // Strong reference retained for the lifetime of the Application
    private val xposedServiceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            repository.onServiceBound(service)
        }

        override fun onServiceDied(service: XposedService) {
            repository.onServiceDied(service)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = AutoCleanRepository(applicationContext)

        runCatching {
            XposedServiceHelper.registerListener(xposedServiceListener)
        }
    }
}
