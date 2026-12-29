package io.github.volumepro.xposed

import android.content.Context
import android.media.AudioManager
import android.util.Log
import android.util.SparseIntArray
import io.github.libxposed.api.XposedInterface
import io.github.volumepro.model.VolumeMath
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicInteger

/**
 * system_server hooks for com.android.server.audio.AudioService (and Android 14–16 SoundDoseHelper):
 *  1. Expands STREAM_MUSIC fine volume steps to user-selected 15 / 30 / 45 / 60 (default 30).
 *  2. Optionally forces hardware volume keys to adjust STREAM_MUSIC by default unless in call / ring / alarm.
 *  3. Optionally bypasses the high-volume headphone safety warning and forced volume attenuation.
 */
internal class AudioServiceHook(
    private val module: VolumeProModule,
    private val configStore: ConfigStore,
    private val onContextCaptured: (Context) -> Unit,
    private val onManualVolumeKey: () -> Unit
) {
    companion object {
        private const val TAG = "AudioServiceHook"
        private const val CLASS_AUDIO_SERVICE = "com.android.server.audio.AudioService"
        private const val CLASS_VOLUME_STREAM_STATE = "com.android.server.audio.AudioService\$VolumeStreamState"
        private const val CLASS_SOUND_DOSE_HELPER = "com.android.server.audio.SoundDoseHelper"
        private const val CLASS_AUDIO_SYSTEM = "android.media.AudioSystem"

        private const val STREAM_VOICE_CALL = AudioManager.STREAM_VOICE_CALL // 0
        private const val STREAM_SYSTEM = AudioManager.STREAM_SYSTEM         // 1
        private const val STREAM_RING = AudioManager.STREAM_RING             // 2
        private const val STREAM_MUSIC = AudioManager.STREAM_MUSIC           // 3
        private const val STREAM_ALARM = AudioManager.STREAM_ALARM           // 4
        private const val STREAM_NOTIFICATION = AudioManager.STREAM_NOTIFICATION // 5
        private const val STREAM_BLUETOOTH_SCO = 6
        private const val STREAM_ASSISTANT = 11

        // AudioManager modes where volume keys must remain bound to call/ring/communication
        private const val MODE_RINGTONE = AudioManager.MODE_RINGTONE // 1
        private const val MODE_IN_CALL = AudioManager.MODE_IN_CALL   // 2
        private const val MODE_IN_COMMUNICATION = AudioManager.MODE_IN_COMMUNICATION // 3
        private const val MODE_CALL_SCREENING = 4
        private const val MODE_CALL_REDIRECT = 5
        private const val MODE_COMMUNICATION_REDIRECT = 6

        // AOSP SAFE_MEDIA_VOLUME_INACTIVE = 2 (also SAFE_MEDIA_VOLUME_DISABLED = 1)
        private const val SAFE_MEDIA_VOLUME_DISABLED = 1
        private const val SAFE_MEDIA_VOLUME_INACTIVE = 2
    }

    @Volatile
    private var audioServiceClass: Class<*>? = null

    @Volatile
    private var audioServiceInstance: Any? = null

    @Volatile
    private var soundDoseHelperInstance: Any? = null

    @Volatile
    private var originalStockMusicMaxSteps: Int = 15

    private val isStreamActiveMethod: Method? by lazy {
        runCatching {
            val cls = Class.forName(CLASS_AUDIO_SYSTEM)
            ReflectionUtil.findMethodExact(
                cls,
                "isStreamActive",
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            )
        }.getOrNull()
    }

    private val hooksInstalled = AtomicInteger(0)

    fun install(classLoader: ClassLoader) {
        configStore.addObserver { oldCfg, newCfg, key ->
            val stepsChanged = (oldCfg.mediaSteps != newCfg.mediaSteps) ||
                (oldCfg.masterEnabled != newCfg.masterEnabled)
            if (stepsChanged) {
                val targetSteps = effectiveTargetSteps()
                applyMaxStreamVolumeArray(targetSteps)
                audioServiceInstance?.let { syncStreamStateMaxSteps(it, targetSteps) }
            }
            if (oldCfg.disableSafeVolume != newCfg.disableSafeVolume ||
                oldCfg.masterEnabled != newCfg.masterEnabled
            ) {
                if (newCfg.masterEnabled && newCfg.disableSafeVolume) {
                    applySafeMediaStateDisabled()
                }
            }
            if (key != null) {
                logInfo("Live config synced to AudioServiceHook (targetSteps=${effectiveTargetSteps()})")
            }
        }

        val audioCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_AUDIO_SERVICE)
        if (audioCls == null) {
            logWarn("Class not found: $CLASS_AUDIO_SERVICE")
            return
        }
        audioServiceClass = audioCls

        // Capture stock MAX_STREAM_VOLUME[STREAM_MUSIC] before modifying
        captureStockMaxSteps(audioCls)

        // 1. Hook AudioService constructors (before + after)
        for (ctor in ReflectionUtil.findConstructors(audioCls)) {
            if (module.safeHook(ctor, "AudioService.<init>") { chain ->
                    configStore.ensureAttached()
                    applyMaxStreamVolumeArray(effectiveTargetSteps())
                    val res = chain.proceed()
                    runCatching {
                        val instance = chain.thisObject ?: return@runCatching
                        audioServiceInstance = instance
                        val ctx = chain.args.firstOrNull { it is Context } as? Context
                            ?: (ReflectionUtil.getFieldValue(instance, "mContext") as? Context)
                        if (ctx != null) onContextCaptured(ctx)

                        val target = effectiveTargetSteps()
                        applyMaxStreamVolumeArray(target)
                        syncStreamStateMaxSteps(instance, target)
                        if (configStore.config.masterEnabled && configStore.config.disableSafeVolume) {
                            applySafeMediaStateDisabled()
                        }
                        logInfo("AudioService initialized; STREAM_MUSIC maxSteps=$target")
                    }
                    res
                }) {
                hooksInstalled.incrementAndGet()
            }
        }

        // 2. Hook VolumeStreamState constructors so mIndexMax is born with targetSteps * 10
        val vssCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_VOLUME_STREAM_STATE)
        if (vssCls != null) {
            for (ctor in ReflectionUtil.findConstructors(vssCls)) {
                if (module.safeHook(ctor, "VolumeStreamState.<init>") { chain ->
                        configStore.ensureAttached()
                        applyMaxStreamVolumeArray(effectiveTargetSteps())
                        val res = chain.proceed()
                        runCatching {
                            val state = chain.thisObject ?: return@runCatching
                            val streamType = ReflectionUtil.getIntField(state, "mStreamType", -1)
                            if (streamType == STREAM_MUSIC) {
                                val target = effectiveTargetSteps()
                                updateSingleVolumeStreamState(state, target)
                            }
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 3. Hook createStreamStates / readPersistedSettings to guard against OEM resets
        for (methodName in listOf("createStreamStates", "readPersistedSettings")) {
            for (m in ReflectionUtil.findMethodsByName(audioCls, methodName)) {
                if (module.safeHook(m, "AudioService.$methodName") { chain ->
                        configStore.ensureAttached()
                        val target = effectiveTargetSteps()
                        applyMaxStreamVolumeArray(target)
                        val res = chain.proceed()
                        runCatching {
                            val inst = chain.thisObject ?: return@runCatching
                            audioServiceInstance = inst
                            applyMaxStreamVolumeArray(target)
                            syncStreamStateMaxSteps(inst, target)
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 4. Hook getStreamMaxVolume(int streamType)
        for (m in ReflectionUtil.findMethodsByName(audioCls, "getStreamMaxVolume")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                if (module.safeHook(m, "AudioService.getStreamMaxVolume") { chain ->
                        val original = chain.proceed()
                        val cfg = configStore.config
                        if (!cfg.masterEnabled) return@safeHook original
                        val streamType = (chain.getArg(0) as? Int) ?: return@safeHook original
                        if (streamType == STREAM_MUSIC) {
                            val target = VolumeMath.sanitizeSteps(cfg.mediaSteps)
                            val origInt = (original as? Int) ?: -1
                            if (origInt != target) {
                                runCatching {
                                    applyMaxStreamVolumeArray(target)
                                    chain.thisObject?.let { syncStreamStateMaxSteps(it, target) }
                                }
                            }
                            return@safeHook target
                        }
                        original
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 5. Hook getActiveStreamType(int suggestedStreamType) for Force Media Volume by Default
        for (m in ReflectionUtil.findMethodsByName(audioCls, "getActiveStreamType")) {
            if (m.parameterTypes.size == 1 && m.parameterTypes[0] == Int::class.javaPrimitiveType) {
                if (module.safeHook(m, "AudioService.getActiveStreamType") { chain ->
                        val original = chain.proceed()
                        val cfg = configStore.config
                        if (!cfg.masterEnabled || !cfg.forceMediaDefault) return@safeHook original
                        val suggested = (chain.getArg(0) as? Int) ?: return@safeHook original
                        val origStream = (original as? Int) ?: return@safeHook original

                        if (shouldForceMediaStream(chain.thisObject, suggested, origStream)) {
                            return@safeHook STREAM_MUSIC
                        }
                        original
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 6. Hook manual volume key adjustments so active per-app ramps yield immediately
        for (methodName in listOf("adjustSuggestedStreamVolume", "adjustStreamVolume")) {
            for (m in ReflectionUtil.findMethodsByName(audioCls, methodName)) {
                if (module.safeHook(m, "AudioService.$methodName") { chain ->
                        runCatching { onManualVolumeKey() }
                        chain.proceed()
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // 7. Safe Media Volume bypass hooks on AudioService
        installSafeVolumeHooks(audioCls, "AudioService")

        // 8. Android 14–16 SoundDoseHelper safe media volume bypass hooks
        val soundDoseCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_SOUND_DOSE_HELPER)
        if (soundDoseCls != null) {
            for (ctor in ReflectionUtil.findConstructors(soundDoseCls)) {
                if (module.safeHook(ctor, "SoundDoseHelper.<init>") { chain ->
                        val res = chain.proceed()
                        runCatching {
                            soundDoseHelperInstance = chain.thisObject
                            if (configStore.config.masterEnabled && configStore.config.disableSafeVolume) {
                                disableSafeStateOnTarget(chain.thisObject)
                            }
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
            installSafeVolumeHooks(soundDoseCls, "SoundDoseHelper")
        }

        logInfo("AudioServiceHook installation complete (${hooksInstalled.get()} hooks installed)")
    }

    private fun installSafeVolumeHooks(targetClass: Class<*>, labelPrefix: String) {
        // enforceSafeMediaVolume(...) -> skip enforcement when bypass is enabled
        for (m in ReflectionUtil.findMethodsByName(targetClass, "enforceSafeMediaVolume")) {
            if (m.returnType != Void.TYPE) continue
            if (module.safeHook(m, "$labelPrefix.enforceSafeMediaVolume") { chain ->
                    val cfg = configStore.config
                    if (cfg.masterEnabled && cfg.disableSafeVolume) {
                        disableSafeStateOnTarget(chain.thisObject)
                        return@safeHook null
                    }
                    chain.proceed()
                }) {
                hooksInstalled.incrementAndGet()
            }
        }

        // checkSafeMediaVolume(...) -> return true (safe) when bypass is enabled
        for (m in ReflectionUtil.findMethodsByName(targetClass, "checkSafeMediaVolume")) {
            if (m.returnType == Boolean::class.javaPrimitiveType || m.returnType == Boolean::class.javaObjectType) {
                if (module.safeHook(m, "$labelPrefix.checkSafeMediaVolume") { chain ->
                        val cfg = configStore.config
                        if (cfg.masterEnabled && cfg.disableSafeVolume) {
                            disableSafeStateOnTarget(chain.thisObject)
                            return@safeHook true
                        }
                        chain.proceed()
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }

        // configureSafeMediaVolume / configureSafeMedia / setSafeMediaVolumeEnabled
        for (methodName in listOf(
            "configureSafeMediaVolume",
            "configureSafeMedia",
            "initSafeMediaVolumeIndex",
            "setSafeMediaVolumeEnabled"
        )) {
            for (m in ReflectionUtil.findMethodsByName(targetClass, methodName)) {
                if (module.safeHook(m, "$labelPrefix.$methodName") { chain ->
                        val res = chain.proceed()
                        val cfg = configStore.config
                        if (cfg.masterEnabled && cfg.disableSafeVolume) {
                            disableSafeStateOnTarget(chain.thisObject)
                        }
                        res
                    }) {
                    hooksInstalled.incrementAndGet()
                }
            }
        }
    }

    private fun effectiveTargetSteps(): Int {
        val cfg = configStore.config
        return if (cfg.masterEnabled) {
            VolumeMath.sanitizeSteps(cfg.mediaSteps)
        } else {
            originalStockMusicMaxSteps.coerceAtLeast(15)
        }
    }

    private fun captureStockMaxSteps(audioCls: Class<*>) {
        val arr = ReflectionUtil.getStaticFieldValue(audioCls, "MAX_STREAM_VOLUME") as? IntArray
        if (arr != null && STREAM_MUSIC in arr.indices) {
            val stock = arr[STREAM_MUSIC]
            if (stock in 10..100) {
                originalStockMusicMaxSteps = stock
            }
        }
    }

    private fun applyMaxStreamVolumeArray(targetSteps: Int) {
        val cls = audioServiceClass ?: return
        val maxArr = ReflectionUtil.getStaticFieldValue(cls, "MAX_STREAM_VOLUME") as? IntArray ?: return
        if (STREAM_MUSIC in maxArr.indices && maxArr[STREAM_MUSIC] != targetSteps) {
            val oldMax = maxArr[STREAM_MUSIC].coerceAtLeast(1)
            maxArr[STREAM_MUSIC] = targetSteps

            // Keep DEFAULT_STREAM_VOLUME[STREAM_MUSIC] proportional and strictly within bounds
            val defArr = ReflectionUtil.getStaticFieldValue(cls, "DEFAULT_STREAM_VOLUME") as? IntArray
            if (defArr != null && STREAM_MUSIC in defArr.indices) {
                defArr[STREAM_MUSIC] = VolumeMath.scaleIndex(defArr[STREAM_MUSIC], oldMax, targetSteps)
            }
        }
    }

    private fun syncStreamStateMaxSteps(audioService: Any, targetSteps: Int) {
        val streamStates = ReflectionUtil.getFieldValue(audioService, "mStreamStates") as? Array<*> ?: return
        if (STREAM_MUSIC !in streamStates.indices) return
        val musicState = streamStates[STREAM_MUSIC] ?: return
        updateSingleVolumeStreamState(musicState, targetSteps)
    }

    private fun updateSingleVolumeStreamState(streamState: Any, targetSteps: Int) {
        val newMaxX10 = targetSteps * 10
        val currentMaxX10 = ReflectionUtil.getIntField(streamState, "mIndexMax", -1)
        if (currentMaxX10 <= 0 || currentMaxX10 == newMaxX10) return

        // Update mIndexMax first or rescale mIndexMap atomically under streamState monitor
        synchronized(streamState) {
            val oldMaxX10 = ReflectionUtil.getIntField(streamState, "mIndexMax", currentMaxX10)
            if (oldMaxX10 == newMaxX10) return
            ReflectionUtil.setIntField(streamState, "mIndexMax", newMaxX10)

            val indexMap = ReflectionUtil.getFieldValue(streamState, "mIndexMap") as? SparseIntArray
            if (indexMap != null) {
                for (i in 0 until indexMap.size()) {
                    val device = indexMap.keyAt(i)
                    val oldVal = indexMap.valueAt(i)
                    val scaled = VolumeMath.scaleIndexX10(oldVal, oldMaxX10, newMaxX10)
                    indexMap.put(device, scaled)
                }
            }
        }
    }

    private fun applySafeMediaStateDisabled() {
        disableSafeStateOnTarget(audioServiceInstance)
        disableSafeStateOnTarget(soundDoseHelperInstance)
    }

    private fun disableSafeStateOnTarget(target: Any?) {
        if (target == null) return
        runCatching {
            val field = ReflectionUtil.findField(target.javaClass, "mSafeMediaVolumeState") ?: return@runCatching
            val current = (field.get(target) as? Number)?.toInt() ?: return@runCatching
            if (current != SAFE_MEDIA_VOLUME_INACTIVE && current != SAFE_MEDIA_VOLUME_DISABLED) {
                if (field.type == Int::class.javaPrimitiveType) {
                    field.setInt(target, SAFE_MEDIA_VOLUME_INACTIVE)
                } else {
                    field.set(target, SAFE_MEDIA_VOLUME_INACTIVE)
                }
            }
        }
    }

    private fun shouldForceMediaStream(audioService: Any?, suggestedStream: Int, originalStream: Int): Boolean {
        // Respect explicit caller stream requests (e.g., Settings ringtone slider, Alarm app, Dialer)
        if (suggestedStream != AudioManager.USE_DEFAULT_STREAM_TYPE) {
            return false
        }
        // Already music -> nothing to change
        if (originalStream == STREAM_MUSIC) {
            return false
        }
        // Never hijack active voice call, Bluetooth SCO call, alarm, or assistant streams
        if (originalStream == STREAM_VOICE_CALL ||
            originalStream == STREAM_ALARM ||
            originalStream == STREAM_BLUETOOTH_SCO ||
            originalStream == STREAM_ASSISTANT
        ) {
            return false
        }
        // Check audio mode (call / VoIP / incoming ring / call screening)
        val mode = queryAudioMode(audioService)
        if (mode == MODE_IN_CALL ||
            mode == MODE_IN_COMMUNICATION ||
            mode == MODE_RINGTONE ||
            mode == MODE_CALL_SCREENING ||
            mode == MODE_CALL_REDIRECT ||
            mode == MODE_COMMUNICATION_REDIRECT
        ) {
            return false
        }
        // Check active ring or alarm playback
        if (isStreamCurrentlyActive(STREAM_RING) ||
            isStreamCurrentlyActive(STREAM_VOICE_CALL) ||
            isStreamCurrentlyActive(STREAM_ALARM)
        ) {
            return false
        }
        // Override idle ring / notification / system stream defaults to media!
        return originalStream == STREAM_RING ||
            originalStream == STREAM_NOTIFICATION ||
            originalStream == STREAM_SYSTEM
    }

    private fun queryAudioMode(audioService: Any?): Int {
        if (audioService == null) return AudioManager.MODE_NORMAL
        return runCatching {
            val getMode = ReflectionUtil.findMethodExact(audioService.javaClass, "getMode")
            if (getMode != null) {
                (getMode.invoke(audioService) as? Int) ?: AudioManager.MODE_NORMAL
            } else {
                ReflectionUtil.getIntField(audioService, "mMode", AudioManager.MODE_NORMAL)
            }
        }.getOrDefault(AudioManager.MODE_NORMAL)
    }

    private fun isStreamCurrentlyActive(streamType: Int): Boolean {
        val method = isStreamActiveMethod ?: return false
        return runCatching {
            (method.invoke(null, streamType, 0) as? Boolean) == true
        }.getOrDefault(false)
    }

    private fun logInfo(msg: String) {
        module.log(Log.INFO, TAG, msg)
        Log.i(TAG, msg)
    }

    private fun logWarn(msg: String) {
        module.log(Log.WARN, TAG, msg)
        Log.w(TAG, msg)
    }
}
