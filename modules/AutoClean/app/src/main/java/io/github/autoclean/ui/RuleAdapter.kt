package io.github.autoclean.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import io.github.autoclean.R
import io.github.autoclean.model.CustomFilterRule
import io.github.autoclean.model.FilterAction
import io.github.autoclean.model.MatchMode

class RuleAdapter(
    private val resolveAppLabel: (String) -> String,
    private val onToggle: (CustomFilterRule, Boolean) -> Unit,
    private val onEdit: (CustomFilterRule) -> Unit,
    private val onDelete: (CustomFilterRule) -> Unit
) : RecyclerView.Adapter<RuleAdapter.RuleViewHolder>() {

    private val items = ArrayList<CustomFilterRule>()

    fun submitList(rules: List<CustomFilterRule>) {
        items.clear()
        items.addAll(rules)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RuleViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_rule, parent, false)
        return RuleViewHolder(view)
    }

    override fun onBindViewHolder(holder: RuleViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class RuleViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvRuleName: TextView = itemView.findViewById(R.id.tvRuleName)
        private val switchRuleEnabled: MaterialSwitch = itemView.findViewById(R.id.switchRuleEnabled)
        private val tvRuleActionBadge: TextView = itemView.findViewById(R.id.tvRuleActionBadge)
        private val tvRuleModeBadge: TextView = itemView.findViewById(R.id.tvRuleModeBadge)
        private val tvRulePkg: TextView = itemView.findViewById(R.id.tvRulePkg)
        private val tvRulePattern: TextView = itemView.findViewById(R.id.tvRulePattern)
        private val btnDeleteRule: MaterialButton = itemView.findViewById(R.id.btnDeleteRule)

        fun bind(rule: CustomFilterRule) {
            val ctx = itemView.context
            tvRuleName.text = rule.name
            tvRulePattern.text = rule.pattern

            // Action badge styling
            tvRuleActionBadge.text = rule.action.displayLabel
            val (actionBg, actionFg) = when (rule.action) {
                FilterAction.DROP -> R.color.status_drop_bg to R.color.status_drop_fg
                FilterAction.MUTE -> R.color.status_mute_bg to R.color.status_mute_fg
            }
            tvRuleActionBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, actionBg))
            tvRuleActionBadge.setTextColor(ContextCompat.getColor(ctx, actionFg))

            // Mode badge styling
            tvRuleModeBadge.text = rule.matchMode.displayLabel
            val (modeBg, modeFg) = when (rule.matchMode) {
                MatchMode.KEYWORD -> R.color.status_info_bg to R.color.status_info_fg
                MatchMode.REGEX -> R.color.brand_primary_container to R.color.brand_on_primary_container
            }
            tvRuleModeBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, modeBg))
            tvRuleModeBadge.setTextColor(ContextCompat.getColor(ctx, modeFg))

            // Package scope text
            tvRulePkg.text = if (rule.packageFilter.isBlank()) {
                "范围：全部应用"
            } else {
                val filter = rule.packageFilter.trim()
                val label = if (!filter.contains(',') && !filter.contains('*') && !filter.contains(' ')) {
                    val appName = resolveAppLabel(filter)
                    if (appName != filter) "$appName ($filter)" else filter
                } else {
                    filter
                }
                "范围：$label"
            }

            itemView.alpha = if (rule.enabled) 1.0f else 0.62f

            switchRuleEnabled.setOnCheckedChangeListener(null)
            switchRuleEnabled.isChecked = rule.enabled
            switchRuleEnabled.setOnCheckedChangeListener { _, isChecked ->
                onToggle(rule, isChecked)
            }

            itemView.setOnClickListener { onEdit(rule) }
            btnDeleteRule.setOnClickListener { onDelete(rule) }
        }
    }
}
