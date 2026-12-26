package com.duduxia.aicalc

import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

class DashcamTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        if (DashcamRecordService.isRecording) {
            val stopIntent = Intent(this, DashcamRecordService::class.java).apply {
                action = DashcamRecordService.ACTION_STOP_AND_SAVE
            }
            startService(stopIntent)
            qsTile?.apply {
                state = Tile.STATE_INACTIVE
                subtitle = "已停存"
                updateTile()
            }
        } else {
            val startIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(MainActivity.EXTRA_SHORTCUT_CMD, MainActivity.CMD_START_DEFAULT)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pendingIntent = PendingIntent.getActivity(
                    this,
                    2001,
                    startIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pendingIntent)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(startIntent)
            }
        }
    }

    private fun updateTileState() {
        val tile = qsTile ?: return
        if (DashcamRecordService.isRecording) {
            tile.state = Tile.STATE_ACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "开始中"
            }
        } else {
            tile.state = Tile.STATE_INACTIVE
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                tile.subtitle = "开始"
            }
        }
        tile.updateTile()
    }
}
