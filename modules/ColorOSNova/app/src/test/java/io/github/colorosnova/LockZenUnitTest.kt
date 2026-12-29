package io.github.colorosnova

import io.github.colorosnova.model.lockzen.BadgeStyle
import io.github.colorosnova.model.lockzen.ClampRules
import io.github.colorosnova.model.lockzen.KeyguardClockFilter
import io.github.colorosnova.model.lockzen.LockZenConfig
import io.github.colorosnova.model.lockzen.QuoteCategory
import io.github.colorosnova.model.lockzen.RotationPolicy
import io.github.colorosnova.model.lockzen.ZenQuotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class LockZenUnitTest {

    @Test
    fun zenQuotes_curated_pools_have_expected_counts_and_non_blank_text() {
        assertEquals(50, ZenQuotes.POETRY_QUOTES.size)
        assertEquals(24, ZenQuotes.ZEN_QUOTES.size)
        assertEquals(22, ZenQuotes.PHILOSOPHY_QUOTES.size)
        assertEquals(96, ZenQuotes.getPool(QuoteCategory.MIXED, "").size)

        val all = ZenQuotes.getPool(QuoteCategory.MIXED, "")
        assertTrue(all.all { it.text.isNotBlank() })
    }

    @Test
    fun zenQuotes_parseCustomQuotes_handles_dash_separators_and_plain_lines() {
        val raw = """
            心如明镜，物来则应 — 禅语
            
            行到水穷处 —— 王维
            Less is more -- Mies
            保持热爱，奔赴山海
        """.trimIndent()

        val parsed = ZenQuotes.parseCustomQuotes(raw)
        assertEquals(4, parsed.size)
        assertEquals("心如明镜，物来则应", parsed[0].text)
        assertEquals("禅语", parsed[0].author)
        assertEquals("— 禅语", parsed[0].formattedAuthor())

        assertEquals("行到水穷处", parsed[1].text)
        assertEquals("王维", parsed[1].author)

        assertEquals("Less is more", parsed[2].text)
        assertEquals("Mies", parsed[2].author)

        assertEquals("保持热爱，奔赴山海", parsed[3].text)
        assertEquals("", parsed[3].author)
        assertEquals("保持热爱，奔赴山海", parsed[3].formattedSingleLine())
    }

    @Test
    fun zenQuotes_rotation_policies_fixed_screenOn_hourly_and_daily() {
        val custom = "第一句 — 甲\n第二句 — 乙"

        // FIXED_FIRST prefers first custom quote if provided
        val fixed = ZenQuotes.selectQuote(
            category = QuoteCategory.POETRY,
            policy = RotationPolicy.FIXED_FIRST,
            customRaw = custom
        )
        assertEquals("第一句", fixed.text)

        // SCREEN_ON rotates deterministically with floorMod (even negative counts)
        val s0 = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = 0)
        val s1 = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = 1)
        val sWrap = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = ZenQuotes.ZEN_QUOTES.size)
        assertEquals(ZenQuotes.ZEN_QUOTES[0], s0)
        assertEquals(ZenQuotes.ZEN_QUOTES[1], s1)
        assertEquals(s0, sWrap)

        // HOURLY stays stable within the same hour and advances next hour
        val hBase = 1_700_000_000_000L
        val h1a = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.HOURLY, nowEpochMillis = hBase, timeZoneOffsetMillis = 0)
        val h1b = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.HOURLY, nowEpochMillis = hBase + 60_000L, timeZoneOffsetMillis = 0)
        val h2 = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.HOURLY, nowEpochMillis = hBase + 3_600_000L, timeZoneOffsetMillis = 0)
        assertEquals(h1a, h1b)
        assertNotEquals(h1a, h2)

        // DAILY stays stable within the same UTC day and advances next day
        val dBase = 86_400_000L * 20_000L + 3_600_000L
        val d1a = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.DAILY, nowEpochMillis = dBase, timeZoneOffsetMillis = 0)
        val d1b = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.DAILY, nowEpochMillis = dBase + 36_000_000L, timeZoneOffsetMillis = 0)
        val d2 = ZenQuotes.selectQuote(QuoteCategory.POETRY, RotationPolicy.DAILY, nowEpochMillis = dBase + 86_400_000L, timeZoneOffsetMillis = 0)
        assertEquals(d1a, d1b)
        assertNotEquals(d1a, d2)
    }

    @Test
    fun zenQuotes_custom_category_falls_back_to_poetry_when_empty() {
        val pool = ZenQuotes.getPool(QuoteCategory.CUSTOM, "   \n  ")
        assertEquals(ZenQuotes.POETRY_QUOTES, pool)
    }

    @Test
    fun zenQuotes_formatBadgeText_renders_none_divider_and_date_weekday() {
        assertEquals("", ZenQuotes.formatBadgeText(BadgeStyle.NONE))
        assertEquals(ZenQuotes.DIVIDER_DECORATION, ZenQuotes.formatBadgeText(BadgeStyle.DIVIDER))

        val utc = TimeZone.getTimeZone("UTC")
        val cal = Calendar.getInstance(utc).apply {
            clear()
            set(2026, Calendar.DECEMBER, 27, 12, 0, 0) // Sunday
        }
        assertEquals("12月27日 · 周日", ZenQuotes.formatBadgeText(BadgeStyle.DATE_WEEKDAY, cal.timeInMillis, utc))
    }

    @Test
    fun clampRules_and_lockZenConfig_sanitized_clamp_nan_infinity_and_bounds() {
        val dirty = LockZenConfig(
            quoteFontSizeSp = Float.NaN,
            quoteLetterSpacing = Float.POSITIVE_INFINITY,
            quoteOpacity = 5,
            quoteYOffsetDp = -999,
            clockScalePercent = 200,
            clockOpacity = 10,
            shortcutOpacity = 500
        ).sanitized()

        assertEquals(ClampRules.DEFAULT_FONT_SIZE_SP, dirty.quoteFontSizeSp, 0.001f)
        assertEquals(ClampRules.DEFAULT_LETTER_SPACING, dirty.quoteLetterSpacing, 0.001f)
        assertEquals(ClampRules.DEFAULT_FONT_SIZE_SP, ClampRules.clampFontSizeSp(Float.NEGATIVE_INFINITY), 0.001f)
        assertEquals(ClampRules.MIN_QUOTE_OPACITY, dirty.quoteOpacity)
        assertEquals(ClampRules.MIN_Y_OFFSET_DP, dirty.quoteYOffsetDp)
        assertEquals(ClampRules.MAX_CLOCK_SCALE_PERCENT, dirty.clockScalePercent)
        assertEquals(ClampRules.MIN_CLOCK_OPACITY, dirty.clockOpacity)
        assertEquals(ClampRules.MAX_SHORTCUT_OPACITY, dirty.shortcutOpacity)
    }

    @Test
    fun keyguardClockFilter_rejects_pin_digits_bouncer_qs_and_statusbar_clock() {
        // Bouncer / PIN / QS / status bar subtrees MUST be excluded (LZ-03B)
        assertTrue(KeyguardClockFilter.isExcludedSubtree("com.android.keyguard.KeyguardPinBasedInputView", "pin_container"))
        assertTrue(KeyguardClockFilter.isExcludedSubtree("com.android.keyguard.KeyguardBouncerView", ""))
        assertTrue(KeyguardClockFilter.isExcludedSubtree("android.widget.FrameLayout", "qs_header"))
        assertTrue(KeyguardClockFilter.isExcludedSubtree("android.widget.LinearLayout", "notification_stack_scroller"))
        assertFalse(KeyguardClockFilter.isExcludedSubtree("com.android.keyguard.KeyguardStatusView", "keyguard_status_view"))

        // Single-digit PIN keypad buttons ("0"-"9") at large 36sp MUST NEVER match as clocks!
        for (digit in 0..9) {
            assertFalse(
                "PIN digit $digit must not match",
                KeyguardClockFilter.isLikelyKeyguardClock(
                    fullClassName = "android.widget.TextView",
                    simpleClassName = "TextView",
                    entryName = "digit_text",
                    text = digit.toString(),
                    textSizeSp = 38f,
                    inClockContainer = false
                )
            )
            assertFalse(KeyguardClockFilter.isLikelyClockText(digit.toString(), 48f, inClockContainer = true))
        }

        // PulseBar status bar clocks MUST NEVER match
        assertFalse(
            KeyguardClockFilter.isLikelyKeyguardClock(
                fullClassName = "com.android.systemui.statusbar.policy.Clock",
                simpleClassName = "Clock",
                entryName = "clock",
                text = "09:41",
                textSizeSp = 15f,
                inClockContainer = false
            )
        )

        // Genuine lockscreen clocks (horizontal "09:41", stacked "09\n41", or 2-digit segment inside clock container) match
        assertTrue(KeyguardClockFilter.isLikelyClockText("09:41", 56f, inClockContainer = false))
        assertTrue(KeyguardClockFilter.isLikelyClockText("09\n41", 64f, inClockContainer = false))
        assertTrue(KeyguardClockFilter.isLikelyClockText("09", 64f, inClockContainer = true))
        assertFalse(KeyguardClockFilter.isLikelyClockText("09", 64f, inClockContainer = false))
    }

    @Test
    fun zenQuotes_caches_custom_quotes_and_caps_line_count() {
        val raw = "清风徐来 — 苏轼\n静水流深"
        val first = ZenQuotes.parseCustomQuotes(raw)
        val second = ZenQuotes.parseCustomQuotes(raw)
        assertSame(first, second)

        val hugeRaw = (1..350).joinToString("\n") { "第 $it 句禅语" }
        val capped = ZenQuotes.parseCustomQuotes(hugeRaw)
        assertEquals(200, capped.size)
    }
}
