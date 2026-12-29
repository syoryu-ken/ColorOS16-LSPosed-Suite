package io.github.dualwall.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class DualWallApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.init(this)
    }
}
