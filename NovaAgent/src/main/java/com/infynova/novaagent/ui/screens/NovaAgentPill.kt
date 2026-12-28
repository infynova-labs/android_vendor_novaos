package com.infynova.novaagent.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.GraphiteSurface
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.LockdownCrimson
import com.infynova.novaagent.ui.theme.NovaMono
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.PrivacyEmerald
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.rememberNovaHaptics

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
    val pulse by rememberInfiniteTransition(label = "cyanBorderPulse").animateFloat(
        initialValue = 0.45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_200),
            repeatMode = RepeatMode.Reverse
        ),
        label = "borderAlpha"
    )
    val shape = RoundedCornerShape(28.dp)
    val borderColor = if (isKillSwitchActive) {
        LockdownCrimson
    } else {
        ElectricCyan.copy(alpha = 0.48f + pulse * 0.52f)
    }

    fun submitPrompt() {
        val query = promptText.trim()
        if (query.isNotEmpty() && !isKillSwitchActive) {
            haptics(HapticType.ACTION_EXECUTE)
            onQuerySubmitted(query)
            promptText = ""
        }
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        shape = shape,
        color = CarbonElevated.copy(alpha = 0.96f),
        shadowElevation = 18.dp,
        tonalElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .border(width = 1.dp, color = borderColor, shape = shape)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { isExpanded = !isExpanded }
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Spacer(
                        modifier = Modifier
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(if (isKillSwitchActive) LockdownCrimson else PrivacyEmerald)
                    )
                    Column {
                        Text(
                            text = if (isKillSwitchActive) "NOVA // LOCKDOWN" else "NOVA // READY",
                            style = NovaTypography.labelLarge,
                            color = if (isKillSwitchActive) LockdownCrimson else AlabasterInk
                        )
                        Text(
                            text = "LIVE ACTION TRACE",
                            style = NovaTypography.labelSmall,
                            color = SlateMuted
                        )
                    }
                }

                Spacer(modifier = Modifier.size(10.dp))
                Button(
                    onClick = {
                        haptics(HapticType.KILL_SWITCH)
                        ActionTraceRepository.setKillSwitch(!isKillSwitchActive)
                    },
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isKillSwitchActive) PrivacyEmerald else LockdownCrimson,
                        contentColor = Color.White
                    ),
                    modifier = Modifier.heightIn(min = 40.dp)
                ) {
                    Text(
                        text = if (isKillSwitchActive) "RESUME" else "KILL",
                        style = NovaTypography.labelLarge
                    )
                }
            }

            val latestTrace = traces.firstOrNull()
            Text(
                text = latestTrace?.let { "[${it.actionType}] ${it.description}" }
                    ?: "LOCAL TRACE // AWAITING ACTIVITY",
                style = NovaTypography.labelMedium,
                color = latestTrace?.let {
                    if (it.isBlocked) LockdownCrimson else ElectricCyan
                } ?: SlateMuted,
                maxLines = 1,
                modifier = Modifier.padding(top = 8.dp, bottom = 10.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = promptText,
                    onValueChange = { promptText = it },
                    modifier = Modifier.weight(1f),
                    enabled = !isKillSwitchActive,
                    singleLine = true,
                    placeholder = {
                        Text("Ask Nova", color = SlateMuted, style = NovaTypography.bodyMedium)
                    },
                    shape = RoundedCornerShape(20.dp),
                    textStyle = NovaTypography.bodyMedium.copy(color = AlabasterInk),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitPrompt() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = HairlineStroke,
                        disabledBorderColor = HairlineStroke,
                        focusedTextColor = AlabasterInk,
                        unfocusedTextColor = AlabasterInk,
                        disabledTextColor = SlateMuted,
                        focusedContainerColor = GraphiteSurface,
                        unfocusedContainerColor = GraphiteSurface,
                        disabledContainerColor = GraphiteSurface
                    )
                )
                Button(
                    onClick = { submitPrompt() },
                    enabled = promptText.isNotBlank() && !isKillSwitchActive,
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = ElectricCyan,
                        contentColor = ObsidianCanvas,
                        disabledContainerColor = HairlineStroke,
                        disabledContentColor = SlateMuted
                    ),
                    modifier = Modifier.heightIn(min = 52.dp)
                ) {
                    Text("GO", style = NovaTypography.labelLarge, fontFamily = NovaMono)
                }
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f)
                ) + fadeIn(animationSpec = tween(160)),
                exit = shrinkVertically(
                    animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f)
                ) + fadeOut(animationSpec = tween(100))
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(ObsidianCanvas.copy(alpha = 0.82f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "ACTION TRACE  /  ${traces.size.toString().padStart(2, '0')} EVENTS",
                        style = NovaTypography.labelMedium,
                        color = SlateMuted
                    )
                    if (traces.isEmpty()) {
                        Text(
                            text = "No actions recorded.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = SlateMuted
                        )
                    } else {
                        traces.take(4).forEach { trace ->
                            Text(
                                text = "[${trace.actionType}] ${trace.description}",
                                style = NovaTypography.labelMedium,
                                color = if (trace.isBlocked) LockdownCrimson else AlabasterInk,
                                maxLines = 2
                            )
                        }
                    }
                }
            }
        }
    }
}
