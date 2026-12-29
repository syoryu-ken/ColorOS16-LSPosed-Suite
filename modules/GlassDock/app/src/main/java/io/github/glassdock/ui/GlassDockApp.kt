package io.github.glassdock.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class GlassDockApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        ServiceBridge.init(this)
    }
}
