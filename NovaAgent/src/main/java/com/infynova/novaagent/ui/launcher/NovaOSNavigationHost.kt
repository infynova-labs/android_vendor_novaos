package com.infynova.novaagent.ui.launcher

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.apps.NovaBrowserScreen
import com.infynova.novaagent.apps.NovaClockScreen
import com.infynova.novaagent.apps.NovaNotesScreen
import com.infynova.novaagent.apps.NovaSettingsHubScreen
import com.infynova.novaagent.apps.NovaVaultFilesScreen
import com.infynova.novaagent.camera.NovaDocumentScanner
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.dialer.NovaSmartCallMonitor
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.perception.RealVoiceAndOcrEngine
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.power.NovaContextAndPowerScreen
import com.infynova.novaagent.power.NovaContextProfile
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.systemui.NovaControlCenter
import com.infynova.novaagent.systemui.NovaIslandAndLockscreen
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.LockdownCrimson
import com.infynova.novaagent.ui.theme.NovaOSTheme
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.PrivacyEmerald
import com.infynova.novaagent.ui.theme.rememberNovaHaptics

private enum class NovaHomeDestination(val label: String) {
    HOME("HOME"),
    CAPTURE("CAPTURE"),
    RECEIPTS("RECEIPTS"),
    ABOUT("ABOUT"),
    ISLAND("ISLAND"),
    CONTROL("CONTROL"),
    CALLS("CALLS"),
    SCAN("SCAN"),
    NOTES("NOTES"),
    CLOCK("CLOCK"),
    FILES("FILES"),
    BROWSER("BROWSER"),
    SETTINGS("SETTINGS"),
    POWER("POWER")
}

@Composable
fun NovaOSNavigationHost(
    onVoiceInput: VoiceInputHandler,
    voiceAndOcrEngine: RealVoiceAndOcrEngine,
    modifier: Modifier = Modifier,
    refreshGeneration: Int = 0,
    openCallMonitor: Boolean = false,
    initialDialNumber: String = ""
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val profileState by application.contextAndPowerEngine.profileState.collectAsState()
    val instinctTaskState by InstinctStateBus.taskState.collectAsState()
    val killSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val haptics = rememberNovaHaptics()
    var destination by remember(openCallMonitor) {
        mutableStateOf(
            if (openCallMonitor) NovaHomeDestination.CALLS else NovaHomeDestination.HOME
        )
    }

    androidx.compose.runtime.LaunchedEffect(openCallMonitor) {
        if (openCallMonitor) destination = NovaHomeDestination.CALLS
    }

    BackHandler(enabled = destination != NovaHomeDestination.HOME) {
        destination = NovaHomeDestination.HOME
    }

    val commuteMode = profileState.profile == NovaContextProfile.COMMUTE_DRIVING
    NovaOSTheme(highContrast = bharatStatus.enabled || commuteMode) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(ObsidianCanvas)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ObsidianCanvas)
                    .padding(start = 18.dp, end = 18.dp, top = 7.dp, bottom = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    if (destination == NovaHomeDestination.HOME) "NOVAOS  /  HOME"
                    else "NOVAOS  /  ${destination.label}",
                    style = NovaTypography.labelSmall,
                    color = ElectricCyan
                )
                Text(
                    "INSTINCT ${if (killSwitchActive) "HALTED" else instinctTaskState.name}",
                    style = NovaTypography.labelSmall,
                    color = if (killSwitchActive) LockdownCrimson else PrivacyEmerald
                )
                Text(
                    if (killSwitchActive) "RESUME" else "KILL",
                    style = NovaTypography.labelSmall,
                    color = if (killSwitchActive) PrivacyEmerald else LockdownCrimson,
                    modifier = Modifier
                        .border(1.dp, HairlineStroke, RoundedCornerShape(12.dp))
                        .clickable {
                            haptics(HapticType.KILL_SWITCH)
                            if (killSwitchActive) KillSwitchController.reset()
                            else KillSwitchController.abortAll()
                        }
                        .padding(horizontal = 11.dp, vertical = 7.dp)
                )
            }

            when (destination) {
                NovaHomeDestination.HOME -> NovaHomeCanvas(
                    onVoiceInput = onVoiceInput,
                    refreshGeneration = refreshGeneration,
                    modifier = Modifier.weight(1f),
                    onOpenCaptureSpace = { destination = NovaHomeDestination.CAPTURE },
                    onOpenReceipts = { destination = NovaHomeDestination.RECEIPTS },
                    onOpenAbout = { destination = NovaHomeDestination.ABOUT },
                    commuteMode = commuteMode
                )
                NovaHomeDestination.CAPTURE -> CaptureSpaceScreen(
                    onVoiceInput = onVoiceInput,
                    voiceAndOcrEngine = voiceAndOcrEngine,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.RECEIPTS -> ReceiptsAndMemoryScreen(
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.ABOUT -> AboutNovaScreen(
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.ISLAND -> NovaIslandAndLockscreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.CONTROL -> NovaControlCenter(
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.CALLS -> NovaSmartCallMonitor(
                    initialDialNumber = initialDialNumber,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.SCAN -> NovaDocumentScanner(
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.NOTES -> NovaNotesScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.CLOCK -> NovaClockScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.FILES -> NovaVaultFilesScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.BROWSER -> NovaBrowserScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.SETTINGS -> NovaSettingsHubScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
                NovaHomeDestination.POWER -> NovaContextAndPowerScreen(
                    onVoiceInput = onVoiceInput,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(CarbonElevated.copy(alpha = 0.96f))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                NovaHomeDestination.entries.forEach { item ->
                    val selected = destination == item
                    Text(
                        text = item.label,
                        style = NovaTypography.labelSmall,
                        color = if (selected) ElectricCyan else AlabasterInk,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .border(
                                width = 1.5.dp,
                                color = if (selected) ElectricCyan else HairlineStroke,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .clickable {
                                haptics(HapticType.SUBTLE_TICK)
                                destination = item
                            }
                            .padding(horizontal = 6.dp, vertical = 11.dp)
                    )
                }
            }
        }
    }
}
