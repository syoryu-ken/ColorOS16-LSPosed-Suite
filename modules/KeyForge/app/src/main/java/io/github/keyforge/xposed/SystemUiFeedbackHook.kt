package io.github.keyforge.xposed

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import io.github.keyforge.model.PrefKeys
import io.github.libxposed.api.XposedInterface
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Lightweight SystemUI companion hook (`com.android.systemui` scope).
 * Displays a brief, non-intrusive floating confirmation pill at the top of the screen
 * whenever KeyForge triggers a hardware key shortcut from `system_server`.
 */
internal class SystemUiFeedbackHook(
    private val xposed: XposedInterface,
    private val configHolder: KeyForgeConfigHolder,
    private val logger: KeyForgeLogger
) {
    companion object {
        private const val CLASS_SYSTEMUI_APP = "com.android.systemui.SystemUIApplication"
        private const val HUD_DURATION_MS = 1650L
    }

    private val receiverRegistered = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var systemUiContext: Context? = null

    private var activePillView: View? = null
    private var dismissRunnable: Runnable? = null

    // Keep strong reference to receiver for SystemUI process lifetime
    private val feedbackReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != PrefKeys.ACTION_KEY_FEEDBACK) return
            if (!configHolder.current.systemUiHudEnabled) return
            val title = intent.getStringExtra(PrefKeys.EXTRA_TITLE) ?: return
            val subtitle = intent.getStringExtra(PrefKeys.EXTRA_SUBTITLE) ?: ""
            val success = intent.getBooleanExtra(PrefKeys.EXTRA_SUCCESS, true)
            mainHandler.post { showFloatingPill(context, title, subtitle, success) }
        }
    }

    fun install(cl: ClassLoader) {
        val sysUiApp = ReflectionUtil.loadClassOrNull(cl, CLASS_SYSTEMUI_APP)
        val targetClass = sysUiApp ?: Application::class.java
        val onCreate = ReflectionUtil.findMethodExact(targetClass, "onCreate")
        if (onCreate == null) {
            logger.warn("SystemUI onCreate not found on ${targetClass.name}")
            return
        }

        try {
            xposed.hook(onCreate)
                .setPriority(XposedInterface.PRIORITY_DEFAULT)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val res = chain.proceed()
                    runCatching {
                        val app = chain.thisObject as? Context ?: return@runCatching
                        attachReceiver(app)
                    }
                    res
                }
            logger.recordHookInstalled("${targetClass.simpleName}.onCreate")
        } catch (t: Throwable) {
            logger.warn("Failed hooking SystemUI onCreate", t)
        }
    }

    private fun attachReceiver(ctx: Context) {
        if (!receiverRegistered.compareAndSet(false, true)) return
        systemUiContext = ctx.applicationContext ?: ctx
        try {
            val filter = IntentFilter(PrefKeys.ACTION_KEY_FEEDBACK)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(feedbackReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                ctx.registerReceiver(feedbackReceiver, filter)
            }
            logger.info("SystemUI HUD feedback receiver registered")
        } catch (t: Throwable) {
            receiverRegistered.set(false)
            logger.warn("Failed registering SystemUI HUD receiver", t)
        }
    }

    private fun showFloatingPill(ctx: Context, title: String, subtitle: String, success: Boolean) {
        removeActivePillImmediate(ctx)
        val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return

        val isDark = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

        val pill = buildPillView(ctx, title, subtitle, success, isDark)
        val dp = ctx.resources.displayMetrics.density

        val statusBarSubPanelType = (ReflectionUtil.getStaticFieldValue(
            WindowManager.LayoutParams::class.java,
            "TYPE_STATUS_BAR_SUB_PANEL"
        ) as? Int) ?: 2017

        @Suppress("DEPRECATION")
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            statusBarSubPanelType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = (52 * dp).toInt()
        }

        val added = runCatching {
            wm.addView(pill, lp)
            true
        }.getOrElse {
            // Safe fallback window type if OEM restricts sub-panel
            lp.type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            runCatching {
                wm.addView(pill, lp)
                true
            }.getOrDefault(false)
        }

        if (!added) return

        activePillView = pill
        pill.alpha = 0f
        pill.scaleX = 0.92f
        pill.scaleY = 0.92f
        pill.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(180L)
            .start()

        val dismiss = Runnable {
            val view = activePillView ?: return@Runnable
            view.animate()
                .alpha(0f)
                .scaleX(0.95f)
                .scaleY(0.95f)
                .setDuration(180L)
                .withEndAction { removeActivePillImmediate(ctx) }
                .start()
        }
        dismissRunnable = dismiss
        mainHandler.postDelayed(dismiss, HUD_DURATION_MS)
    }

    private fun buildPillView(
        ctx: Context,
        title: String,
        subtitle: String,
        success: Boolean,
        isDark: Boolean
    ): View {
        val dp = ctx.resources.displayMetrics.density
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16 * dp).toInt(), (10 * dp).toInt(), (18 * dp).toInt(), (10 * dp).toInt())
            background = GradientDrawable().apply {
                cornerRadius = 28f * dp
                setColor(if (isDark) Color.argb(232, 24, 28, 38) else Color.argb(240, 250, 252, 255))
                setStroke(
                    (1 * dp).toInt().coerceAtLeast(1),
                    if (isDark) Color.argb(90, 129, 140, 248) else Color.argb(70, 59, 105, 152)
                )
            }
            elevation = 10f * dp
        }

        val dot = View(ctx).apply {
            val size = (9 * dp).toInt()
            layoutParams = LinearLayout.LayoutParams(size, size).apply {
                marginEnd = (10 * dp).toInt()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(
                    when {
                        !success -> Color.parseColor("#EF4444")
                        isDark -> Color.parseColor("#38BDF8")
                        else -> Color.parseColor("#2563EB")
                    }
                )
            }
        }
        container.addView(dot)

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val tvTitle = TextView(ctx).apply {
            text = "KeyForge · $title"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextColor(if (isDark) Color.parseColor("#F8FAFC") else Color.parseColor("#0F172A"))
        }
        textCol.addView(tvTitle)

        if (subtitle.isNotBlank()) {
            val tvSub = TextView(ctx).apply {
                text = subtitle
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(if (isDark) Color.parseColor("#94A3B8") else Color.parseColor("#475569"))
            }
            textCol.addView(tvSub)
        }

        container.addView(textCol)
        return container
    }

    private fun removeActivePillImmediate(ctx: Context) {
        dismissRunnable?.let { mainHandler.removeCallbacks(it) }
        dismissRunnable = null
        val view = activePillView ?: return
        activePillView = null
        runCatching {
            val wm = ctx.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeViewImmediate(view)
        }
    }
}
