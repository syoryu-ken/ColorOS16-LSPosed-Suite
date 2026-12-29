package io.github.colorosnova.ui

import android.app.Application
import com.google.android.material.color.DynamicColors

class ColorOSNovaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        NovaServiceBridge.init(this)
    }
}
