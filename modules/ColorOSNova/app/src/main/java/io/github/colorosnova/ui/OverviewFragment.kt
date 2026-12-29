package io.github.colorosnova.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.colorosnova.BuildConfig
import io.github.colorosnova.R
import io.github.colorosnova.core.NovaScopes
import io.github.colorosnova.model.dualwall.DualWallPrefKeys
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tab 1: Overview dashboard — LSPosed API 102 status, 3-scope check + 1-tap requestScope,
 * 6-in-1 subsystem quick toggles, unified Root control center, Unified Log Center,
 * and MainActivityLauncher hide-icon toggle.
 */
class OverviewFragment : Fragment() {

    private lateinit var tvFrameworkInfo: TextView
    private lateinit var pillSystemScope: TextView
    private lateinit var pillSystemUiScope: TextView
    private lateinit var pillLauncherScope: TextView
    private lateinit var btnRequestScope: MaterialButton

    private lateinit var swDualWall: NovaUiKit.SwitchHandle
    private lateinit var swPulseBar: NovaUiKit.SwitchHandle
    private lateinit var swLiquidNav: NovaUiKit.SwitchHandle
    private lateinit var swEdgeAura: NovaUiKit.SwitchHandle
    private lateinit var swLockZen: NovaUiKit.SwitchHandle
    private lateinit var swGlassDock: NovaUiKit.SwitchHandle
    private lateinit var swHideIcon: NovaUiKit.SwitchHandle

    private val serviceListener = object : NovaServiceBridge.Listener {
        override fun onConnectionChanged(state: NovaServiceBridge.ConnectionState) {
            if (view != null) {
                renderConnectionState(state)
                syncMasterSwitches()
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_scroll_host, container, false)
        val col = root.findViewById<LinearLayout>(R.id.contentColumn)
        val ctx = requireContext()

        // 1. LSPosed API 102 Service & Scope Status Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "LSPosed API 102 服务与作用域状态",
                "单模块同时覆盖 system / SystemUI / Launcher 三个核心进程"
            ))

            tvFrameworkInfo = TextView(ctx).apply {
                setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, 0, 0, NovaUiKit.dp(ctx, 10f))
            }
            addView(tvFrameworkInfo)

            val scopeRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            pillSystemScope = NovaUiKit.statusPill(ctx, "system · 待授权", false).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            pillSystemUiScope = NovaUiKit.statusPill(ctx, "SystemUI · 待授权", false).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            pillLauncherScope = NovaUiKit.statusPill(ctx, "桌面 · 待授权", false).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            scopeRow.addView(pillSystemScope)
            scopeRow.addView(NovaUiKit.hSpace(ctx, 6f))
            scopeRow.addView(pillSystemUiScope)
            scopeRow.addView(NovaUiKit.hSpace(ctx, 6f))
            scopeRow.addView(pillLauncherScope)
            addView(scopeRow)

            addView(NovaUiKit.vSpace(ctx, 12f))

            val btnRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            btnRequestScope = NovaUiKit.primaryButton(ctx, "一键申请全部作用域") {
                NovaServiceBridge.requestAllScopes(
                    onApproved = { approved ->
                        NovaUiKit.toast(context, "作用域已授权：${approved.joinToString(", ")}")
                        (activity as? NovaNavigationHost)?.refreshTopBadge()
                    },
                    onFailed = { msg ->
                        NovaUiKit.toast(context, msg)
                    }
                )
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f)
            }
            val btnRefresh = NovaUiKit.tonalButton(ctx, "刷新状态") {
                NovaServiceBridge.refreshConnectionState()
                syncMasterSwitches()
                NovaUiKit.toast(context, "已刷新 LSPosed 连接与配置状态")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            btnRow.addView(btnRequestScope)
            btnRow.addView(NovaUiKit.hSpace(ctx, 8f))
            btnRow.addView(btnRefresh)
            addView(btnRow)
        })

        // 2. 6-in-1 Subsystem Control Matrix
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "六大视觉引擎总控台",
                "点击任意条目直达配置与实时预览 · 右侧开关支持独立热启停"
            ))

            swDualWall = buildSubsystemRow(
                ctx,
                title = "明暗双壁纸 · DualWall",
                subtitle = "作用域：system · 亮暗四槽位自动切换与原位捕获",
                menuId = R.id.nav_wallpaper,
                subIndex = 0
            ) { enabled ->
                NovaServiceBridge.setDualWallBool(DualWallPrefKeys.ENABLED, enabled)
            }
            addView(swDualWall.root)
            addView(NovaUiKit.divider(ctx, 6f))

            swPulseBar = buildSubsystemRow(
                ctx,
                title = "灵动状态栏 · PulseBar",
                subtitle = "作用域：SystemUI · 顶部极光电量条 + 秒表时钟 + 图标净化",
                menuId = R.id.nav_bars,
                subIndex = 0
            ) { enabled ->
                val cfg = NovaServiceBridge.loadPulseBarConfig().copy(moduleEnabled = enabled)
                NovaServiceBridge.savePulseBarConfig(cfg)
            }
            addView(swPulseBar.root)
            addView(NovaUiKit.divider(ctx, 6f))

            swLiquidNav = buildSubsystemRow(
                ctx,
                title = "灵动小白条 · LiquidNav",
                subtitle = "作用域：SystemUI · 液态流光手势条 + 音乐律动 + 防烧屏",
                menuId = R.id.nav_bars,
                subIndex = 1
            ) { enabled ->
                val cfg = NovaServiceBridge.loadLiquidNavConfig().copy(enabled = enabled)
                NovaServiceBridge.saveLiquidNavConfig(cfg)
            }
            addView(swLiquidNav.root)
            addView(NovaUiKit.divider(ctx, 6f))

            swEdgeAura = buildSubsystemRow(
                ctx,
                title = "曲面极光 · EdgeAura",
                subtitle = "作用域：SystemUI · 通知按应用品牌取色 + 充电流光涌动",
                menuId = R.id.nav_auralock,
                subIndex = 0
            ) { enabled ->
                val cfg = NovaServiceBridge.loadEdgeAuraConfig().copy(enabled = enabled)
                NovaServiceBridge.saveEdgeAuraConfig(cfg)
            }
            addView(swEdgeAura.root)
            addView(NovaUiKit.divider(ctx, 6f))

            swLockZen = buildSubsystemRow(
                ctx,
                title = "禅意锁屏 · LockZen",
                subtitle = "作用域：SystemUI · 96+ 诗词禅句卡片 + 渐变时钟 + 锁屏净化",
                menuId = R.id.nav_auralock,
                subIndex = 1
            ) { enabled ->
                val cfg = NovaServiceBridge.loadLockZenConfig().copy(moduleEnabled = enabled)
                NovaServiceBridge.saveLockZenConfig(cfg)
            }
            addView(swLockZen.root)
            addView(NovaUiKit.divider(ctx, 6f))

            swGlassDock = buildSubsystemRow(
                ctx,
                title = "毛玻璃美学 · GlassDock",
                subtitle = "作用域：Launcher + SystemUI · 悬浮毛玻璃 Dock + 净桌面",
                menuId = R.id.nav_glass,
                subIndex = 0
            ) { enabled ->
                val cfg = NovaServiceBridge.loadGlassDockConfig().copy(masterEnabled = enabled)
                NovaServiceBridge.saveGlassDockConfig(cfg)
            }
            addView(swGlassDock.root)
        })

        // 3. Unified Root Control Center
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "统一 Root 运维与调试中心",
                "快速重启目标进程、测试深浅色切换及查看全模块聚合日志"
            ))

            val row1 = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            row1.addView(NovaUiKit.tonalButton(ctx, "重启 SystemUI") {
                confirmAndRunRoot(
                    title = "重启 SystemUI",
                    message = "将立即重启系统界面进程（屏幕会短暂黑屏并回到锁屏），确认继续？"
                ) {
                    val ok = NovaRootBridge.restartSystemUi()
                    if (ok) "已发送 SystemUI 重启指令" else "重启失败，请确认已授予 Root 权限"
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row1.addView(NovaUiKit.hSpace(ctx, 8f))
            row1.addView(NovaUiKit.tonalButton(ctx, "重启桌面") {
                confirmAndRunRoot(
                    title = "重启系统桌面",
                    message = "将重启 com.android.launcher 以重新加载毛玻璃 Dock 与净桌面钩子，确认继续？"
                ) {
                    val ok = NovaRootBridge.restartLauncher()
                    if (ok) "已重启 ColorOS 系统桌面" else "重启失败，请确认已授予 Root 权限"
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(row1)

            addView(NovaUiKit.vSpace(ctx, 8f))

            val row2 = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            row2.addView(NovaUiKit.outlinedButton(ctx, "深浅色测试") {
                showDarkModeTestDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row2.addView(NovaUiKit.hSpace(ctx, 8f))
            row2.addView(NovaUiKit.primaryButton(ctx, "统一日志中心") {
                showUnifiedLogCenterDialog()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(row2)
        })

        // 4. Module Settings & Launcher Icon Toggle
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "模块应用设置",
                "图标隐藏后仍可随时通过 LSPosed 管理器 → 模块列表直接打开"
            ))

            swHideIcon = NovaUiKit.switchRow(
                ctx,
                title = "在桌面隐藏「星辰美学」图标",
                subtitle = "通过禁用 MainActivityLauncher 入口保持桌面极简",
                checked = isLauncherIconHidden(ctx)
            ) { hidden ->
                setLauncherIconHidden(ctx, hidden)
                NovaUiKit.toast(
                    context,
                    if (hidden) "已隐藏桌面图标，可从 LSPosed 管理器打开" else "已恢复桌面图标显示"
                )
            }
            addView(swHideIcon.root)

            addView(NovaUiKit.divider(ctx, 8f))

            addView(TextView(ctx).apply {
                text = "ColorOSNova (星辰美学) v${BuildConfig.VERSION_NAME} · " +
                    "LSPosed API 102 · ExceptionMode.PROTECTIVE · 6 独立配置组零干扰隔离"
                setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            })
        })

        renderConnectionState(NovaServiceBridge.connectionState)
        syncMasterSwitches()
        return root
    }

    override fun onStart() {
        super.onStart()
        NovaServiceBridge.addListener(serviceListener)
    }

    override fun onStop() {
        NovaServiceBridge.removeListener(serviceListener)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            syncMasterSwitches()
            swHideIcon.setCheckedSilent(isLauncherIconHidden(requireContext()))
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            syncMasterSwitches()
            renderConnectionState(NovaServiceBridge.connectionState)
        }
    }

    private fun buildSubsystemRow(
        ctx: Context,
        title: String,
        subtitle: String,
        menuId: Int,
        subIndex: Int,
        onToggle: (Boolean) -> Unit
    ): NovaUiKit.SwitchHandle {
        val handle = NovaUiKit.switchRow(ctx, title, subtitle, checked = true, onChanged = onToggle)
        // Clicking the row text navigates straight to the subsystem tab instead of toggling
        handle.root.setOnClickListener {
            (activity as? NovaNavigationHost)?.navigateToSubsystem(menuId, subIndex)
        }
        return handle
    }

    private fun renderConnectionState(state: NovaServiceBridge.ConnectionState) {
        if (state.bound) {
            val statusSuffix = if (state.allScopesGranted) {
                "全部 3 个核心作用域已就绪"
            } else {
                "尚有 ${3 - state.grantedScopeCount} 个作用域未勾选，点击下方一键申请"
            }
            tvFrameworkInfo.text =
                "已连接 ${state.frameworkName} ${state.frameworkVersion} (API ${state.apiVersion}) · $statusSuffix"
            btnRequestScope.text = if (state.allScopesGranted) "重新校验作用域" else "一键申请全部作用域"
        } else {
            tvFrameworkInfo.text =
                "未连接到 LSPosed 服务（当前以本地预览模式运行）。请在 LSPosed 管理器中勾选本模块并启用全部 3 个作用域。"
            btnRequestScope.text = "一键申请全部作用域"
        }

        NovaUiKit.setStatusPillStyle(
            pillSystemScope,
            if (state.hasSystemScope) "system ✓" else "system ✗",
            ok = state.hasSystemScope
        )
        NovaUiKit.setStatusPillStyle(
            pillSystemUiScope,
            if (state.hasSystemUiScope) "SystemUI ✓" else "SystemUI ✗",
            ok = state.hasSystemUiScope
        )
        NovaUiKit.setStatusPillStyle(
            pillLauncherScope,
            if (state.hasLauncherScope) "桌面 ✓" else "桌面 ✗",
            ok = state.hasLauncherScope
        )
    }

    private fun syncMasterSwitches() {
        swDualWall.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.ENABLED, true))
        swPulseBar.setCheckedSilent(NovaServiceBridge.loadPulseBarConfig().moduleEnabled)
        swLiquidNav.setCheckedSilent(NovaServiceBridge.loadLiquidNavConfig().enabled)
        swEdgeAura.setCheckedSilent(NovaServiceBridge.loadEdgeAuraConfig().enabled)
        swLockZen.setCheckedSilent(NovaServiceBridge.loadLockZenConfig().moduleEnabled)
        swGlassDock.setCheckedSilent(NovaServiceBridge.loadGlassDockConfig().masterEnabled)
    }

    private fun confirmAndRunRoot(title: String, message: String, block: () -> String) {
        val ctx = context ?: return
        MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("确认执行") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val resultMsg = withContext(Dispatchers.IO) { block() }
                    NovaUiKit.toast(context, resultMsg)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showDarkModeTestDialog() {
        val ctx = context ?: return
        MaterialAlertDialogBuilder(ctx)
            .setTitle("系统深浅色快速切换测试")
            .setMessage("通过 Root 执行 cmd uimode night 立即切换系统深色/浅色模式，可快速验证明暗双壁纸、毛玻璃 Dock 与小白条自适应效果。")
            .setPositiveButton("切换为暗色模式") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { NovaRootBridge.toggleDarkMode(true) }
                    NovaUiKit.toast(context, if (ok) "已切换为系统暗色模式" else "切换失败，请授予 Root 权限")
                }
            }
            .setNeutralButton("切换为亮色模式") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { NovaRootBridge.toggleDarkMode(false) }
                    NovaUiKit.toast(context, if (ok) "已切换为系统亮色模式" else "切换失败，请授予 Root 权限")
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showUnifiedLogCenterDialog() {
        val ctx = context ?: return
        val filters = listOf<Pair<String, String?>>(
            "全部" to null,
            "DualWall" to "DualWall",
            "PulseBar" to "PulseBar",
            "EdgeAura" to "EdgeAura",
            "GlassDock" to "GlassDock",
            "LiquidNav" to "LiquidNav",
            "LockZen" to "LockZen"
        )
        var currentFilter: String? = null

        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val pad = NovaUiKit.dp(ctx, 16f)
            setPadding(pad, NovaUiKit.dp(ctx, 8f), pad, NovaUiKit.dp(ctx, 4f))
        }

        val tvLog = TextView(ctx).apply {
            text = "正在读取 ${NovaScopes.LOG_TAG} 统一日志..."
            setTextColor(NovaUiKit.color(ctx, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }

        fun loadLogs(filter: String?) {
            currentFilter = filter
            tvLog.text = "正在读取日志..."
            viewLifecycleOwner.lifecycleScope.launch {
                val text = withContext(Dispatchers.IO) {
                    NovaRootBridge.readUnifiedLogs(filter)
                }
                tvLog.text = text
            }
        }

        val chipHandle = NovaUiKit.chipSelector(
            ctx,
            filters.map { NovaUiKit.ChipItem(it.first) },
            selectedIndex = 0
        ) { idx ->
            loadLogs(filters[idx].second)
        }
        container.addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipHandle.group.apply { isSingleLine = true })
        })
        container.addView(NovaUiKit.vSpace(ctx, 8f))

        val logScroll = ScrollView(ctx).apply {
            setBackgroundColor(NovaUiKit.color(ctx, R.color.card_subtle_bg))
            val p = NovaUiKit.dp(ctx, 10f)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUiKit.dp(ctx, 320f)
            )
            addView(tvLog)
        }
        container.addView(logScroll)

        loadLogs(null)

        MaterialAlertDialogBuilder(ctx)
            .setTitle("统一日志中心 · ${NovaScopes.LOG_TAG}")
            .setView(container)
            .setPositiveButton("复制日志") { _, _ ->
                val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                cm?.setPrimaryClip(ClipData.newPlainText("ColorOSNovaLogs", tvLog.text))
                NovaUiKit.toast(context, "已复制日志到剪贴板")
            }
            .setNeutralButton("清空 Logcat") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val ok = withContext(Dispatchers.IO) { NovaRootBridge.clearUnifiedLogs() }
                    NovaUiKit.toast(context, if (ok) "已清空 Logcat 缓冲区" else "清空失败，请授予 Root 权限")
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun launcherAliasComponent(context: Context): ComponentName =
        ComponentName(context.packageName, "${context.packageName}.MainActivityLauncher")

    private fun isLauncherIconHidden(context: Context): Boolean {
        return try {
            val state = context.packageManager.getComponentEnabledSetting(launcherAliasComponent(context))
            state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } catch (_: Throwable) {
            false
        }
    }

    private fun setLauncherIconHidden(context: Context, hidden: Boolean) {
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            context.packageManager.setComponentEnabledSetting(
                launcherAliasComponent(context),
                newState,
                PackageManager.DONT_KILL_APP
            )
        }
    }
}
