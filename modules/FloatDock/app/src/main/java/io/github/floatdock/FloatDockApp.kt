package io.github.floatdock

import android.app.Application

/**
 * Application entry point for FloatDock (单手快捷轮盘).
 *
 * Registers the single process-wide [io.github.libxposed.service.XposedServiceHelper] listener
 * via [ServiceBridge.init] strictly inside [onCreate].
 */
class FloatDockApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ServiceBridge.init(this)
    }
}
