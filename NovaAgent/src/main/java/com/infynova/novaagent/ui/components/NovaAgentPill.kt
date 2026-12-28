package com.infynova.novaagent.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.theme.*

@Composable
fun NovaAgentPill(
    onQuerySubmitted: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var isExpanded by remember { mutableStateOf(false) }
    var promptText by remember { mutableStateOf("") }
    val traces by ActionTraceRepository.traces.collectAsState()
    val isKillSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val haptics = rememberNovaHaptics()

    val infiniteTransition = rememberInfiniteTransition(label = "CyanPulse")
    val borderColorAnim by infiniteTransition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = keyframes {
                durationMillis = 1500
                0.4f at 0
                1.0f at 750
                0.4f at 1500
            }
        ),
        label = "BorderAlpha"
    )

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(16.dp),
        shape = RoundedCornerShape(28.dp),
        color = CarbonElevated,
        tonalElevation = 8.dp,
        shadowElevation = 12.dp
    ) {
        Column(
            modifier = Modifier
                .border(
                    width = 1.dp,
                    color = if (isKillSwitchActive) LockdownCrimson else ElectricCyan.copy(alpha = borderColorAnim),
                    shape = RoundedCornerShape(28.dp)
                )
                .padding(16.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.clickable {
                        haptics(HapticType.AGENT_INVOKE)
                        isExpanded = !isExpanded
                    }
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(RoundedCornerShape(50))
                            .background(if (isKillSwitchActive) LockdownCrimson else PrivacyEmerald)
                    ) {
                        if (!isKillSwitchActive) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .background(ElectricCyan)
                            )
                        }
                    }
                    Text(
                        text = if (isKillSwitchActive) "NovaAgent [KILLSWITCH ACTIVE]" else "NovaAgent • Ready",
                        style = NovaTypography.labelLarge,
                        color = if (isKillSwitchActive) LockdownCrimson else AlabasterInk
                    )
                }

                Button(
                    onClick = {
                        haptics(HapticType.KILL_SWITCH)
                        ActionTraceRepository.setKillSwitch(!isKillSwitchActive)
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isKillSwitchActive) PrivacyEmerald else LockdownCrimson
                    ),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text(
                        text = if (isKillSwitchActive) "RESUME" else "KILL SWITCH",
                        style = NovaTypography.labelMedium,
                        color = AlabasterInk
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    placeholder = { Text("Ask NovaAgent or control system...", color = SlateMuted) },
                    enabled = !isKillSwitchActive,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = HairlineStroke,
                        focusedTextColor = AlabasterInk,
                        unfocusedTextColor = AlabasterInk,
                        focusedContainerColor = GraphiteSurface,
                        unfocusedContainerColor = GraphiteSurface
                    ),
                    textStyle = NovaTypography.bodyMedium
                )

                Button(
                    onClick = {
                        if (promptText.isNotBlank()) {
                            haptics(HapticType.ACTION_EXECUTE)
                            onQuerySubmitted(promptText)
                            promptText = ""
                        }
                    },
                    enabled = !isKillSwitchActive && promptText.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.height(50.dp)
                ) {
                    Text("GO", color = ObsidianCanvas, fontFamily = NovaMono, fontSize = 14.sp)
                }
            }

            AnimatedVisibility(visible = isExpanded) {
                Column(modifier = Modifier.padding(top = 16.dp)) {
                    Text(
                        text = "LIVE ACTION TRACE & PERCEPTION LOG",
                        style = NovaTypography.labelMedium,
                        color = SlateMuted
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    
                    if (traces.isEmpty()) {
                        Text(
                            text = "No recent actions recorded.",
                            style = NovaTypography.bodyMedium,
                            color = SlateMuted,
                            modifier = Modifier.padding(vertical = 8.dp)
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .background(GraphiteSurface, RoundedCornerShape(12.dp))
                                .padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(traces) { trace ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "[${trace.actionType}] ${trace.description}",
                                        style = NovaTypography.labelMedium,
                                        color = if (trace.isBlocked) LockdownCrimson else AlabasterInk,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
