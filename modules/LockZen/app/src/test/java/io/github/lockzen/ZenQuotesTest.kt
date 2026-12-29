package io.github.lockzen

import io.github.lockzen.model.BadgeStyle
import io.github.lockzen.model.LockZenConfig
import io.github.lockzen.model.QuoteCategory
import io.github.lockzen.model.RotationPolicy
import io.github.lockzen.model.ZenQuotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class ZenQuotesTest {

    @Test
    fun curatedCollectionsMeetSizeAndQualityRequirements() {
        assertTrue("Expected 40+ classical poetry quotes", ZenQuotes.POETRY_QUOTES.size >= 40)
        assertTrue("Expected 20+ zen quotes", ZenQuotes.ZEN_QUOTES.size >= 20)
        assertTrue("Expected 20+ philosophy quotes", ZenQuotes.PHILOSOPHY_QUOTES.size >= 20)

        assertTrue(ZenQuotes.POETRY_QUOTES.all { it.text.isNotBlank() && it.author.isNotBlank() })
        assertTrue(ZenQuotes.ZEN_QUOTES.all { it.text.isNotBlank() })
        assertTrue(ZenQuotes.PHILOSOPHY_QUOTES.all { it.text.isNotBlank() && it.author.isNotBlank() })

        assertEquals(
            "Poetry quotes should be unique",
            ZenQuotes.POETRY_QUOTES.size,
            ZenQuotes.POETRY_QUOTES.map { it.text }.toSet().size
        )
        assertEquals(
            "Zen quotes should be unique",
            ZenQuotes.ZEN_QUOTES.size,
            ZenQuotes.ZEN_QUOTES.map { it.text }.toSet().size
        )
        assertEquals(
            "Philosophy quotes should be unique",
            ZenQuotes.PHILOSOPHY_QUOTES.size,
            ZenQuotes.PHILOSOPHY_QUOTES.map { it.text }.toSet().size
        )
    }

    @Test
    fun parseCustomQuotesSupportsMultilineAndAuthors() {
        val raw = """
            
              山高月小，水落石出 — 苏轼  
            静水流深
            行到水穷处 —— 王维
            Less, but better. -- Dieter Rams
            
        """.trimIndent()

        val parsed = ZenQuotes.parseCustomQuotes(raw)
        assertEquals(4, parsed.size)

        assertEquals("山高月小，水落石出", parsed[0].text)
        assertEquals("苏轼", parsed[0].author)
        assertEquals("— 苏轼", parsed[0].formattedAuthor())

        assertEquals("静水流深", parsed[1].text)
        assertEquals("", parsed[1].author)
        assertEquals("", parsed[1].formattedAuthor())

        assertEquals("行到水穷处", parsed[2].text)
        assertEquals("王维", parsed[2].author)

        assertEquals("Less, but better.", parsed[3].text)
        assertEquals("Dieter Rams", parsed[3].author)
    }

    @Test
    fun emptyCustomCategoryFallsBackGracefullyToPoetry() {
        val poolBlank = ZenQuotes.getPool(QuoteCategory.CUSTOM, "   \n  \n")
        assertEquals(ZenQuotes.POETRY_QUOTES, poolBlank)

        val selected = ZenQuotes.selectQuote(
            category = QuoteCategory.CUSTOM,
            policy = RotationPolicy.SCREEN_ON,
            customRaw = "",
            screenOnCount = 0
        )
        assertEquals(ZenQuotes.POETRY_QUOTES.first(), selected)
    }

    @Test
    fun mixedPoolCombinesAllBuiltInAndCustomQuotes() {
        val custom = "自强不息\n厚德载物"
        val pool = ZenQuotes.getPool(QuoteCategory.MIXED, custom)
        val expectedSize = ZenQuotes.POETRY_QUOTES.size +
            ZenQuotes.ZEN_QUOTES.size +
            ZenQuotes.PHILOSOPHY_QUOTES.size + 2
        assertEquals(expectedSize, pool.size)
        assertEquals("厚德载物", pool.last().text)
    }

    @Test
    fun screenOnPolicyCyclesDeterministicallyAndWraps() {
        val pool = ZenQuotes.ZEN_QUOTES
        val q0 = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = 0)
        val q1 = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = 1)
        val qWrap = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = pool.size)
        val qNeg = ZenQuotes.selectQuote(QuoteCategory.ZEN, RotationPolicy.SCREEN_ON, screenOnCount = -1)

        assertEquals(pool[0], q0)
        assertEquals(pool[1], q1)
        assertEquals(pool[0], qWrap)
        assertEquals(pool.last(), qNeg)
    }

    @Test
    fun hourlyPolicyIsDeterministicWithinHourAndAdvancesNextHour() {
        val hourBase = 1_766_800_800_000L // exact hour boundary in UTC (ms divisible by 3,600,000)
        val startOfHour = hourBase - (hourBase % 3_600_000L)
        val endOfSameHour = startOfHour + 3_599_000L
        val nextHour = startOfHour + 3_600_000L

        val qA = ZenQuotes.selectQuote(
            category = QuoteCategory.POETRY,
            policy = RotationPolicy.HOURLY,
            nowEpochMillis = startOfHour,
            screenOnCount = 0,
            timeZoneOffsetMillis = 0
        )
        val qB = ZenQuotes.selectQuote(
            category = QuoteCategory.POETRY,
            policy = RotationPolicy.HOURLY,
            nowEpochMillis = endOfSameHour,
            screenOnCount = 99,
            timeZoneOffsetMillis = 0
        )
        val qNext = ZenQuotes.selectQuote(
            category = QuoteCategory.POETRY,
            policy = RotationPolicy.HOURLY,
            nowEpochMillis = nextHour,
            screenOnCount = 0,
            timeZoneOffsetMillis = 0
        )

        assertEquals("Same hour must select identical quote", qA, qB)
        assertNotEquals("Next hour must advance quote", qA, qNext)
    }

    @Test
    fun dailyPolicyIsDeterministicWithinDayAndAdvancesNextDay() {
        val dayMs = 86_400_000L
        val dayStartUtc = 20_449L * dayMs // exact UTC midnight
        val tzOffsetPlus8 = 8 * 3_600_000 // UTC+8 (Taipei / Beijing)

        val morning = dayStartUtc - tzOffsetPlus8 + (2 * 3_600_000L) // 02:00 local
        val night = dayStartUtc - tzOffsetPlus8 + (23 * 3_600_000L) // 23:00 same local day
        val tomorrow = dayStartUtc - tzOffsetPlus8 + dayMs + (1 * 3_600_000L) // 01:00 next local day

        val qMorning = ZenQuotes.selectQuote(
            category = QuoteCategory.PHILOSOPHY,
            policy = RotationPolicy.DAILY,
            nowEpochMillis = morning,
            timeZoneOffsetMillis = tzOffsetPlus8
        )
        val qNight = ZenQuotes.selectQuote(
            category = QuoteCategory.PHILOSOPHY,
            policy = RotationPolicy.DAILY,
            nowEpochMillis = night,
            timeZoneOffsetMillis = tzOffsetPlus8
        )
        val qTomorrow = ZenQuotes.selectQuote(
            category = QuoteCategory.PHILOSOPHY,
            policy = RotationPolicy.DAILY,
            nowEpochMillis = tomorrow,
            timeZoneOffsetMillis = tzOffsetPlus8
        )

        assertEquals("Same local day should keep same quote", qMorning, qNight)
        assertNotEquals("Next local day should advance quote", qMorning, qTomorrow)
    }

    @Test
    fun fixedFirstPolicyPrioritizesFirstCustomQuoteAndFallsBackWhenEmpty() {
        val custom = "第一句自定义铭文 — 己\n第二句自定义铭文"
        val cfgWithCustom = LockZenConfig(
            quoteCategory = QuoteCategory.POETRY,
            rotationPolicy = RotationPolicy.FIXED_FIRST,
            customQuotesRaw = custom
        )
        val picked1 = ZenQuotes.selectQuote(cfgWithCustom, nowEpochMillis = 1000L, screenOnCount = 0)
        val picked2 = ZenQuotes.selectQuote(cfgWithCustom, nowEpochMillis = 999_999_999L, screenOnCount = 42)
        assertEquals("第一句自定义铭文", picked1.text)
        assertEquals("己", picked1.author)
        assertEquals(picked1, picked2)

        val cfgNoCustom = LockZenConfig(
            quoteCategory = QuoteCategory.ZEN,
            rotationPolicy = RotationPolicy.FIXED_FIRST,
            customQuotesRaw = ""
        )
        val fallback = ZenQuotes.selectQuote(cfgNoCustom, screenOnCount = 15)
        assertEquals(ZenQuotes.ZEN_QUOTES.first(), fallback)
    }

    @Test
    fun formatBadgeTextMatchesAllStyles() {
        assertEquals("", ZenQuotes.formatBadgeText(BadgeStyle.NONE))
        assertEquals("── ✦ ──", ZenQuotes.formatBadgeText(BadgeStyle.DIVIDER))

        // 2026-12-27 01:00:00 UTC is Sunday (周日)
        val dec27Utc = 1_798_333_200_000L
        val formatted = ZenQuotes.formatBadgeText(
            style = BadgeStyle.DATE_WEEKDAY,
            nowEpochMillis = dec27Utc,
            timeZone = TimeZone.getTimeZone("UTC")
        )
        assertEquals("12月27日 · 周日", formatted)
    }
}
