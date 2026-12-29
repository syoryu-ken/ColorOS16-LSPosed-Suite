package io.github.keyforge.ui

import android.app.Application

/**
 * Application entry point for KeyForge (物理按键大师).
 * Registers the single process-wide LSPosed API 102 [io.github.libxposed.service.XposedServiceHelper]
 * listener strictly inside [onCreate].
 */
class KeyForgeApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ServiceBridge.init(this)
    }
}
