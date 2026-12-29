package io.github.colorosnova

import io.github.colorosnova.model.pulsebar.BarAlignment
import io.github.colorosnova.model.pulsebar.BatteryColorEngine
import io.github.colorosnova.model.pulsebar.BatteryPreset
import io.github.colorosnova.model.pulsebar.ClockFormatter
import io.github.colorosnova.model.pulsebar.DeclutterCategory
import io.github.colorosnova.model.pulsebar.IconSlotFilter
import io.github.colorosnova.model.pulsebar.PulseBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class PulseBarUnitTest {

    @Test
    fun clockFormatter_formats_24h_12h_seconds_date_weekday_and_prefix() {
        val fullCfg = PulseBarConfig(
            clockShowSeconds = true,
            clockShowDate = true,
            clockShowWeekday = true,
            clockPrefix = "  ✦ NOVA \n"
        )
        val text24 = ClockFormatter.formatParts(
            month = 12,
            day = 27,
            calendarDayOfWeek = Calendar.SUNDAY,
            hour24 = 0,
            minute = 5,
            second = 9,
            config = fullCfg,
            is24Hour = true
        )
        assertEquals("✦ NOVA 12/27 周日 00:05:09", text24)

        val minCfg = PulseBarConfig(
            clockShowSeconds = false,
            clockShowDate = false,
            clockShowWeekday = false,
            clockPrefix = ""
        )
        val text12Midnight = ClockFormatter.formatParts(
            month = 5,
            day = 1,
            calendarDayOfWeek = Calendar.WEDNESDAY,
            hour24 = 0,
            minute = 30,
            second = 45,
            config = minCfg,
            is24Hour = false
        )
        assertEquals("12:30", text12Midnight)
    }

    @Test
    fun clockFormatter_millisUntilNextSecond_and_shouldTickSeconds_gate() {
        assertEquals(1000L, ClockFormatter.millisUntilNextSecond(5000L))
        assertEquals(250L, ClockFormatter.millisUntilNextSecond(5750L))
        assertEquals(50L, ClockFormatter.millisUntilNextSecond(5990L))

        val active = PulseBarConfig(moduleEnabled = true, clockEnabled = true, clockShowSeconds = true)
        assertTrue(ClockFormatter.shouldTickSeconds(active, hasAttachedClock = true, isScreenInteractive = true))
        assertFalse(ClockFormatter.shouldTickSeconds(active, hasAttachedClock = true, isScreenInteractive = false))
        assertFalse(ClockFormatter.shouldTickSeconds(active, hasAttachedClock = false, isScreenInteractive = true))
        assertFalse(
            ClockFormatter.shouldTickSeconds(
                active.copy(clockShowSeconds = false),
                hasAttachedClock = true,
                isScreenInteractive = true
            )
        )
    }

    @Test
    fun batteryColorEngine_dynamic_gradient_and_opacity_scaling() {
        val low = BatteryColorEngine.dynamicColorForLevel(0)
        val mid = BatteryColorEngine.dynamicColorForLevel(50)
        val high = BatteryColorEngine.dynamicColorForLevel(100)
        // Low is reddish (R > G), high is greenish/mint (G > R)
        assertTrue(BatteryColorEngine.red(low) > BatteryColorEngine.green(low))
        assertTrue(BatteryColorEngine.green(high) > BatteryColorEngine.red(high))
        assertTrue(BatteryColorEngine.red(mid) > BatteryColorEngine.blue(mid))

        val grad = BatteryColorEngine.resolveGradientColors(BatteryPreset.DYNAMIC, 60, 50)
        assertEquals(3, grad.size)
        for (c in grad) {
            assertEquals(128, BatteryColorEngine.alpha(c))
        }
    }

    @Test
    fun batteryColorEngine_alignment_bounds_and_visibility_rules() {
        assertEquals(0f to 500f, BatteryColorEngine.computeBarBounds(1000f, 50f, BarAlignment.LEFT))
        assertEquals(250f to 750f, BatteryColorEngine.computeBarBounds(1000f, 50f, BarAlignment.CENTER))
        assertEquals(500f to 1000f, BatteryColorEngine.computeBarBounds(1000f, 50f, BarAlignment.RIGHT))
        assertEquals(0f to 0f, BatteryColorEngine.computeBarBounds(0f, 80f, BarAlignment.LEFT))

        val cfg = PulseBarConfig(
            moduleEnabled = true,
            batteryBarEnabled = true,
            batteryBarHideWhenFull = true,
            batteryBarHideInFullscreen = true
        )
        assertTrue(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 80, isFullscreen = false))
        assertFalse(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 100, isFullscreen = false))
        assertFalse(BatteryColorEngine.shouldBeVisible(cfg, batteryPercent = 80, isFullscreen = true))
        assertFalse(BatteryColorEngine.shouldBeVisible(cfg.copy(moduleEnabled = false), 50, false))
    }

    @Test
    fun iconSlotFilter_matches_7_categories_and_protects_core_whitelist() {
        assertEquals(DeclutterCategory.ALARM, IconSlotFilter.matchCategory("status_bar_alarm_clock"))
        assertEquals(DeclutterCategory.VPN, IconSlotFilter.matchCategory("oplus_vpn"))
        assertEquals(DeclutterCategory.NFC, IconSlotFilter.matchCategory("stat_sys_nfc"))
        assertEquals(DeclutterCategory.BLUETOOTH, IconSlotFilter.matchCategory("bluetooth_connected"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("ims_volte"))
        assertEquals(DeclutterCategory.HOTSPOT, IconSlotFilter.matchCategory("personal_hotspot"))
        assertEquals(DeclutterCategory.ZEN, IconSlotFilter.matchCategory("do_not_disturb"))

        // Critical core system icons must NEVER be matched or hidden
        for (protectedSlot in listOf("wifi", "mobile", "battery", "clock", "ethernet", "status_bar_wifi")) {
            assertNull(IconSlotFilter.matchCategory(protectedSlot))
        }

        val hideCfg = PulseBarConfig(moduleEnabled = true, hideVpn = true, hideVolte = true)
        assertTrue(IconSlotFilter.shouldHideSlot("vpn", hideCfg))
        assertTrue(IconSlotFilter.shouldHideSlot("hd_voice", hideCfg))
        assertFalse(IconSlotFilter.shouldHideSlot("wifi", hideCfg))
        assertFalse(IconSlotFilter.shouldHideSlot("vpn", hideCfg.copy(moduleEnabled = false)))
    }

    @Test
    fun pulseBarConfig_normalizes_clamps_and_roundtrips_json() {
        val raw = PulseBarConfig(
            batteryBarPreset = BatteryPreset.CYBER,
            batteryBarHeightDp = 99f,
            batteryBarOpacity = 5,
            batteryBarAlignment = BarAlignment.CENTER,
            clockPrefix = "  1234567890ABCDEF  ",
            clockFontScalePercent = 200,
            hideAlarm = true,
            hideNfc = true
        ).normalized()

        assertEquals(PulseBarConfig.MAX_HEIGHT_DP, raw.batteryBarHeightDp, 0.001f)
        assertEquals(PulseBarConfig.MIN_OPACITY, raw.batteryBarOpacity)
        assertEquals("1234567890AB", raw.clockPrefix)
        assertEquals(PulseBarConfig.MAX_FONT_SCALE, raw.clockFontScalePercent)

        val roundtrip = PulseBarConfig.fromJsonString(raw.toJsonString())
        assertEquals(raw, roundtrip)
    }

    @Test
    fun clockFormatter_adaptReturnValue_preserves_return_type_contract() {
        val formatted = "12/29 09:41:08"

        // CharSequence and String return types accept formatted String directly
        assertEquals(formatted, ClockFormatter.adaptReturnValue(CharSequence::class.java, formatted, "orig"))
        assertEquals(formatted, ClockFormatter.adaptReturnValue(String::class.java, formatted, "orig"))

        // Incompatible narrow subclass falls back safely to original without ClassCastException
        val origBuilder = StringBuilder("09:41")
        assertEquals(
            origBuilder,
            ClockFormatter.adaptReturnValue(StringBuilder::class.java, formatted, origBuilder)
        )

        // Null formatted text returns original
        assertEquals("orig", ClockFormatter.adaptReturnValue(CharSequence::class.java, null, "orig"))
    }
}
