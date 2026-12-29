package io.github.snapboost.xposed

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.database.ContentObserver
import android.media.MediaActionSound
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.util.Log
import io.github.libxposed.api.XposedInterface
import io.github.snapboost.model.RecentUriDeduplicator
import io.github.snapboost.model.ScreenshotCandidate
import io.github.snapboost.model.ScreenshotHeuristics
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Hooks inside `com.android.systemui` for:
 * 1. Instant shutter-sound silencing ([MediaActionSound.SHUTTER_CLICK] + SystemUI sound controller)
 * 2. Automatic clipboard copy of freshly saved screenshots (direct SystemUI hooks + MediaStore observer)
 * 3. Subtle haptic tick feedback on successful screenshot capture/copy
 * 4. Optional delayed auto-clean of temporary screenshots after clipboard copy
 */
class ScreenshotHook(
    private val module: XposedInterface,
    private val configHolder: RemoteConfigHolder
) {

    private val handles = ArrayList<XposedInterface.HookHandle>()
    private val deduplicator = RecentUriDeduplicator(maxEntries = 32, ttlMs = 12_000L)
    private val observerRegistered = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private var workerThread: HandlerThread? = null
    private var workerHandler: Handler? = null
    private var mediaObserver: ContentObserver? = null

    fun install(classLoader: ClassLoader): List<XposedInterface.HookHandle> {
        hookMediaActionSound()
        hookSystemUiSoundControllers(classLoader)
        hookSystemUiApplicationLifecycle(classLoader)
        hookSystemUiScreenshotExporters(classLoader)

        module.log(
            Log.INFO,
            TAG,
            "ScreenshotHook installed in SystemUI (${handles.size} hook handle(s))"
        )
        return handles.toList()
    }

    private fun hookMediaActionSound() {
        runCatching {
            val playMethod = MediaActionSound::class.java.getDeclaredMethod("play", Int::class.javaPrimitiveType)
            val handle = module.hook(playMethod)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val cfg = configHolder.current
                    if (cfg.enabled && cfg.screenshotSilenceShutter) {
                        val soundName = chain.getArg(0) as? Int
                        if (soundName != null && ScreenshotHeuristics.isShutterSound(soundName)) {
                            if (cfg.verboseLog) {
                                module.log(Log.DEBUG, TAG, "Silenced MediaActionSound.play(SHUTTER_CLICK)")
                            }
                            return@intercept null
                        }
                    }
                    chain.proceed()
                }
            handles.add(handle)
        }.onFailure { err ->
            module.log(Log.WARN, TAG, "Could not hook MediaActionSound.play", err)
        }
    }

    private fun hookSystemUiSoundControllers(classLoader: ClassLoader) {
        val candidateTargets = listOf(
            "com.android.systemui.screenshot.ScreenshotSoundControllerImpl" to setOf(
                "playScreenshotSound",
                "playScreenshotSoundAsync"
            ),
            "com.android.systemui.screenshot.ScreenshotController" to setOf(
                "playCameraSound"
            ),
            "com.android.systemui.screenshot.GlobalScreenshot" to setOf(
                "playCameraSound"
            )
        )

        for ((className, methodNames) in candidateTargets) {
            val clazz = loadClassOrNull(classLoader, className) ?: continue
            for (method in clazz.declaredMethods) {
                if (method.name !in methodNames) continue
                if (method.returnType != Void.TYPE && method.returnType != Void::class.java) continue
                hookProtective(method) { chain ->
                    val cfg = configHolder.current
                    if (cfg.enabled && cfg.screenshotSilenceShutter) {
                        if (cfg.verboseLog) {
                            module.log(Log.DEBUG, TAG, "Silenced ${clazz.simpleName}.${method.name}")
                        }
                        return@hookProtective null
                    }
                    chain.proceed()
                }
            }
        }
    }

    private fun hookSystemUiApplicationLifecycle(classLoader: ClassLoader) {
        val targetClass = loadClassOrNull(classLoader, "com.android.systemui.SystemUIApplication")
            ?: Application::class.java

        runCatching {
            val onCreate = findMethodHierarchy(targetClass, "onCreate") ?: return@runCatching
            hookProtective(onCreate) { chain ->
                val result = chain.proceed()
                val ctx = (chain.thisObject as? Context)?.applicationContext
                    ?: (chain.thisObject as? Context)
                if (ctx != null) {
                    appContext = ctx
                    ensureMediaObserverRegistered(ctx)
                }
                result
            }
        }.onFailure { err ->
            module.log(Log.WARN, TAG, "Could not hook SystemUI Application.onCreate", err)
        }
    }

    /**
     * Best-effort direct hooks on AOSP SystemUI screenshot saver callbacks so clipboard copy
     * fires instantaneously even before MediaStore broadcasts settle.
     */
    private fun hookSystemUiScreenshotExporters(classLoader: ClassLoader) {
        val exporterCallbacks = listOf(
            "com.android.systemui.screenshot.ScreenshotController" to setOf(
                "showUiOnActionsReady",
                "onScreenshotSaved"
            ),
            "com.android.systemui.screenshot.ScreenshotActionsController" to setOf(
                "setCompletedScreenshot"
            )
        )

        for ((className, methodNames) in exporterCallbacks) {
            val clazz = loadClassOrNull(classLoader, className) ?: continue
            for (method in clazz.declaredMethods) {
                if (method.name !in methodNames) continue
                hookProtective(method) { chain ->
                    val ret = chain.proceed()
                    val cfg = configHolder.current
                    if (cfg.enabled && (cfg.screenshotAutoCopy || cfg.screenshotHapticTick || cfg.screenshotAutoCleanSec > 0)) {
                        val extractedUri = extractUriFromArgs(chain.args)
                        val ctx = appContext ?: extractContextFromObject(chain.thisObject)
                        if (extractedUri != null && ctx != null) {
                            handleDirectScreenshotUri(ctx, extractedUri)
                        }
                    }
                    ret
                }
            }
        }
    }

    private fun ensureMediaObserverRegistered(context: Context) {
        if (!observerRegistered.compareAndSet(false, true)) return

        runCatching {
            val thread = HandlerThread("SnapBoost-ScreenshotObserver").apply { start() }
            val handler = Handler(thread.looper)
            val observer = object : ContentObserver(handler) {
                override fun onChange(selfChange: Boolean) {
                    onChange(selfChange, null)
                }

                override fun onChange(selfChange: Boolean, uri: Uri?) {
                    onMediaStoreChanged(context, uri)
                }
            }
            workerThread = thread
            workerHandler = handler
            mediaObserver = observer

            context.contentResolver.registerContentObserver(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                true,
                observer
            )
            module.log(Log.INFO, TAG, "Registered MediaStore screenshot observer in SystemUI")
        }.onFailure { err ->
            observerRegistered.set(false)
            module.log(Log.WARN, TAG, "Failed to register MediaStore observer", err)
        }
    }

    private fun handleDirectScreenshotUri(context: Context, uri: Uri) {
        val handler = workerHandler ?: Handler(Looper.getMainLooper())
        handler.post {
            val nowMs = System.currentTimeMillis()
            val candidate = queryCandidate(context, uri) ?: ScreenshotCandidate(
                uriString = uri.toString(),
                displayName = "Screenshot_${nowMs}.png",
                relativePath = "Pictures/Screenshots/",
                dateTakenMs = nowMs,
                isPending = 0,
                sizeBytes = 1L
            )
            val cfg = configHolder.current
            val verdict = ScreenshotHeuristics.evaluateCandidate(
                candidate = candidate,
                nowMs = nowMs,
                windowMs = cfg.screenshotRecencyWindowMs
            )
            if (!verdict.accepted) {
                if (cfg.verboseLog) {
                    module.log(Log.DEBUG, TAG, "Direct URI skipped ($uri): ${verdict.reason}")
                }
                return@post
            }
            processAcceptedScreenshot(context, uri, nowMs, source = "direct")
        }
    }

    private fun onMediaStoreChanged(context: Context, changedUri: Uri?) {
        val cfg = configHolder.current
        if (!cfg.enabled) return
        if (!cfg.screenshotAutoCopy && !cfg.screenshotHapticTick && cfg.screenshotAutoCleanSec <= 0) {
            return
        }

        val nowMs = System.currentTimeMillis()
        val candidate = queryCandidate(context, changedUri) ?: return
        val verdict = ScreenshotHeuristics.evaluateCandidate(
            candidate = candidate,
            nowMs = nowMs,
            windowMs = cfg.screenshotRecencyWindowMs
        )
        if (!verdict.accepted) {
            if (cfg.verboseLog) {
                module.log(
                    Log.DEBUG,
                    TAG,
                    "MediaStore change rejected (${candidate.uriString}): ${verdict.reason}, ageMs=${verdict.ageMs}"
                )
            }
            return
        }

        val resolvedUri = runCatching { Uri.parse(candidate.uriString) }.getOrNull() ?: return
        processAcceptedScreenshot(context, resolvedUri, nowMs, source = "observer")
    }

    private fun processAcceptedScreenshot(
        context: Context,
        uri: Uri,
        nowMs: Long,
        source: String
    ) {
        if (!deduplicator.tryAcquire(uri.toString(), nowMs)) {
            if (configHolder.current.verboseLog) {
                module.log(Log.DEBUG, TAG, "Deduplicated screenshot ($source): $uri")
            }
            return
        }

        val cfg = configHolder.current
        if (cfg.screenshotAutoCopy) {
            copyScreenshotToClipboard(context, uri)
        }
        if (cfg.screenshotHapticTick) {
            performHapticTick(context)
        }
        if (cfg.screenshotAutoCopy && cfg.screenshotAutoCleanSec > 0) {
            scheduleAutoClean(context, uri, cfg.screenshotAutoCleanSec)
        }
        if (cfg.verboseLog) {
            module.log(
                Log.INFO,
                TAG,
                "Processed screenshot ($source): uri=$uri, copied=${cfg.screenshotAutoCopy}, " +
                    "haptic=${cfg.screenshotHapticTick}, autoCleanSec=${cfg.screenshotAutoCleanSec}"
            )
        }
    }

    private fun copyScreenshotToClipboard(context: Context, uri: Uri) {
        Handler(Looper.getMainLooper()).post {
            runCatching {
                val cm = context.getSystemService(ClipboardManager::class.java)
                    ?: (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?: return@runCatching
                val clip = ClipData.newUri(context.contentResolver, "Screenshot", uri)
                cm.setPrimaryClip(clip)
            }.onFailure { err ->
                module.log(Log.WARN, TAG, "Failed to copy screenshot URI to clipboard: $uri", err)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun performHapticTick(context: Context) {
        runCatching {
            val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vibrator == null || !vibrator.hasVibrator()) return@runCatching

            val effect = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            } else {
                VibrationEffect.createOneShot(14L, 120)
            }
            vibrator.vibrate(effect)
        }.onFailure { err ->
            if (configHolder.current.verboseLog) {
                module.log(Log.DEBUG, TAG, "Haptic tick skipped", err)
            }
        }
    }

    private fun scheduleAutoClean(context: Context, uri: Uri, delaySec: Int) {
        val handler = workerHandler ?: Handler(Looper.getMainLooper())
        handler.postDelayed(
            {
                runCatching {
                    val deleted = context.contentResolver.delete(uri, null, null)
                    if (configHolder.current.verboseLog) {
                        module.log(Log.INFO, TAG, "Auto-clean deleted=$deleted for $uri after ${delaySec}s")
                    }
                }.onFailure { err ->
                    module.log(Log.WARN, TAG, "Auto-clean failed for $uri", err)
                }
            },
            delaySec * 1000L
        )
    }

    private fun queryCandidate(context: Context, targetUri: Uri?): ScreenshotCandidate? {
        val isSpecificItem = targetUri != null && targetUri.lastPathSegment?.toLongOrNull() != null
        val queryUri = if (isSpecificItem) targetUri!! else MediaStore.Images.Media.EXTERNAL_CONTENT_URI

        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.DATE_ADDED)
            add(MediaStore.Images.Media.DATE_MODIFIED)
            add(MediaStore.Images.Media.DATE_TAKEN)
            add(MediaStore.Images.Media.SIZE)
            @Suppress("DEPRECATION")
            add(MediaStore.Images.Media.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
                add(MediaStore.Images.Media.IS_PENDING)
            }
        }.toTypedArray()

        val sortOrder = if (isSpecificItem) null else "${MediaStore.Images.Media.DATE_ADDED} DESC"

        return runCatching {
            context.contentResolver.query(queryUri, projection, null, null, sortOrder)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null

                val idIdx = cursor.getColumnIndex(MediaStore.Images.Media._ID)
                val nameIdx = cursor.getColumnIndex(MediaStore.Images.Media.DISPLAY_NAME)
                val addedIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_ADDED)
                val modIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_MODIFIED)
                val takenIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATE_TAKEN)
                val sizeIdx = cursor.getColumnIndex(MediaStore.Images.Media.SIZE)
                @Suppress("DEPRECATION")
                val dataIdx = cursor.getColumnIndex(MediaStore.Images.Media.DATA)
                val relIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.RELATIVE_PATH)
                } else -1
                val pendingIdx = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.Images.Media.IS_PENDING)
                } else -1

                val rowId = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                val itemUri = if (isSpecificItem) {
                    targetUri!!
                } else if (rowId >= 0L) {
                    Uri.withAppendedPath(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rowId.toString())
                } else {
                    return@use null
                }

                ScreenshotCandidate(
                    uriString = itemUri.toString(),
                    displayName = if (nameIdx >= 0) cursor.getString(nameIdx) else null,
                    relativePath = if (relIdx >= 0) cursor.getString(relIdx) else null,
                    dataPath = if (dataIdx >= 0) cursor.getString(dataIdx) else null,
                    dateAddedSec = if (addedIdx >= 0 && !cursor.isNull(addedIdx)) cursor.getLong(addedIdx) else null,
                    dateModifiedSec = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) else null,
                    dateTakenMs = if (takenIdx >= 0 && !cursor.isNull(takenIdx)) cursor.getLong(takenIdx) else null,
                    isPending = if (pendingIdx >= 0 && !cursor.isNull(pendingIdx)) cursor.getInt(pendingIdx) else 0,
                    sizeBytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx) else 1L
                )
            }
        }.onFailure { err ->
            if (configHolder.current.verboseLog) {
                module.log(Log.DEBUG, TAG, "MediaStore query failed for $queryUri", err)
            }
        }.getOrNull()
    }

    private fun extractUriFromArgs(args: List<Any?>): Uri? {
        for (arg in args) {
            if (arg == null) continue
            if (arg is Uri) return arg
            // Probe common AOSP SavedImageData / ScreenshotSavedResult fields named "uri" or "mUri"
            val cls = arg.javaClass
            for (fieldName in listOf("uri", "mUri", "imageUri")) {
                val value = runCatching {
                    val f = cls.getDeclaredField(fieldName)
                    f.isAccessible = true
                    f.get(arg)
                }.getOrNull()
                if (value is Uri) return value
            }
        }
        return null
    }

    private fun extractContextFromObject(obj: Any?): Context? {
        if (obj == null) return null
        if (obj is Context) return obj.applicationContext ?: obj
        var cls: Class<*>? = obj.javaClass
        while (cls != null && cls != Any::class.java) {
            for (fieldName in listOf("mContext", "context")) {
                val value = runCatching {
                    val f = cls.getDeclaredField(fieldName)
                    f.isAccessible = true
                    f.get(obj)
                }.getOrNull()
                if (value is Context) return value.applicationContext ?: value
            }
            cls = cls.superclass
        }
        return null
    }

    private fun hookProtective(method: Method, block: (XposedInterface.Chain) -> Any?) {
        runCatching {
            val handle = module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain -> block(chain) }
            handles.add(handle)
        }.onFailure { err ->
            module.log(Log.WARN, TAG, "Failed to hook ${method.declaringClass.name}.${method.name}", err)
        }
    }

    private fun loadClassOrNull(classLoader: ClassLoader, name: String): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
    }

    private fun findMethodHierarchy(clazz: Class<*>, name: String, vararg params: Class<*>): Method? {
        var cur: Class<*>? = clazz
        while (cur != null) {
            val found = runCatching { cur.getDeclaredMethod(name, *params) }.getOrNull()
            if (found != null) return found
            cur = cur.superclass
        }
        return null
    }

    companion object {
        private const val TAG = "SnapBoost-Screenshot"
    }
}
