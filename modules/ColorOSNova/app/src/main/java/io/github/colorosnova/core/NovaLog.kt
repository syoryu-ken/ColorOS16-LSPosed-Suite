package io.github.colorosnova.core

import android.util.Log
import io.github.libxposed.api.XposedInterface

/**
 * Unified diagnostic logger for ColorOSNova.
 * Writes consistently under tag "ColorOSNova" with structured "[Subsystem]" prefixes
 * so the in-app Unified Log Center can filter cleanly across all 6 features.
 */
internal object NovaLog {

    const val TAG = NovaScopes.LOG_TAG

    @Volatile
    private var xposedInterface: XposedInterface? = null

    fun attach(xposed: XposedInterface) {
        xposedInterface = xposed
    }

    fun i(feature: String, message: String) {
        val line = "[$feature] $message"
        runCatching { xposedInterface?.log(Log.INFO, TAG, line) }
        runCatching { Log.i(TAG, line) }
    }

    fun w(feature: String, message: String) {
        val line = "[$feature] $message"
        runCatching { xposedInterface?.log(Log.WARN, TAG, line) }
        runCatching { Log.w(TAG, line) }
    }

    fun e(feature: String, message: String, tr: Throwable? = null) {
        val line = "[$feature] $message"
        if (tr != null) {
            runCatching { xposedInterface?.log(Log.ERROR, TAG, line, tr) }
            runCatching { Log.e(TAG, line, tr) }
        } else {
            runCatching { xposedInterface?.log(Log.ERROR, TAG, line) }
            runCatching { Log.e(TAG, line) }
        }
    }
}
