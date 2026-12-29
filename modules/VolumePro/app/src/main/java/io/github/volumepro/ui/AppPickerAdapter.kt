package io.github.volumepro.ui

import android.graphics.drawable.Drawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.TextView
import io.github.volumepro.R
import java.util.Locale

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val icon: Drawable?,
    val alreadyConfigured: Boolean
)

/**
 * Searchable ListView adapter for selecting an installed app to configure a per-app volume rule.
 */
class AppPickerAdapter : BaseAdapter() {

    private val allItems = mutableListOf<InstalledAppInfo>()
    private val filteredItems = mutableListOf<InstalledAppInfo>()
    private var currentQuery: String = ""

    fun submitList(items: List<InstalledAppInfo>) {
        allItems.clear()
        allItems.addAll(items)
        applyFilter()
    }

    fun filter(query: String) {
        currentQuery = query.trim().lowercase(Locale.getDefault())
        applyFilter()
    }

    private fun applyFilter() {
        filteredItems.clear()
        if (currentQuery.isEmpty()) {
            filteredItems.addAll(allItems)
        } else {
            for (item in allItems) {
                if (item.label.lowercase(Locale.getDefault()).contains(currentQuery) ||
                    item.packageName.lowercase(Locale.getDefault()).contains(currentQuery)
                ) {
                    filteredItems.add(item)
                }
            }
        }
        notifyDataSetChanged()
    }

    override fun getCount(): Int = filteredItems.size

    override fun getItem(position: Int): InstalledAppInfo = filteredItems[position]

    override fun getItemId(position: Int): Long = filteredItems[position].packageName.hashCode().toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view: View
        val holder: ViewHolder
        if (convertView == null) {
            view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_app_picker, parent, false)
            holder = ViewHolder(
                ivIcon = view.findViewById(R.id.ivPickerAppIcon),
                tvName = view.findViewById(R.id.tvPickerAppName),
                tvPkg = view.findViewById(R.id.tvPickerPackageName),
                tvBadge = view.findViewById(R.id.tvPickerAlreadyBadge)
            )
            view.tag = holder
        } else {
            view = convertView
            holder = view.tag as ViewHolder
        }

        val item = filteredItems[position]
        if (item.icon != null) {
            holder.ivIcon.setImageDrawable(item.icon)
        } else {
            holder.ivIcon.setImageResource(R.drawable.ic_app_placeholder)
        }
        holder.tvName.text = item.label
        holder.tvPkg.text = item.packageName
        holder.tvBadge.visibility = if (item.alreadyConfigured) View.VISIBLE else View.GONE
        return view
    }

    private class ViewHolder(
        val ivIcon: ImageView,
        val tvName: TextView,
        val tvPkg: TextView,
        val tvBadge: TextView
    )
}
