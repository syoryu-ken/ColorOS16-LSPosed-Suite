package io.github.aodcraft

import android.app.Application

/**
 * Application entry point for AodCraft.
 * Registers the single process-wide LSPosed API 102 XposedServiceHelper listener once at startup.
 */
class AodCraftApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ServiceBridge.initOnce(this)
    }
}
