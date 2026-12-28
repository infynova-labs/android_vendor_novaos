package com.infynova.novaagent.tiles

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.perception.ActionTraceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

class NovaAgentTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        qsTile?.apply {
            state = Tile.STATE_ACTIVE
            label = "NovaAgent"
            updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        val isKillSwitch = ActionTraceRepository.isKillSwitchActive.value
        ActionTraceRepository.setKillSwitch(!isKillSwitch)
        qsTile?.apply {
            state = if (!isKillSwitch) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            label = if (!isKillSwitch) "Agent [HALTED]" else "NovaAgent"
            updateTile()
        }
    }
}

class PrivacyFirewallTileService : TileService() {
    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var statusJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val controller = (application as NovaAgentApplication).bharatModeController
        statusJob?.cancel()
        statusJob = tileScope.launch {
            controller.status.collect { refreshTile() }
        }
    }

    override fun onStopListening() {
        statusJob?.cancel()
        statusJob = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val controller = (application as NovaAgentApplication).bharatModeController
            val result = controller.toggleTrackerFiltering()
            ActionTraceRepository.addTrace("FIREWALL", result.message)
            refreshTile()
        }
    }

    override fun onDestroy() {
        tileScope.cancel()
        super.onDestroy()
    }

    private fun refreshTile() {
        val isActive = (application as NovaAgentApplication)
            .bharatModeController.status.value.trackerFilteringActive
        qsTile?.apply {
            state = if (isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            label = if (isActive) "Privacy Firewall ON" else "Privacy Firewall OFF"
            updateTile()
        }
    }
}
