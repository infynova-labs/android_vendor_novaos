package com.infynova.novaagent.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.theme.*

@Composable
fun AboutNovaScreen(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val isKillSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val haptics = rememberNovaHaptics()

    Surface(
        modifier = modifier.fillMaxSize(),
        color = ObsidianCanvas
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier
                            .size(72.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(GraphiteSurface)
                            .border(1.dp, ElectricCyan, RoundedCornerShape(20.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Ω",
                            style = NovaTypography.displayLarge,
                            color = ElectricCyan
                        )
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "NovaOS 1.0-Alpha",
                        style = NovaTypography.displayMedium,
                        color = AlabasterInk
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Engineered by InfYNova • Privacy-First Agentic OS",
                        style = NovaTypography.labelLarge,
                        color = SlateMuted
                    )
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "PRIVACY SHIELD TELEMETRY",
                                style = NovaTypography.labelLarge,
                                color = ElectricCyan
                            )
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(if (isKillSwitchActive) LockdownCrimson else PrivacyEmerald)
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        TelemetryRow("Zero-Telemetry Status", "ro.statsd.enable=false (Enforced)")
                        TelemetryRow("Local PII Firewall", "Active (Zero Cloud Plaintext)")
                        TelemetryRow("Sensor Audit Badge", "Secure / Uncompromised")
                        TelemetryRow("Emergency Kill Switch", if (isKillSwitchActive) "ENGAGED" else "READY")
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = "HARDWARE & SYSTEM SPEC",
                            style = NovaTypography.labelLarge,
                            color = IndigoPulse
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        TelemetryRow("OS Base", "LineageOS 24 / Android 17")
                        TelemetryRow("Device Model", "InfYNova NovaPhone X1")
                        TelemetryRow("Kernel Version", "6.6.28-nova-perf")
                        TelemetryRow("Security Patch", "2026-03-05")
                        TelemetryRow("SELinux Status", "Enforcing")
                    }
                }
            }

            item {
                Card(
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                ) {
                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = "PRIVILEGED PERMISSIONS & ONBOARDING",
                            style = NovaTypography.labelLarge,
                            color = ElectricCyan
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        PermissionActionRow(
                            title = "Assistant Role (ROLE_ASSISTANT)",
                            actionLabel = "GRANT",
                            onClick = {
                                haptics(HapticType.PRIVACY_TOGGLE)
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        PermissionActionRow(
                            title = "Accessibility Perception Service",
                            actionLabel = "ENABLE",
                            onClick = {
                                haptics(HapticType.PRIVACY_TOGGLE)
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                                }
                            }
                        )

                        Spacer(modifier = Modifier.height(8.dp))

                        PermissionActionRow(
                            title = "Floating Overlay Permission",
                            actionLabel = "ALLOW",
                            onClick = {
                                haptics(HapticType.PRIVACY_TOGGLE)
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun TelemetryRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = label, style = NovaTypography.bodyMedium, color = SlateMuted)
        Text(text = value, style = NovaTypography.labelMedium, color = AlabasterInk)
    }
}

@Composable
fun PermissionActionRow(
    title: String,
    actionLabel: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(text = title, style = NovaTypography.bodyMedium, color = AlabasterInk)
        Surface(
            shape = RoundedCornerShape(50),
            color = GraphiteSurface,
            modifier = Modifier
                .border(1.dp, ElectricCyan, RoundedCornerShape(50))
                .clickable(onClick = onClick)
        ) {
            Text(
                text = actionLabel,
                style = NovaTypography.labelMedium,
                color = ElectricCyan,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
            )
        }
    }
}
