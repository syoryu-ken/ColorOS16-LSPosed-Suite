package io.github.dualwall.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.snackbar.Snackbar
import io.github.dualwall.R
import io.github.dualwall.model.EngineState
import io.github.dualwall.model.PrefKeys
import io.github.dualwall.model.SlotConfig
import io.github.dualwall.model.SlotResolver
import io.github.dualwall.model.SlotType
import io.github.dualwall.model.ThemeMode
import io.github.dualwall.model.WallpaperSlot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity(), ServiceBridge.Listener {

    private lateinit var rootView: View
    private lateinit var cardStatus: MaterialCardView
    private lateinit var tvStatusTitle: TextView
    private lateinit var tvStatusDetail: TextView
    private lateinit var tvCurrentModeChip: TextView
    private lateinit var btnRequestScope: MaterialButton
    private lateinit var btnApplyNow: MaterialButton
    private lateinit var btnToggleTest: MaterialButton
    private lateinit var btnRefreshPreviews: MaterialButton
    private lateinit var btnViewLogs: MaterialButton

    private lateinit var switchEnabled: MaterialSwitch
    private lateinit var switchAutoCapture: MaterialSwitch
    private lateinit var switchDisableDarkDim: MaterialSwitch
    private lateinit var switchColorOsExtras: MaterialSwitch
    private lateinit var switchApplyOnBoot: MaterialSwitch
    private lateinit var switchHideIcon: MaterialSwitch

    private val slotViews = mutableMapOf<WallpaperSlot, View>()
    private var engineState: EngineState = EngineState()
    private var pendingImageSlot: WallpaperSlot? = null
    private var bindingSwitches = false

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            val slot = pendingImageSlot
            pendingImageSlot = null
            if (uri != null && slot != null) {
                handlePickedImage(slot, uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        bindViews()
        setupListeners()
        ServiceBridge.addListener(this)
    }

    override fun onResume() {
        super.onResume()
        ServiceBridge.refreshConnectionState()
        refreshAll(syncRoot = true)
    }

    override fun onDestroy() {
        ServiceBridge.removeListener(this)
        super.onDestroy()
    }

    private fun bindViews() {
        rootView = findViewById(R.id.rootCoordinator)
        cardStatus = findViewById(R.id.cardStatus)
        tvStatusTitle = findViewById(R.id.tvStatusTitle)
        tvStatusDetail = findViewById(R.id.tvStatusDetail)
        tvCurrentModeChip = findViewById(R.id.tvCurrentModeChip)
        btnRequestScope = findViewById(R.id.btnRequestScope)
        btnApplyNow = findViewById(R.id.btnApplyNow)
        btnToggleTest = findViewById(R.id.btnToggleTest)
        btnRefreshPreviews = findViewById(R.id.btnRefreshPreviews)
        btnViewLogs = findViewById(R.id.btnViewLogs)

        switchEnabled = findViewById(R.id.switchEnabled)
        switchAutoCapture = findViewById(R.id.switchAutoCapture)
        switchDisableDarkDim = findViewById(R.id.switchDisableDarkDim)
        switchColorOsExtras = findViewById(R.id.switchColorOsExtras)
        switchApplyOnBoot = findViewById(R.id.switchApplyOnBoot)
        switchHideIcon = findViewById(R.id.switchHideIcon)

        slotViews[WallpaperSlot.LIGHT_HOME] = findViewById(R.id.slotLightHome)
        slotViews[WallpaperSlot.LIGHT_LOCK] = findViewById(R.id.slotLightLock)
        slotViews[WallpaperSlot.DARK_HOME] = findViewById(R.id.slotDarkHome)
        slotViews[WallpaperSlot.DARK_LOCK] = findViewById(R.id.slotDarkLock)

        for ((slot, view) in slotViews) {
            view.setOnClickListener { showSlotActionDialog(slot) }
        }
    }

    private fun setupListeners() {
        btnRequestScope.setOnClickListener {
            ServiceBridge.requestSystemScope(
                onApproved = {
                    showSnack("已授予「系统框架 (system)」作用域，请重启手机以注入 system_server")
                    refreshAll(syncRoot = true)
                },
                onFailed = { err ->
                    showSnack("申请失败：$err（可手动在 LSPosed 管理器中勾选「系统框架」）")
                }
            )
        }

        btnApplyNow.setOnClickListener {
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    ServiceBridge.sendCommand(PrefKeys.ACTION_APPLY_CURRENT)
                }
                if (ok) {
                    showSnack("已通知系统引擎按当前模式立即应用壁纸")
                    delay(1200L)
                    refreshAll(syncRoot = true)
                } else {
                    showSnack("未连接到 LSPosed 服务，请先启用模块并重启手机")
                }
            }
        }

        btnToggleTest.setOnClickListener {
            val currentlyDark = isActivityDarkMode()
            val targetDark = !currentlyDark
            lifecycleScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    RootBridge.toggleDarkMode(targetDark)
                }
                if (!ok) {
                    showSnack("切换失败：请先在 Root 管理器中授予本应用 Root 权限，或直接下拉控制中心切换深色模式")
                }
            }
        }

        btnRefreshPreviews.setOnClickListener {
            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    ServiceBridge.sendCommand(PrefKeys.ACTION_SYNC_STATUS)
                }
                delay(350L)
                refreshAll(syncRoot = true, notifyUser = true)
            }
        }

        btnViewLogs.setOnClickListener {
            lifecycleScope.launch {
                val logs = withContext(Dispatchers.IO) { RootBridge.readEngineLog() }
                showLogDialog(logs)
            }
        }

        bindPrefSwitch(switchEnabled, PrefKeys.ENABLED)
        bindPrefSwitch(switchAutoCapture, PrefKeys.AUTO_CAPTURE)
        bindPrefSwitch(switchDisableDarkDim, PrefKeys.AUTO_DISABLE_DARK_DIM)
        bindPrefSwitch(switchColorOsExtras, PrefKeys.SYNC_COLOROS_EXTRAS)
        bindPrefSwitch(switchApplyOnBoot, PrefKeys.APPLY_ON_BOOT)

        switchHideIcon.setOnCheckedChangeListener { _, isChecked ->
            if (bindingSwitches) return@setOnCheckedChangeListener
            setLauncherIconHidden(isChecked)
            showSnack(if (isChecked) "已隐藏桌面图标，后续可从 LSPosed 模块列表打开" else "已恢复桌面图标")
        }
    }

    private fun bindPrefSwitch(sw: MaterialSwitch, key: String) {
        sw.setOnCheckedChangeListener { _, isChecked ->
            if (bindingSwitches) return@setOnCheckedChangeListener
            lifecycleScope.launch(Dispatchers.IO) {
                ServiceBridge.setBool(key, isChecked)
            }
        }
    }

    override fun onConnectionChanged(state: ServiceBridge.ConnectionState) {
        renderStatusCard(state)
        refreshSwitches()
        renderAllSlots()
    }

    private fun refreshAll(syncRoot: Boolean, notifyUser: Boolean = false) {
        renderStatusCard(ServiceBridge.connectionState)
        refreshSwitches()
        renderAllSlots()

        if (!syncRoot) return
        lifecycleScope.launch {
            val loadedState = withContext(Dispatchers.IO) {
                val st = RootBridge.readEngineState()
                if (st != null) {
                    RootBridge.syncCapturedPreviews(this@MainActivity, st)
                }
                st
            }
            if (loadedState != null) {
                engineState = loadedState
                renderStatusCard(ServiceBridge.connectionState)
                renderAllSlots()
                if (notifyUser) {
                    showSnack("已同步系统引擎状态与自动捕获预览")
                }
            } else if (notifyUser) {
                showSnack("未读取到引擎状态文件（需 Root 权限且重启生效后生成）")
            }
        }
    }

    private fun refreshSwitches() {
        bindingSwitches = true
        try {
            switchEnabled.isChecked = ServiceBridge.getBool(PrefKeys.ENABLED, true)
            switchAutoCapture.isChecked = ServiceBridge.getBool(PrefKeys.AUTO_CAPTURE, true)
            switchDisableDarkDim.isChecked = ServiceBridge.getBool(PrefKeys.AUTO_DISABLE_DARK_DIM, true)
            switchColorOsExtras.isChecked = ServiceBridge.getBool(PrefKeys.SYNC_COLOROS_EXTRAS, true)
            switchApplyOnBoot.isChecked = ServiceBridge.getBool(PrefKeys.APPLY_ON_BOOT, true)
            switchHideIcon.isChecked = isLauncherIconHidden()
        } finally {
            bindingSwitches = false
        }
    }

    private fun renderStatusCard(conn: ServiceBridge.ConnectionState) {
        val isDark = isActivityDarkMode()
        tvCurrentModeChip.text = if (isDark) "🌙 暗色模式" else "☀️ 亮色模式"

        val fullyActive = conn.bound && conn.hasSystemScope && engineState.engineReady
        val serviceOk = conn.bound && conn.hasSystemScope

        val bgRes = if (serviceOk) R.color.status_ok_bg else R.color.status_warn_bg
        val fgRes = if (serviceOk) R.color.status_ok_fg else R.color.status_warn_fg
        cardStatus.setCardBackgroundColor(ContextCompat.getColor(this, bgRes))
        tvStatusTitle.setTextColor(ContextCompat.getColor(this, fgRes))
        tvStatusDetail.setTextColor(ContextCompat.getColor(this, fgRes))

        btnRequestScope.visibility = if (conn.bound && !conn.hasSystemScope) View.VISIBLE else View.GONE

        when {
            fullyActive -> {
                tvStatusTitle.text = "引擎已激活 · ${conn.frameworkName} API ${conn.apiVersion}"
                val lastText = if (engineState.lastSwitchTime > 0L) {
                    "最近切换：${timeFormat.format(Date(engineState.lastSwitchTime))} (${engineState.lastSwitchReason})"
                } else {
                    "已注入 system_server（${engineState.hooksInstalled.size} 项 Hook 就绪）"
                }
                tvStatusDetail.text = lastText
            }
            serviceOk -> {
                tvStatusTitle.text = "已连接 ${conn.frameworkName} ${conn.frameworkVersion}（API ${conn.apiVersion}）"
                tvStatusDetail.text = "作用域「系统框架」已勾选。若刚安装或启用，请重启手机以激活 system_server 引擎。"
            }
            conn.bound -> {
                tvStatusTitle.text = "已连接 ${conn.frameworkName}，待授权作用域"
                tvStatusDetail.text = "点击下方按钮或前往 LSPosed 勾选「系统框架 (system)」后重启手机。"
            }
            else -> {
                tvStatusTitle.text = "LSPosed 模块未激活"
                tvStatusDetail.text = "请打开 LSPosed 管理器 → 模块 → 启用「明暗双壁纸」（系统框架）→ 重启手机。"
            }
        }
    }

    private fun renderAllSlots() {
        for (slot in WallpaperSlot.entries) {
            renderSlot(slot)
        }
    }

    private fun renderSlot(slot: WallpaperSlot) {
        val view = slotViews[slot] ?: return
        val ivPreview = view.findViewById<ImageView>(R.id.ivPreview)
        val emptyPlaceholder = view.findViewById<View>(R.id.emptyPlaceholder)
        val ivPlaceholderIcon = view.findViewById<ImageView>(R.id.ivPlaceholderIcon)
        val tvPlaceholderHint = view.findViewById<TextView>(R.id.tvPlaceholderHint)
        val tvBadge = view.findViewById<TextView>(R.id.tvBadge)
        val tvTitle = view.findViewById<TextView>(R.id.tvSlotTitle)
        val tvSubtitle = view.findViewById<TextView>(R.id.tvSlotSubtitle)

        tvTitle.text = slot.target.displayName

        val remote = ServiceBridge.readRemoteSlotConfig(slot)
        val captured = engineState.capturedSlots[slot]
        val effective: SlotConfig = SlotResolver.resolve(remote, captured)

        when (effective.type) {
            SlotType.STATIC_REMOTE -> {
                val file = ServiceBridge.localPreviewFile(this, slot)
                bindPreviewBitmap(ivPreview, emptyPlaceholder, file)
                tvBadge.text = "模块选图"
                tvSubtitle.text = effective.label.ifBlank { "静态图片" }
            }
            SlotType.STATIC_SYSTEM -> {
                val file = RootBridge.capturedPreviewFile(this, slot)
                val shown = bindPreviewBitmap(ivPreview, emptyPlaceholder, file)
                if (!shown) {
                    ivPlaceholderIcon.setImageResource(R.drawable.ic_wallpaper)
                    tvPlaceholderHint.text = "已由系统捕获\n点下方刷新预览"
                }
                tvBadge.text = "系统捕获"
                tvSubtitle.text = effective.label.ifBlank { "来自系统原位设置" }
            }
            SlotType.LIVE -> {
                ivPreview.setImageDrawable(null)
                emptyPlaceholder.visibility = View.VISIBLE
                ivPlaceholderIcon.setImageResource(R.drawable.ic_sparkles)
                tvPlaceholderHint.text = "动态壁纸 / 灵感主题"
                tvBadge.text = "动态壁纸"
                val shortComp = effective.component.substringAfterLast('/')
                tvSubtitle.text = effective.label.ifBlank { shortComp }
            }
            SlotType.NONE -> {
                ivPreview.setImageDrawable(null)
                emptyPlaceholder.visibility = View.VISIBLE
                ivPlaceholderIcon.setImageResource(R.drawable.ic_wallpaper)
                tvPlaceholderHint.text = "点击选图\n或系统原位设置"
                tvBadge.text = "未配置"
                tvSubtitle.text = "当前模式设壁纸将自动记录"
            }
        }
    }

    private fun bindPreviewBitmap(iv: ImageView, placeholder: View, file: File): Boolean {
        if (!file.isFile || file.length() == 0L) {
            iv.setImageDrawable(null)
            placeholder.visibility = View.VISIBLE
            return false
        }
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        val maxSide = maxOf(opts.outWidth, opts.outHeight)
        val sample = if (maxSide > 720) (maxSide / 720).coerceAtLeast(1) else 1
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, decodeOpts)
        return if (bmp != null) {
            iv.setImageBitmap(bmp)
            placeholder.visibility = View.GONE
            true
        } else {
            iv.setImageDrawable(null)
            placeholder.visibility = View.VISIBLE
            false
        }
    }

    private fun showSlotActionDialog(slot: WallpaperSlot) {
        val title = "${slot.mode.displayName} · ${slot.target.displayName}"
        val items = arrayOf(
            "从相册选择静态图片",
            "选择动态壁纸 / ColorOS 动态主题",
            "捕获当前系统${slot.target.displayName}到此槽位",
            "清空此槽位"
        )
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        pendingImageSlot = slot
                        pickImageLauncher.launch("image/*")
                    }
                    1 -> openLiveWallpaperPicker(slot, title)
                    2 -> captureCurrentToSlot(slot)
                    3 -> clearSlot(slot)
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun handlePickedImage(slot: WallpaperSlot, uri: Uri) {
        showSnack("正在处理并保存壁纸…")
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                ServiceBridge.saveStaticImage(this@MainActivity, slot, uri)
            }
            result.onSuccess {
                renderSlot(slot)
                val activeMode = ThemeMode.fromDark(isActivityDarkMode())
                val tip = if (slot.mode == activeMode) {
                    "已保存「${slot.mode.displayName} · ${slot.target.displayName}」并立即应用"
                } else {
                    "已保存「${slot.mode.displayName} · ${slot.target.displayName}」，切换到${slot.mode.displayName}时生效"
                }
                showSnack(tip)
            }.onFailure { err ->
                showSnack("保存失败：${err.message}")
            }
        }
    }

    private fun openLiveWallpaperPicker(slot: WallpaperSlot, slotTitle: String) {
        lifecycleScope.launch {
            val list = withContext(Dispatchers.IO) {
                LiveWallpaperPickerDialog.queryInstalledLiveWallpapers(this@MainActivity)
            }
            LiveWallpaperPickerDialog.show(this@MainActivity, slotTitle, list) { chosen ->
                lifecycleScope.launch {
                    val res = withContext(Dispatchers.IO) {
                        ServiceBridge.saveLiveWallpaper(
                            this@MainActivity,
                            slot,
                            chosen.componentName,
                            chosen.title
                        )
                    }
                    res.onSuccess {
                        renderSlot(slot)
                        showSnack("已绑定动态壁纸：${chosen.title}")
                    }.onFailure { err ->
                        showSnack("绑定失败：${err.message}")
                    }
                }
            }
        }
    }

    private fun captureCurrentToSlot(slot: WallpaperSlot) {
        lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) {
                ServiceBridge.sendCommand(PrefKeys.ACTION_CAPTURE_SLOT, slot.key)
            }
            if (!ok) {
                showSnack("未连接到 LSPosed 服务，无法通知 system_server 捕获")
                return@launch
            }
            showSnack("正在捕获当前系统${slot.target.displayName}…")
            delay(900L)
            refreshAll(syncRoot = true)
            showSnack("已捕获到「${slot.mode.displayName} · ${slot.target.displayName}」")
        }
    }

    private fun clearSlot(slot: WallpaperSlot) {
        lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                ServiceBridge.clearSlot(this@MainActivity, slot)
            }
            res.onSuccess {
                delay(400L)
                refreshAll(syncRoot = true)
                showSnack("已清空「${slot.mode.displayName} · ${slot.target.displayName}」")
            }.onFailure { err ->
                showSnack("清空失败：${err.message}")
            }
        }
    }

    private fun showLogDialog(logs: String) {
        val tv = TextView(this).apply {
            text = logs
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
            setPadding(44, 28, 44, 28)
        }
        val scroll = ScrollView(this).apply {
            addView(tv)
            post { fullScroll(View.FOCUS_DOWN) }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("DualWall 引擎日志")
            .setView(scroll)
            .setPositiveButton("复制日志") { _, _ ->
                val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("DualWall Log", logs))
                showSnack("已复制引擎日志")
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun isActivityDarkMode(): Boolean {
        val uiMode = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        return uiMode == Configuration.UI_MODE_NIGHT_YES
    }

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(packageName, "$packageName.MainActivityLauncher")

    private fun isLauncherIconHidden(): Boolean {
        val state = packageManager.getComponentEnabledSetting(launcherAliasComponent())
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun setLauncherIconHidden(hidden: Boolean) {
        val newState = if (hidden) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        packageManager.setComponentEnabledSetting(
            launcherAliasComponent(),
            newState,
            PackageManager.DONT_KILL_APP
        )
    }

    private fun showSnack(msg: String) {
        Snackbar.make(rootView, msg, Snackbar.LENGTH_SHORT).show()
    }
}
