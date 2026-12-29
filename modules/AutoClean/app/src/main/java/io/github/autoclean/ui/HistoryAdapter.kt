package io.github.autoclean.ui

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import io.github.autoclean.R
import io.github.autoclean.model.NotificationHistoryRecord
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class HistoryAdapter(
    private val resolveAppLabel: (String) -> String,
    private val onInspect: (NotificationHistoryRecord) -> Unit,
    private val onCopy: (NotificationHistoryRecord) -> Unit,
    private val onCreateRule: (NotificationHistoryRecord) -> Unit
) : RecyclerView.Adapter<HistoryAdapter.HistoryViewHolder>() {

    private val items = ArrayList<NotificationHistoryRecord>()
    private val timeFormatter = SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())

    fun submitList(records: List<NotificationHistoryRecord>) {
        items.clear()
        items.addAll(records)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): HistoryViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_history, parent, false)
        return HistoryViewHolder(view)
    }

    override fun onBindViewHolder(holder: HistoryViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class HistoryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvHistoryAppName: TextView = itemView.findViewById(R.id.tvHistoryAppName)
        private val tvHistoryTime: TextView = itemView.findViewById(R.id.tvHistoryTime)
        private val tvHistoryActionBadge: TextView = itemView.findViewById(R.id.tvHistoryActionBadge)
        private val tvHistoryMeta: TextView = itemView.findViewById(R.id.tvHistoryMeta)
        private val tvHistoryTitle: TextView = itemView.findViewById(R.id.tvHistoryTitle)
        private val tvHistoryText: TextView = itemView.findViewById(R.id.tvHistoryText)
        private val tvHistoryReason: TextView = itemView.findViewById(R.id.tvHistoryReason)
        private val btnHistoryCopy: MaterialButton = itemView.findViewById(R.id.btnHistoryCopy)
        private val btnHistoryCreateRule: MaterialButton = itemView.findViewById(R.id.btnHistoryCreateRule)

        fun bind(record: NotificationHistoryRecord) {
            val ctx = itemView.context
            tvHistoryAppName.text = resolveAppLabel(record.packageName)
            tvHistoryTime.text = if (record.timestamp > 0L) {
                synchronized(timeFormatter) { timeFormatter.format(Date(record.timestamp)) }
            } else {
                "--:--:--"
            }

            val (badgeText, bgRes, fgRes) = when (record.action) {
                NotificationHistoryRecord.ACTION_DROP ->
                    Triple("已拦截", R.color.status_drop_bg, R.color.status_drop_fg)
                NotificationHistoryRecord.ACTION_MUTE ->
                    Triple("已静默", R.color.status_mute_bg, R.color.status_mute_fg)
                else ->
                    Triple("已放行", R.color.status_ok_bg, R.color.status_ok_fg)
            }
            tvHistoryActionBadge.text = badgeText
            tvHistoryActionBadge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, bgRes))
            tvHistoryActionBadge.setTextColor(ContextCompat.getColor(ctx, fgRes))

            tvHistoryMeta.text = if (record.channelId.isNotBlank()) {
                "${record.packageName} · channel: ${record.channelId}"
            } else {
                record.packageName
            }

            if (record.title.isNotBlank()) {
                tvHistoryTitle.visibility = View.VISIBLE
                tvHistoryTitle.text = record.title
            } else {
                tvHistoryTitle.visibility = View.GONE
            }

            if (record.text.isNotBlank()) {
                tvHistoryText.visibility = View.VISIBLE
                tvHistoryText.text = record.text
            } else {
                tvHistoryText.visibility = View.GONE
            }

            if (record.reason.isNotBlank()) {
                tvHistoryReason.visibility = View.VISIBLE
                tvHistoryReason.text = "命中：${record.reason}"
            } else {
                tvHistoryReason.visibility = View.GONE
            }

            itemView.setOnClickListener { onInspect(record) }
            btnHistoryCopy.setOnClickListener { onCopy(record) }
            btnHistoryCreateRule.setOnClickListener { onCreateRule(record) }
        }
    }
}
