package io.github.quickflow.ui

import android.app.StatusBarManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.quickflow.R
import io.github.quickflow.model.CaffeineMode
import io.github.quickflow.model.QuickSnippet
import io.github.quickflow.tiles.CaffeineController
import io.github.quickflow.tiles.CaffeineTileService
import io.github.quickflow.tiles.PowerMenuActivity
import io.github.quickflow.tiles.PowerMenuTileService
import java.util.UUID

/**
 * Tab 4 (效率工具): Reusable Quick Snippets Toolbox + 1-tap Clipboard Clear +
 * ColorOS 16 Native Control Center Tiles (Caffeine & Advanced Power Menu) +
 * Hide Launcher Icon toggle.
 */
class ToolsFragment : Fragment(), CaffeineController.Listener {

    private var bindingUi = false

    private lateinit var snippetsContainer: LinearLayout
    private lateinit var tvSnippetsEmpty: TextView
    private lateinit var tvCaffeineStatus: TextView
    private lateinit var switchHideLauncherIcon: MaterialSwitch

    private var snippets: MutableList<QuickSnippet> = mutableListOf()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View = inflater.inflate(R.layout.fragment_tools, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        snippetsContainer = view.findViewById(R.id.snippetsContainer)
        tvSnippetsEmpty = view.findViewById(R.id.tvSnippetsEmpty)
        tvCaffeineStatus = view.findViewById(R.id.tvCaffeineStatus)
        switchHideLauncherIcon = view.findViewById(R.id.switchHideLauncherIcon)

        view.findViewById<View>(R.id.btnAddSnippet).setOnClickListener {
            showSnippetEditorDialog(existing = null)
        }

        view.findViewById<View>(R.id.btnClearClipboard).setOnClickListener {
            clearSystemClipboard()
        }

        view.findViewById<View>(R.id.btnCycleCaffeine).setOnClickListener {
            val mode = CaffeineController.cycle(requireContext())
            Toast.makeText(requireContext(), "咖啡因常亮：${mode.label}", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<View>(R.id.btnAddCaffeineTile).setOnClickListener {
            requestAddQuickSettingsTile(
                serviceClass = CaffeineTileService::class.java,
                label = getString(R.string.tile_caffeine_label),
                iconRes = R.drawable.ic_tile_caffeine
            )
        }

        view.findViewById<View>(R.id.btnLaunchPowerPanel).setOnClickListener {
            startActivity(Intent(requireContext(), PowerMenuActivity::class.java))
        }

        view.findViewById<View>(R.id.btnAddPowerTile).setOnClickListener {
            requestAddQuickSettingsTile(
                serviceClass = PowerMenuTileService::class.java,
                label = getString(R.string.tile_power_label),
                iconRes = R.drawable.ic_tile_power
            )
        }

        switchHideLauncherIcon.setOnCheckedChangeListener { _, checked ->
            if (!bindingUi) {
                setLauncherIconHidden(checked)
            }
        }

        reloadSnippets()
        refreshLauncherIconSwitch()
    }

    override fun onStart() {
        super.onStart()
        CaffeineController.addListener(this)
    }

    override fun onStop() {
        CaffeineController.removeListener(this)
        super.onStop()
    }

    override fun onCaffeineStateChanged(mode: CaffeineMode, remainingText: String) {
        if (!isAdded || !::tvCaffeineStatus.isInitialized) return
        val ctx = requireContext()
        if (mode.isActive) {
            tvCaffeineStatus.text = "${mode.label} · $remainingText"
            tvCaffeineStatus.setBackgroundResource(R.drawable.bg_pill_ok)
            tvCaffeineStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_ok_fg))
        } else {
            tvCaffeineStatus.text = "已关闭"
            tvCaffeineStatus.setBackgroundResource(R.drawable.bg_pill_warn)
            tvCaffeineStatus.setTextColor(ContextCompat.getColor(ctx, R.color.status_warn_fg))
        }
    }

    // --- Quick Snippets Toolbox ---

    private fun reloadSnippets() {
        snippets = ServiceBridge.loadSnippets(requireContext()).toMutableList()
        renderSnippets()
    }

    private fun renderSnippets() {
        snippetsContainer.removeAllViews()
        if (snippets.isEmpty()) {
            tvSnippetsEmpty.visibility = View.VISIBLE
            return
        }
        tvSnippetsEmpty.visibility = View.GONE
        val inflater = LayoutInflater.from(requireContext())
        for (item in snippets) {
            val row = inflater.inflate(R.layout.item_snippet, snippetsContainer, false)
            row.findViewById<TextView>(R.id.tvSnippetTitle).text = item.title
            row.findViewById<TextView>(R.id.tvSnippetCategory).text = item.category
            row.findViewById<TextView>(R.id.tvSnippetContent).text = item.content

            row.findViewById<View>(R.id.snippetTextArea).setOnClickListener {
                showSnippetEditorDialog(existing = item)
            }

            row.findViewById<View>(R.id.btnCopySnippet).setOnClickListener {
                val cm = requireContext().getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText(item.title, item.content))
                Toast.makeText(requireContext(), "已复制：${item.title}", Toast.LENGTH_SHORT).show()
            }

            row.findViewById<View>(R.id.btnDeleteSnippet).setOnClickListener {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle("删除短语")
                    .setMessage("确定要删除「${item.title}」吗？")
                    .setNegativeButton(R.string.action_cancel, null)
                    .setPositiveButton("删除") { _, _ ->
                        snippets.removeAll { it.id == item.id }
                        ServiceBridge.saveSnippets(requireContext(), snippets)
                        renderSnippets()
                    }
                    .show()
            }

            snippetsContainer.addView(row)
        }
    }

    private fun showSnippetEditorDialog(existing: QuickSnippet?) {
        val ctx = requireContext()
        val layout = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }

        val etTitle = EditText(ctx).apply {
            hint = "标题（如：公司地址 / 常用邮箱）"
            setText(existing?.title ?: "")
            setSingleLine(true)
        }
        val etCategory = EditText(ctx).apply {
            hint = "分类标签（如：个人 / 回复 / 命令）"
            setText(existing?.category ?: "常用")
            setSingleLine(true)
        }
        val etContent = EditText(ctx).apply {
            hint = "短语内容（支持多行）"
            setText(existing?.content ?: "")
            minLines = 3
            maxLines = 7
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }

        layout.addView(etTitle)
        layout.addView(etCategory)
        layout.addView(etContent)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(if (existing == null) "新增快捷短语" else "编辑快捷短语")
            .setView(layout)
            .setNegativeButton(R.string.action_cancel, null)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val title = etTitle.text.toString().trim()
                val category = etCategory.text.toString().trim().ifBlank { "常用" }
                val content = etContent.text.toString()
                if (content.isBlank()) {
                    Toast.makeText(ctx, "短语内容不能为空", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val finalTitle = title.ifBlank { content.trim().take(16) }
                if (existing == null) {
                    snippets.add(
                        0,
                        QuickSnippet(
                            id = UUID.randomUUID().toString(),
                            title = finalTitle,
                            content = content,
                            category = category,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                } else {
                    val idx = snippets.indexOfFirst { it.id == existing.id }
                    if (idx >= 0) {
                        snippets[idx] = existing.copy(
                            title = finalTitle,
                            content = content,
                            category = category,
                            updatedAt = System.currentTimeMillis()
                        )
                    }
                }
                ServiceBridge.saveSnippets(ctx, snippets)
                renderSnippets()
                Toast.makeText(ctx, "短语已保存", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun clearSystemClipboard() {
        val ctx = requireContext()
        val cm = ctx.getSystemService(ClipboardManager::class.java) ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                cm.clearPrimaryClip()
            } else {
                cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
            Toast.makeText(ctx, "系统剪贴板已清空", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, "清空剪贴板失败：${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    // --- Native Quick Settings Tile Pinning (Android 13+ / ColorOS 16) ---

    private fun requestAddQuickSettingsTile(serviceClass: Class<*>, label: String, iconRes: Int) {
        val ctx = requireContext()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sbm = ctx.getSystemService(StatusBarManager::class.java)
            if (sbm != null) {
                runCatching {
                    sbm.requestAddTileService(
                        ComponentName(ctx, serviceClass),
                        label,
                        Icon.createWithResource(ctx, iconRes),
                        ctx.mainExecutor
                    ) { resultCode ->
                        val msg = when (resultCode) {
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED -> "「$label」已添加到控制中心！"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> "「$label」已在控制中心中"
                            StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED -> "已取消添加，您也可下拉控制中心手动编辑磁贴"
                            else -> "请在控制中心右上角「编辑磁贴」中拖入「$label」"
                        }
                        if (isAdded) {
                            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
                        }
                    }
                    return
                }
            }
        }
        Toast.makeText(ctx, "请下拉控制中心 → 编辑磁贴，找到「$label」并拖入面板", Toast.LENGTH_LONG).show()
    }

    // --- Hide Desktop Launcher Icon ---

    private fun launcherAliasComponent(): ComponentName =
        ComponentName(requireContext().packageName, "${requireContext().packageName}.MainActivityLauncher")

    private fun isLauncherIconHidden(): Boolean {
        val state = requireContext().packageManager.getComponentEnabledSetting(launcherAliasComponent())
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    private fun refreshLauncherIconSwitch() {
        bindingUi = true
        try {
            switchHideLauncherIcon.isChecked = isLauncherIconHidden()
        } finally {
            bindingUi = false
        }
    }

    private fun setLauncherIconHidden(hide: Boolean) {
        val ctx = requireContext()
        val newState = if (hide) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        }
        runCatching {
            ctx.packageManager.setComponentEnabledSetting(
                launcherAliasComponent(),
                newState,
                PackageManager.DONT_KILL_APP
            )
            val msg = if (hide) {
                "桌面图标已隐藏，可从 LSPosed 管理器中打开设置"
            } else {
                "桌面图标已恢复显示"
            }
            Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(ctx, "切换图标状态失败：${it.message}", Toast.LENGTH_SHORT).show()
            refreshLauncherIconSwitch()
        }
    }
}
