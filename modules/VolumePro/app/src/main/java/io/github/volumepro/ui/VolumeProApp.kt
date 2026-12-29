package io.github.volumepro.ui

import android.app.Application
import io.github.libxposed.service.XposedService
import io.github.libxposed.service.XposedServiceHelper

/**
 * Application entry point for VolumePro (灵动音量大师).
 *
 * Registers the single process-wide [XposedServiceHelper.OnServiceListener] in [onCreate]
 * and retains a strong reference on this Application instance.
 */
class VolumeProApp : Application() {

    lateinit var repository: VolumeProRepository
        private set

    // Strong reference retained on Application instance
    private val serviceListener = object : XposedServiceHelper.OnServiceListener {
        override fun onServiceBind(service: XposedService) {
            repository.onServiceBound(service)
        }

        override fun onServiceDied(service: XposedService) {
            repository.onServiceDied(service)
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        repository = VolumeProRepository(this)
        XposedServiceHelper.registerListener(serviceListener)
    }

    companion object {
        @Volatile
        lateinit var instance: VolumeProApp
            private set
    }
}
