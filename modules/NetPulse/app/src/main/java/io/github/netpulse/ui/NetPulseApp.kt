package io.github.netpulse.ui

import android.app.Application
import com.google.android.material.color.DynamicColors
import io.github.netpulse.bridge.ServiceBridge

/**
 * Application entry point.
 *
 * Registers the single [io.github.libxposed.service.XposedServiceHelper] listener
 * in [onCreate] per LSPosed API 102 guidelines.
 */
class NetPulseApp : Application() {

    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.initOnce(this)
    }
}
