package io.github.colorosnova.ui

import android.app.WallpaperInfo
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.service.wallpaper.WallpaperService
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.colorosnova.R
import io.github.colorosnova.model.dualwall.ColorOsSettings

data class LiveWallpaperEntry(
    val componentName: String,
    val title: String,
    val packageName: String,
    val icon: Drawable?
)

object LiveWallpaperPickerDialog {

    fun queryInstalledLiveWallpapers(context: Context): List<LiveWallpaperEntry> {
        val pm = context.packageManager
        val intent = Intent(WallpaperService.SERVICE_INTERFACE)
        val services = pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        val entries = mutableListOf<LiveWallpaperEntry>()

        for (ri in services) {
            val si = ri.serviceInfo ?: continue
            if (si.name.contains(ColorOsSettings.IMAGE_WALLPAPER_CLASS)) continue
            val comp = "${si.packageName}/${si.name}"
            val wpInfo = runCatching { WallpaperInfo(context, ri) }.getOrNull()
            val rawLabel = runCatching {
                wpInfo?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
                    ?: ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            }.getOrNull() ?: si.name.substringAfterLast('.')

            val title = if (si.packageName == "com.oplus.wallpapers") {
                "$rawLabel (ColorOS)"
            } else {
                rawLabel
            }

            val icon = runCatching {
                wpInfo?.loadThumbnail(pm) ?: wpInfo?.loadIcon(pm) ?: ri.loadIcon(pm)
            }.getOrNull()

            entries.add(
                LiveWallpaperEntry(
                    componentName = comp,
                    title = title,
                    packageName = si.packageName,
                    icon = icon
                )
            )
        }

        return entries.sortedWith(
            compareByDescending<LiveWallpaperEntry> { it.packageName == "com.oplus.wallpapers" }
                .thenBy { it.title.lowercase() }
        )
    }

    fun show(
        context: Context,
        slotTitle: String,
        entries: List<LiveWallpaperEntry>,
        onSelected: (LiveWallpaperEntry) -> Unit
    ) {
        if (entries.isEmpty()) {
            MaterialAlertDialogBuilder(context)
                .setTitle("选择动态壁纸")
                .setMessage("未扫描到可用的动态壁纸服务。\n你也可以直接在系统「壁纸与个性化」中应用灵感主题或动态壁纸，开启「系统原位自动分离」即可自动捕获。")
                .setPositiveButton("知道了", null)
                .show()
            return
        }

        val adapter = object : ArrayAdapter<LiveWallpaperEntry>(context, 0, entries) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val view = convertView ?: LayoutInflater.from(context)
                    .inflate(R.layout.dialog_live_wallpaper_item, parent, false)
                val item = entries[position]
                val ivIcon = view.findViewById<ImageView>(R.id.ivLiveIcon)
                val tvTitle = view.findViewById<TextView>(R.id.tvLiveTitle)
                val tvComp = view.findViewById<TextView>(R.id.tvLiveComponent)
                if (item.icon != null) {
                    ivIcon.setImageDrawable(item.icon)
                } else {
                    ivIcon.setImageResource(R.drawable.ic_sparkles)
                }
                tvTitle.text = item.title
                tvComp.text = item.componentName
                return view
            }
        }

        MaterialAlertDialogBuilder(context)
            .setTitle("选择动态壁纸 · $slotTitle")
            .setAdapter(adapter) { _, which ->
                onSelected(entries[which])
            }
            .setNegativeButton("取消", null)
            .show()
    }
}
