package com.infynova.novaagent.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.GraphiteSurface
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.LockdownCrimson
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.PrivacyEmerald
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.rememberNovaHaptics

@Composable
fun AboutNovaScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val traces by ActionTraceRepository.traces.collectAsState()
    val isKillSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val auditEvent by LocalPrivacyFilter.auditEvents.collectAsState()
    val haptics = rememberNovaHaptics()
    val latestTrace = traces.firstOrNull()
    val shieldColor = if (isKillSwitchActive) LockdownCrimson else PrivacyEmerald

    Surface(
        modifier = modifier.fillMaxSize(),
        color = ObsidianCanvas
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 28.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            IdentityHeader()

            SectionCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "PRIVACY SHIELD",
                            style = NovaTypography.labelLarge,
                            color = ElectricCyan
                        )
                        Text(
                            text = if (isKillSwitchActive) "LOCKDOWN ENGAGED" else "ON-DEVICE MONITORING",
                            style = NovaTypography.labelMedium,
                            color = if (isKillSwitchActive) LockdownCrimson else PrivacyEmerald
                        )
                    }
                    StatusIndicator(color = shieldColor)
                }

                Spacer(modifier = Modifier.height(18.dp))
                TelemetryLine(
                    label = "PII sanitizer",
                    value = auditEvent?.redactionSummary ?: "Ready · local processing"
                )
                TelemetryLine(
                    label = "Action trace",
                    value = latestTrace?.let { "${it.actionType} · ${it.description}" }
                        ?: "Waiting for activity"
                )
                TelemetryLine(
                    label = "Recorded events",
                    value = traces.size.toString().padStart(2, '0')
                )

                if (auditEvent != null) {
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "LATEST SANITIZED INPUT",
                        style = NovaTypography.labelSmall,
                        color = SlateMuted
                    )
                    Text(
                        text = auditEvent?.maskedText?.ifBlank { "Empty input" }?.take(180)
                            ?: "Empty input",
                        style = NovaTypography.bodySmall,
                        color = AlabasterInk,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 6.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(ObsidianCanvas.copy(alpha = 0.82f))
                            .padding(12.dp)
                    )
                }
            }

            SectionCard {
                Text(
                    text = "SYSTEM ACCESS",
                    style = NovaTypography.labelLarge,
                    color = SensorAmber
                )
                Text(
                    text = "Set up only the capabilities you want NovaAgent to use.",
                    style = NovaTypography.bodyMedium,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 6.dp, bottom = 14.dp)
                )

                PermissionSetupPill(
                    title = "Assistant role",
                    detail = "Choose NovaAgent as your assistant",
                    onClick = {
                        haptics(HapticType.PRIVACY_TOGGLE)
                        context.openSettings(Settings.ACTION_VOICE_INPUT_SETTINGS)
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                PermissionSetupPill(
                    title = "Accessibility",
                    detail = "Enable on-device screen perception",
                    onClick = {
                        haptics(HapticType.PRIVACY_TOGGLE)
                        context.openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                PermissionSetupPill(
                    title = "Display over other apps",
                    detail = "Allow the floating command pill",
                    onClick = {
                        haptics(HapticType.PRIVACY_TOGGLE)
                        context.startActivity(
                            Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    }
                )
            }

            Text(
                text = "Privacy decisions stay visible. Setup actions open Android system settings.",
                style = NovaTypography.labelMedium,
                color = SlateMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp)
            )
        }
    }
}

@Composable
private fun IdentityHeader() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 14.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            StatusIndicator(ElectricCyan)
            Text(
                text = "INFYNOVA  /  PRIVATE COMPUTING",
                style = NovaTypography.labelMedium,
                color = ElectricCyan
            )
        }
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "About NovaOS\n1.0-Alpha",
            style = NovaTypography.displayLarge,
            color = AlabasterInk
        )
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "Engineered by InfYNova",
            style = NovaTypography.titleMedium,
            color = SlateMuted
        )
        Spacer(modifier = Modifier.height(22.dp))
        Text(
            text = "Calm by design. Private by default.",
            style = NovaTypography.bodyLarge,
            color = AlabasterInk
        )
    }
}

@Composable
private fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(CarbonElevated.copy(alpha = 0.94f))
            .border(1.dp, HairlineStroke, shape)
            .padding(20.dp),
        content = content
    )
}

@Composable
private fun TelemetryLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = label,
            style = NovaTypography.bodyMedium,
            color = SlateMuted,
            modifier = Modifier.weight(0.9f)
        )
        Text(
            text = value,
            style = NovaTypography.labelMedium,
            color = AlabasterInk,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1.1f)
        )
    }
}

@Composable
private fun PermissionSetupPill(
    title: String,
    detail: String,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            ElectricCyan.copy(alpha = 0.58f)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = GraphiteSurface.copy(alpha = 0.72f),
            contentColor = AlabasterInk
        ),
        contentPadding = PaddingValues(
            horizontal = 14.dp,
            vertical = 12.dp
        )
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = NovaTypography.labelLarge, color = AlabasterInk)
                Text(detail, style = NovaTypography.bodySmall, color = SlateMuted)
            }
            Text("OPEN", style = NovaTypography.labelSmall, color = ElectricCyan)
        }
    }
}

@Composable
private fun StatusIndicator(color: Color) {
    Spacer(
        modifier = Modifier
            .size(9.dp)
            .clip(CircleShape)
            .background(color)
    )
}

private fun Context.openSettings(action: String) {
    startActivity(Intent(action))
}
