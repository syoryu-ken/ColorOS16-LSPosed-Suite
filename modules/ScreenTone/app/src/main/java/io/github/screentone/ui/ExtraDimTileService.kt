package io.github.screentone.ui

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.screentone.model.DisplayStateResolver
import io.github.screentone.model.EffectiveModeSource
import io.github.screentone.model.NightScheduleEvaluator
import java.util.Calendar

/**
 * Native Quick Settings Tile allowing 1-tap Extra Dim Pro & Warm Reading Filter toggling
 * directly from ColorOS 16 Control Center.
 */
class ExtraDimTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        syncTileUi()
    }

    override fun onTileAdded() {
        super.onTileAdded()
        syncTileUi()
    }

    override fun onClick() {
        super.onClick()
        val current = ServiceBridge.readConfig()
        val updated = current.copy(masterEnabled = !current.masterEnabled)
        ServiceBridge.saveConfig(this, updated, notifySystemUi = true)
        syncTileUi()
    }

    private fun syncTileUi() {
        val tile = qsTile ?: return
        val cfg = ServiceBridge.readConfig()
        val cal = Calendar.getInstance()
        val nowMin = NightScheduleEvaluator.toMinuteOfDay(
            cal.get(Calendar.HOUR_OF_DAY),
            cal.get(Calendar.MINUTE)
        )
        val resolved = DisplayStateResolver.resolve(cfg, nowMin, foregroundPackage = null)

        val isActive = cfg.masterEnabled || resolved.source == EffectiveModeSource.NIGHT_SCHEDULE
        tile.state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "极暗护眼"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                cfg.masterEnabled -> "${cfg.activePreset.titleZh} · 暗${cfg.dimIntensity}%"
                resolved.source == EffectiveModeSource.NIGHT_SCHEDULE ->
                    "夜间计划 · ${cfg.nightPreset.titleZh}"
                else -> "已关闭"
            }
        }
        tile.updateTile()
    }
}
