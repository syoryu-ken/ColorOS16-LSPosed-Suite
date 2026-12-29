package io.github.snapboost.ui

import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import com.google.android.material.textfield.TextInputEditText
import io.github.snapboost.R
import io.github.snapboost.bridge.ServiceBridge
import io.github.snapboost.model.ShareSheetFilterLogic
import io.github.snapboost.model.SnapBoostConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class ShareManagerActivity : AppCompatActivity() {

    private enum class FilterTab { ALL, BLACKLISTED, PINNED }

    private data class ShareAppEntry(
        val packageName: String,
        val label: String,
        val icon: Drawable?
    )

    private data class ShareAppUiRow(
        val packageName: String,
        val label: String,
        val icon: Drawable?,
        val isBlacklisted: Boolean,
        val pinOrder: Int // 1-based when pinned, 0 otherwise
    )

    private lateinit var rootContent: View
    private lateinit var toolbar: MaterialToolbar
    private lateinit var etSearch: TextInputEditText
    private lateinit var chipGroupFilter: ChipGroup
    private lateinit var chipAll: Chip
    private lateinit var chipBlacklisted: Chip
    private lateinit var chipPinned: Chip
    private lateinit var progressLoading: LinearProgressIndicator
    private lateinit var rvApps: RecyclerView
    private lateinit var tvEmpty: TextView

    private lateinit var adapter: ShareAppAdapter

    private var allShareApps: List<ShareAppEntry> = emptyList()
    private var latestConfig: SnapBoostConfig = ServiceBridge.snapshot.value.config
    private var currentFilter: FilterTab = FilterTab.ALL
    private var searchQuery: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_share_manager)

        bindViews()
        setupToolbarAndFilters()
        observeConfig()
        loadShareableApps()
    }

    private fun bindViews() {
        rootContent = findViewById(android.R.id.content)
        toolbar = findViewById(R.id.toolbar)
        etSearch = findViewById(R.id.etSearch)
        chipGroupFilter = findViewById(R.id.chipGroupFilter)
        chipAll = findViewById(R.id.chipAll)
        chipBlacklisted = findViewById(R.id.chipBlacklisted)
        chipPinned = findViewById(R.id.chipPinned)
        progressLoading = findViewById(R.id.progressLoading)
        rvApps = findViewById(R.id.rvApps)
        tvEmpty = findViewById(R.id.tvEmpty)

        adapter = ShareAppAdapter(
            onTogglePin = { pkg -> togglePinned(pkg) },
            onToggleBlacklist = { pkg, blocked -> setBlacklisted(pkg, blocked) }
        )
        rvApps.layoutManager = LinearLayoutManager(this)
        rvApps.adapter = adapter
    }

    private fun setupToolbarAndFilters() {
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_test_share -> {
                    launchTestShareSheet()
                    true
                }
                R.id.action_clear_rules -> {
                    confirmClearRules()
                    true
                }
                else -> false
            }
        }

        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                searchQuery = s?.toString().orEmpty().trim()
                applyFilterAndRender()
            }
        })

        chipGroupFilter.setOnCheckedStateChangeListener { _, checkedIds ->
            currentFilter = when (checkedIds.firstOrNull()) {
                R.id.chipBlacklisted -> FilterTab.BLACKLISTED
                R.id.chipPinned -> FilterTab.PINNED
                else -> FilterTab.ALL
            }
            applyFilterAndRender()
        }
    }

    private fun observeConfig() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                ServiceBridge.snapshot.collect { snap ->
                    latestConfig = snap.config
                    applyFilterAndRender()
                }
            }
        }
    }

    private fun loadShareableApps() {
        progressLoading.visibility = View.VISIBLE
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                discoverShareablePackages()
            }
            allShareApps = loaded
            progressLoading.visibility = View.GONE
            applyFilterAndRender()
        }
    }

    private fun discoverShareablePackages(): List<ShareAppEntry> {
        val pm = packageManager
        val discovered = LinkedHashMap<String, ShareAppEntry>()

        val probeIntents = listOf(
            Intent(Intent.ACTION_SEND).apply { type = "*/*" },
            Intent(Intent.ACTION_SEND).apply { type = "image/*" },
            Intent(Intent.ACTION_SEND).apply { type = "text/plain" },
            Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "*/*" },
            Intent(Intent.ACTION_SEND_MULTIPLE).apply { type = "image/*" }
        )

        for (intent in probeIntents) {
            val resolved = queryIntentActivitiesCompat(pm, intent)
            for (ri in resolved) {
                val pkg = ri.activityInfo?.packageName ?: continue
                if (ShareSheetFilterLogic.isProtectedPackage(pkg)) continue
                if (discovered.containsKey(pkg)) continue

                val appInfo = ri.activityInfo?.applicationInfo
                val label = runCatching {
                    appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                        ?: ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                        ?: pkg
                }.getOrDefault(pkg)
                val icon = runCatching {
                    appInfo?.loadIcon(pm) ?: ri.loadIcon(pm)
                }.getOrNull()

                discovered[pkg] = ShareAppEntry(
                    packageName = pkg,
                    label = label,
                    icon = icon
                )
            }
        }

        // Preserve visibility of any previously saved blacklist/pinned rules even if package is absent now.
        val configuredPackages = latestConfig.shareBlacklist + latestConfig.sharePinned
        for (pkg in configuredPackages) {
            if (ShareSheetFilterLogic.isProtectedPackage(pkg)) continue
            if (discovered.containsKey(pkg)) continue

            val appInfo = runCatching { getApplicationInfoCompat(pm, pkg) }.getOrNull()
            val label = runCatching {
                appInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            }.getOrNull() ?: pkg
            val icon = runCatching { appInfo?.loadIcon(pm) }.getOrNull()
            discovered[pkg] = ShareAppEntry(packageName = pkg, label = label, icon = icon)
        }

        return discovered.values.sortedBy { it.label.lowercase(Locale.getDefault()) }
    }

    @Suppress("DEPRECATION")
    private fun queryIntentActivitiesCompat(pm: PackageManager, intent: Intent) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }

    @Suppress("DEPRECATION")
    private fun getApplicationInfoCompat(pm: PackageManager, pkg: String) =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
        } else {
            pm.getApplicationInfo(pkg, 0)
        }

    private fun applyFilterAndRender() {
        val blacklist = latestConfig.shareBlacklist
        val pinOrderMap = HashMap<String, Int>(latestConfig.sharePinned.size)
        latestConfig.sharePinned.forEachIndexed { idx, pkg ->
            if (!pinOrderMap.containsKey(pkg)) {
                pinOrderMap[pkg] = idx + 1
            }
        }

        val allRows = allShareApps.map { entry ->
            val pinRank = pinOrderMap[entry.packageName] ?: 0
            val blocked = pinRank == 0 && entry.packageName in blacklist
            ShareAppUiRow(
                packageName = entry.packageName,
                label = entry.label,
                icon = entry.icon,
                isBlacklisted = blocked,
                pinOrder = pinRank
            )
        }.sortedWith(
            compareBy<ShareAppUiRow>(
                { if (it.pinOrder > 0) 0 else if (it.isBlacklisted) 1 else 2 },
                { if (it.pinOrder > 0) it.pinOrder else Int.MAX_VALUE },
                { it.label.lowercase(Locale.getDefault()) }
            )
        )

        val blockedTotal = allRows.count { it.isBlacklisted }
        val pinnedTotal = allRows.count { it.pinOrder > 0 }
        chipAll.text = "${getString(R.string.filter_all)} (${allRows.size})"
        chipBlacklisted.text = "${getString(R.string.filter_blacklisted)} ($blockedTotal)"
        chipPinned.text = "${getString(R.string.filter_pinned)} ($pinnedTotal)"

        val q = searchQuery.lowercase(Locale.getDefault())
        val visibleRows = allRows.filter { row ->
            val matchesTab = when (currentFilter) {
                FilterTab.ALL -> true
                FilterTab.BLACKLISTED -> row.isBlacklisted
                FilterTab.PINNED -> row.pinOrder > 0
            }
            val matchesQuery = q.isEmpty() ||
                row.label.lowercase(Locale.getDefault()).contains(q) ||
                row.packageName.lowercase(Locale.getDefault()).contains(q)
            matchesTab && matchesQuery
        }

        adapter.submitList(visibleRows)
        tvEmpty.visibility = if (visibleRows.isEmpty() && progressLoading.visibility != View.VISIBLE) {
            View.VISIBLE
        } else {
            View.GONE
        }
    }

    private fun togglePinned(packageName: String) {
        if (ShareSheetFilterLogic.isProtectedPackage(packageName)) return
        ServiceBridge.updateConfig { cfg ->
            val nextPinned = cfg.sharePinned.toMutableList()
            val nextBlacklist = cfg.shareBlacklist.toMutableSet()
            if (packageName in nextPinned) {
                nextPinned.remove(packageName)
            } else {
                nextPinned.add(packageName)
                nextBlacklist.remove(packageName)
            }
            cfg.copy(sharePinned = nextPinned, shareBlacklist = nextBlacklist)
        }
    }

    private fun setBlacklisted(packageName: String, blocked: Boolean) {
        if (ShareSheetFilterLogic.isProtectedPackage(packageName)) return
        ServiceBridge.updateConfig { cfg ->
            val nextBlacklist = cfg.shareBlacklist.toMutableSet()
            val nextPinned = cfg.sharePinned.toMutableList()
            if (blocked) {
                nextBlacklist.add(packageName)
                nextPinned.remove(packageName)
            } else {
                nextBlacklist.remove(packageName)
            }
            cfg.copy(shareBlacklist = nextBlacklist, sharePinned = nextPinned)
        }
    }

    private fun confirmClearRules() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.clear_rules_confirm_title)
            .setMessage(R.string.clear_rules_confirm_msg)
            .setPositiveButton(R.string.confirm) { _, _ ->
                ServiceBridge.updateConfig { cfg ->
                    cfg.copy(shareBlacklist = emptySet(), sharePinned = emptyList())
                }
                Snackbar.make(rootContent, "已清空所有分享过滤与置顶规则", Snackbar.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun launchTestShareSheet() {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, getString(R.string.test_share_payload))
        }
        val chooser = Intent.createChooser(sendIntent, getString(R.string.test_share_chooser_title))
        runCatching { startActivity(chooser) }
            .onFailure { err ->
                Snackbar.make(rootContent, "无法打开分享面板：${err.message}", Snackbar.LENGTH_SHORT).show()
            }
    }

    private inner class ShareAppAdapter(
        private val onTogglePin: (String) -> Unit,
        private val onToggleBlacklist: (String, Boolean) -> Unit
    ) : RecyclerView.Adapter<ShareAppAdapter.ViewHolder>() {

        private var items: List<ShareAppUiRow> = emptyList()

        fun submitList(newItems: List<ShareAppUiRow>) {
            items = newItems
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_share_app, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            holder.bind(items[position])
        }

        override fun getItemCount(): Int = items.size

        inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
            private val ivIcon: ImageView = itemView.findViewById(R.id.ivAppIcon)
            private val tvLabel: TextView = itemView.findViewById(R.id.tvAppLabel)
            private val tvBadge: TextView = itemView.findViewById(R.id.tvStatusBadge)
            private val tvPkg: TextView = itemView.findViewById(R.id.tvPackageName)
            private val btnPin: ImageButton = itemView.findViewById(R.id.btnPin)
            private val switchBlacklist: MaterialSwitch = itemView.findViewById(R.id.switchBlacklist)

            fun bind(row: ShareAppUiRow) {
                tvLabel.text = row.label
                tvPkg.text = row.packageName
                if (row.icon != null) {
                    ivIcon.setImageDrawable(row.icon)
                } else {
                    ivIcon.setImageResource(R.drawable.ic_share_filter)
                }

                when {
                    row.pinOrder > 0 -> {
                        tvBadge.visibility = View.VISIBLE
                        tvBadge.text = "置顶 #${row.pinOrder}"
                        tvBadge.setTextColor(colorOf(R.color.badge_pin_fg))
                        tvBadge.backgroundTintList = ColorStateList.valueOf(colorOf(R.color.badge_pin_bg))
                    }
                    row.isBlacklisted -> {
                        tvBadge.visibility = View.VISIBLE
                        tvBadge.text = getString(R.string.badge_blacklisted)
                        tvBadge.setTextColor(colorOf(R.color.badge_block_fg))
                        tvBadge.backgroundTintList = ColorStateList.valueOf(colorOf(R.color.badge_block_bg))
                    }
                    else -> {
                        tvBadge.visibility = View.GONE
                    }
                }

                val isPinned = row.pinOrder > 0
                btnPin.setImageResource(if (isPinned) R.drawable.ic_pin_filled else R.drawable.ic_pin)
                btnPin.imageTintList = ColorStateList.valueOf(
                    colorOf(if (isPinned) R.color.brand_primary else R.color.text_secondary)
                )
                btnPin.setOnClickListener { onTogglePin(row.packageName) }

                switchBlacklist.setOnCheckedChangeListener(null)
                switchBlacklist.isChecked = row.isBlacklisted
                switchBlacklist.setOnCheckedChangeListener { _, isChecked ->
                    onToggleBlacklist(row.packageName, isChecked)
                }
            }
        }
    }

    private fun colorOf(@ColorRes resId: Int): Int = ContextCompat.getColor(this, resId)
}
