package io.github.appvault.ui

import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import io.github.appvault.R
import io.github.appvault.model.AppSearchFilter
import io.github.appvault.model.AppVaultConfig
import io.github.appvault.model.PolicyResolver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * High-performance RecyclerView adapter displaying installed apps with 3 one-tap rule toggles.
 */
class AppRuleAdapter(
    private val packageManager: PackageManager,
    private val uiScope: CoroutineScope,
    private val onTogglePrivacy: (AppSearchFilter.AppListEntry) -> Unit,
    private val onToggleKeepAwake: (AppSearchFilter.AppListEntry) -> Unit,
    private val onToggleHighRefresh: (AppSearchFilter.AppListEntry) -> Unit,
    private val onOpenDetail: (AppSearchFilter.AppListEntry) -> Unit
) : ListAdapter<AppSearchFilter.AppListEntry, AppRuleAdapter.ViewHolder>(DiffCallback) {

    private val iconCache = LruCache<String, Drawable>(160)

    private var defaultTargetHz: Int = AppVaultConfig.DEFAULT_REFRESH_HZ
    private var global120HzAllApps: Boolean = false

    fun updatePolicyHints(config: AppVaultConfig) {
        val changed = defaultTargetHz != config.defaultTargetHz ||
            global120HzAllApps != config.global120HzAllApps
        defaultTargetHz = config.defaultTargetHz
        global120HzAllApps = config.global120HzAllApps
        if (changed) {
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_app_rule, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivAppIcon: ImageView = itemView.findViewById(R.id.ivAppIcon)
        private val tvAppLabel: TextView = itemView.findViewById(R.id.tvAppLabel)
        private val tvAppBadge: TextView = itemView.findViewById(R.id.tvAppBadge)
        private val tvPackageName: TextView = itemView.findViewById(R.id.tvPackageName)

        private val btnPrivacy: LinearLayout = itemView.findViewById(R.id.btnTogglePrivacy)
        private val ivPrivacy: ImageView = itemView.findViewById(R.id.ivTogglePrivacy)
        private val tvPrivacy: TextView = itemView.findViewById(R.id.tvTogglePrivacy)

        private val btnAwake: LinearLayout = itemView.findViewById(R.id.btnToggleAwake)
        private val ivAwake: ImageView = itemView.findViewById(R.id.ivToggleAwake)
        private val tvAwake: TextView = itemView.findViewById(R.id.tvToggleAwake)

        private val btnRefresh: LinearLayout = itemView.findViewById(R.id.btnToggleRefresh)
        private val ivRefresh: ImageView = itemView.findViewById(R.id.ivToggleRefresh)
        private val tvRefresh: TextView = itemView.findViewById(R.id.tvToggleRefresh)

        private var boundPackage: String? = null

        fun bind(entry: AppSearchFilter.AppListEntry) {
            boundPackage = entry.packageName
            tvAppLabel.text = entry.label
            tvPackageName.text = entry.packageName

            // Badge for uninstalled preset or system app
            when {
                !entry.isInstalled -> {
                    tvAppBadge.visibility = View.VISIBLE
                    tvAppBadge.setText(R.string.badge_preset_uninstalled)
                }
                entry.isSystemApp -> {
                    tvAppBadge.visibility = View.VISIBLE
                    tvAppBadge.setText(R.string.badge_system)
                }
                else -> {
                    tvAppBadge.visibility = View.GONE
                }
            }

            bindAppIcon(entry.packageName, entry.isInstalled)

            val rule = entry.rule
            styleToggle(
                container = btnPrivacy,
                icon = ivPrivacy,
                label = tvPrivacy,
                active = rule.recentsPrivacy,
                activeBgRes = R.color.toggle_privacy_bg,
                activeFgRes = R.color.toggle_privacy_fg
            )
            styleToggle(
                container = btnAwake,
                icon = ivAwake,
                label = tvAwake,
                active = rule.keepAwake,
                activeBgRes = R.color.toggle_awake_bg,
                activeFgRes = R.color.toggle_awake_fg
            )

            val effectiveGlobalHz = global120HzAllApps &&
                !rule.highRefreshRate &&
                !PolicyResolver.isGlobal120HzExcluded(entry.packageName)
            val hzDisplay = when {
                rule.highRefreshRate && rule.preferredHz > 0 -> "${rule.preferredHz}Hz"
                rule.highRefreshRate -> "${defaultTargetHz}Hz"
                effectiveGlobalHz -> "全局${defaultTargetHz}"
                else -> "${defaultTargetHz}Hz"
            }
            tvRefresh.text = hzDisplay
            styleToggle(
                container = btnRefresh,
                icon = ivRefresh,
                label = tvRefresh,
                active = rule.highRefreshRate || effectiveGlobalHz,
                activeBgRes = R.color.toggle_hz_bg,
                activeFgRes = R.color.toggle_hz_fg,
                subtle = !rule.highRefreshRate && effectiveGlobalHz
            )

            btnPrivacy.setOnClickListener { onTogglePrivacy(entry) }
            btnAwake.setOnClickListener { onToggleKeepAwake(entry) }
            btnRefresh.setOnClickListener { onToggleHighRefresh(entry) }
            itemView.setOnClickListener { onOpenDetail(entry) }
        }

        private fun bindAppIcon(packageName: String, isInstalled: Boolean) {
            if (!isInstalled) {
                ivAppIcon.setImageResource(R.mipmap.ic_launcher)
                ivAppIcon.alpha = 0.65f
                return
            }
            ivAppIcon.alpha = 1f
            val cached = iconCache.get(packageName)
            if (cached != null) {
                ivAppIcon.setImageDrawable(cached)
                return
            }
            ivAppIcon.setImageResource(android.R.drawable.sym_def_app_icon)
            uiScope.launch(Dispatchers.IO) {
                val loaded = runCatching {
                    packageManager.getApplicationIcon(packageName)
                }.getOrNull()
                if (loaded != null) {
                    iconCache.put(packageName, loaded)
                    withContext(Dispatchers.Main) {
                        if (boundPackage == packageName) {
                            ivAppIcon.setImageDrawable(loaded)
                        }
                    }
                }
            }
        }

        private fun styleToggle(
            container: LinearLayout,
            icon: ImageView,
            label: TextView,
            active: Boolean,
            activeBgRes: Int,
            activeFgRes: Int,
            subtle: Boolean = false
        ) {
            val ctx = container.context
            val bgColor = ContextCompat.getColor(
                ctx,
                if (active) activeBgRes else R.color.toggle_inactive_bg
            )
            val fgColor = ContextCompat.getColor(
                ctx,
                if (active) activeFgRes else R.color.toggle_inactive_fg
            )
            val bg = (container.background?.mutate() as? GradientDrawable)
            if (bg != null) {
                bg.setColor(bgColor)
                container.background = bg
            } else {
                container.setBackgroundColor(bgColor)
            }
            container.alpha = if (subtle) 0.72f else 1f
            label.setTextColor(fgColor)
            ImageViewCompat.setImageTintList(icon, ColorStateList.valueOf(fgColor))
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<AppSearchFilter.AppListEntry>() {
        override fun areItemsTheSame(
            oldItem: AppSearchFilter.AppListEntry,
            newItem: AppSearchFilter.AppListEntry
        ): Boolean = oldItem.packageName == newItem.packageName

        override fun areContentsTheSame(
            oldItem: AppSearchFilter.AppListEntry,
            newItem: AppSearchFilter.AppListEntry
        ): Boolean = oldItem == newItem
    }
}
