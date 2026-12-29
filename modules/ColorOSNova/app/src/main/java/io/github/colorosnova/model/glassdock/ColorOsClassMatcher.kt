package io.github.colorosnova.model.glassdock

object ColorOsClassMatcher {

    private val HOTSEAT_EXCLUSION_TOKENS = listOf(
        "edu",
        "education",
        "controller",
        "manager",
        "helper",
        "listener",
        "adapter",
        "info",
        "model",
        "dialog",
        "popup",
        "menu",
        "animator",
        "animation",
        "drag",
        "drop",
        "preview",
        "thumbnail",
        "icon",
        "item",
        "text",
        "button",
        "dot",
        "indicator",
        "qsb",
        "search",
        "widget",
        "folder",
        "layoutparams",
        "callback",
        "delegate",
        "proxy",
        "utils",
        "backup",
        "prediction",
        "smartspace",
        "taskbar",
        "viewholder",
        "wrapper",
        "divider",
        "edit",
        "drawer",
        "allapps",
        "recents",
        "overview",
        "quickstep",
        "floating",
        "freeform",
        "split",
        "side",
        "mini",
        "smart",
        "blur",
        "mask",
        "shadow",
        "bg",
        "background",
        "overlay",
        "guide",
        "tip",
        "card"
    )

    private val PAGE_INDICATOR_EXCLUSION_TOKENS = listOf(
        "folder",
        "widget",
        "edu",
        "onboarding",
        "helper",
        "controller",
        "manager",
        "animator",
        "listener",
        "drawable",
        "delegate",
        "info",
        "model",
        "popup",
        "dialog",
        "drawer",
        "allapps",
        "search",
        "card"
    )

    private val EXCLUDED_ICON_CONTAINERS = listOf(
        "allapps",
        "all_apps",
        "appsview",
        "applist",
        "appcenter",
        "drawer",
        "search",
        "qsb",
        "foldercontent",
        "folderpagedview",
        "oplusfolder",
        "largefolder",
        "bigfolder",
        "foldergrid",
        "folderlayout",
        "foldercontainer",
        "folderrecycler",
        "popup",
        "deepshortcut",
        "menu",
        "shortcutmenu",
        "actionbar",
        "widgets",
        "widgetsheet",
        "widgettray",
        "widgetpicker",
        "widgetcell",
        "appwidget",
        "widgethost",
        "cardpicker",
        "appcard",
        "recents",
        "taskview",
        "taskbar",
        "prediction",
        "suggested",
        "overview",
        "quickstep",
        "shelf",
        "minusone",
        "breeno",
        "smartassistant",
        "editmode"
    )

    private val WORKSPACE_OR_HOTSEAT_CONTAINERS = listOf(
        "workspace",
        "hotseat",
        "dock",
        "celllayout",
        "shortcutandwidgetcontainer",
        "desktop"
    )

    private val STRICT_DESKTOP_ROOT_CONTAINERS = listOf(
        "workspace",
        "hotseat",
        "dock",
        "desktop"
    )

    // Strict OLED-safe allowlist (S-01 / S-02): ONLY shade-over-unlocked and shade-over-lockscreen
    // states may adjust scrim dimming. AOD, OFF, PULSING, DREAMING, KEYGUARD, BOUNCER,
    // GLANCEABLE_HUB, null, and unknown OEM states MUST fail closed to false.
    private val DIM_ADJUSTABLE_SCRIM_STATES = setOf(
        "UNLOCKED",
        "SHADE_LOCKED"
    )

    fun simpleClassName(fullName: String?): String {
        if (fullName.isNullOrBlank()) return ""
        val afterDot = fullName.substringAfterLast('.')
        return afterDot.substringAfterLast('$')
    }

    fun isHotseatOrDockClass(className: String?, resourceIdName: String? = null): Boolean {
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()

        val fullLower = className?.lowercase().orEmpty()
        val isLauncherNamespace = fullLower.isEmpty() ||
            fullLower.contains("launcher") ||
            fullLower.contains("oplus") ||
            fullLower.contains("oppo") ||
            fullLower.contains("color") ||
            fullLower.contains("oneplus")

        if (simple.isNotEmpty()) {
            val hasKeyword = simple.contains("hotseat") ||
                simple == "dock" ||
                simple.endsWith("dock") ||
                simple.contains("dockview") ||
                simple.contains("dockbar") ||
                simple.contains("docklayout") ||
                simple.contains("dockcontainer")

            if (hasKeyword && isLauncherNamespace) {
                val excluded = HOTSEAT_EXCLUSION_TOKENS.any { token -> simple.contains(token) }
                if (!excluded) return true
            }
        }

        if (idLower == "hotseat" ||
            idLower == "oplus_hotseat" ||
            idLower == "hotseat_container" ||
            idLower == "dock_bar" ||
            idLower == "launcher_dock"
        ) {
            return true
        }

        return false
    }

    fun isBubbleTextViewClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        if (simple.isEmpty()) return false
        if (simple.contains("controller") ||
            simple.contains("helper") ||
            simple.contains("info") ||
            simple.contains("layoutparams") ||
            simple.contains("drawable") ||
            simple.contains("popup") ||
            simple.contains("search") ||
            simple.contains("widget") ||
            simple.contains("deep")
        ) {
            return false
        }
        return simple.contains("bubbletextview") ||
            simple == "desktopiconview" ||
            simple == "oplusiconview" ||
            simple == "launchericonview"
    }

    fun isFolderIconClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        if (simple.isEmpty()) return false
        if (simple.contains("helper") || simple.contains("controller") || simple.contains("info")) {
            return false
        }
        return simple == "foldericon" ||
            simple.endsWith("foldericon") ||
            simple == "oplusfoldericon"
    }

    fun isExcludedIconContainerAncestor(className: String?, resourceIdName: String? = null): Boolean {
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()
        if (EXCLUDED_ICON_CONTAINERS.any { token -> simple.contains(token) || idLower.contains(token) }) {
            return true
        }
        // Catch generic AOSP/OEM Folder containers (Folder, FolderIcon ancestors of child icons, etc.)
        if (simple.contains("folder") || idLower.contains("folder")) {
            return true
        }
        // Catch singular widget containers while explicitly exempting ShortcutAndWidgetContainer
        if (simple != "shortcutandwidgetcontainer" &&
            (simple.contains("widget") || idLower.contains("widget"))
        ) {
            return true
        }
        return false
    }

    fun isWorkspaceOrHotseatAncestor(className: String?, resourceIdName: String? = null): Boolean {
        if (isExcludedIconContainerAncestor(className, resourceIdName)) return false
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()
        return WORKSPACE_OR_HOTSEAT_CONTAINERS.any { token ->
            simple.contains(token) || idLower.contains(token)
        }
    }

    fun isStrictDesktopRootAncestor(className: String?, resourceIdName: String? = null): Boolean {
        if (isExcludedIconContainerAncestor(className, resourceIdName)) return false
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()
        return STRICT_DESKTOP_ROOT_CONTAINERS.any { token ->
            simple.contains(token) || idLower.contains(token)
        }
    }

    fun isPageIndicatorClass(className: String?, resourceIdName: String? = null): Boolean {
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()

        if (PAGE_INDICATOR_EXCLUSION_TOKENS.any { token -> simple.contains(token) || idLower.contains(token) }) {
            return false
        }

        if (simple.contains("pageindicator") ||
            simple.contains("indicatordots") ||
            simple.contains("dotpageindicator")
        ) {
            return true
        }

        if (idLower == "page_indicator" ||
            idLower == "workspace_page_indicator" ||
            idLower == "oplus_page_indicator"
        ) {
            return true
        }

        return false
    }

    fun isNotificationRowOrBgClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        return simple.contains("expandablenotificationrow") ||
            simple.contains("activatablenotificationview") ||
            simple.contains("notificationbackgroundview")
    }

    fun isScrimControllerClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        return simple.contains("scrimcontroller") || simple.contains("notificationshadewindowview")
    }

    fun isDimAdjustableScrimState(stateName: String?): Boolean {
        if (stateName.isNullOrBlank()) return false
        return stateName.uppercase() in DIM_ADJUSTABLE_SCRIM_STATES
    }
}
