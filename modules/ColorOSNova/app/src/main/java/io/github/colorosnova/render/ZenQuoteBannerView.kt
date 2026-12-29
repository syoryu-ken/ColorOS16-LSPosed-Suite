package io.github.colorosnova.render

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.colorosnova.model.lockzen.BadgeStyle
import io.github.colorosnova.model.lockzen.CardStyle
import io.github.colorosnova.model.lockzen.LockZenConfig
import io.github.colorosnova.model.lockzen.ZenQuote
import io.github.colorosnova.model.lockzen.ZenQuotes
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure programmatic lockscreen Zen quote card view shared between SystemUI and live preview.
 */
class ZenQuoteBannerView(
    context: Context,
    private val previewMode: Boolean = false
) : LinearLayout(context) {

    companion object {
        const val VIEW_TAG = "io.github.colorosnova.ZEN_QUOTE_BANNER"
        private const val UDFPS_SAFE_BOTTOM_MARGIN_DP = 150f
    }

    private val cardContainer: LinearLayout
    private val topRuleView: View
    private val badgeTextView: TextView
    private val quoteTextView: TextView
    private val authorTextView: TextView
    private val bottomRuleView: View

    private val sansLightTypeface: Typeface by lazy { Typeface.create("sans-serif-light", Typeface.NORMAL) }
    private val sansNormalTypeface: Typeface by lazy { Typeface.create("sans-serif", Typeface.NORMAL) }

    private var frostedPillBg: GradientDrawable? = null
    private var poetryNoteBg: GradientDrawable? = null
    private var lastAppliedCardStyle: CardStyle? = null
    private var lastQuoteKey: String = ""
    private var requestedTranslationYPx: Float = 0f
    private val screenLocBuf = IntArray(2)

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        tag = VIEW_TAG
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false

        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS

        cardContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isClickable = false
            isFocusable = false
        }

        topRuleView = View(context).apply { visibility = GONE }

        badgeTextView = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
        }

        quoteTextView = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setLineSpacing(dp(3f).toFloat(), 1.12f)
            isClickable = false
            isFocusable = false
        }

        authorTextView = TextView(context).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            includeFontPadding = false
            ellipsize = TextUtils.TruncateAt.END
            isClickable = false
            isFocusable = false
        }

        bottomRuleView = View(context).apply { visibility = GONE }

        cardContainer.addView(
            topRuleView,
            LayoutParams(dp(44f), max(1, dp(0.75f))).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(5f)
            }
        )
        cardContainer.addView(
            badgeTextView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(4f)
            }
        )
        cardContainer.addView(
            quoteTextView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )
        cardContainer.addView(
            authorTextView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(4f)
            }
        )
        cardContainer.addView(
            bottomRuleView,
            LayoutParams(dp(44f), max(1, dp(0.75f))).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(5f)
            }
        )

        addView(
            cardContainer,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
        )
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false

    override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = false

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (!previewMode && changed) {
            applySafeTranslationY()
        }
    }

    fun applyState(
        config: LockZenConfig,
        quote: ZenQuote,
        nowEpochMillis: Long = System.currentTimeMillis(),
        animateChange: Boolean = false
    ) {
        val safe = config.sanitized()
        if (!safe.moduleEnabled || !safe.quoteEnabled) {
            visibility = GONE
            return
        }
        visibility = VISIBLE

        val scaleFactor = if (previewMode) 0.86f else 1.0f
        val fontSp = safe.quoteFontSizeSp * scaleFactor
        val authorSp = max(9.5f, fontSp - 2.4f)
        val badgeSp = max(8.5f, fontSp - 3.6f)

        if (lastAppliedCardStyle != safe.cardStyle) {
            applyCardStyle(safe.cardStyle)
            lastAppliedCardStyle = safe.cardStyle
        }

        quoteTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp)
        quoteTextView.letterSpacing = safe.quoteLetterSpacing

        authorTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, authorSp)
        authorTextView.letterSpacing = safe.quoteLetterSpacing * 0.65f

        badgeTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, badgeSp)
        badgeTextView.letterSpacing = 0.14f

        val badgeText = ZenQuotes.formatBadgeText(safe.badgeStyle, nowEpochMillis)
        if (badgeText.isEmpty() || safe.badgeStyle == BadgeStyle.NONE) {
            badgeTextView.visibility = GONE
        } else {
            badgeTextView.text = badgeText
            badgeTextView.visibility = VISIBLE
        }

        val authorFormatted = quote.formattedAuthor()
        if (authorFormatted.isEmpty()) {
            authorTextView.visibility = GONE
        } else {
            authorTextView.text = authorFormatted
            authorTextView.visibility = VISIBLE
        }

        val newQuoteKey = "${quote.text}|${quote.author}"
        val targetAlpha = safe.quoteOpacity / 100f
        if (animateChange && lastQuoteKey.isNotEmpty() && lastQuoteKey != newQuoteKey) {
            animate().cancel()
            quoteTextView.text = quote.text
            alpha = max(0.15f, targetAlpha * 0.25f)
            animate()
                .alpha(targetAlpha)
                .setDuration(260L)
                .start()
        } else {
            quoteTextView.text = quote.text
            alpha = targetAlpha
        }
        lastQuoteKey = newQuoteKey

        val effectiveOffsetDp = if (previewMode) {
            (safe.quoteYOffsetDp * 0.28f)
        } else {
            safe.quoteYOffsetDp.toFloat()
        }
        requestedTranslationYPx = dpFloat(effectiveOffsetDp)
        applySafeTranslationY()

        val maxCardWidth = if (previewMode) {
            ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            val screenWidth = resources.displayMetrics.widthPixels
            (screenWidth * 0.84f).roundToInt().coerceAtLeast(dp(220f))
        }
        quoteTextView.maxWidth = if (previewMode) {
            dp(260f)
        } else {
            (maxCardWidth - dp(44f)).coerceAtLeast(dp(180f))
        }
    }

    private fun applySafeTranslationY() {
        if (previewMode) {
            translationY = requestedTranslationYPx
            return
        }
        val screenH = resources.displayMetrics.heightPixels
        if (isAttachedToWindow && height > 0 && screenH > 0) {
            getLocationOnScreen(screenLocBuf)
            val naturalTop = screenLocBuf[1].toFloat() + paddingTop - translationY
            val naturalBottom = screenLocBuf[1].toFloat() + height - paddingBottom - translationY
            val udfpsCeiling = (screenH - dp(UDFPS_SAFE_BOTTOM_MARGIN_DP)).toFloat()
            val topFloor = dp(48f).toFloat()
            val maxAllowedY = udfpsCeiling - naturalBottom
            val minAllowedY = topFloor - naturalTop
            val clamped = if (minAllowedY <= maxAllowedY) {
                requestedTranslationYPx.coerceIn(minAllowedY, maxAllowedY)
            } else {
                min(requestedTranslationYPx, maxAllowedY)
            }
            translationY = clamped
        } else {
            translationY = requestedTranslationYPx
        }
    }

    private fun applyCardStyle(style: CardStyle) {
        when (style) {
            CardStyle.MINIMAL_TEXT -> {
                cardContainer.background = null
                cardContainer.elevation = 0f
                val padH = dp(if (previewMode) 12f else 18f)
                val padV = dp(if (previewMode) 6f else 8f)
                cardContainer.setPadding(padH, padV, padH, padV)

                topRuleView.visibility = GONE
                bottomRuleView.visibility = GONE

                quoteTextView.setTextColor(Color.parseColor("#F8FAFC"))
                quoteTextView.typeface = sansLightTypeface
                quoteTextView.setShadowLayer(7f, 0f, 2f, Color.argb(185, 0, 0, 0))

                authorTextView.setTextColor(Color.argb(212, 240, 245, 250))
                authorTextView.typeface = sansNormalTypeface
                authorTextView.setShadowLayer(5f, 0f, 1.5f, Color.argb(165, 0, 0, 0))

                badgeTextView.setTextColor(Color.argb(185, 226, 234, 244))
                badgeTextView.setShadowLayer(4f, 0f, 1f, Color.argb(150, 0, 0, 0))
            }

            CardStyle.FROSTED_PILL -> {
                val bg = frostedPillBg ?: GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(110, 22, 28, 42),
                        Color.argb(88, 12, 16, 26)
                    )
                ).apply {
                    cornerRadius = dp(24f).toFloat()
                    setStroke(max(1, dp(0.9f)), Color.argb(78, 255, 255, 255))
                }.also { frostedPillBg = it }
                cardContainer.background = bg
                cardContainer.elevation = dp(2f).toFloat()
                val padH = dp(if (previewMode) 16f else 22f)
                val padV = dp(if (previewMode) 9f else 12f)
                cardContainer.setPadding(padH, padV, padH, padV)

                topRuleView.visibility = GONE
                bottomRuleView.visibility = GONE

                quoteTextView.setTextColor(Color.parseColor("#FFFFFF"))
                quoteTextView.typeface = sansNormalTypeface
                quoteTextView.setShadowLayer(3f, 0f, 1f, Color.argb(120, 0, 0, 0))

                authorTextView.setTextColor(Color.argb(200, 224, 232, 245))
                authorTextView.typeface = sansLightTypeface
                authorTextView.setShadowLayer(2f, 0f, 1f, Color.argb(100, 0, 0, 0))

                badgeTextView.setTextColor(Color.argb(178, 210, 224, 245))
                badgeTextView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }

            CardStyle.POETRY_NOTE -> {
                val bg = poetryNoteBg ?: GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.argb(98, 24, 22, 20),
                        Color.argb(74, 15, 16, 20)
                    )
                ).apply {
                    cornerRadius = dp(10f).toFloat()
                    setStroke(max(1, dp(0.85f)), Color.argb(110, 242, 223, 186))
                }.also { poetryNoteBg = it }
                cardContainer.background = bg
                cardContainer.elevation = dp(1.5f).toFloat()
                val padH = dp(if (previewMode) 15f else 20f)
                val padV = dp(if (previewMode) 10f else 13f)
                cardContainer.setPadding(padH, padV, padH, padV)

                val ruleColor = Color.argb(125, 242, 223, 186)
                topRuleView.setBackgroundColor(ruleColor)
                bottomRuleView.setBackgroundColor(ruleColor)
                topRuleView.visibility = VISIBLE
                bottomRuleView.visibility = VISIBLE

                quoteTextView.setTextColor(Color.parseColor("#FFFDF5"))
                quoteTextView.setTypeface(Typeface.SERIF, Typeface.NORMAL)
                quoteTextView.setShadowLayer(4f, 0f, 1.5f, Color.argb(140, 0, 0, 0))

                authorTextView.setTextColor(Color.argb(215, 242, 223, 186))
                authorTextView.setTypeface(Typeface.SERIF, Typeface.ITALIC)
                authorTextView.setShadowLayer(3f, 0f, 1f, Color.argb(120, 0, 0, 0))

                badgeTextView.setTextColor(Color.argb(200, 242, 223, 186))
                badgeTextView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }
        }
    }

    private fun dp(value: Float): Int = dpFloat(value).roundToInt()

    private fun dpFloat(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}
