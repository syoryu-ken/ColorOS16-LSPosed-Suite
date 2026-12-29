package io.github.floatdock.xposed

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import io.github.floatdock.model.DockAction
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Executes all 8 [DockAction] system actions inside the privileged `com.android.systemui` process
 * with multi-strategy fallbacks tailored for Android 16 / ColorOS 16.
 */
internal class SystemActionExecutor(
    private val context: Context,
    private val logger: (Int, String) -> Unit
) {

    companion object {
        private const val TAG = "FloatDock"
        private const val SCREENSHOT_HIDE_DELAY_MS = 165L
        private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0
        private const val TAKE_SCREENSHOT_FULLSCREEN = 1
        private const val SCREENSHOT_OTHER = 5
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FloatDockAction").apply { isDaemon = true }
    }

    private val torchOn = AtomicBoolean(false)
    private val torchCallbackRegistered = AtomicBoolean(false)

    @Volatile
    private var backCameraId: String? = null

    fun initTorchObserver() {
        if (!torchCallbackRegistered.compareAndSet(false, true)) return
        bgExecutor.execute {
            runCatching {
                val cm = context.getSystemService(CameraManager::class.java) ?: return@runCatching
                backCameraId = resolveBackFlashCameraId(cm)
                cm.registerTorchCallback(object : CameraManager.TorchCallback() {
                    override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                        if (backCameraId == null || cameraId == backCameraId) {
                            torchOn.set(enabled)
                        }
                    }
                }, mainHandler)
            }.onFailure {
                torchCallbackRegistered.set(false)
            }
        }
    }

    fun execute(action: DockAction) {
        logger(Log.INFO, "Executing action: ${action.title} (${action.key})")
        when (action) {
            DockAction.SCREEN_OFF -> bgExecutor.execute { performScreenOff() }
            DockAction.TORCH -> bgExecutor.execute { performToggleTorch() }
            DockAction.NOTIFICATIONS -> mainHandler.post { performExpandNotifications() }
            DockAction.SCREENSHOT -> mainHandler.postDelayed(
                { bgExecutor.execute { performScreenshot() } },
                SCREENSHOT_HIDE_DELAY_MS
            )
            DockAction.RINGER_TOGGLE -> bgExecutor.execute { performToggleRinger() }
            DockAction.DARK_MODE -> bgExecutor.execute { performToggleDarkMode() }
            DockAction.LAST_APP -> bgExecutor.execute { performSwitchToLastApp() }
            DockAction.VOLUME_PANEL -> mainHandler.post { performShowVolumePanel() }
        }
    }

    private fun performScreenOff() {
        val pm = context.getSystemService(PowerManager::class.java)
        if (pm != null) {
            val now = SystemClock.uptimeMillis()
            // Try 1-arg goToSleep(long)
            val m1 = ReflectionUtil.findMethodExact(
                pm.javaClass,
                "goToSleep",
                Long::class.javaPrimitiveType!!
            )
            if (m1 != null) {
                val ok = runCatching { m1.invoke(pm, now) }.isSuccess
                if (ok) {
                    logger(Log.INFO, "Screen off succeeded via PowerManager.goToSleep(long)")
                    return
                }
            }
            // Try 3-arg goToSleep(long, int, int)
            val m3 = ReflectionUtil.findMethodExact(
                pm.javaClass,
                "goToSleep",
                Long::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!
            )
            if (m3 != null) {
                val ok = runCatching { m3.invoke(pm, now, 0, 0) }.isSuccess
                if (ok) {
                    logger(Log.INFO, "Screen off succeeded via PowerManager.goToSleep(long,int,int)")
                    return
                }
            }
        }

        if (injectKeyTap(KeyEvent.KEYCODE_SLEEP) || injectKeyTap(KeyEvent.KEYCODE_POWER)) {
            logger(Log.INFO, "Screen off succeeded via KeyEvent injection")
        } else {
            logger(Log.WARN, "Screen off failed on all strategies")
        }
    }

    private fun performToggleTorch() {
        runCatching {
            val cm = context.getSystemService(CameraManager::class.java)
                ?: throw IllegalStateException("CameraManager unavailable")
            val camId = backCameraId ?: resolveBackFlashCameraId(cm).also { backCameraId = it }
                ?: throw IllegalStateException("No flash-capable camera found")
            val target = !torchOn.get()
            cm.setTorchMode(camId, target)
            torchOn.set(target)
            logger(Log.INFO, "Torch toggled -> $target (cameraId=$camId)")
        }.onFailure { err ->
            logger(Log.WARN, "Torch toggle failed: ${err.message}")
        }
    }

    private fun resolveBackFlashCameraId(cm: CameraManager): String? {
        var fallback: String? = null
        for (id in cm.cameraIdList) {
            val chars = cm.getCameraCharacteristics(id)
            val hasFlash = chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            if (!hasFlash) continue
            val facing = chars.get(CameraCharacteristics.LENS_FACING)
            if (facing == CameraCharacteristics.LENS_FACING_BACK) {
                return id
            }
            if (fallback == null) fallback = id
        }
        return fallback
    }

    @SuppressLint("WrongConstant")
    private fun performExpandNotifications() {
        runCatching {
            val sbm = context.getSystemService("statusbar")
                ?: throw IllegalStateException("StatusBarManager unavailable")
            val expand = ReflectionUtil.findMethodExact(sbm.javaClass, "expandNotificationsPanel")
                ?: throw NoSuchMethodException("expandNotificationsPanel not found")
            expand.invoke(sbm)
            logger(Log.INFO, "Expanded notifications panel via StatusBarManager")
        }.onFailure { err ->
            logger(Log.WARN, "expandNotificationsPanel failed: ${err.message}")
        }
    }

    private fun performScreenshot() {
        // Strategy 1: Android internal ScreenshotHelper (native SystemUI service path)
        if (triggerScreenshotHelper()) {
            logger(Log.INFO, "Screenshot triggered via ScreenshotHelper")
            return
        }

        // Strategy 2: Hardware SYSRQ key event (handled globally by PhoneWindowManager on AOSP & ColorOS)
        if (injectKeyTap(KeyEvent.KEYCODE_SYSRQ)) {
            logger(Log.INFO, "Screenshot triggered via KEYCODE_SYSRQ")
            return
        }

        // Strategy 3: ColorOS / Oplus screenshot broadcast fallback
        val fallbackActions = listOf(
            "com.oplus.screenshot.action.TAKE_SCREENSHOT",
            "oplus.intent.action.SCREENSHOT"
        )
        for (act in fallbackActions) {
            val sent = runCatching {
                context.sendBroadcast(Intent(act))
            }.isSuccess
            if (sent) {
                logger(Log.INFO, "Screenshot broadcast dispatched: $act")
                return
            }
        }
        logger(Log.WARN, "Screenshot failed on all strategies")
    }

    private fun triggerScreenshotHelper(): Boolean {
        return runCatching {
            val helperCls = ReflectionUtil.loadClassOrNull(
                context.classLoader,
                "com.android.internal.util.ScreenshotHelper"
            ) ?: return false
            val ctor = helperCls.getDeclaredConstructor(Context::class.java).apply {
                isAccessible = true
            }
            val helper = ctor.newInstance(context)

            // Overload A (Android 14–16): takeScreenshot(int source, Handler handler, Consumer<Uri> completionConsumer)
            for (m in ReflectionUtil.findMethodsByName(helperCls, "takeScreenshot")) {
                val pts = m.parameterTypes
                if (pts.size == 3 &&
                    pts[0] == Int::class.javaPrimitiveType &&
                    Handler::class.java.isAssignableFrom(pts[1])
                ) {
                    m.invoke(helper, SCREENSHOT_OTHER, mainHandler, null)
                    return true
                }
            }

            // Overload B (Android 12–13): takeScreenshot(int type, boolean hasStatus, boolean hasNav, int source, Handler, Consumer)
            for (m in ReflectionUtil.findMethodsByName(helperCls, "takeScreenshot")) {
                val pts = m.parameterTypes
                if (pts.size == 6 &&
                    pts[0] == Int::class.javaPrimitiveType &&
                    pts[1] == Boolean::class.javaPrimitiveType &&
                    pts[2] == Boolean::class.javaPrimitiveType &&
                    pts[3] == Int::class.javaPrimitiveType &&
                    Handler::class.java.isAssignableFrom(pts[4])
                ) {
                    m.invoke(helper, TAKE_SCREENSHOT_FULLSCREEN, true, true, SCREENSHOT_OTHER, mainHandler, null)
                    return true
                }
            }
            false
        }.getOrDefault(false)
    }

    private fun performToggleRinger() {
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
                ?: throw IllegalStateException("AudioManager unavailable")
            val current = am.ringerMode
            val target = if (current == AudioManager.RINGER_MODE_NORMAL) {
                AudioManager.RINGER_MODE_SILENT
            } else {
                AudioManager.RINGER_MODE_NORMAL
            }

            // Prefer setRingerModeInternal in SystemUI so DND / ColorOS policies never block silent mode
            val internalMethod = ReflectionUtil.findMethodExact(
                am.javaClass,
                "setRingerModeInternal",
                Int::class.javaPrimitiveType!!
            )
            if (internalMethod != null && runCatching { internalMethod.invoke(am, target) }.isSuccess) {
                logger(Log.INFO, "Ringer mode toggled ($current -> $target) via setRingerModeInternal")
                return
            }

            try {
                am.ringerMode = target
                logger(Log.INFO, "Ringer mode toggled ($current -> $target)")
            } catch (_: SecurityException) {
                val fallbackTarget = if (current == AudioManager.RINGER_MODE_NORMAL) {
                    AudioManager.RINGER_MODE_VIBRATE
                } else {
                    AudioManager.RINGER_MODE_NORMAL
                }
                am.ringerMode = fallbackTarget
                logger(Log.INFO, "Ringer mode toggled ($current -> $fallbackTarget) via vibrate fallback")
            }
        }.onFailure { err ->
            logger(Log.WARN, "Ringer toggle failed: ${err.message}")
        }
    }

    private fun performToggleDarkMode() {
        runCatching {
            val uiModeManager = context.getSystemService(UiModeManager::class.java)
                ?: throw IllegalStateException("UiModeManager unavailable")
            val currentlyDark =
                (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES
            val targetDark = !currentlyDark

            val setActivated = ReflectionUtil.findMethodExact(
                uiModeManager.javaClass,
                "setNightModeActivated",
                Boolean::class.javaPrimitiveType!!
            )
            if (setActivated != null) {
                val res = setActivated.invoke(uiModeManager, targetDark)
                logger(Log.INFO, "Dark mode toggled -> $targetDark via setNightModeActivated (res=$res)")
                return
            }

            uiModeManager.nightMode = if (targetDark) {
                UiModeManager.MODE_NIGHT_YES
            } else {
                UiModeManager.MODE_NIGHT_NO
            }
            logger(Log.INFO, "Dark mode toggled -> $targetDark via nightMode property")
        }.onFailure { err ->
            logger(Log.WARN, "Dark mode toggle failed: ${err.message}")
        }
    }

    @Suppress("DEPRECATION")
    private fun performSwitchToLastApp() {
        // Strategy 1: Move the previous recent task directly to front via ActivityTaskManager / ActivityManager
        val movedViaRecents = runCatching {
            val am = context.getSystemService(ActivityManager::class.java) ?: return@runCatching false
            val tasks = am.getRecentTasks(6, ActivityManager.RECENT_IGNORE_UNAVAILABLE) ?: emptyList()
            if (tasks.size >= 2) {
                val currentTaskId = tasks[0].persistentId
                val candidate = tasks.drop(1).firstOrNull { info ->
                    val pkg = info.baseIntent?.component?.packageName ?: ""
                    info.persistentId > 0 &&
                        info.persistentId != currentTaskId &&
                        pkg != "com.android.systemui" &&
                        !isLauncherPackage(pkg)
                } ?: tasks[1]

                val targetId = candidate.persistentId
                if (targetId > 0) {
                    // Try ActivityTaskManager.getService().startActivityFromRecents(taskId, null)
                    val atmSwitched = runCatching {
                        val atmCls = ReflectionUtil.loadClassOrNull(
                            context.classLoader,
                            "android.app.ActivityTaskManager"
                        ) ?: return@runCatching false
                        val getService = ReflectionUtil.findMethodExact(atmCls, "getService")
                            ?: return@runCatching false
                        val service = getService.invoke(null) ?: return@runCatching false
                        val startMethod = ReflectionUtil.findMethodsByName(
                            service.javaClass,
                            "startActivityFromRecents"
                        ).firstOrNull { it.parameterTypes.size == 2 } ?: return@runCatching false
                        startMethod.invoke(service, targetId, null)
                        true
                    }.getOrDefault(false)

                    if (atmSwitched) {
                        logger(Log.INFO, "Switched to last app (taskId=$targetId) via ActivityTaskManager")
                        return@runCatching true
                    }

                    am.moveTaskToFront(targetId, ActivityManager.MOVE_TASK_WITH_HOME)
                    logger(Log.INFO, "Switched to last app (taskId=$targetId) via moveTaskToFront")
                    return@runCatching true
                }
            }
            false
        }.getOrDefault(false)

        if (movedViaRecents) return

        // Strategy 2: Classic Android double-tap KEYCODE_APP_SWITCH recents toggle
        if (injectKeyTap(KeyEvent.KEYCODE_APP_SWITCH)) {
            mainHandler.postDelayed({
                bgExecutor.execute { injectKeyTap(KeyEvent.KEYCODE_APP_SWITCH) }
            }, 130L)
            logger(Log.INFO, "Dispatched double KEYCODE_APP_SWITCH fallback for last app")
        } else {
            logger(Log.WARN, "Last app switch failed on all strategies")
        }
    }

    private fun isLauncherPackage(pkg: String): Boolean {
        return pkg == "com.android.launcher" ||
            pkg == "com.oppo.launcher" ||
            pkg == "com.oplus.launcher" ||
            pkg == "com.oneplus.launcher"
    }

    private fun performShowVolumePanel() {
        runCatching {
            val am = context.getSystemService(AudioManager::class.java)
                ?: throw IllegalStateException("AudioManager unavailable")
            am.adjustVolume(AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
            logger(Log.INFO, "Displayed system volume panel")
        }.onFailure { err ->
            logger(Log.WARN, "Volume panel failed: ${err.message}")
        }
    }

    private fun injectKeyTap(keyCode: Int): Boolean {
        return runCatching {
            val imCls = ReflectionUtil.loadClassOrNull(
                context.classLoader,
                "android.hardware.input.InputManagerGlobal"
            ) ?: ReflectionUtil.loadClassOrNull(
                context.classLoader,
                "android.hardware.input.InputManager"
            ) ?: return false

            val getInstance = ReflectionUtil.findMethodExact(imCls, "getInstance") ?: return false
            val im = getInstance.invoke(null) ?: return false
            val injectMethod = ReflectionUtil.findMethodExact(
                im.javaClass,
                "injectInputEvent",
                InputEvent::class.java,
                Int::class.javaPrimitiveType!!
            ) ?: return false

            val downTime = SystemClock.uptimeMillis()
            val down = KeyEvent(
                downTime,
                downTime,
                KeyEvent.ACTION_DOWN,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD
            )
            val up = KeyEvent(
                downTime,
                downTime + 25L,
                KeyEvent.ACTION_UP,
                keyCode,
                0,
                0,
                KeyCharacterMap.VIRTUAL_KEYBOARD,
                0,
                KeyEvent.FLAG_FROM_SYSTEM,
                InputDevice.SOURCE_KEYBOARD
            )
            val okDown = injectMethod.invoke(im, down, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean ?: false
            val okUp = injectMethod.invoke(im, up, INJECT_INPUT_EVENT_MODE_ASYNC) as? Boolean ?: false
            okDown && okUp
        }.getOrDefault(false)
    }
}
