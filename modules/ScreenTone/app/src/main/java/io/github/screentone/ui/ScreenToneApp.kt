package io.github.screentone.ui

import android.app.Application

/**
 * Application entry point. Registers LSPosed API 102 XposedServiceHelper listener exactly once.
 */
class ScreenToneApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ServiceBridge.init(this)
    }
}
