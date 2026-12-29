package io.github.quickflow.tiles

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

import io.github.quickflow.model.CaffeineMode

/**
 * Pillar 6 Tile 1: ColorOS 16 Quick Settings Caffeine Keep-Awake Tile.
 * Cycles: OFF -> 5m -> 15m -> 30m -> INFINITE -> OFF.
 */
class CaffeineTileService : TileService(), CaffeineController.Listener {

    override fun onStartListening() {
        super.onStartListening()
        CaffeineController.addListener(this)
    }

    override fun onStopListening() {
        CaffeineController.removeListener(this)
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        CaffeineController.cycle(applicationContext)
        syncTileUi(CaffeineController.currentMode, CaffeineController.currentRemainingText())
    }

    override fun onCaffeineStateChanged(mode: CaffeineMode, remainingText: String) {
        syncTileUi(mode, remainingText)
    }

    private fun syncTileUi(mode: CaffeineMode, remainingText: String) {
        val tile = qsTile ?: return
        tile.state = if (mode.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = if (mode.isActive) mode.label else "咖啡因常亮"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (mode.isActive) remainingText else "已关闭"
        }
        tile.updateTile()
    }
}
