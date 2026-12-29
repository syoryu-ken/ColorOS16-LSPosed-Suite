package io.github.edgeaura.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

/**
 * EdgeAura Application class.
 * Registers LSPosed API 102 XposedServiceHelper listener exactly once during process startup.
 */
class EdgeAuraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.init(this)
    }
}
