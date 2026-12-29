package io.github.volumepro.xposed

import android.os.Handler
import android.util.Log
import io.github.volumepro.model.VolumeMath
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max

/**
 * com.android.systemui hooks for VolumeDialogImpl and ColorOS OplusVolumeDialogImpl:
 *  1. Customizes volume panel auto-dismiss timeout (1000ms–6000ms, default 1800ms) with live reload.
 *  2. Preserves comfortable timeout while hovering or in expanded multi-slider panel mode.
 *  3. Suppresses SystemUI high-volume headphone safety warning dialog when bypass is enabled.
 */
internal class VolumeDialogHook(
    private val module: VolumeProModule,
    private val configStore: ConfigStore
) {
    companion object {
        private const val TAG = "VolumeDialogHook"
        private const val EXPANDED_MIN_TIMEOUT_MS = 4000
        private const val DEFAULT_DISMISS_MSG_WHAT = 2 // AOSP VolumeDialogImpl$H.DISMISS

        private val DIALOG_CANDIDATE_CLASSES = listOf(
            "com.android.systemui.volume.VolumeDialogImpl",
            "com.oplus.systemui.volume.OplusVolumeDialogImpl",
            "com.oplusos.systemui.volume.OplusVolumeDialogImpl",
            "com.android.systemui.volume.OplusVolumeDialogImpl",
            "com.oplus.systemui.volume.VolumeDialogImplExImpl",
            "com.oplus.systemui.volume.OplusVolumeDialogEx"
        )
    }

    private val timeoutComputedOnThread = ThreadLocal<Boolean>()
    private val hooksInstalled = AtomicInteger(0)

    fun install(classLoader: ClassLoader) {
        val hookedMethods = HashSet<String>()

        for (className in DIALOG_CANDIDATE_CLASSES) {
            val cls = ReflectionUtil.loadClassOrNull(classLoader, className) ?: continue
            logInfo("Discovered SystemUI volume dialog class: $className")

            // 1. Hook computeTimeoutH (and Oplus variants) declared on this class
            for (methodName in listOf("computeTimeoutH", "getDialogTimeout", "computeDialogTimeout")) {
                for (m in ReflectionUtil.findDeclaredMethodsByName(cls, methodName)) {
                    val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString(",") { it.name }})"
                    if (!hookedMethods.add(key)) continue

                    if (module.safeHook(m, "$className.$methodName") { chain ->
                            timeoutComputedOnThread.set(true)
                            val original = chain.proceed()
                            val cfg = configStore.config
                            if (!cfg.masterEnabled || !cfg.dialogTimeoutEnabled) {
                                return@safeHook original
                            }

                            val dialog = chain.thisObject
                            if (isHovering(dialog)) {
                                return@safeHook original
                            }

                            val configuredMs = VolumeMath.clampDialogTimeoutMs(cfg.dialogTimeoutMs)
                            val targetMs = if (isExpanded(dialog)) {
                                max(configuredMs, EXPANDED_MIN_TIMEOUT_MS)
                            } else {
                                configuredMs
                            }

                            when (original) {
                                is Long -> targetMs.toLong()
                                is Int -> targetMs
                                else -> original
                            }
                        }) {
                        hooksInstalled.incrementAndGet()
                    }
                }
            }

            // 2. Hook rescheduleTimeoutH as fallback if OplusVolumeDialogImpl bypasses computeTimeoutH
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "rescheduleTimeoutH")) {
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString(",") { it.name }})"
                if (!hookedMethods.add(key)) continue

                if (module.safeHook(m, "$className.rescheduleTimeoutH") { chain ->
                        timeoutComputedOnThread.set(false)
                        val res = chain.proceed()
                        val cfg = configStore.config
                        if (cfg.masterEnabled && cfg.dialogTimeoutEnabled && timeoutComputedOnThread.get() != true) {
                            runCatching {
                                applyFallbackHandlerTimeout(chain.thisObject, cfg.dialogTimeoutMs)
                            }
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }

            // 3. Suppress SystemUI SafetyWarningDialog when safe media volume bypass is enabled
            for (m in ReflectionUtil.findDeclaredMethodsByName(cls, "showSafetyWarningH")) {
                if (m.returnType != Void.TYPE) continue
                val key = "${m.declaringClass.name}#${m.name}(${m.parameterTypes.joinToString(",") { it.name }})"
                if (!hookedMethods.add(key)) continue

                if (module.safeHook(m, "$className.showSafetyWarningH") { chain ->
                        val cfg = configStore.config
                        if (cfg.masterEnabled && cfg.disableSafeVolume) {
                            logInfo("Suppressed SystemUI high-volume safety warning dialog")
                            return@safeHook null
                        }
                        chain.proceed()
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        logInfo("VolumeDialogHook installation complete (${hooksInstalled.get()} hooks installed)")
    }

    private fun applyFallbackHandlerTimeout(dialog: Any?, rawTimeoutMs: Int) {
        if (dialog == null || isHovering(dialog)) return
        val handler = ReflectionUtil.getFieldValue(dialog, "mHandler") as? Handler ?: return
        val dismissWhat = resolveDismissMessageWhat(handler)

        // Only override if the OEM dialog actually scheduled this exact dismiss message
        if (!handler.hasMessages(dismissWhat)) return

        val configuredMs = VolumeMath.clampDialogTimeoutMs(rawTimeoutMs)
        val targetMs = if (isExpanded(dialog)) {
            max(configuredMs, EXPANDED_MIN_TIMEOUT_MS)
        } else {
            configuredMs
        }
        handler.removeMessages(dismissWhat)
        handler.sendEmptyMessageDelayed(dismissWhat, targetMs.toLong())
    }

    private fun resolveDismissMessageWhat(handler: Handler): Int {
        val v = ReflectionUtil.getStaticFieldValue(handler.javaClass, "DISMISS")
        return (v as? Number)?.toInt() ?: DEFAULT_DISMISS_MSG_WHAT
    }

    private fun isHovering(dialog: Any?): Boolean =
        ReflectionUtil.getBooleanField(dialog, "mHovering", false)

    private fun isExpanded(dialog: Any?): Boolean =
        ReflectionUtil.getBooleanField(dialog, "mExpanded", false) ||
            ReflectionUtil.getBooleanField(dialog, "mIsExpanded", false)

    private fun logInfo(msg: String) {
        module.log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }
}
