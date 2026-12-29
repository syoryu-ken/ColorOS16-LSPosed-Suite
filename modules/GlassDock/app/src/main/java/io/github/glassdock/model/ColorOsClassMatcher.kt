package io.github.glassdock.model

/**
 * Pure-Kotlin class-name & view-id heuristic matchers designed to adapt cleanly across
 * ColorOS 15/16 OplusLauncher (com.android.launcher) and SystemUI (com.android.systemui).
 */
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
        "divider"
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
        "search"
    )

    private val EXCLUDED_ICON_CONTAINERS = listOf(
        "allapps",
        "all_apps",
        "appsview",
        "drawer",
        "search",
        "qsb",
        "foldercontent",
        "folderpagedview",
        "oplusfolder",
        "popup",
        "deepshortcut",
        "widgets",
        "widgetsheet",
        "widgettray",
        "widgetpicker",
        "widgetcell",
        "appwidget",
        "recents",
        "taskview",
        "taskbar",
        "prediction",
        "suggested",
        "overview",
        "quickstep"
    )

    private val WORKSPACE_OR_HOTSEAT_CONTAINERS = listOf(
        "workspace",
        "hotseat",
        "dock",
        "celllayout",
        "shortcutandwidgetcontainer",
        "desktop"
    )

    private val NON_DIMMABLE_SCRIM_STATES = setOf(
        "OFF",
        "AOD",
        "PULSING",
        "DREAMING",
        "UNINITIALIZED"
    )

    fun simpleClassName(fullName: String?): String {
        if (fullName.isNullOrBlank()) return ""
        val afterDot = fullName.substringAfterLast('.')
        return afterDot.substringAfterLast('$')
    }

    /**
     * Identifies Launcher Hotseat / Dock container views across AOSP Launcher3 and ColorOS OplusLauncher.
     */
    fun isHotseatOrDockClass(className: String?, resourceIdName: String? = null): Boolean {
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()

        // Never match framework generic layouts unless explicitly tagged by launcher id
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

    /**
     * Identifies BubbleTextView / OplusBubbleTextView and launcher icon text views.
     */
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

    /**
     * Checks whether a parent view belongs to App Drawer / Global Search / Folder content / Popups,
     * where icon labels must remain readable and icon scale must stay untouched.
     */
    fun isExcludedIconContainerAncestor(className: String?, resourceIdName: String? = null): Boolean {
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()
        return EXCLUDED_ICON_CONTAINERS.any { token ->
            simple.contains(token) || idLower.contains(token)
        }
    }

    /**
     * Checks whether a parent view belongs to the home screen Workspace or Hotseat/Dock.
     */
    fun isWorkspaceOrHotseatAncestor(className: String?, resourceIdName: String? = null): Boolean {
        if (isExcludedIconContainerAncestor(className, resourceIdName)) return false
        val simple = simpleClassName(className).lowercase()
        val idLower = resourceIdName?.lowercase().orEmpty()
        return WORKSPACE_OR_HOTSEAT_CONTAINERS.any { token ->
            simple.contains(token) || idLower.contains(token)
        }
    }

    /**
     * Identifies desktop workspace page indicator dot views across Launcher3 & ColorOS.
     */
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

    /**
     * Identifies SystemUI notification row & notification card background classes.
     */
    fun isNotificationRowOrBgClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        return simple.contains("expandablenotificationrow") ||
            simple.contains("activatablenotificationview") ||
            simple.contains("notificationbackgroundview")
    }

    /**
     * Identifies SystemUI ScrimController / Shade window classes.
     */
    fun isScrimControllerClass(className: String?): Boolean {
        val simple = simpleClassName(className).lowercase()
        return simple.contains("scrimcontroller") || simple.contains("notificationshadewindowview")
    }

    /**
     * Prevents dimming the screen scrim during AOD / screen-off / pulsing states where black must stay 100% opaque.
     */
    fun isDimAdjustableScrimState(stateName: String?): Boolean {
        if (stateName.isNullOrBlank()) return true
        return stateName.uppercase() !in NON_DIMMABLE_SCRIM_STATES
    }
}
