package io.github.lockzen.view

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import io.github.lockzen.model.BadgeStyle
import io.github.lockzen.model.CardStyle
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.ZenQuote
import io.github.lockzen.model.ZenQuotes
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure programmatic lockscreen Zen quote card view.
 * Deliberately avoids referencing module `R.*` resources so it renders identically
 * inside both `com.android.systemui` (via LSPosed) and the app's Live Preview card.
 */
class ZenQuoteBannerView(
    context: Context,
    private val previewMode: Boolean = false
) : LinearLayout(context) {

    companion object {
        const val VIEW_TAG = "io.github.lockzen.ZEN_QUOTE_BANNER"
    }

    private val cardContainer: LinearLayout
    private val topRuleView: View
    private val badgeTextView: TextView
    private val quoteTextView: TextView
    private val authorTextView: TextView
    private val bottomRuleView: View

    private var lastQuoteKey: String = ""

    init {
        if (id == NO_ID) {
            id = generateViewId()
        }
        tag = VIEW_TAG
        orientation = VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        clipToPadding = false

        // Never intercept lockscreen gestures, swipes, or optical fingerprint taps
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

        topRuleView = View(context).apply {
            visibility = GONE
        }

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

        bottomRuleView = View(context).apply {
            visibility = GONE
        }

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

    /**
     * Renders the quote and applies all typography, card chrome, opacity, and Y-offset preferences.
     */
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

        // Apply card style chrome & typography
        when (safe.cardStyle) {
            CardStyle.MINIMAL_TEXT -> {
                cardContainer.background = null
                cardContainer.elevation = 0f
                val padH = dp(if (previewMode) 12f else 18f)
                val padV = dp(if (previewMode) 6f else 8f)
                cardContainer.setPadding(padH, padV, padH, padV)

                topRuleView.visibility = GONE
                bottomRuleView.visibility = GONE

                quoteTextView.setTextColor(Color.parseColor("#F8FAFC"))
                quoteTextView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL))
                quoteTextView.setShadowLayer(7f, 0f, 2f, Color.argb(185, 0, 0, 0))

                authorTextView.setTextColor(Color.argb(212, 240, 245, 250))
                authorTextView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL))
                authorTextView.setShadowLayer(5f, 0f, 1.5f, Color.argb(165, 0, 0, 0))

                badgeTextView.setTextColor(Color.argb(185, 226, 234, 244))
                badgeTextView.setShadowLayer(4f, 0f, 1f, Color.argb(150, 0, 0, 0))
            }

            CardStyle.FROSTED_PILL -> {
                val bg = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(110, 22, 28, 42),
                        Color.argb(88, 12, 16, 26)
                    )
                ).apply {
                    cornerRadius = dp(24f).toFloat()
                    setStroke(max(1, dp(0.9f)), Color.argb(78, 255, 255, 255))
                }
                cardContainer.background = bg
                cardContainer.elevation = dp(2f).toFloat()
                val padH = dp(if (previewMode) 16f else 22f)
                val padV = dp(if (previewMode) 9f else 12f)
                cardContainer.setPadding(padH, padV, padH, padV)

                topRuleView.visibility = GONE
                bottomRuleView.visibility = GONE

                quoteTextView.setTextColor(Color.parseColor("#FFFFFF"))
                quoteTextView.setTypeface(Typeface.create("sans-serif", Typeface.NORMAL))
                quoteTextView.setShadowLayer(3f, 0f, 1f, Color.argb(120, 0, 0, 0))

                authorTextView.setTextColor(Color.argb(200, 224, 232, 245))
                authorTextView.setTypeface(Typeface.create("sans-serif-light", Typeface.NORMAL))
                authorTextView.setShadowLayer(2f, 0f, 1f, Color.argb(100, 0, 0, 0))

                badgeTextView.setTextColor(Color.argb(178, 210, 224, 245))
                badgeTextView.setShadowLayer(0f, 0f, 0f, Color.TRANSPARENT)
            }

            CardStyle.POETRY_NOTE -> {
                val bg = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.argb(98, 24, 22, 20),
                        Color.argb(74, 15, 16, 20)
                    )
                ).apply {
                    cornerRadius = dp(10f).toFloat()
                    setStroke(max(1, dp(0.85f)), Color.argb(110, 242, 223, 186))
                }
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

        // Typography sizing & tracking
        quoteTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, fontSp)
        quoteTextView.letterSpacing = safe.quoteLetterSpacing

        authorTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, authorSp)
        authorTextView.letterSpacing = safe.quoteLetterSpacing * 0.65f

        badgeTextView.setTextSize(TypedValue.COMPLEX_UNIT_SP, badgeSp)
        badgeTextView.letterSpacing = 0.14f

        // Badge text
        val badgeText = ZenQuotes.formatBadgeText(safe.badgeStyle, nowEpochMillis)
        if (badgeText.isEmpty() || safe.badgeStyle == BadgeStyle.NONE) {
            badgeTextView.visibility = GONE
        } else {
            badgeTextView.text = badgeText
            badgeTextView.visibility = VISIBLE
        }

        // Author line
        val authorFormatted = quote.formattedAuthor()
        if (authorFormatted.isEmpty()) {
            authorTextView.visibility = GONE
        } else {
            authorTextView.text = authorFormatted
            authorTextView.visibility = VISIBLE
        }

        // Quote text with optional smooth fade on rotation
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

        // Y-offset translation (proportionally damped inside mini preview so card stays framed)
        val effectiveOffsetDp = if (previewMode) {
            (safe.quoteYOffsetDp * 0.28f)
        } else {
            safe.quoteYOffsetDp.toFloat()
        }
        translationY = dpFloat(effectiveOffsetDp)

        // Ensure sensible max width on wide displays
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

    private fun dp(value: Float): Int = dpFloat(value).roundToInt()

    private fun dpFloat(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value, resources.displayMetrics)
}
