package io.github.appvault.xposed

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import io.github.appvault.model.PolicyResolver
import io.github.appvault.model.RecentsPrivacyMode
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import kotlin.math.max

/**
 * Companion defense-in-depth hook inside `com.android.systemui`.
 *
 * When SystemUI builds or loads a Recents `ThumbnailData` from an `android.window.TaskSnapshot`,
 * if the package is protected by AppVault, this hook ensures any real pixel bitmap is either
 * replaced with a frosted heavily-downscaled blur cover (`BLUR_OVERLAY`) or stripped completely
 * (`APP_THEME` / `DISABLE_SNAPSHOT`), backing up `system_server`'s `RecentsPrivacyHook`.
 */
internal class SystemUiRecentsBlurHook(
    private val xposed: XposedInterface,
    private val store: RemoteConfigStore
) {
    companion object {
        private const val TAG = "SystemUiRecentsBlurHook"
        private const val CLASS_THUMBNAIL_DATA =
            "com.android.systemui.shared.recents.model.ThumbnailData"
    }

    fun install(classLoader: ClassLoader): Int {
        var count = 0
        val tdCls = ReflectionUtil.loadClassOrNull(classLoader, CLASS_THUMBNAIL_DATA) ?: run {
            store.logInfo("[$TAG] $CLASS_THUMBNAIL_DATA not present in this SystemUI build (handled in system_server)")
            return 0
        }

        // Hook static ThumbnailData.fromSnapshot(TaskSnapshot) if available (Android 14-16)
        for (m in ReflectionUtil.findMethodsByName(tdCls, "fromSnapshot")) {
            if (m.parameterTypes.isEmpty() || m.returnType.isPrimitive) continue
            if (safeHook(m, "ThumbnailData.fromSnapshot") { chain ->
                    val data = chain.proceed() ?: return@safeHook null
                    val snapshot = chain.args.firstOrNull()
                    val pkg = ReflectionUtil.extractPackageFromTaskSnapshot(snapshot)
                        ?: return@safeHook data
                    sanitizeThumbnailData(data, pkg)
                    data
                }) {
                count++
            }
        }

        // Hook ThumbnailData(TaskSnapshot) constructor fallback
        for (ctor in tdCls.declaredConstructors) {
            if (ctor.parameterTypes.size != 1) continue
            if (!ctor.parameterTypes[0].name.endsWith("TaskSnapshot")) continue
            ctor.isAccessible = true
            if (safeHook(ctor, "ThumbnailData.<init>(TaskSnapshot)") { chain ->
                    val res = chain.proceed()
                    val data = chain.thisObject
                    val snapshot = chain.args.firstOrNull()
                    val pkg = ReflectionUtil.extractPackageFromTaskSnapshot(snapshot)
                    if (data != null && pkg != null) {
                        sanitizeThumbnailData(data, pkg)
                    }
                    res
                }) {
                count++
            }
        }

        return count
    }

    private fun sanitizeThumbnailData(thumbnailData: Any, packageName: String) {
        val cfg = store.config
        if (!PolicyResolver.shouldProtectRecents(cfg, packageName)) return

        val bitmap = ReflectionUtil.getFieldValue(thumbnailData, "thumbnail") as? Bitmap
        val sanitized: Bitmap? = when (cfg.recentsPrivacyMode) {
            RecentsPrivacyMode.BLUR_OVERLAY -> {
                if (bitmap != null && !bitmap.isRecycled && bitmap.width > 0 && bitmap.height > 0) {
                    createPrivacyBlurBitmap(bitmap)
                } else {
                    null
                }
            }
            RecentsPrivacyMode.APP_THEME,
            RecentsPrivacyMode.DISABLE_SNAPSHOT -> null
        }

        ReflectionUtil.setFieldValue(thumbnailData, "thumbnail", sanitized)
        ReflectionUtil.setFieldValue(thumbnailData, "isRealSnapshot", false)
        store.recentsHits.incrementAndGet()
        store.logVerbose(TAG, "Sanitized SystemUI ThumbnailData for $packageName (${cfg.recentsPrivacyMode.key})")
    }

    /**
     * Produces a strong privacy frosted-blur bitmap by extreme downsampling + upscale + translucent scrim.
     * Works safely even if the input bitmap is HARDWARE-backed (creates a neutral frosted card fallback).
     */
    private fun createPrivacyBlurBitmap(source: Bitmap): Bitmap {
        val w = max(1, source.width)
        val h = max(1, source.height)
        return try {
            val soft = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false)
            } else {
                source
            }
            if (soft != null) {
                // Downsample aggressively to ~12px wide so zero text/faces remain readable
                val tinyW = max(8, w / 48)
                val tinyH = max(8, h / 48)
                val tiny = Bitmap.createScaledBitmap(soft, tinyW, tinyH, true)
                val blurred = Bitmap.createScaledBitmap(tiny, w, h, true)
                tiny.recycle()
                if (soft !== source) soft.recycle()
                val canvas = Canvas(blurred)
                canvas.drawColor(Color.argb(110, 15, 23, 42))
                blurred
            } else {
                createFrostedPlaceholder(w, h)
            }
        } catch (_: Throwable) {
            createFrostedPlaceholder(w, h)
        }
    }

    private fun createFrostedPlaceholder(w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(max(1, w / 4), max(1, h / 4), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.rgb(24, 34, 48))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(60, 94, 234, 212)
            style = Paint.Style.FILL
        }
        canvas.drawCircle(out.width / 2f, out.height / 2f, minOf(out.width, out.height) * 0.18f, paint)
        return out
    }

    private fun safeHook(
        executable: Executable,
        label: String,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            xposed.hook(executable)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            store.recordHookInstalled(label)
            true
        } catch (t: Throwable) {
            store.logWarn("[$TAG] Hook skipped for $label: ${t.message}")
            false
        }
    }
}
