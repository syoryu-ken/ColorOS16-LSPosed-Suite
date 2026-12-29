package io.github.colorosnova.model.pulsebar

import java.util.Locale

object IconSlotFilter {

    private val ALARM_SLOTS = setOf(
        "alarm_clock",
        "alarm",
        "clock_alarm",
        "oplus_alarm",
        "stat_sys_alarm"
    )

    private val VPN_SLOTS = setOf(
        "vpn",
        "vpn_key",
        "oplus_vpn",
        "stat_sys_vpn"
    )

    private val NFC_SLOTS = setOf(
        "nfc",
        "nfc_on",
        "oplus_nfc",
        "stat_sys_nfc"
    )

    private val BLUETOOTH_SLOTS = setOf(
        "bluetooth",
        "bt",
        "bluetooth_handsfree_battery",
        "bluetooth_connected",
        "oplus_bluetooth",
        "stat_sys_bluetooth"
    )

    private val VOLTE_SLOTS = setOf(
        "volte",
        "hd",
        "hd1",
        "hd2",
        "hd_voice",
        "hd_call",
        "ims",
        "ims_volte",
        "vowifi",
        "vonr",
        "volte_call",
        "volte_no_service",
        "oplus_volte",
        "oplus_hd",
        "stat_sys_volte",
        "stat_sys_hd"
    )

    private val HOTSPOT_SLOTS = setOf(
        "hotspot",
        "wifi_ap",
        "tether",
        "personal_hotspot",
        "oplus_hotspot",
        "stat_sys_hotspot"
    )

    private val ZEN_SLOTS = setOf(
        "zen",
        "volume",
        "mute",
        "quiet",
        "dnd",
        "do_not_disturb",
        "ringer_mode",
        "silent",
        "vibrate",
        "oplus_zen",
        "oplus_volume"
    )

    fun matchCategory(slotName: String?): DeclutterCategory? {
        if (slotName.isNullOrBlank()) return null
        val normalized = slotName.trim().lowercase(Locale.ROOT)
        val clean = normalized.substringAfterLast('/')
            .removePrefix("status_bar_")

        if (clean == "wifi" || clean == "mobile" || clean == "battery" || clean == "clock" || clean == "ethernet") {
            return null
        }

        if (clean in ALARM_SLOTS || clean.contains("alarm_clock")) {
            return DeclutterCategory.ALARM
        }
        if (clean in VPN_SLOTS || clean == "vpn_connected" || clean.startsWith("vpn_")) {
            return DeclutterCategory.VPN
        }
        if (clean in NFC_SLOTS || clean.startsWith("nfc_") || clean.endsWith("_nfc")) {
            return DeclutterCategory.NFC
        }
        if (clean in BLUETOOTH_SLOTS || clean.startsWith("bluetooth_") || clean.endsWith("_bluetooth")) {
            return DeclutterCategory.BLUETOOTH
        }
        if (clean in VOLTE_SLOTS ||
            clean.contains("volte") ||
            clean.contains("vowifi") ||
            clean.contains("vonr") ||
            clean.startsWith("ims_") ||
            clean.endsWith("_ims") ||
            clean.startsWith("hd_") ||
            clean.endsWith("_hd")
        ) {
            return DeclutterCategory.VOLTE
        }
        if (clean in HOTSPOT_SLOTS || clean.contains("hotspot") || clean == "wifi_tether") {
            return DeclutterCategory.HOTSPOT
        }
        if (clean in ZEN_SLOTS || clean.startsWith("zen_") || clean.contains("do_not_disturb")) {
            return DeclutterCategory.ZEN
        }
        return null
    }

    fun shouldHideSlot(slotName: String?, config: PulseBarConfig): Boolean {
        if (!config.moduleEnabled) return false
        val category = matchCategory(slotName) ?: return false
        return config.isCategoryHidden(category)
    }

    fun activeHiddenCategories(config: PulseBarConfig): Set<DeclutterCategory> {
        if (!config.moduleEnabled) return emptySet()
        return DeclutterCategory.entries.filterTo(LinkedHashSet()) { config.isCategoryHidden(it) }
    }
}
