/*
 * Copyright (C) 2026 AlphaGPS contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package com.saschl.cameragps.ftp.service

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.RequiresApi
import com.saschl.cameragps.R
import com.saschl.cameragps.ftp.state.FtpRuntimeSnapshot
import com.saschl.cameragps.ftp.state.FtpRuntimeState
import com.saschl.cameragps.ftp.state.FtpServerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@RequiresApi(Build.VERSION_CODES.N)
class FtpTileService : TileService() {

    private var scope: CoroutineScope? = null
    private var collectJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        updateTile(FtpRuntimeState.current())
        val activeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        scope = activeScope
        collectJob = activeScope.launch {
            FtpRuntimeState.state.collectLatest { snapshot ->
                updateTile(snapshot)
            }
        }
    }

    override fun onStopListening() {
        collectJob?.cancel()
        collectJob = null
        scope?.cancel()
        scope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        FtpReceiverService.toggle(applicationContext)
    }

    private fun updateTile(snapshot: FtpRuntimeSnapshot) {
        val tile = qsTile ?: return
        tile.label = getString(R.string.ftp_tile_label)

        when (snapshot.status) {
            FtpServerStatus.RUNNING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val ip = snapshot.connectionInfo?.ipAddress
                    val port = snapshot.connectionInfo?.port
                    tile.subtitle = if (ip != null && port != null) "$ip:$port" else null
                }
            }

            FtpServerStatus.STARTING -> {
                tile.state = Tile.STATE_ACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.ftp_tile_starting)
                }
            }

            FtpServerStatus.ERROR -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.ftp_tile_error)
                }
            }

            FtpServerStatus.STOPPED -> {
                tile.state = Tile.STATE_INACTIVE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = getString(R.string.ftp_tile_stopped)
                }
            }
        }

        tile.updateTile()
    }
}
