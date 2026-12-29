package io.github.quickflow.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class QuickFlowApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        // Register XposedServiceHelper listener strictly ONCE in Application.onCreate()
        ServiceBridge.init(this)
    }
}
