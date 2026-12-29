package io.github.pulsebar

import io.github.pulsebar.model.DeclutterCategory
import io.github.pulsebar.model.IconSlotFilter
import io.github.pulsebar.model.PulseBarConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IconSlotFilterTest {

    @Test
    fun matchesAllSevenDeclutterCategoriesIncludingColorOsSlots() {
        assertEquals(DeclutterCategory.ALARM, IconSlotFilter.matchCategory("alarm_clock"))
        assertEquals(DeclutterCategory.ALARM, IconSlotFilter.matchCategory("com.android.systemui:string/status_bar_alarm_clock"))
        assertEquals(DeclutterCategory.VPN, IconSlotFilter.matchCategory("vpn"))
        assertEquals(DeclutterCategory.VPN, IconSlotFilter.matchCategory("vpn_key"))
        assertEquals(DeclutterCategory.NFC, IconSlotFilter.matchCategory("nfc"))
        assertEquals(DeclutterCategory.NFC, IconSlotFilter.matchCategory("oplus_nfc"))
        assertEquals(DeclutterCategory.BLUETOOTH, IconSlotFilter.matchCategory("bluetooth"))
        assertEquals(DeclutterCategory.BLUETOOTH, IconSlotFilter.matchCategory("bluetooth_handsfree_battery"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("volte"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("hd"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("ims"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("vonr"))
        assertEquals(DeclutterCategory.VOLTE, IconSlotFilter.matchCategory("oplus_volte"))
        assertEquals(DeclutterCategory.HOTSPOT, IconSlotFilter.matchCategory("hotspot"))
        assertEquals(DeclutterCategory.HOTSPOT, IconSlotFilter.matchCategory("wifi_ap"))
        assertEquals(DeclutterCategory.ZEN, IconSlotFilter.matchCategory("zen"))
        assertEquals(DeclutterCategory.ZEN, IconSlotFilter.matchCategory("volume"))
        assertEquals(DeclutterCategory.ZEN, IconSlotFilter.matchCategory("do_not_disturb"))
    }

    @Test
    fun neverHidesCoreStatusBarIconsEvenWhenAllTogglesEnabled() {
        val allHidden = PulseBarConfig(
            moduleEnabled = true,
            hideAlarm = true,
            hideVpn = true,
            hideNfc = true,
            hideBluetooth = true,
            hideVolte = true,
            hideHotspot = true,
            hideZen = true
        )
        val coreSlots = listOf("wifi", "mobile", "battery", "clock", "ethernet", "", "   ", null)
        for (slot in coreSlots) {
            assertNull("Core slot '$slot' must not match a declutter category", IconSlotFilter.matchCategory(slot))
            assertFalse("Core slot '$slot' must never be hidden", IconSlotFilter.shouldHideSlot(slot, allHidden))
        }
        assertEquals(DeclutterCategory.entries.toSet(), IconSlotFilter.activeHiddenCategories(allHidden))
    }

    @Test
    fun respectsIndividualTogglesAndMasterSwitch() {
        val partial = PulseBarConfig(
            moduleEnabled = true,
            hideAlarm = true,
            hideVpn = true,
            hideVolte = true
        )
        assertTrue(IconSlotFilter.shouldHideSlot("alarm_clock", partial))
        assertTrue(IconSlotFilter.shouldHideSlot("VPN", partial))
        assertTrue(IconSlotFilter.shouldHideSlot("ims", partial))
        assertFalse(IconSlotFilter.shouldHideSlot("nfc", partial))
        assertFalse(IconSlotFilter.shouldHideSlot("bluetooth", partial))
        assertFalse(IconSlotFilter.shouldHideSlot("hotspot", partial))
        assertFalse(IconSlotFilter.shouldHideSlot("zen", partial))

        val disabled = partial.copy(moduleEnabled = false)
        assertFalse(IconSlotFilter.shouldHideSlot("alarm_clock", disabled))
        assertFalse(IconSlotFilter.shouldHideSlot("vpn", disabled))
        assertTrue(IconSlotFilter.activeHiddenCategories(disabled).isEmpty())
    }
}
