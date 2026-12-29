package io.github.snapboost.ui

import android.app.Application
import io.github.snapboost.bridge.ServiceBridge

/**
 * Application entry point ensuring [ServiceBridge.init] invokes
 * `XposedServiceHelper.registerListener` exactly once per process lifecycle.
 */
class SnapBoostApp : Application() {

    override fun onCreate() {
        super.onCreate()
        ServiceBridge.init(this)
    }
}
