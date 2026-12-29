package io.github.quickflow.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.quickflow.R
import io.github.quickflow.model.QuickFlowSettings
import io.github.quickflow.model.StatusBarGestureRecognizer
import kotlin.math.roundToInt

/**
 * Interactive simulated ColorOS status bar embedded inside the "手势盲操" tab.
 * Backed directly by [StatusBarGestureRecognizer] so users can feel their exact
 * double-tap window, horizontal slide brightness sensitivity, haptic ticks, and
 * long-press threshold live inside the app.
 */
class StatusBarPracticeView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    var settingsProvider: () -> QuickFlowSettings = { ServiceBridge.readSettings() }
    var onFeedback: ((String) -> Unit)? = null

    private val recognizer = StatusBarGestureRecognizer()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingLongPress: Runnable? = null

    private var simulatedBrightness01: Float = 0.62f

    private val barTouchTarget: FrameLayout
    private val brightnessTintOverlay: View
    private val hudPillContainer: LinearLayout
    private val hudPillText: TextView
    private val hudTrack: FrameLayout
    private val hudFill: View

    private val hideHudRunnable = Runnable {
        hudPillContainer.animate().alpha(0.35f).setDuration(260L).start()
    }

    init {
        orientation = VERTICAL

        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Float): Int = (v * density).roundToInt()

        // Top realistic status bar strip
        barTouchTarget = FrameLayout(context).apply {
            setBackgroundResource(R.drawable.bg_practice_bar)
            clipToOutline = true
        }

        // Subtle brightness tint glow across the bar showing live simulated brightness
        brightnessTintOverlay = View(context).apply {
            setBackgroundColor(Color.parseColor("#2460A5FA"))
            alpha = simulatedBrightness01
        }
        barTouchTarget.addView(
            brightnessTintOverlay,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        )

        val statusRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), 0, dp(16f), 0)
        }

        val tvTime = TextView(context).apply {
            text = "10:28"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        val tvCenterHint = TextView(context).apply {
            text = "◀ 横滑调亮 · 双击锁屏 · 长按快捷 ▶"
            setTextColor(Color.parseColor("#B8FFFFFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            gravity = Gravity.CENTER
        }

        val tvRightIcons = TextView(context).apply {
            text = "5G  88%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }

        statusRow.addView(tvTime, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        statusRow.addView(
            tvCenterHint,
            LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8f)
                marginEnd = dp(8f)
            }
        )
        statusRow.addView(tvRightIcons, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))

        barTouchTarget.addView(
            statusRow,
            FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(46f))
        )

        addView(barTouchTarget, LayoutParams(LayoutParams.MATCH_PARENT, dp(46f)))

        // Preview of the frosted brightness pill HUD directly underneath
        hudPillContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20f).toFloat()
                setColor(Color.parseColor("#D9141923"))
                setStroke(dp(1f), Color.parseColor("#35FFFFFF"))
            }
            alpha = 0.85f
        }

        hudPillText = TextView(context).apply {
            text = "☀️ ${StatusBarGestureRecognizer.brightnessToPercent(simulatedBrightness01)}%"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        }

        hudTrack = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4f).toFloat()
                setColor(Color.parseColor("#35FFFFFF"))
            }
        }
        hudFill = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(4f).toFloat()
                setColor(Color.parseColor("#66C2FF"))
            }
        }
        hudTrack.addView(
            hudFill,
            FrameLayout.LayoutParams(dp(54f), FrameLayout.LayoutParams.MATCH_PARENT)
        )

        hudPillContainer.addView(hudPillText)
        hudPillContainer.addView(
            hudTrack,
            LayoutParams(dp(92f), dp(6f)).apply { marginStart = dp(10f) }
        )

        val pillWrapper = FrameLayout(context)
        pillWrapper.addView(
            hudPillContainer,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_HORIZONTAL
            )
        )
        addView(
            pillWrapper,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8f)
            }
        )

        updateHudBrightness(StatusBarGestureRecognizer.brightnessToPercent(simulatedBrightness01))

        barTouchTarget.setOnTouchListener { v, event ->
            handleSimulatedTouch(v, event)
            true
        }
    }

    private fun handleSimulatedTouch(view: View, event: MotionEvent) {
        val settings = settingsProvider().copy(masterEnabled = true)
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val width = view.width.toFloat().coerceAtLeast(200f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val ev = recognizer.onTouchDown(
                    xPx = event.x,
                    yPx = event.y,
                    eventTimeMs = event.eventTime,
                    currentBrightness01 = simulatedBrightness01,
                    settings = settings
                )
                dispatchEvent(ev)
            }
            MotionEvent.ACTION_MOVE -> {
                val ev = recognizer.onTouchMove(
                    xPx = event.x,
                    yPx = event.y,
                    barWidthPx = width,
                    density = density,
                    settings = settings
                )
                dispatchEvent(ev)
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                cancelPendingLongPress()
                val ev = recognizer.onTouchUp(
                    xPx = event.x,
                    yPx = event.y,
                    eventTimeMs = event.eventTime,
                    barWidthPx = width,
                    density = density,
                    settings = settings
                )
                dispatchEvent(ev)
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                cancelPendingLongPress()
                recognizer.onTouchCancel()
            }
        }
    }

    private fun dispatchEvent(ev: StatusBarGestureRecognizer.Event) {
        when (ev) {
            is StatusBarGestureRecognizer.Event.ScheduleLongPress -> {
                cancelPendingLongPress()
                val task = Runnable {
                    val lp = recognizer.onLongPressTimeout(
                        ev.token,
                        settingsProvider().copy(masterEnabled = true)
                    )
                    if (lp is StatusBarGestureRecognizer.Event.LongPressTriggered) {
                        dispatchEvent(lp)
                    }
                }
                pendingLongPress = task
                mainHandler.postDelayed(task, ev.delayMs)
            }
            is StatusBarGestureRecognizer.Event.CancelLongPress -> cancelPendingLongPress()
            is StatusBarGestureRecognizer.Event.DoubleTapSleep -> {
                cancelPendingLongPress()
                performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                showStatusPill("🔒 已触发双击息屏锁屏！")
                onFeedback?.invoke("测试成功：已触发「状态栏双击一键息屏锁屏」")
            }
            is StatusBarGestureRecognizer.Event.BrightnessUpdate -> {
                cancelPendingLongPress()
                simulatedBrightness01 = ev.brightness01
                updateHudBrightness(ev.percent)
                if (ev.hapticMilestone != null) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onFeedback?.invoke("横滑调亮至 ${ev.percent}%（触发 ${ev.hapticMilestone}% 刻度微震）")
                } else {
                    onFeedback?.invoke("正在横滑调节亮度：${ev.percent}%")
                }
            }
            is StatusBarGestureRecognizer.Event.BrightnessCommit -> {
                simulatedBrightness01 = ev.brightness01
                updateHudBrightness(ev.percent)
                mainHandler.removeCallbacks(hideHudRunnable)
                mainHandler.postDelayed(hideHudRunnable, 1200L)
                onFeedback?.invoke("松手提交亮度：${ev.percent}%")
            }
            is StatusBarGestureRecognizer.Event.LongPressTriggered -> {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                showStatusPill("⚡ 长按触发：${ev.action.label}")
                onFeedback?.invoke("测试成功：已触发状态栏长按「${ev.action.label}」")
            }
            is StatusBarGestureRecognizer.Event.None -> Unit
        }
    }

    private fun updateHudBrightness(percent: Int) {
        mainHandler.removeCallbacks(hideHudRunnable)
        hudPillContainer.animate().cancel()
        hudPillContainer.alpha = 1f
        hudPillText.text = "☀️ ${percent}%"
        hudTrack.visibility = View.VISIBLE
        brightnessTintOverlay.alpha = (percent / 100f).coerceIn(0.05f, 1f)

        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val totalPx = (92f * density).roundToInt()
        val fillPx = ((totalPx * percent) / 100f).roundToInt().coerceIn((4f * density).roundToInt(), totalPx)
        val lp = hudFill.layoutParams
        if (lp != null) {
            lp.width = fillPx
            hudFill.layoutParams = lp
        }
    }

    private fun showStatusPill(message: String) {
        mainHandler.removeCallbacks(hideHudRunnable)
        hudPillContainer.animate().cancel()
        hudPillContainer.alpha = 1f
        hudPillText.text = message
        hudTrack.visibility = View.GONE
        mainHandler.postDelayed(hideHudRunnable, 1400L)
    }

    private fun cancelPendingLongPress() {
        pendingLongPress?.let { mainHandler.removeCallbacks(it) }
        pendingLongPress = null
    }

    override fun onDetachedFromWindow() {
        cancelPendingLongPress()
        mainHandler.removeCallbacks(hideHudRunnable)
        super.onDetachedFromWindow()
    }
}
