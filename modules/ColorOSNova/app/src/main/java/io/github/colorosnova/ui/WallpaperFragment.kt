package io.github.colorosnova.ui

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.colorosnova.R
import io.github.colorosnova.model.dualwall.DualWallPrefKeys
import io.github.colorosnova.model.dualwall.EngineState
import io.github.colorosnova.model.dualwall.SlotConfig
import io.github.colorosnova.model.dualwall.SlotResolver
import io.github.colorosnova.model.dualwall.SlotType
import io.github.colorosnova.model.dualwall.ThemeMode
import io.github.colorosnova.model.dualwall.WallpaperSlot
import io.github.colorosnova.model.dualwall.WallpaperTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Tab 2: DualWall (明暗双壁纸) — interactive 4-slot Light/Dark wallpaper preview,
 * gallery image picker, live wallpaper picker, in-place capture, force apply & ColorOS toggles.
 */
class WallpaperFragment : Fragment() {

    private var previewMode: ThemeMode = ThemeMode.LIGHT
    private var pendingImageSlot: WallpaperSlot? = null
    private var engineState: EngineState = EngineState()

    private lateinit var tvEngineSummary: TextView
    private lateinit var homeSlotView: SlotPreviewHolder
    private lateinit var lockSlotView: SlotPreviewHolder

    private lateinit var swEnabled: NovaUiKit.SwitchHandle
    private lateinit var swAutoCapture: NovaUiKit.SwitchHandle
    private lateinit var swAutoDisableDim: NovaUiKit.SwitchHandle
    private lateinit var swSyncColorOs: NovaUiKit.SwitchHandle
    private lateinit var swApplyOnBoot: NovaUiKit.SwitchHandle

    private val imagePickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        val slot = pendingImageSlot ?: return@registerForActivityResult
        pendingImageSlot = null
        if (uri == null) return@registerForActivityResult
        importStaticImage(slot, uri)
    }

    private data class SlotPreviewHolder(
        val card: MaterialCardView,
        val ivThumb: ImageView,
        val placeholderBg: View,
        val tvBadge: TextView,
        val tvTitle: TextView,
        val tvDetail: TextView
    )

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val root = inflater.inflate(R.layout.fragment_scroll_host, container, false)
        val col = root.findViewById<LinearLayout>(R.id.contentColumn)
        val ctx = requireContext()

        // 1. Live 4-Slot Preview & Quick Switcher Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "亮/暗四槽位实时壁纸预览",
                "点击任意槽位卡片即可选图、绑定动态壁纸、捕获当前系统壁纸或清除"
            ))

            val modeToggle = NovaUiKit.segmentedToggle(
                ctx,
                labels = listOf("☀ 亮色模式槽位", "☾ 暗色模式槽位"),
                initialIndex = 0,
                bottomMarginDp = 12f
            ) { idx ->
                previewMode = if (idx == 0) ThemeMode.LIGHT else ThemeMode.DARK
                renderSlots()
            }
            addView(modeToggle.root)

            val slotsRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            homeSlotView = createSlotPreviewCard(ctx, WallpaperTarget.HOME)
            lockSlotView = createSlotPreviewCard(ctx, WallpaperTarget.LOCK)
            slotsRow.addView(homeSlotView.card)
            slotsRow.addView(NovaUiKit.hSpace(ctx, 10f))
            slotsRow.addView(lockSlotView.card)
            addView(slotsRow)

            addView(NovaUiKit.vSpace(ctx, 12f))

            tvEngineSummary = TextView(ctx).apply {
                text = "引擎状态：正在同步 system_server 状态..."
                setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            addView(tvEngineSummary)

            addView(NovaUiKit.vSpace(ctx, 10f))

            val applyRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            applyRow.addView(NovaUiKit.primaryButton(ctx, "应用当前") {
                sendCommand(DualWallPrefKeys.ACTION_APPLY_CURRENT, "", "已发送立即应用当前模式壁纸指令")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            applyRow.addView(NovaUiKit.hSpace(ctx, 6f))
            applyRow.addView(NovaUiKit.tonalButton(ctx, "应用亮色") {
                sendCommand(DualWallPrefKeys.ACTION_APPLY_LIGHT, "", "已发送强制应用亮色壁纸指令")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            applyRow.addView(NovaUiKit.hSpace(ctx, 6f))
            applyRow.addView(NovaUiKit.tonalButton(ctx, "应用暗色") {
                sendCommand(DualWallPrefKeys.ACTION_APPLY_DARK, "", "已发送强制应用暗色壁纸指令")
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(applyRow)

            addView(NovaUiKit.vSpace(ctx, 6f))

            addView(NovaUiKit.outlinedButton(ctx, "同步系统原位壁纸与引擎状态 (Root)") {
                syncEngineAndCapturedPreviews(showToast = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                )
            })
        })

        // 2. DualWall Engine Switches Card
        col.addView(NovaUiKit.card(ctx) {
            addView(NovaUiKit.sectionTitle(
                ctx,
                "双壁纸引擎策略",
                "挂钩 system_server 壁纸与深色模式服务，零常驻后台"
            ))

            swEnabled = NovaUiKit.switchRow(
                ctx,
                "启用明暗双壁纸自动切换",
                "跟随系统深浅色切换自动替换桌面与锁屏壁纸",
                checked = NovaServiceBridge.getDualWallBool(DualWallPrefKeys.ENABLED, true)
            ) { v -> NovaServiceBridge.setDualWallBool(DualWallPrefKeys.ENABLED, v) }
            addView(swEnabled.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swAutoCapture = NovaUiKit.switchRow(
                ctx,
                "系统原位自动分离捕获",
                "在系统相册或主题商店设置壁纸时，自动保存到当前亮/暗槽位",
                checked = NovaServiceBridge.getDualWallBool(DualWallPrefKeys.AUTO_CAPTURE, true)
            ) { v -> NovaServiceBridge.setDualWallBool(DualWallPrefKeys.AUTO_CAPTURE, v) }
            addView(swAutoCapture.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swAutoDisableDim = NovaUiKit.switchRow(
                ctx,
                "暗色模式自动关闭系统壁纸压暗",
                "切换至专属暗色壁纸时自动关闭 ColorOS 壁纸压暗，避免过黑",
                checked = NovaServiceBridge.getDualWallBool(DualWallPrefKeys.AUTO_DISABLE_DARK_DIM, true)
            ) { v -> NovaServiceBridge.setDualWallBool(DualWallPrefKeys.AUTO_DISABLE_DARK_DIM, v) }
            addView(swAutoDisableDim.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swSyncColorOs = NovaUiKit.switchRow(
                ctx,
                "同步 ColorOS 灵感主题与锁屏参数",
                "同步 Setting_Inspiration_Theme_Type 与系统锁屏壁纸 URI",
                checked = NovaServiceBridge.getDualWallBool(DualWallPrefKeys.SYNC_COLOROS_EXTRAS, true)
            ) { v -> NovaServiceBridge.setDualWallBool(DualWallPrefKeys.SYNC_COLOROS_EXTRAS, v) }
            addView(swSyncColorOs.root)
            addView(NovaUiKit.divider(ctx, 4f))

            swApplyOnBoot = NovaUiKit.switchRow(
                ctx,
                "开机后自动校准壁纸槽位",
                "重启进入系统后校验并对齐当前亮/暗模式壁纸",
                checked = NovaServiceBridge.getDualWallBool(DualWallPrefKeys.APPLY_ON_BOOT, true)
            ) { v -> NovaServiceBridge.setDualWallBool(DualWallPrefKeys.APPLY_ON_BOOT, v) }
            addView(swApplyOnBoot.root)
        })

        renderSlots()
        syncEngineAndCapturedPreviews(showToast = false)
        return root
    }

    override fun onResume() {
        super.onResume()
        if (view != null) {
            syncTogglesFromPrefs()
            renderSlots()
        }
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (!hidden && view != null) {
            syncTogglesFromPrefs()
            renderSlots()
        }
    }

    private fun syncTogglesFromPrefs() {
        swEnabled.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.ENABLED, true))
        swAutoCapture.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.AUTO_CAPTURE, true))
        swAutoDisableDim.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.AUTO_DISABLE_DARK_DIM, true))
        swSyncColorOs.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.SYNC_COLOROS_EXTRAS, true))
        swApplyOnBoot.setCheckedSilent(NovaServiceBridge.getDualWallBool(DualWallPrefKeys.APPLY_ON_BOOT, true))
    }

    private fun createSlotPreviewCard(ctx: Context, target: WallpaperTarget): SlotPreviewHolder {
        val card = MaterialCardView(ctx).apply {
            radius = NovaUiKit.dpF(ctx, 16f)
            cardElevation = 0f
            setCardBackgroundColor(NovaUiKit.color(ctx, R.color.card_subtle_bg))
            strokeWidth = NovaUiKit.dp(ctx, 1f).coerceAtLeast(1)
            strokeColor = NovaUiKit.color(ctx, R.color.card_stroke)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
        }

        val frame = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                NovaUiKit.dp(ctx, 185f)
            )
        }
        val placeholderBg = View(ctx).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val ivThumb = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        val tvBadge = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setTypeface(null, Typeface.BOLD)
            background = GradientDrawable().apply {
                setColor(Color.argb(150, 15, 23, 42))
                cornerRadius = NovaUiKit.dpF(ctx, 999f)
            }
            setPadding(NovaUiKit.dp(ctx, 8f), NovaUiKit.dp(ctx, 3f), NovaUiKit.dp(ctx, 8f), NovaUiKit.dp(ctx, 3f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.START
            ).apply {
                val m = NovaUiKit.dp(ctx, 8f)
                setMargins(m, m, m, m)
            }
        }
        val mockClock = TextView(ctx).apply {
            text = if (target == WallpaperTarget.LOCK) "09:41" else "ColorOS"
            setTextColor(Color.argb(215, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (target == WallpaperTarget.LOCK) 22f else 11f)
            setTypeface(null, Typeface.BOLD)
            setShadowLayer(6f, 0f, 2f, Color.argb(130, 0, 0, 0))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        frame.addView(placeholderBg)
        frame.addView(ivThumb)
        frame.addView(mockClock)
        frame.addView(tvBadge)

        val meta = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val p = NovaUiKit.dp(ctx, 10f)
            setPadding(p, p, p, p)
        }
        val tvTitle = TextView(ctx).apply {
            text = target.displayName
            setTextColor(NovaUiKit.color(ctx, R.color.text_primary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(null, Typeface.BOLD)
        }
        val tvDetail = TextView(ctx).apply {
            text = "点击配置"
            setTextColor(NovaUiKit.color(ctx, R.color.text_secondary))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 2
            setPadding(0, NovaUiKit.dp(ctx, 2f), 0, 0)
        }
        meta.addView(tvTitle)
        meta.addView(tvDetail)

        box.addView(frame)
        box.addView(meta)
        card.addView(box)

        card.setOnClickListener {
            val slot = WallpaperSlot.of(previewMode, target)
            showSlotActionDialog(slot)
        }

        return SlotPreviewHolder(card, ivThumb, placeholderBg, tvBadge, tvTitle, tvDetail)
    }

    private fun renderSlots() {
        val ctx = context ?: return
        renderSingleSlot(ctx, WallpaperSlot.of(previewMode, WallpaperTarget.HOME), homeSlotView)
        renderSingleSlot(ctx, WallpaperSlot.of(previewMode, WallpaperTarget.LOCK), lockSlotView)
    }

    private fun renderSingleSlot(ctx: Context, slot: WallpaperSlot, holder: SlotPreviewHolder) {
        val remoteCfg = NovaServiceBridge.readDualWallSlot(slot)
        val capturedCfg = engineState.capturedSlots[slot]
        val resolved = SlotResolver.resolve(remoteCfg, capturedCfg)

        val gradColors = if (slot.mode == ThemeMode.LIGHT) {
            intArrayOf(0xFF60A5FA.toInt(), 0xFFA5B4FC.toInt(), 0xFFFBCFE8.toInt())
        } else {
            intArrayOf(0xFF0F172A.toInt(), 0xFF1E1B4B.toInt(), 0xFF312E81.toInt())
        }
        holder.placeholderBg.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            gradColors
        )

        val previewFile: File? = when (resolved.type) {
            SlotType.STATIC_REMOTE -> NovaServiceBridge.localDualWallPreviewFile(ctx, slot)
            SlotType.STATIC_SYSTEM -> NovaRootBridge.capturedPreviewFile(ctx, slot)
            else -> null
        }

        val bmp = if (previewFile != null && previewFile.isFile && previewFile.length() > 0L) {
            runCatching {
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                BitmapFactory.decodeFile(previewFile.absolutePath, opts)
            }.getOrNull()
        } else {
            null
        }

        if (bmp != null) {
            holder.ivThumb.setImageBitmap(bmp)
            holder.ivThumb.visibility = View.VISIBLE
        } else {
            holder.ivThumb.setImageDrawable(null)
            holder.ivThumb.visibility = View.GONE
        }

        holder.tvTitle.text = "${slot.mode.displayName} · ${slot.target.displayName}"
        holder.tvBadge.text = when (resolved.type) {
            SlotType.STATIC_REMOTE -> "相册静态"
            SlotType.STATIC_SYSTEM -> "系统捕获"
            SlotType.LIVE -> "✦ 动态壁纸"
            SlotType.NONE -> "未配置"
        }
        holder.tvDetail.text = when (resolved.type) {
            SlotType.NONE -> "点击选择静态图 / 动态壁纸 / 原位捕获"
            SlotType.LIVE -> resolved.label.ifBlank { resolved.component.substringAfterLast('/') }
            SlotType.STATIC_REMOTE -> resolved.label.ifBlank { "已写入远程壁纸文件" }
            SlotType.STATIC_SYSTEM -> resolved.label.ifBlank { "已由 system_server 原位捕获" }
        }
    }

    private fun showSlotActionDialog(slot: WallpaperSlot) {
        val ctx = context ?: return
        val slotLabel = "${slot.mode.displayName} · ${slot.target.displayName}"
        val items = arrayOf(
            "从相册选择静态壁纸",
            "选择已安装的动态壁纸 / 灵感主题",
            "原位捕获当前系统壁纸到此槽位",
            "清空此槽位配置"
        )
        MaterialAlertDialogBuilder(ctx)
            .setTitle(slotLabel)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> {
                        pendingImageSlot = slot
                        imagePickerLauncher.launch("image/*")
                    }
                    1 -> {
                        val liveEntries = LiveWallpaperPickerDialog.queryInstalledLiveWallpapers(ctx)
                        LiveWallpaperPickerDialog.show(ctx, slotLabel, liveEntries) { picked ->
                            saveLiveWallpaper(slot, picked)
                        }
                    }
                    2 -> {
                        sendCommand(
                            DualWallPrefKeys.ACTION_CAPTURE_SLOT,
                            slot.key,
                            "已发送原位捕获指令 ($slotLabel)"
                        )
                    }
                    3 -> {
                        clearSlot(slot)
                    }
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun importStaticImage(slot: WallpaperSlot, uri: Uri) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                NovaServiceBridge.saveDualWallStaticImage(ctx, slot, uri)
            }
            res.onSuccess {
                NovaUiKit.toast(context, "已保存静态壁纸到 ${slot.mode.displayName}${slot.target.displayName}")
                renderSlots()
            }.onFailure { err ->
                NovaUiKit.toast(context, err.message ?: "保存壁纸失败")
            }
        }
    }

    private fun saveLiveWallpaper(slot: WallpaperSlot, entry: LiveWallpaperEntry) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                NovaServiceBridge.saveDualWallLiveWallpaper(ctx, slot, entry.componentName, entry.title)
            }
            res.onSuccess {
                NovaUiKit.toast(context, "已绑定动态壁纸：${entry.title}")
                renderSlots()
            }.onFailure { err ->
                NovaUiKit.toast(context, err.message ?: "绑定动态壁纸失败")
            }
        }
    }

    private fun clearSlot(slot: WallpaperSlot) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val res = withContext(Dispatchers.IO) {
                NovaServiceBridge.clearDualWallSlot(ctx, slot)
            }
            res.onSuccess {
                NovaUiKit.toast(context, "已清空槽位 ${slot.key}")
                renderSlots()
            }.onFailure { err ->
                NovaUiKit.toast(context, err.message ?: "清空失败")
            }
        }
    }

    private fun sendCommand(action: String, slotKey: String, okMsg: String) {
        val ok = NovaServiceBridge.sendDualWallCommand(action, slotKey)
        NovaUiKit.toast(context, if (ok) okMsg else "未连接到 LSPosed 服务，指令未发送")
    }

    private fun syncEngineAndCapturedPreviews(showToast: Boolean) {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val (state, syncedCount) = withContext(Dispatchers.IO) {
                val st = NovaRootBridge.readDualWallEngineState()
                val synced = if (st != null) NovaRootBridge.syncCapturedPreviews(ctx, st) else 0
                st to synced
            }
            if (state != null) {
                engineState = state
                val modeStr = if (state.activeDarkMode) "暗色" else "亮色"
                val readyStr = if (state.engineReady) "就绪" else "初始化中"
                tvEngineSummary.text =
                    "system_server 引擎：$readyStr · 当前：$modeStr · 钩子：${state.hooksInstalled.size} · " +
                        (state.lastSwitchReason.ifBlank { "等待切换事件" })
                renderSlots()
                if (showToast) {
                    NovaUiKit.toast(context, "已同步引擎状态（更新 $syncedCount 张原位捕获缩略图）")
                }
            } else {
                tvEngineSummary.text = "system_server 状态暂未同步（启用 system 作用域并授予 Root 权限后可读取）"
                if (showToast) {
                    NovaUiKit.toast(context, "未读取到 state.json，请确认已启用 system 作用域并授予 Root")
                }
            }
        }
    }
}
