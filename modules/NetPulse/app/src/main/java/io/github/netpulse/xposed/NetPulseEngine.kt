package io.github.netpulse.xposed

import android.content.SharedPreferences
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.libxposed.api.XposedInterface
import io.github.netpulse.model.BarPosition
import io.github.netpulse.model.NetPulseConfig
import io.github.netpulse.model.NetPulsePrefs
import io.github.netpulse.model.PrefKeys
import io.github.netpulse.view.NetSpeedView
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Core SystemUI hook & view-injection engine for NetPulse.
 *
 * Strictly pure-framework (no AndroidX / no module R resources) and fully guarded by
 * [XposedInterface.ExceptionMode.PROTECTIVE] plus defensive try/catch so SystemUI stays rock-solid.
 */
class NetPulseEngine(
    private val xposed: XposedInterface,
    private val classLoader: ClassLoader
) {

    companion object {
        private const val TAG = "NetPulseEngine"
        private const val SYSTEMUI_PKG = "com.android.systemui"

        private val FRAGMENT_CLASSES = arrayOf(
            "com.android.systemui.statusbar.phone.fragment.CollapsedStatusBarFragment",
            "com.android.systemui.statusbar.phone.CollapsedStatusBarFragment"
        )

        private const val PHONE_STATUS_BAR_VIEW_CLASS =
            "com.android.systemui.statusbar.phone.PhoneStatusBarView"

        private val CLOCK_CLASSES = arrayOf(
            "com.android.systemui.statusbar.policy.Clock",
            "com.android.systemui.statusbar.policy.MiuiClock",
            "com.android.systemui.statusbar.policy.QSClockIndicatorView"
        )

        private val OEM_SPEED_KEYWORDS = arrayOf(
            "network_speed",
            "networkspeed",
            "network_traffic",
            "networktraffic",
            "net_speed",
            "netspeed",
            "traffic_speed",
            "speed_view"
        )
    }

    private data class HostEntry(
        val rootRef: WeakReference<ViewGroup>,
        val speedViewRef: WeakReference<NetSpeedView>,
        var clockRef: WeakReference<TextView>? = null
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val hosts = mutableListOf<HostEntry>()
    private val oemSpeedViews = WeakHashMap<View, Int>()

    @Volatile
    private var currentConfig: NetPulseConfig = NetPulseConfig.DEFAULT

    @Volatile
    private var lastKnownTint: Int = Color.WHITE

    // Strong references MUST be retained because LSPosed RemotePreferences stores listeners weakly.
    private var remotePrefs: SharedPreferences? = null
    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { prefs, _ ->
        val updated = NetPulsePrefs.read(prefs)
        currentConfig = updated
        runOnMain { applyConfigToAllHosts(updated) }
    }

    fun install() {
        initRemotePreferences()
        hookCollapsedStatusBarFragment()
        hookPhoneStatusBarView()
        hookClockDarkChanges()
    }

    private fun initRemotePreferences() {
        runCatching {
            val prefs = xposed.getRemotePreferences(PrefKeys.PREF_GROUP)
            remotePrefs = prefs
            currentConfig = NetPulsePrefs.read(prefs)
            prefs.registerOnSharedPreferenceChangeListener(prefListener)
            xposed.log(
                Log.INFO,
                TAG,
                "RemotePreferences bound: enabled=${currentConfig.enabled}, mode=${currentConfig.displayMode}, pos=${currentConfig.position}"
            )
        }.onFailure { err ->
            xposed.log(Log.WARN, TAG, "RemotePreferences unavailable, using defaults", err)
            currentConfig = NetPulseConfig.DEFAULT
        }
    }

    private fun hookCollapsedStatusBarFragment() {
        var hooked = false
        for (className in FRAGMENT_CLASSES) {
            val clazz = loadClassOrNull(className) ?: continue
            val method = runCatching {
                clazz.getDeclaredMethod("onViewCreated", View::class.java, Bundle::class.java)
            }.getOrNull() ?: continue

            xposed.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept { chain ->
                    val result = chain.proceed()
                    runCatching {
                        val root = chain.getArg(0) as? ViewGroup
                        if (root != null) {
                            runOnMain { attachOrUpdateRoot(root) }
                        }
                    }.onFailure { err ->
                        xposed.log(Log.ERROR, TAG, "Error in onViewCreated hook ($className)", err)
                    }
                    result
                }
            hooked = true
            xposed.log(Log.INFO, TAG, "Hooked $className#onViewCreated")
        }
        if (!hooked) {
            xposed.log(Log.WARN, TAG, "CollapsedStatusBarFragment not found; relying on PhoneStatusBarView fallback")
        }
    }

    private fun hookPhoneStatusBarView() {
        val clazz = loadClassOrNull(PHONE_STATUS_BAR_VIEW_CLASS) ?: return
        val method = runCatching {
            clazz.getDeclaredMethod("onFinishInflate")
        }.getOrNull() ?: return

        xposed.hook(method)
            .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
            .intercept { chain ->
                val result = chain.proceed()
                runCatching {
                    val statusBarView = chain.thisObject as? ViewGroup
                    if (statusBarView != null) {
                        runOnMain { attachOrUpdateRoot(statusBarView) }
                    }
                }.onFailure { err ->
                    xposed.log(Log.ERROR, TAG, "Error in PhoneStatusBarView#onFinishInflate hook", err)
                }
                result
            }
        xposed.log(Log.INFO, TAG, "Hooked $PHONE_STATUS_BAR_VIEW_CLASS#onFinishInflate")
    }

    private fun hookClockDarkChanges() {
        var hookedCount = 0
        for (className in CLOCK_CLASSES) {
            val clazz = loadClassOrNull(className) ?: continue
            val methods = runCatching {
                clazz.declaredMethods.filter { it.name == "onDarkChanged" }
            }.getOrDefault(emptyList())

            for (method in methods) {
                runCatching {
                    xposed.hook(method)
                        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                        .intercept { chain ->
                            val result = chain.proceed()
                            runCatching {
                                val clock = chain.thisObject as? TextView
                                val color = clock?.currentTextColor ?: 0
                                if (color != 0) {
                                    lastKnownTint = color
                                    runOnMain { propagateTint(color) }
                                }
                            }
                            result
                        }
                    hookedCount++
                }
            }
        }
        xposed.log(Log.INFO, TAG, "Hooked $hookedCount Clock#onDarkChanged method(s)")
    }

    private fun attachOrUpdateRoot(root: ViewGroup) {
        pruneDeadHosts()
        val config = currentConfig

        // Reuse existing NetSpeedView if already hosted in this root hierarchy (even across nested hooks)
        val discoveredSpeedView = findExistingSpeedView(root)
        val existingEntry = hosts.firstOrNull {
            it.rootRef.get() === root ||
                (discoveredSpeedView != null && it.speedViewRef.get() === discoveredSpeedView)
        }
        val speedView = existingEntry?.speedViewRef?.get()
            ?: discoveredSpeedView
            ?: NetSpeedView.createLive(root.context, config)

        val clockView = findClockView(root)
        val initialTint = clockView?.currentTextColor?.takeIf { it != 0 } ?: lastKnownTint
        speedView.setIconTint(initialTint)

        val entry = existingEntry ?: HostEntry(
            rootRef = WeakReference(root),
            speedViewRef = WeakReference(speedView),
            clockRef = clockView?.let { WeakReference(it) }
        ).also { hosts.add(it) }

        if (clockView != null) {
            entry.clockRef = WeakReference(clockView)
        }

        speedView.onActiveTick = {
            syncHostTick(entry)
        }

        mountSpeedView(root, speedView, config.position)
        speedView.applyConfig(config)
        syncOemSpeedViews(root, config.hideSystemSpeed)
    }

    private fun applyConfigToAllHosts(config: NetPulseConfig) {
        pruneDeadHosts()
        for (entry in hosts) {
            val root = entry.rootRef.get() ?: continue
            val speedView = entry.speedViewRef.get() ?: continue
            mountSpeedView(root, speedView, config.position)
            speedView.applyConfig(config)
            syncOemSpeedViews(root, config.hideSystemSpeed)
        }
    }

    private fun syncHostTick(entry: HostEntry) {
        val root = entry.rootRef.get() ?: return
        val speedView = entry.speedViewRef.get() ?: return

        val clock = entry.clockRef?.get() ?: findClockView(root)?.also {
            entry.clockRef = WeakReference(it)
        }
        val tint = clock?.currentTextColor ?: 0
        if (tint != 0) {
            lastKnownTint = tint
            speedView.setIconTint(tint)
        }

        if (currentConfig.hideSystemSpeed) {
            syncOemSpeedViews(root, hide = true)
        }
    }

    private fun propagateTint(tintColor: Int) {
        pruneDeadHosts()
        for (entry in hosts) {
            entry.speedViewRef.get()?.setIconTint(tintColor)
        }
    }

    private fun mountSpeedView(root: ViewGroup, speedView: NetSpeedView, position: BarPosition) {
        val placement = resolveContainerAndIndex(root, position) ?: return
        val (targetParent, desiredIndex) = placement

        val currentParent = speedView.parent as? ViewGroup
        val adjustedIndex = if (currentParent === targetParent) {
            val currentIdx = targetParent.indexOfChild(speedView)
            val postRemovalIndex = if (currentIdx in 0 until desiredIndex) {
                desiredIndex - 1
            } else {
                desiredIndex
            }
            if (currentIdx == postRemovalIndex) {
                return
            }
            postRemovalIndex
        } else {
            desiredIndex
        }

        currentParent?.removeView(speedView)

        // Remove any stray duplicate with our tag inside the same root
        removeDuplicateTaggedViews(root, keep = speedView)

        val safeIndex = adjustedIndex.coerceIn(0, targetParent.childCount)
        val lp = buildLayoutParams(targetParent)
        if (speedView.id <= 0) {
            speedView.id = View.generateViewId()
        }
        runCatching {
            targetParent.addView(speedView, safeIndex, lp)
        }.onFailure { err ->
            xposed.log(Log.ERROR, TAG, "Failed to mount NetSpeedView into ${targetParent.javaClass.simpleName}", err)
        }
    }

    private fun buildLayoutParams(parent: ViewGroup): ViewGroup.LayoutParams {
        return when (parent) {
            is LinearLayout -> LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            ).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            is FrameLayout -> FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER_VERTICAL
            )
            else -> ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
    }

    private fun resolveContainerAndIndex(root: ViewGroup, position: BarPosition): Pair<ViewGroup, Int>? {
        val clock = findViewByIdNames(root, "clock", "left_clock", "status_bar_clock")
        val leftSide = findViewGroupByIdNames(
            root,
            "status_bar_left_side",
            "left_clock_container",
            "status_bar_start_side_content",
            "status_bar_start_side_container"
        )
        val systemIcons = findViewGroupByIdNames(
            root,
            "system_icons",
            "status_bar_end_side_content",
            "system_icon_area"
        )
        val systemIconArea = findViewGroupByIdNames(
            root,
            "system_icon_area",
            "status_bar_end_side_container",
            "status_bar_end_side_content",
            "system_icons"
        )
        val battery = findViewByIdNames(root, "battery", "battery_container", "battery_meter_view")

        return when (position) {
            BarPosition.LEFT -> {
                val clockParent = clock?.parent as? ViewGroup
                if (clockParent != null) {
                    val idx = clockParent.indexOfChild(clock)
                    clockParent to (idx + 1)
                } else if (leftSide != null) {
                    leftSide to leftSide.childCount
                } else {
                    root to 0
                }
            }

            BarPosition.CENTER_RIGHT -> {
                when {
                    systemIconArea != null -> systemIconArea to 0
                    systemIcons != null -> systemIcons to 0
                    else -> root to (root.childCount / 2)
                }
            }

            BarPosition.RIGHT -> {
                val batteryParent = battery?.parent as? ViewGroup
                when {
                    batteryParent != null -> {
                        val idx = batteryParent.indexOfChild(battery)
                        batteryParent to idx.coerceAtLeast(0)
                    }
                    systemIcons != null -> systemIcons to systemIcons.childCount
                    systemIconArea != null -> systemIconArea to systemIconArea.childCount
                    else -> root to root.childCount
                }
            }
        }
    }

    private fun syncOemSpeedViews(root: ViewGroup, hide: Boolean) {
        if (hide) {
            collectOemSpeedViews(root)
            for (view in oemSpeedViews.keys.toList()) {
                if (view.visibility != View.GONE) {
                    view.visibility = View.GONE
                }
            }
        } else {
            val iterator = oemSpeedViews.entries.iterator()
            while (iterator.hasNext()) {
                val (view, originalVis) = iterator.next()
                runCatching {
                    view.visibility = originalVis
                }
                iterator.remove()
            }
        }
    }

    private fun collectOemSpeedViews(view: View) {
        if (view is NetSpeedView || view.tag == NetSpeedView.VIEW_TAG) return

        if (isLikelyOemSpeedView(view)) {
            if (!oemSpeedViews.containsKey(view)) {
                oemSpeedViews[view] = view.visibility
            }
            return
        }

        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectOemSpeedViews(view.getChildAt(i))
            }
        }
    }

    private fun isLikelyOemSpeedView(view: View): Boolean {
        val className = view.javaClass.simpleName.lowercase()
        if (OEM_SPEED_KEYWORDS.any { className.contains(it) }) {
            return true
        }
        val id = view.id
        if (id != View.NO_ID) {
            val entryName = runCatching { view.resources.getResourceEntryName(id).lowercase() }.getOrNull()
            if (entryName != null && OEM_SPEED_KEYWORDS.any { entryName.contains(it) }) {
                return true
            }
        }
        return false
    }

    private fun findClockView(root: ViewGroup): TextView? {
        val byId = findViewByIdNames(root, "clock", "left_clock", "status_bar_clock") as? TextView
        if (byId != null) return byId
        return findFirstViewMatching(root) { v ->
            v is TextView && v.javaClass.simpleName.contains("Clock", ignoreCase = true)
        } as? TextView
    }

    private fun findExistingSpeedView(root: ViewGroup): NetSpeedView? {
        return findFirstViewMatching(root) { v ->
            v is NetSpeedView || v.tag == NetSpeedView.VIEW_TAG
        } as? NetSpeedView
    }

    private fun removeDuplicateTaggedViews(root: ViewGroup, keep: NetSpeedView) {
        val duplicates = mutableListOf<View>()
        collectViewsMatching(root, duplicates) { v ->
            v !== keep && (v is NetSpeedView || v.tag == NetSpeedView.VIEW_TAG)
        }
        for (dup in duplicates) {
            (dup.parent as? ViewGroup)?.removeView(dup)
        }
    }

    private fun findViewByIdNames(root: ViewGroup, vararg names: String): View? {
        val res = root.resources
        for (name in names) {
            val id = runCatching { res.getIdentifier(name, "id", SYSTEMUI_PKG) }.getOrDefault(0)
            if (id != 0) {
                val found = root.findViewById<View>(id)
                if (found != null) return found
            }
        }
        return null
    }

    private fun findViewGroupByIdNames(root: ViewGroup, vararg names: String): ViewGroup? {
        return findViewByIdNames(root, *names) as? ViewGroup
    }

    private fun findFirstViewMatching(view: View, predicate: (View) -> Boolean): View? {
        if (predicate(view)) return view
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                val match = findFirstViewMatching(view.getChildAt(i), predicate)
                if (match != null) return match
            }
        }
        return null
    }

    private fun collectViewsMatching(view: View, out: MutableList<View>, predicate: (View) -> Boolean) {
        if (predicate(view)) {
            out.add(view)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectViewsMatching(view.getChildAt(i), out, predicate)
            }
        }
    }

    private fun pruneDeadHosts() {
        hosts.removeAll { it.rootRef.get() == null || it.speedViewRef.get() == null }
    }

    private fun loadClassOrNull(name: String): Class<*>? {
        return runCatching { Class.forName(name, false, classLoader) }.getOrNull()
    }

    private fun runOnMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            mainHandler.post(block)
        }
    }
}
