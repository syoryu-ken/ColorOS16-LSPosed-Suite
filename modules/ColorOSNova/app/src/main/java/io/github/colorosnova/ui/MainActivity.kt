package io.github.colorosnova.ui

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView
import io.github.colorosnova.R

/**
 * Unified 5-tab Material 3 container for ColorOSNova (星辰美学).
 */
class MainActivity : AppCompatActivity(), NovaNavigationHost {

    companion object {
        private const val KEY_ACTIVE_TAB = "active_tab_id"
        private const val TAG_OVERVIEW = "tab_overview"
        private const val TAG_WALLPAPER = "tab_wallpaper"
        private const val TAG_BARS = "tab_bars"
        private const val TAG_AURALOCK = "tab_auralock"
        private const val TAG_GLASS = "tab_glass"
    }

    private lateinit var bottomNav: BottomNavigationView
    private lateinit var tvTopTitle: TextView
    private lateinit var tvTopSubtitle: TextView
    private lateinit var tvTopServiceBadge: TextView

    private var activeTabId: Int = R.id.nav_overview

    private val serviceListener = object : NovaServiceBridge.Listener {
        override fun onConnectionChanged(state: NovaServiceBridge.ConnectionState) {
            renderServiceBadge(state)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        val topBar = findViewById<View>(R.id.topHeaderBar)
        bottomNav = findViewById(R.id.bottomNav)
        tvTopTitle = findViewById(R.id.tvTopTitle)
        tvTopSubtitle = findViewById(R.id.tvTopSubtitle)
        tvTopServiceBadge = findViewById(R.id.tvTopServiceBadge)

        val topBasePad = topBar.paddingTop
        val navBasePad = bottomNav.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.rootContainer)) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBar.setPadding(
                topBar.paddingLeft,
                topBasePad + sysBars.top,
                topBar.paddingRight,
                topBar.paddingBottom
            )
            bottomNav.setPadding(
                bottomNav.paddingLeft,
                bottomNav.paddingTop,
                bottomNav.paddingRight,
                navBasePad + sysBars.bottom
            )
            insets
        }

        tvTopServiceBadge.setOnClickListener {
            NovaServiceBridge.refreshConnectionState()
            if (activeTabId != R.id.nav_overview) {
                bottomNav.selectedItemId = R.id.nav_overview
            }
        }

        activeTabId = savedInstanceState?.getInt(KEY_ACTIVE_TAB, R.id.nav_overview) ?: R.id.nav_overview

        bottomNav.setOnItemSelectedListener { item ->
            switchToTab(item.itemId)
            true
        }

        if (savedInstanceState == null) {
            switchToTab(activeTabId)
        } else {
            updateHeaderForTab(activeTabId)
        }
        bottomNav.selectedItemId = activeTabId
    }

    override fun onStart() {
        super.onStart()
        NovaServiceBridge.addListener(serviceListener)
        NovaServiceBridge.refreshConnectionState()
    }

    override fun onStop() {
        NovaServiceBridge.removeListener(serviceListener)
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_ACTIVE_TAB, activeTabId)
    }

    override fun navigateToSubsystem(menuItemId: Int, subPanelIndex: Int) {
        if (bottomNav.selectedItemId != menuItemId) {
            bottomNav.selectedItemId = menuItemId
        } else {
            switchToTab(menuItemId)
        }
        supportFragmentManager.executePendingTransactions()
        when (menuItemId) {
            R.id.nav_bars -> (supportFragmentManager.findFragmentByTag(TAG_BARS) as? BarsFragment)
                ?.selectSubPanel(subPanelIndex)
            R.id.nav_auralock -> (supportFragmentManager.findFragmentByTag(TAG_AURALOCK) as? AuraLockFragment)
                ?.selectSubPanel(subPanelIndex)
        }
    }

    override fun refreshTopBadge() {
        NovaServiceBridge.refreshConnectionState()
        renderServiceBadge(NovaServiceBridge.connectionState)
    }

    private fun switchToTab(menuItemId: Int) {
        val targetTag = tagForMenuId(menuItemId)
        val fm = supportFragmentManager
        val tx = fm.beginTransaction()

        val allTags = listOf(TAG_OVERVIEW, TAG_WALLPAPER, TAG_BARS, TAG_AURALOCK, TAG_GLASS)
        var targetFragment = fm.findFragmentByTag(targetTag)
        if (targetFragment == null) {
            targetFragment = createFragmentForMenuId(menuItemId)
            tx.add(R.id.fragmentContainer, targetFragment, targetTag)
        } else {
            tx.show(targetFragment)
        }

        for (tag in allTags) {
            if (tag == targetTag) continue
            fm.findFragmentByTag(tag)?.let { other ->
                if (!other.isHidden) {
                    tx.hide(other)
                }
            }
        }

        tx.commitNowAllowingStateLoss()
        activeTabId = menuItemId
        updateHeaderForTab(menuItemId)
    }

    private fun tagForMenuId(menuItemId: Int): String = when (menuItemId) {
        R.id.nav_overview -> TAG_OVERVIEW
        R.id.nav_wallpaper -> TAG_WALLPAPER
        R.id.nav_bars -> TAG_BARS
        R.id.nav_auralock -> TAG_AURALOCK
        R.id.nav_glass -> TAG_GLASS
        else -> TAG_OVERVIEW
    }

    private fun createFragmentForMenuId(menuItemId: Int): Fragment = when (menuItemId) {
        R.id.nav_overview -> OverviewFragment()
        R.id.nav_wallpaper -> WallpaperFragment()
        R.id.nav_bars -> BarsFragment()
        R.id.nav_auralock -> AuraLockFragment()
        R.id.nav_glass -> GlassFragment()
        else -> OverviewFragment()
    }

    private fun updateHeaderForTab(menuItemId: Int) {
        when (menuItemId) {
            R.id.nav_overview -> {
                tvTopTitle.text = getString(R.string.app_name)
                tvTopSubtitle.text = getString(R.string.app_subtitle)
            }
            R.id.nav_wallpaper -> {
                tvTopTitle.text = "明暗双壁纸 · DualWall"
                tvTopSubtitle.text = "system_server 原位双壁纸分离 · 亮/暗 4 槽位同步"
            }
            R.id.nav_bars -> {
                tvTopTitle.text = "顶栏底条 · PulseBar & LiquidNav"
                tvTopSubtitle.text = "状态栏极光电量条 + 时钟图标净化 + 底部灵动小白条"
            }
            R.id.nav_auralock -> {
                tvTopTitle.text = "光效锁屏 · EdgeAura & LockZen"
                tvTopSubtitle.text = "通知/充电曲面极光 + 锁屏禅意诗笺与渐变时钟"
            }
            R.id.nav_glass -> {
                tvTopTitle.text = "桌面玻璃 · GlassDock"
                tvTopSubtitle.text = "桌面悬浮毛玻璃 Dock + 净桌面 + 通知卡片透玻"
            }
        }
    }

    private fun renderServiceBadge(state: NovaServiceBridge.ConnectionState) {
        when {
            state.allScopesGranted -> {
                NovaUiKit.setStatusPillStyle(
                    tvTopServiceBadge,
                    "API ${state.apiVersion} · 3/3 作用域",
                    ok = true
                )
            }
            state.bound -> {
                NovaUiKit.setStatusPillStyle(
                    tvTopServiceBadge,
                    "作用域 ${state.grantedScopeCount}/3",
                    ok = false
                )
            }
            else -> {
                NovaUiKit.setStatusPillStyle(
                    tvTopServiceBadge,
                    "服务未激活",
                    ok = false
                )
            }
        }
    }
}
