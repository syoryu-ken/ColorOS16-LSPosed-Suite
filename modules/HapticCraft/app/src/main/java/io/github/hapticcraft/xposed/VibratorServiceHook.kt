package io.github.hapticcraft.xposed

import android.os.CombinedVibration
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.util.Log
import android.util.SparseArray
import io.github.hapticcraft.model.HapticConfig
import io.github.hapticcraft.model.HapticConfigPrefs
import io.github.hapticcraft.model.PrefKeys
import io.github.hapticcraft.model.TactileCurveMath
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Global Tactile Curve Engine running inside `system_server`.
 *
 * Defensively hooks:
 * 1. `com.android.server.vibrator.VibratorManagerService` (`vibrate*`, `performHapticFeedback*`)
 *    to reshape waveform/one-shot amplitudes & pulse crispness durations while observing usage & caller package.
 * 2. `com.android.server.vibrator.VibrationScaler` (`scale`, `getScaleFactor`, `getAdaptiveHapticsScale`)
 *    to smoothly scale predefined/primitive/OEM linear-motor effects without double-scaling.
 */
internal class VibratorServiceHook(
    private val xposed: XposedInterface,
    private val configStore: RemoteConfigStore
) {
    companion object {
        private const val TAG = "VibratorServiceHook"
        private const val CLASS_VMS = "com.android.server.vibrator.VibratorManagerService"
        private const val CLASS_SCALER = "com.android.server.vibrator.VibrationScaler"
        private const val CLASS_STEP_SEGMENT = "android.os.vibrator.StepSegment"
        private const val CLASS_PREBAKED_SEGMENT = "android.os.vibrator.PrebakedSegment"
        private const val CLASS_PRIMITIVE_SEGMENT = "android.os.vibrator.PrimitiveSegment"
        private const val LOG_SUMMARY_INTERVAL_MS = 60_000L
    }

    private data class CallContext(
        val opPkg: String?,
        val usage: Int,
        val bypassSelf: Boolean,
        val alreadyShapedInVibrate: Boolean
    )

    private val callContext = ThreadLocal<CallContext?>()
    private val inScalerMethod = ThreadLocal<Boolean>()
    private val shapedEffects: MutableSet<VibrationEffect> =
        Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

    private val hooksInstalled = AtomicInteger(0)
    private val shapedCount = AtomicLong(0L)
    private val lastTelemetryLogUptime = AtomicLong(0L)

    fun install(classLoader: ClassLoader) {
        configStore.ensureAttached()
        hookVibratorManagerService(classLoader)
        hookVibrationScaler(classLoader)
        xposed.log(
            Log.INFO,
            TAG,
            "VibratorServiceHook ready: installed=${hooksInstalled.get()} hooks in system_server"
        )
    }

    private fun hookVibratorManagerService(cl: ClassLoader) {
        val vmsClass = ReflectionUtil.loadClassOrNull(cl, CLASS_VMS)
        if (vmsClass == null) {
            xposed.log(Log.WARN, TAG, "Class not found: $CLASS_VMS")
            return
        }

        // Hook vibrate / vibrateWithPermissionCheck / vibrateInternal overloads carrying vibration effects
        val vibrateNames = listOf("vibrate", "vibrateWithPermissionCheck", "vibrateInternal")
        for (name in vibrateNames) {
            for (method in ReflectionUtil.findMethodsByName(vmsClass, name)) {
                val hasVibrationArg = method.parameterTypes.any { param ->
                    CombinedVibration::class.java.isAssignableFrom(param) ||
                        VibrationEffect::class.java.isAssignableFrom(param)
                }
                if (!hasVibrationArg) continue
                installVibrateHook(method, "VMS.$name")
            }
        }

        // Hook performHapticFeedback / performHapticFeedbackInternal
        val feedbackNames = listOf("performHapticFeedback", "performHapticFeedbackInternal")
        for (name in feedbackNames) {
            for (method in ReflectionUtil.findMethodsByName(vmsClass, name)) {
                installHapticFeedbackHook(method, "VMS.$name")
            }
        }
    }

    private fun installVibrateHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val args = chain.args.toTypedArray()
            val prevCtx = callContext.get()
            val opPkg = extractCallerPackage(args)
            val usage = extractUsage(args)
            val isSelf = opPkg == PrefKeys.MODULE_PACKAGE

            val cfg = configStore.current()
            val hasPreShapedMarker = args.any { isPreShapedMarker(it) }
            val shouldBypass = isSelf ||
                hasPreShapedMarker ||
                !cfg.masterEnabled ||
                (cfg.bypassAlarmRingtone && isAlarmOrRingtone(usage))

            var transformed = false
            if (!shouldBypass && (prevCtx == null || !prevCtx.alreadyShapedInVibrate)) {
                val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
                for (i in args.indices) {
                    when (val arg = args[i]) {
                        is CombinedVibration -> {
                            val reshaped = reshapeCombinedVibration(arg, cfg, nowMinute)
                            if (reshaped != null && reshaped !== arg) {
                                args[i] = reshaped
                                transformed = true
                            }
                        }
                        is VibrationEffect -> {
                            val reshaped = reshapeVibrationEffect(arg, cfg, nowMinute)
                            if (reshaped != null && reshaped !== arg) {
                                args[i] = reshaped
                                shapedEffects.add(reshaped)
                                transformed = true
                            }
                        }
                    }
                }
            }

            if (transformed) {
                recordShapedTelemetry(label, cfg)
            }

            callContext.set(
                CallContext(
                    opPkg = opPkg ?: prevCtx?.opPkg,
                    usage = if (usage != VibrationAttributes.USAGE_UNKNOWN) usage else (prevCtx?.usage ?: usage),
                    bypassSelf = isSelf || hasPreShapedMarker || (prevCtx?.bypassSelf == true),
                    alreadyShapedInVibrate = transformed || hasPreShapedMarker || (prevCtx?.alreadyShapedInVibrate == true)
                )
            )
            try {
                if (transformed) {
                    chain.proceed(args)
                } else {
                    chain.proceed()
                }
            } finally {
                if (prevCtx == null) {
                    callContext.remove()
                } else {
                    callContext.set(prevCtx)
                }
            }
        }
    }

    private fun installHapticFeedbackHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val args = chain.args.toTypedArray()
            val prevCtx = callContext.get()
            val opPkg = extractCallerPackage(args)
            val isSelf = opPkg == PrefKeys.MODULE_PACKAGE

            callContext.set(
                CallContext(
                    opPkg = opPkg ?: prevCtx?.opPkg,
                    usage = VibrationAttributes.USAGE_TOUCH,
                    bypassSelf = isSelf || (prevCtx?.bypassSelf == true),
                    alreadyShapedInVibrate = prevCtx?.alreadyShapedInVibrate == true
                )
            )
            try {
                chain.proceed()
            } finally {
                if (prevCtx == null) {
                    callContext.remove()
                } else {
                    callContext.set(prevCtx)
                }
            }
        }
    }

    private fun hookVibrationScaler(cl: ClassLoader) {
        val scalerClass = ReflectionUtil.loadClassOrNull(cl, CLASS_SCALER)
        if (scalerClass == null) {
            xposed.log(Log.WARN, TAG, "Class not found: $CLASS_SCALER")
            return
        }

        // Hook VibrationScaler.scale(...) overloads
        for (method in ReflectionUtil.findMethodsByName(scalerClass, "scale")) {
            val ret = method.returnType
            when {
                VibrationEffect::class.java.isAssignableFrom(ret) -> {
                    installScalerEffectHook(method, "VibrationScaler.scale(Effect)")
                }
                ret.name == CLASS_PRIMITIVE_SEGMENT -> {
                    installScalerPrimitiveHook(method, "VibrationScaler.scale(Primitive)")
                }
                ret.name == CLASS_PREBAKED_SEGMENT -> {
                    installScalerPrebakedHook(method, "VibrationScaler.scale(Prebaked)")
                }
            }
        }

        // Hook Android 15/16 float scale factor getters (no-ops while inside VibrationScaler.scale)
        for (name in listOf("getScaleFactor", "getAdaptiveHapticsScale")) {
            for (method in ReflectionUtil.findMethodsByName(scalerClass, name)) {
                if (method.returnType == Float::class.javaPrimitiveType ||
                    method.returnType == Float::class.javaObjectType
                ) {
                    installScaleFactorHook(method, "VibrationScaler.$name")
                }
            }
        }
    }

    private fun installScalerEffectHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val wasInScaler = inScalerMethod.get() == true
            inScalerMethod.set(true)
            val origResult = try {
                chain.proceed()
            } finally {
                if (!wasInScaler) inScalerMethod.remove()
            }

            val effect = origResult as? VibrationEffect ?: return@safeHook origResult
            val ctx = callContext.get()
            if (ctx?.bypassSelf == true || ctx?.alreadyShapedInVibrate == true || shapedEffects.contains(effect)) {
                return@safeHook effect
            }

            val cfg = configStore.current()
            if (!cfg.masterEnabled) return@safeHook effect

            val usage = extractUsageFromScalerArgs(chain.args, ctx?.usage ?: VibrationAttributes.USAGE_UNKNOWN)
            if (cfg.bypassAlarmRingtone && isAlarmOrRingtone(usage)) {
                return@safeHook effect
            }

            val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
            // First try exact StepSegment waveform reshaping (scales BOTH amplitude & duration)
            val reshaped = reshapeVibrationEffect(effect, cfg, nowMinute)
            if (reshaped != null && reshaped !== effect && method.returnType.isInstance(reshaped)) {
                shapedEffects.add(reshaped)
                recordShapedTelemetry(label, cfg)
                return@safeHook reshaped
            }

            // Fallback for Prebaked / Primitive / Ramp / OEM effects: use hidden VibrationEffect.scale(float)
            val mult = TactileCurveMath.scaleFloatAmplitude(1.0f, cfg, nowMinute)
            val scaledEffect = invokeEffectScale(effect, mult)
            if (scaledEffect != null && scaledEffect !== effect && method.returnType.isInstance(scaledEffect)) {
                shapedEffects.add(scaledEffect)
                recordShapedTelemetry("$label:floatScale", cfg)
                return@safeHook scaledEffect
            }
            effect
        }
    }

    private fun installScalerPrimitiveHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val wasInScaler = inScalerMethod.get() == true
            inScalerMethod.set(true)
            val origResult = try {
                chain.proceed()
            } finally {
                if (!wasInScaler) inScalerMethod.remove()
            }
            if (origResult == null || wasInScaler) return@safeHook origResult

            val ctx = callContext.get()
            if (ctx?.bypassSelf == true || ctx?.alreadyShapedInVibrate == true) {
                return@safeHook origResult
            }
            val cfg = configStore.current()
            if (!cfg.masterEnabled) return@safeHook origResult

            val usage = extractUsageFromScalerArgs(chain.args, ctx?.usage ?: VibrationAttributes.USAGE_UNKNOWN)
            if (cfg.bypassAlarmRingtone && isAlarmOrRingtone(usage)) {
                return@safeHook origResult
            }

            val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
            val mult = TactileCurveMath.scaleFloatAmplitude(1.0f, cfg, nowMinute)
            val scaleMethod = ReflectionUtil.findMethodExact(
                origResult.javaClass,
                "scale",
                Float::class.javaPrimitiveType!!
            )
            if (scaleMethod != null) {
                val scaled = runCatching { scaleMethod.invoke(origResult, mult) }.getOrNull()
                if (scaled != null && method.returnType.isInstance(scaled)) scaled else origResult
            } else {
                origResult
            }
        }
    }

    private fun installScalerPrebakedHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val wasInScaler = inScalerMethod.get() == true
            inScalerMethod.set(true)
            val origResult = try {
                chain.proceed()
            } finally {
                if (!wasInScaler) inScalerMethod.remove()
            }
            if (origResult == null || wasInScaler) return@safeHook origResult

            val ctx = callContext.get()
            if (ctx?.bypassSelf == true || ctx?.alreadyShapedInVibrate == true) {
                return@safeHook origResult
            }
            val cfg = configStore.current()
            if (!cfg.masterEnabled) return@safeHook origResult

            val usage = extractUsageFromScalerArgs(chain.args, ctx?.usage ?: VibrationAttributes.USAGE_UNKNOWN)
            if (cfg.bypassAlarmRingtone && isAlarmOrRingtone(usage)) {
                return@safeHook origResult
            }

            val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
            val mult = TactileCurveMath.effectiveAmplitudeMultiplier(cfg, nowMinute)
            // PrebakedSegment uses discrete strength levels (LIGHT=0, MEDIUM=1, STRONG=2) via applyEffectStrength
            val targetStrength = when {
                mult <= 0.65f -> 0 // EFFECT_STRENGTH_LIGHT
                mult >= 1.25f -> 2 // EFFECT_STRENGTH_STRONG
                else -> return@safeHook origResult
            }
            val applyMethod = ReflectionUtil.findMethodExact(
                origResult.javaClass,
                "applyEffectStrength",
                Int::class.javaPrimitiveType!!
            )
            if (applyMethod != null) {
                val updated = runCatching { applyMethod.invoke(origResult, targetStrength) }.getOrNull()
                if (updated != null && method.returnType.isInstance(updated)) updated else origResult
            } else {
                origResult
            }
        }
    }

    private fun installScaleFactorHook(method: Method, label: String) {
        safeHook(method, label) { chain ->
            val rawResult = chain.proceed()
            val orig = rawResult as? Float ?: return@safeHook rawResult
            if (inScalerMethod.get() == true) return@safeHook orig

            val ctx = callContext.get()
            if (ctx?.bypassSelf == true || ctx?.alreadyShapedInVibrate == true) {
                return@safeHook orig
            }
            val cfg = configStore.current()
            if (!cfg.masterEnabled) return@safeHook orig

            val usage = extractUsageFromScalerArgs(chain.args, ctx?.usage ?: VibrationAttributes.USAGE_UNKNOWN)
            if (cfg.bypassAlarmRingtone && isAlarmOrRingtone(usage)) {
                return@safeHook orig
            }

            val nowMinute = HapticConfigPrefs.currentMinuteOfDay()
            val scaled = TactileCurveMath.scaleFloatAmplitude(orig, cfg, nowMinute)
            recordShapedTelemetry(label, cfg)
            scaled
        }
    }

    /**
     * Reshapes a [CombinedVibration] (Mono or Stereo) by transforming underlying StepSegment waveforms.
     * Returns null if this CombinedVibration does not contain transformable StepSegment effects
     * (in which case VibrationScaler will handle amplitude scaling cleanly).
     */
    private fun reshapeCombinedVibration(
        combined: CombinedVibration,
        cfg: HapticConfig,
        nowMinute: Int
    ): CombinedVibration? {
        return runCatching {
            val clsName = combined.javaClass.name
            if (clsName.endsWith("\$Mono")) {
                val inner = ReflectionUtil.invokeZeroArg(combined, "getEffect") as? VibrationEffect
                    ?: return@runCatching null
                val reshaped = reshapeVibrationEffect(inner, cfg, nowMinute) ?: return@runCatching null
                shapedEffects.add(reshaped)
                return@runCatching CombinedVibration.createParallel(reshaped)
            }
            if (clsName.endsWith("\$Stereo")) {
                @Suppress("UNCHECKED_CAST")
                val effects = ReflectionUtil.invokeZeroArg(combined, "getEffects") as? SparseArray<VibrationEffect>
                    ?: (ReflectionUtil.getFieldValue(combined, "mEffects") as? SparseArray<VibrationEffect>)
                    ?: return@runCatching null
                if (effects.size() == 0) return@runCatching null
                var anyChanged = false
                val builder = CombinedVibration.startParallel()
                for (idx in 0 until effects.size()) {
                    val vibId = effects.keyAt(idx)
                    val eff = effects.valueAt(idx)
                    val reshaped = reshapeVibrationEffect(eff, cfg, nowMinute)
                    if (reshaped != null) {
                        shapedEffects.add(reshaped)
                        builder.addVibrator(vibId, reshaped)
                        anyChanged = true
                    } else {
                        builder.addVibrator(vibId, eff)
                    }
                }
                if (anyChanged) return@runCatching builder.combine()
            }
            null
        }.getOrNull()
    }

    /**
     * Transforms a `VibrationEffect$Composed` whose segments are standard zero-frequency `StepSegment`s
     * into a reshaped `VibrationEffect.createWaveform(...)` with curved 1..255 amplitudes and crispness durations.
     * Returns null for non-StepSegment effects (Prebaked / Primitive / Ramp / OEM proprietary effects)
     * so they safely fall through to `VibrationScaler`.
     */
    private fun reshapeVibrationEffect(
        effect: VibrationEffect,
        cfg: HapticConfig,
        nowMinute: Int
    ): VibrationEffect? {
        return runCatching {
            if (!effect.javaClass.name.endsWith("\$Composed")) return@runCatching null
            val segments = ReflectionUtil.invokeZeroArg(effect, "getSegments") as? List<*>
                ?: return@runCatching null
            if (segments.isEmpty()) return@runCatching null

            val repeatIndex = (ReflectionUtil.invokeZeroArg(effect, "getRepeatIndex") as? Int) ?: -1

            // Verify every segment is a plain StepSegment with default frequency (0f)
            val timings = LongArray(segments.size)
            val amplitudes = IntArray(segments.size)
            for (i in segments.indices) {
                val seg = segments[i] ?: return@runCatching null
                if (seg.javaClass.name != CLASS_STEP_SEGMENT) return@runCatching null
                val freq = (ReflectionUtil.invokeZeroArg(seg, "getFrequencyHz") as? Float) ?: 0f
                if (freq != 0f) return@runCatching null

                val dur = (ReflectionUtil.invokeZeroArg(seg, "getDuration") as? Long) ?: return@runCatching null
                val ampFloat = (ReflectionUtil.invokeZeroArg(seg, "getAmplitude") as? Float) ?: return@runCatching null

                timings[i] = dur.coerceAtLeast(0L)
                amplitudes[i] = when {
                    ampFloat < 0f -> TactileCurveMath.DEFAULT_AMPLITUDE_TOKEN
                    ampFloat == 0f -> TactileCurveMath.ZERO_AMPLITUDE
                    else -> (ampFloat * 255f).roundToInt().coerceIn(1, 255)
                }
            }

            val scaled = TactileCurveMath.scaleWaveform(timings, amplitudes, cfg, nowMinute)
            if (scaled.timings.isEmpty()) return@runCatching null

            val safeRepeat = if (repeatIndex in scaled.timings.indices) repeatIndex else -1
            VibrationEffect.createWaveform(scaled.timings, scaled.amplitudes, safeRepeat)
        }.getOrNull()
    }

    private fun invokeEffectScale(effect: VibrationEffect, factor: Float): VibrationEffect? {
        return runCatching {
            val scaleMethod = ReflectionUtil.findMethodExact(
                effect.javaClass,
                "scale",
                Float::class.javaPrimitiveType!!
            ) ?: return@runCatching null
            scaleMethod.invoke(effect, factor) as? VibrationEffect
        }.getOrNull()
    }

    private fun extractCallerPackage(args: Array<Any?>): String? {
        // In VibratorManagerService.vibrate / performHapticFeedback, the first String arg with a dot is opPkg
        for (arg in args) {
            if (arg is String && arg.contains('.')) {
                return arg
            }
        }
        return args.firstOrNull { it is String } as? String
    }

    private fun extractUsage(args: Array<Any?>): Int {
        for (arg in args) {
            if (arg is VibrationAttributes) {
                return arg.usage
            }
        }
        return VibrationAttributes.USAGE_UNKNOWN
    }

    private fun extractUsageFromScalerArgs(args: List<Any?>, fallbackUsage: Int): Int {
        for (arg in args) {
            if (arg is VibrationAttributes) return arg.usage
            if (arg is Int && arg >= 0) return arg
        }
        return fallbackUsage
    }

    /**
     * Detects the harmless 2ms (1ms + 1ms silent) signature header emitted by [EventHapticHook]
     * so SystemUI custom event waveforms that were already shaped by TactileCurveMath are never
     * double-scaled inside system_server.
     */
    private fun isPreShapedMarker(arg: Any?): Boolean {
        val effect = when (arg) {
            is VibrationEffect -> arg
            is CombinedVibration -> {
                if (arg.javaClass.name.endsWith("\$Mono")) {
                    ReflectionUtil.invokeZeroArg(arg, "getEffect") as? VibrationEffect
                } else {
                    null
                }
            }
            else -> null
        } ?: return false

        return runCatching {
            if (!effect.javaClass.name.endsWith("\$Composed")) return@runCatching false
            val segments = ReflectionUtil.invokeZeroArg(effect, "getSegments") as? List<*>
                ?: return@runCatching false
            if (segments.size < 3) return@runCatching false
            val s0 = segments[0] ?: return@runCatching false
            val s1 = segments[1] ?: return@runCatching false
            if (s0.javaClass.name != CLASS_STEP_SEGMENT || s1.javaClass.name != CLASS_STEP_SEGMENT) {
                return@runCatching false
            }
            val d0 = ReflectionUtil.invokeZeroArg(s0, "getDuration") as? Long
            val a0 = ReflectionUtil.invokeZeroArg(s0, "getAmplitude") as? Float
            val d1 = ReflectionUtil.invokeZeroArg(s1, "getDuration") as? Long
            val a1 = ReflectionUtil.invokeZeroArg(s1, "getAmplitude") as? Float
            d0 == 1L && a0 == 0f && d1 == 1L && a1 == 0f
        }.getOrDefault(false)
    }

    private fun isAlarmOrRingtone(usage: Int): Boolean {
        return usage == VibrationAttributes.USAGE_ALARM ||
            usage == VibrationAttributes.USAGE_RINGTONE ||
            usage == VibrationAttributes.USAGE_COMMUNICATION_REQUEST
    }

    private fun recordShapedTelemetry(source: String, cfg: HapticConfig) {
        val count = shapedCount.incrementAndGet()
        val now = SystemClock.uptimeMillis()
        val last = lastTelemetryLogUptime.get()
        if (count == 1L || (now - last >= LOG_SUMMARY_INTERVAL_MS && lastTelemetryLogUptime.compareAndSet(last, now))) {
            val quiet = TactileCurveMath.isQuietHoursActive(cfg, HapticConfigPrefs.currentMinuteOfDay())
            xposed.log(
                Log.INFO,
                TAG,
                "Tactile curve active: shaped=$count via $source (profile=${cfg.profile.id}, " +
                    "amp=${cfg.amplitudeScalePct}%, dur=${cfg.durationScalePct}%, quietNow=$quiet)"
            )
        }
    }

    private fun safeHook(
        method: Method,
        label: String,
        hooker: XposedInterface.Hooker
    ) {
        try {
            xposed.hook(method)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            hooksInstalled.incrementAndGet()
        } catch (t: Throwable) {
            xposed.log(Log.WARN, TAG, "Hook skipped for $label(${method.parameterTypes.size}): ${t.message}")
        }
    }
}
