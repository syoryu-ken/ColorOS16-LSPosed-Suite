package io.github.glassdock.xposed

import android.util.Log
import io.github.libxposed.api.XposedInterface

/**
 * Dual-channel logger writing to both LSPosed XposedInterface.log and Android Logcat (tag "GlassDock"),
 * enabling instant diagnostics in both LSPosed Manager and the in-app Logcat viewer.
 */
internal object GlassLog {

    const val TAG = "GlassDock"

    @Volatile
    private var xposedRef: XposedInterface? = null

    fun attach(xposed: XposedInterface) {
        xposedRef = xposed
    }

    fun i(message: String) {
        runCatching { Log.i(TAG, message) }
        runCatching { xposedRef?.log(Log.INFO, TAG, message) }
    }

    fun d(message: String) {
        runCatching { Log.d(TAG, message) }
    }

    fun w(message: String, t: Throwable? = null) {
        runCatching {
            if (t != null) Log.w(TAG, message, t) else Log.w(TAG, message)
        }
        runCatching {
            if (t != null) {
                xposedRef?.log(Log.WARN, TAG, message, t)
            } else {
                xposedRef?.log(Log.WARN, TAG, message)
            }
        }
    }

    fun e(message: String, t: Throwable? = null) {
        runCatching {
            if (t != null) Log.e(TAG, message, t) else Log.e(TAG, message)
        }
        runCatching {
            if (t != null) {
                xposedRef?.log(Log.ERROR, TAG, message, t)
            } else {
                xposedRef?.log(Log.ERROR, TAG, message)
            }
        }
    }
}
