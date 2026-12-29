package com.infynova.novaagent.apps

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.memory.MemoryVaultStatus
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.privacy.TrackerVpnState
import com.infynova.novaagent.privacy.TrackerVpnStatusBus
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun NovaSettingsHubScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val scope = rememberCoroutineScope()
    val privacyStats by LocalPrivacyFilter.stats.collectAsState()
    val trackerStatus by TrackerVpnStatusBus.status.collectAsState()
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val memories by application.memoryVault.allMemories.collectAsState()
    val memoryStatus by application.memoryVault.status.collectAsState()
    val killSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var confirmWipe by remember { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        Text("NOVA SETTINGS", style = NovaTypography.headlineMedium, color = AlabasterInk)
        AppsInstinctCommandBar(onVoiceInput)
        status?.let {
            Text(it, style = NovaTypography.bodySmall, color = SensorAmber)
        }

        SettingsSectionCard(
            title = "NETWORK & CONNECTIVITY",
            description = "Device-owned network controls and connection status."
        ) {
            Text(
                "Bharat Mode: ${if (bharatStatus.enabled) "ON" else "OFF"}  ·  " +
                    "Tracker filter: ${trackerStatus.state.label()}",
                style = NovaTypography.bodySmall,
                color = SlateMuted
            )
            SettingsAction("OPEN INTERNET SETTINGS") {
                openSettings(context, Settings.Panel.ACTION_INTERNET_CONNECTIVITY) {
                    status = it
                }
            }
        }

        SettingsSectionCard(
            title = "DISPLAY & HAPTICS",
            description = "Android keeps brightness, sound, and vibration controls in system settings."
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsAction("DISPLAY", modifier = Modifier.weight(1f)) {
                    openSettings(context, Settings.ACTION_DISPLAY_SETTINGS) { status = it }
                }
                SettingsAction("SOUND & HAPTICS", modifier = Modifier.weight(1f)) {
                    openSettings(context, Settings.ACTION_SOUND_SETTINGS) { status = it }
                }
            }
        }

        SettingsSectionCard(
            title = "PRIVACY & TRACKER REPORT",
            description = "On-device privacy counters; network filtering is controlled by NovaOS."
        ) {
            Text(
                "PII MASKED  ·  ${privacyStats.totalPiiMasked}",
                style = NovaTypography.labelSmall,
                color = ElectricCyan
            )
            Text(
                "LOCAL PII BYTES SCRUBBED  ·  ${privacyStats.sensitiveBytesKeptLocal}  ·  " +
                    "TRACKER REQUESTS BLOCKED  ·  ${privacyStats.trackersBlocked}",
                style = NovaTypography.labelSmall,
                color = SlateMuted
            )
            Text(
                "LOCAL FIREWALL  ·  ${trackerStatus.state.label()}",
                style = NovaTypography.labelSmall,
                color = if (trackerStatus.state == TrackerVpnState.RUNNING) {
                    ElectricCyan
                } else {
                    SlateMuted
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsAction("TOGGLE FIREWALL", modifier = Modifier.weight(1f), enabled = !busy) {
                    scope.launch {
                        busy = true
                        try {
                            val result = application.bharatModeController.toggleTrackerFiltering()
                            status = result.message
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            status = "Firewall state was not changed: " +
                                (error.message ?: "Android rejected the request.")
                        } finally {
                            busy = false
                        }
                    }
                }
                SettingsAction("PRIVACY SETTINGS", modifier = Modifier.weight(1f)) {
                    openSettings(context, Settings.ACTION_PRIVACY_SETTINGS) { status = it }
                }
            }
        }

        SettingsSectionCard(
            title = "INSTINCT & MEMORY",
            description = "Local task state and encrypted, user-owned notes and captures."
        ) {
            Text(
                "MEMORY  ·  ${when (memoryStatus) {
                    MemoryVaultStatus.READY -> "${memories.size} items"
                    MemoryVaultStatus.LOADING -> "opening"
                    MemoryVaultStatus.ERROR -> "unavailable"
                }}",
                style = NovaTypography.labelSmall,
                color = if (memoryStatus == MemoryVaultStatus.ERROR) SensorAmber else SlateMuted
            )
            Text(
                "KILL SWITCH  ·  ${if (killSwitchActive) "ACTIVE" else "READY"}",
                style = NovaTypography.labelSmall,
                color = if (killSwitchActive) SensorAmber else ElectricCyan
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SettingsAction(
                    if (killSwitchActive) "RESUME INSTINCT" else "STOP ALL INSTINCT",
                    modifier = Modifier.weight(1f),
                    enabled = !busy
                ) {
                    if (killSwitchActive) {
                        KillSwitchController.reset()
                        status = "Instinct resumed by user."
                    } else {
                        KillSwitchController.abortAll()
                        status = "Instinct tasks stopped."
                    }
                }
                SettingsAction(
                    "WIPE MEMORY",
                    modifier = Modifier.weight(1f),
                    enabled = !busy && memoryStatus == MemoryVaultStatus.READY,
                    destructive = true
                ) {
                    confirmWipe = true
                }
            }
        }

        SettingsSectionCard(
            title = "ABOUT NOVAOS",
            description = "NovaOS · InfYNova Labs"
        ) {
            Text(
                "NovaOS 1.0-Alpha  ·  Android 17 / LineageOS 24 base",
                style = NovaTypography.bodySmall,
                color = AlabasterInk
            )
            Text(
                "Privacy-first tools run locally where supported. Android system settings remain the source of truth.",
                style = NovaTypography.bodySmall,
                color = SlateMuted
            )
            SettingsAction("ANDROID DEVICE INFORMATION") {
                openSettings(context, Settings.ACTION_DEVICE_INFO_SETTINGS) { status = it }
            }
        }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { if (!busy) confirmWipe = false },
            title = { Text("Wipe encrypted memory?") },
            text = {
                Text("This permanently removes all NovaOS notes and captures stored in the local vault.")
            },
            confirmButton = {
                TextButton(
                    enabled = !busy,
                    onClick = {
                        scope.launch {
                            busy = true
                            try {
                                application.memoryVault.wipeAllMemory()
                                status = "Encrypted memory wiped."
                                confirmWipe = false
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = "Memory was not wiped: " +
                                    (error.message ?: "encrypted store unavailable.")
                            } finally {
                                busy = false
                            }
                        }
                    }
                ) {
                    Text("WIPE", color = SensorAmber)
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !busy,
                    onClick = { confirmWipe = false }
                ) {
                    Text("CANCEL", color = ElectricCyan)
                }
            },
            containerColor = CarbonElevated,
            titleContentColor = AlabasterInk,
            textContentColor = SlateMuted
        )
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    description: String,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            Text(title, style = NovaTypography.labelMedium, color = ElectricCyan)
            Text(description, style = NovaTypography.bodySmall, color = SlateMuted)
            content()
        }
    }
}

@Composable
private fun SettingsAction(
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .border(1.dp, HairlineStroke, RoundedCornerShape(12.dp)),
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = CarbonElevated,
            contentColor = if (destructive) SensorAmber else AlabasterInk
        )
    ) {
        Text(label, style = NovaTypography.labelSmall)
    }
}

private fun TrackerVpnState.label(): String = when (this) {
    TrackerVpnState.RUNNING -> "FILTERING"
    TrackerVpnState.STARTING -> "STARTING"
    TrackerVpnState.ERROR -> "ERROR"
    TrackerVpnState.STOPPED -> "OFF"
}

private fun openSettings(
    context: Context,
    action: String,
    onMessage: (String) -> Unit
) {
    try {
        context.startActivity(Intent(action))
        onMessage("Opened Android settings.")
    } catch (error: ActivityNotFoundException) {
        onMessage("That Android settings page is unavailable.")
    } catch (error: SecurityException) {
        onMessage("Android did not allow opening that settings page.")
    }
}
