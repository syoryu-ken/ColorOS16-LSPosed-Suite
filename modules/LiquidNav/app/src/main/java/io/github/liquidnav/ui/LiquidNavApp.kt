package io.github.liquidnav.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class LiquidNavApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.init(this)
    }
}
