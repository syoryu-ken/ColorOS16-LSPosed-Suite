package io.github.keyforge.xposed

import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.PowerManager
import android.os.SystemClock
import android.os.UserHandle
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.KeyEvent
import io.github.keyforge.model.ActionExecutionPlan
import io.github.keyforge.model.ActionIntentResolver
import io.github.keyforge.model.HardwareKeyCodes
import io.github.keyforge.model.KeyAction
import io.github.keyforge.model.KeyActionStateMachine
import io.github.keyforge.model.KeyForgeConfig
import io.github.keyforge.model.PrefKeys
import io.github.keyforge.model.SystemOperationType
import io.github.keyforge.model.TriggerType
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes triggered hardware-key actions asynchronously on KeyForgeWorker inside system_server.
 * Always clears Binder calling identity and guards every operation so system_server never crashes.
 */
internal class KeyActionExecutor(
    private val worker: Handler,
    private val logger: KeyForgeLogger
) {
    @Volatile
    private var systemContext: Context? = null

    @Volatile
    private var torchEnabled: Boolean = false

    @Volatile
    private var cachedTorchCameraId: String? = null

    private val torchCallbackRegistered = AtomicBoolean(false)

    // Snapshot of volume captured when first volume key goes DOWN, to safely undo single-step drift on chord
    @Volatile
    private var preChordStreamType: Int = AudioManager.STREAM_MUSIC

    @Volatile
    private var preChordStreamVolume: Int = -1

    @Volatile
    private var preChordSnapshotMs: Long = 0L

    private val torchCallback = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            if (cachedTorchCameraId == null || cachedTorchCameraId == cameraId) {
                torchEnabled = enabled
            }
        }

        override fun onTorchModeUnavailable(cameraId: String) {
            if (cachedTorchCameraId == cameraId) {
                torchEnabled = false
            }
        }
    }

    fun attachContext(ctx: Context) {
        if (systemContext == null) {
            systemContext = ctx
            logger.markSystemReady()
        }
        worker.post { ensureTorchCallback(ctx) }
    }

    fun capturePreVolumeSnapshot() {
        val ctx = systemContext ?: return
        val now = SystemClock.uptimeMillis()
        if (now - preChordSnapshotMs < 350L) return
        preChordSnapshotMs = now
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val stream = if (am.isMusicActive) AudioManager.STREAM_MUSIC else AudioManager.STREAM_RING
            preChordStreamType = stream
            preChordStreamVolume = am.getStreamVolume(stream)
        }
    }

    fun execute(trigger: KeyActionStateMachine.TriggerEvent, config: KeyForgeConfig) {
        val ctx = systemContext
        if (ctx == null) {
            logger.warn("Cannot execute ${trigger.triggerType.key} -> ${trigger.action.key}: systemContext is null")
            return
        }

        val token = Binder.clearCallingIdentity()
        try {
            // Optional anti-mistouch single-step volume rollback when Vol+ & Vol- chord completes
            if (trigger.rollbackVolumeKey != 0 &&
                config.volumeAntiMistouchEnabled &&
                trigger.action != KeyAction.TOGGLE_SILENT
            ) {
                rollbackStrayVolumeStep(ctx, trigger.rollbackVolumeKey)
            }

            if (config.hapticFeedbackEnabled) {
                performCrispHaptic(ctx, trigger.triggerType)
            }

            val plan = ActionIntentResolver.resolve(trigger.action, trigger.customPackage)
            val result = when (plan) {
                is ActionExecutionPlan.Passthrough -> ExecutionResult(false, "系统默认")
                is ActionExecutionPlan.InvalidConfig -> ExecutionResult(false, plan.reason)
                is ActionExecutionPlan.SystemOperation -> executeSystemOp(ctx, plan.type)
                is ActionExecutionPlan.LaunchAppIntent -> executeLaunchIntent(ctx, plan, config)
            }

            val summary = "${trigger.triggerType.labelZh} → ${trigger.action.titleZh} (${result.feedbackText}, ${trigger.intervalMs}ms)"
            logger.recordTrigger(summary)

            if (config.systemUiHudEnabled) {
                dispatchHudFeedback(
                    ctx = ctx,
                    title = trigger.action.titleZh,
                    subtitle = "${trigger.triggerType.labelZh} · ${result.feedbackText}",
                    triggerType = trigger.triggerType,
                    action = trigger.action,
                    success = result.success
                )
            }
        } catch (t: Throwable) {
            logger.error("Action execution failed for ${trigger.action.key}", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private data class ExecutionResult(val success: Boolean, val feedbackText: String)

    private fun executeSystemOp(ctx: Context, op: SystemOperationType): ExecutionResult {
        return when (op) {
            SystemOperationType.TOGGLE_FLASHLIGHT -> toggleFlashlight(ctx)
            SystemOperationType.TOGGLE_SILENT -> toggleSilentMode(ctx)
            SystemOperationType.TOGGLE_DARK_MODE -> toggleDarkMode(ctx)
            SystemOperationType.MEDIA_PLAY_PAUSE -> dispatchMediaPlayPause(ctx)
        }
    }

    private fun ensureTorchCallback(ctx: Context) {
        if (!torchCallbackRegistered.compareAndSet(false, true)) return
        runCatching {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
            cachedTorchCameraId = findFlashCameraId(cm)
            cm.registerTorchCallback(torchCallback, worker)
        }.onFailure {
            torchCallbackRegistered.set(false)
            logger.warn("Unable to register TorchCallback yet", it)
        }
    }

    private fun findFlashCameraId(cm: CameraManager): String? {
        var fallbackId: String? = null
        for (id in cm.cameraIdList) {
            val chars = runCatching { cm.getCameraCharacteristics(id) }.getOrNull() ?: continue
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (!hasFlash) continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
            if (fallbackId == null) fallbackId = id
        }
        return fallbackId
    }

    private fun toggleFlashlight(ctx: Context): ExecutionResult {
        return try {
            val cm = ctx.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return ExecutionResult(false, "无法访问相机服务")
            ensureTorchCallback(ctx)
            val cameraId = cachedTorchCameraId ?: findFlashCameraId(cm).also { cachedTorchCameraId = it }
                ?: return ExecutionResult(false, "未找到可用闪光灯")
            val target = !torchEnabled
            cm.setTorchMode(cameraId, target)
            torchEnabled = target
            ExecutionResult(true, if (target) "手电筒已开启" else "手电筒已关闭")
        } catch (t: Throwable) {
            logger.warn("toggleFlashlight failed", t)
            ExecutionResult(false, "闪光灯切换失败")
        }
    }

    private fun toggleSilentMode(ctx: Context): ExecutionResult {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return ExecutionResult(false, "无法访问音频服务")
            val current = am.ringerMode
            val target = if (current == AudioManager.RINGER_MODE_NORMAL) {
                AudioManager.RINGER_MODE_SILENT
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }
            val internalSetter = ReflectionUtil.findMethodExact(
                am.javaClass,
                "setRingerModeInternal",
                Int::class.javaPrimitiveType!!
            )
            if (internalSetter != null) {
                internalSetter.invoke(am, target)
            } else {
                am.ringerMode = target
            }
            val label = if (target == AudioManager.RINGER_MODE_SILENT) "已切换为静音" else "已恢复响铃"
            ExecutionResult(true, label)
        } catch (t: Throwable) {
            logger.warn("toggleSilentMode failed", t)
            ExecutionResult(false, "静音切换失败")
        }
    }

    private fun toggleDarkMode(ctx: Context): ExecutionResult {
        return try {
            val uim = ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
                ?: return ExecutionResult(false, "无法访问显示模式服务")
            val currentlyDark = when (uim.nightMode) {
                UiModeManager.MODE_NIGHT_YES -> true
                UiModeManager.MODE_NIGHT_NO -> false
                else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            }
            val targetDark = !currentlyDark
            val setActivated = ReflectionUtil.findMethodExact(
                uim.javaClass,
                "setNightModeActivated",
                Boolean::class.javaPrimitiveType!!
            )
            val changed = if (setActivated != null) {
                (setActivated.invoke(uim, targetDark) as? Boolean) ?: true
            } else {
                uim.nightMode = if (targetDark) UiModeManager.MODE_NIGHT_YES else UiModeManager.MODE_NIGHT_NO
                true
            }
            if (changed) {
                ExecutionResult(true, if (targetDark) "已切换深色模式" else "已切换浅色模式")
            } else {
                ExecutionResult(false, "深浅色模式未改变")
            }
        } catch (t: Throwable) {
            logger.warn("toggleDarkMode failed", t)
            ExecutionResult(false, "深浅色切换失败")
        }
    }

    private fun dispatchMediaPlayPause(ctx: Context): ExecutionResult {
        return try {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return ExecutionResult(false, "无法访问音频服务")
            val now = SystemClock.uptimeMillis()
            am.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, HardwareKeyCodes.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            )
            am.dispatchMediaKeyEvent(
                KeyEvent(now, now + 12L, KeyEvent.ACTION_UP, HardwareKeyCodes.KEYCODE_MEDIA_PLAY_PAUSE, 0)
            )
            ExecutionResult(true, "已发送播放 / 暂停")
        } catch (t: Throwable) {
            logger.warn("dispatchMediaPlayPause failed", t)
            ExecutionResult(false, "媒体控制发送失败")
        }
    }

    private fun executeLaunchIntent(
        ctx: Context,
        plan: ActionExecutionPlan.LaunchAppIntent,
        config: KeyForgeConfig
    ): ExecutionResult {
        val pm = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val isInteractive = pm?.isInteractive ?: true
        if (!isInteractive && !config.screenOffAllowLaunch) {
            return ExecutionResult(false, "已设为息屏不拉起应用")
        }
        if (!isInteractive && plan.wakeScreen) {
            wakeDevice(pm)
        }

        val primaryIntent = buildPrimaryIntent(ctx, plan)
        if (primaryIntent != null && startActivityForCurrentUser(ctx, primaryIntent)) {
            return ExecutionResult(true, "正在拉起目标页面")
        }

        // Fallback to standard launcher intent of target package
        val fallback = runCatching {
            ctx.packageManager.getLaunchIntentForPackage(plan.fallbackPackageName)?.apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                )
            }
        }.getOrNull()

        if (fallback != null && startActivityForCurrentUser(ctx, fallback)) {
            return ExecutionResult(true, "已拉起目标应用主界面")
        }

        return ExecutionResult(false, "未找到应用 ${plan.fallbackPackageName}")
    }

    private fun buildPrimaryIntent(ctx: Context, plan: ActionExecutionPlan.LaunchAppIntent): Intent? {
        return try {
            val intent = when {
                !plan.uriString.isNullOrBlank() -> {
                    Intent(plan.intentAction, Uri.parse(plan.uriString)).apply {
                        if (plan.packageName.isNotBlank()) setPackage(plan.packageName)
                    }
                }
                !plan.className.isNullOrBlank() -> {
                    Intent(plan.intentAction).apply {
                        component = ComponentName(plan.packageName, plan.className)
                    }
                }
                else -> {
                    ctx.packageManager.getLaunchIntentForPackage(plan.packageName) ?: return null
                }
            }
            for ((k, v) in plan.booleanExtras) {
                intent.putExtra(k, v)
            }
            intent.addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
            )
            intent
        } catch (t: Throwable) {
            logger.warn("buildPrimaryIntent failed for ${plan.packageName}", t)
            null
        }
    }

    private fun startActivityForCurrentUser(ctx: Context, intent: Intent): Boolean {
        return try {
            val currentUser = ReflectionUtil.getStaticFieldValue(UserHandle::class.java, "CURRENT") as? UserHandle
            val startAsUser = ReflectionUtil.findMethodExact(
                ctx.javaClass,
                "startActivityAsUser",
                Intent::class.java,
                UserHandle::class.java
            )
            if (currentUser != null && startAsUser != null) {
                startAsUser.invoke(ctx, intent, currentUser)
                true
            } else {
                ctx.startActivity(intent)
                true
            }
        } catch (t: Throwable) {
            logger.warn("startActivity failed for ${intent.component ?: intent.data ?: intent.`package`}", t)
            false
        }
    }

    private fun wakeDevice(pm: PowerManager?) {
        if (pm == null) return
        val now = SystemClock.uptimeMillis()
        runCatching {
            val wake3 = ReflectionUtil.findMethodExact(
                pm.javaClass,
                "wakeUp",
                Long::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                String::class.java
            )
            if (wake3 != null) {
                wake3.invoke(pm, now, 2 /* WAKE_REASON_APPLICATION */, "KeyForge:shortcut")
                return
            }
            val wake1 = ReflectionUtil.findMethodExact(
                pm.javaClass,
                "wakeUp",
                Long::class.javaPrimitiveType!!
            )
            wake1?.invoke(pm, now)
        }.onFailure {
            logger.warn("PowerManager.wakeUp reflection failed", it)
        }
    }

    private fun rollbackStrayVolumeStep(ctx: Context, firstPressedKey: Int) {
        if (preChordStreamVolume < 0) return
        val now = SystemClock.uptimeMillis()
        if (now - preChordSnapshotMs > 600L) return
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val currentVol = am.getStreamVolume(preChordStreamType)
            if (firstPressedKey == HardwareKeyCodes.KEYCODE_VOLUME_UP && currentVol > preChordStreamVolume) {
                am.adjustStreamVolume(preChordStreamType, AudioManager.ADJUST_LOWER, 0)
            } else if (firstPressedKey == HardwareKeyCodes.KEYCODE_VOLUME_DOWN && currentVol < preChordStreamVolume) {
                am.adjustStreamVolume(preChordStreamType, AudioManager.ADJUST_RAISE, 0)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun performCrispHaptic(ctx: Context, triggerType: TriggerType) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator
            } else {
                ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return

            val effect = when (triggerType) {
                TriggerType.DOUBLE_POWER -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
                    } else {
                        VibrationEffect.createOneShot(14L, 220)
                    }
                }
                TriggerType.TRIPLE_POWER -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
                    } else {
                        VibrationEffect.createWaveform(longArrayOf(0, 12, 34, 16), intArrayOf(0, 210, 0, 240), -1)
                    }
                }
                TriggerType.VOLUME_CHORD -> {
                    if (vibrator.hasAmplitudeControl()) {
                        VibrationEffect.createWaveform(
                            longArrayOf(0, 11, 26, 15),
                            intArrayOf(0, 200, 0, 235),
                            -1
                        )
                    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
                    } else {
                        VibrationEffect.createOneShot(18L, VibrationEffect.DEFAULT_AMPLITUDE)
                    }
                }
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_HARDWARE_FEEDBACK)
                    .build()
                vibrator.vibrate(effect, attrs)
            } else {
                vibrator.vibrate(effect)
            }
        }.onFailure {
            logger.warn("Haptic feedback skipped", it)
        }
    }

    private fun dispatchHudFeedback(
        ctx: Context,
        title: String,
        subtitle: String,
        triggerType: TriggerType,
        action: KeyAction,
        success: Boolean
    ) {
        runCatching {
            val intent = Intent(PrefKeys.ACTION_KEY_FEEDBACK).apply {
                setPackage(PrefKeys.SCOPE_SYSTEMUI)
                putExtra(PrefKeys.EXTRA_TITLE, title)
                putExtra(PrefKeys.EXTRA_SUBTITLE, subtitle)
                putExtra(PrefKeys.EXTRA_TRIGGER_TYPE, triggerType.key)
                putExtra(PrefKeys.EXTRA_ACTION_ID, action.key)
                putExtra(PrefKeys.EXTRA_SUCCESS, success)
            }
            val currentUser = ReflectionUtil.getStaticFieldValue(UserHandle::class.java, "CURRENT") as? UserHandle
            val sendAsUser = ReflectionUtil.findMethodExact(
                ctx.javaClass,
                "sendBroadcastAsUser",
                Intent::class.java,
                UserHandle::class.java
            )
            if (currentUser != null && sendAsUser != null) {
                sendAsUser.invoke(ctx, intent, currentUser)
            } else {
                ctx.sendBroadcast(intent)
            }
        }.onFailure {
            logger.warn("Failed sending SystemUI HUD broadcast", it)
        }
    }
}
