package io.github.lockzen.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class LockZenApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.init(this)
    }
}
