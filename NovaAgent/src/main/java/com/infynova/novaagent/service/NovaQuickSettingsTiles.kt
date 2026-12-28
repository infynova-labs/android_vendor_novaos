package com.infynova.novaagent.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.View
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaHaptics

class NovaAgentTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val isKillSwitchActive = ActionTraceRepository.isKillSwitchActive.value
        if (isKillSwitchActive) {
            KillSwitchState.reset()
        } else {
            KillSwitchState.trigger()
        }
        NovaHaptics.trigger(View(this), HapticType.SUBTLE_TICK)
        updateTileState()
    }

    private fun updateTileState() {
        val isEnabled = !ActionTraceRepository.isKillSwitchActive.value
        qsTile?.let { tile ->
            tile.state = if (isEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = if (isEnabled) "NovaAgent" else "NovaAgent paused"
            tile.updateTile()
        }
    }
}

class PrivacyFirewallTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        updateTileState()
    }

    override fun onClick() {
        super.onClick()
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val isEnabled = !preferences.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
        check(preferences.edit().putBoolean(KEY_ENABLED, isEnabled).commit()) {
            "Unable to save privacy firewall state"
        }
        NovaHaptics.trigger(View(this), HapticType.SUBTLE_TICK)
        updateTileState()
    }

    private fun updateTileState() {
        val isEnabled = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
        qsTile?.let { tile ->
            tile.state = if (isEnabled) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
            tile.label = if (isEnabled) "Privacy Firewall" else "Privacy Firewall off"
            tile.updateTile()
        }
    }

    private companion object {
        const val PREFERENCES_NAME = "nova_quick_settings"
        const val KEY_ENABLED = "privacy_firewall_enabled"
        const val DEFAULT_ENABLED = true
    }
}
