package com.infynova.novaagent.ui.launcher

import android.content.Intent
import android.content.pm.ResolveInfo
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.agent.InstinctExecutionResult
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.ui.components.NovaAgentPill
import com.infynova.novaagent.ui.theme.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun NovaIntentCanvas(
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val router = remember { application.instinctRouter }
    val coroutineScope = rememberCoroutineScope()
    var executionResult by remember { mutableStateOf<InstinctExecutionResult?>(null) }
    val traces by ActionTraceRepository.traces.collectAsState()
    val isKillSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val privacyStats by LocalPrivacyFilter.stats.collectAsState()
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val haptics = rememberNovaHaptics()

    var currentTime by remember { mutableStateOf("00:00") }
    var isDrawerOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var appsList by remember { mutableStateOf<List<ResolveInfo>>(emptyList()) }
    LaunchedEffect(Unit) {
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            currentTime = sdf.format(Date())
            delay(1000)
        }
    }

    LaunchedEffect(Unit) {
        val intent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        appsList = context.packageManager.queryIntentActivities(intent, 0)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .pointerInput(Unit) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -30) {
                        haptics(HapticType.SUBTLE_TICK)
                        isDrawerOpen = true
                    } else if (dragAmount > 30) {
                        isDrawerOpen = false
                    }
                }
            }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    text = currentTime,
                    style = NovaTypography.displayLarge.copy(fontSize = 56.sp),
                    color = AlabasterInk
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = if (bharatStatus.enabled) {
                        "BHARAT MODE ACTIVE • ${privacyStats.totalPiiMasked} PII MASKED"
                    } else {
                        "LOCAL PRIVACY • ${privacyStats.totalPiiMasked} PII MASKED"
                    },
                    style = NovaTypography.labelMedium,
                    color = PrivacyEmerald
                )
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (bharatStatus.enabled) {
                    Card(
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(2.dp, AlabasterInk, RoundedCornerShape(16.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("BHARAT MODE", style = NovaTypography.titleLarge, color = ElectricCyan)
                            Text(
                                "TRACKER DNS FILTERING: ${if (bharatStatus.trackerFilteringActive) "ON" else "OFF"}",
                                style = NovaTypography.bodyLarge,
                                color = AlabasterInk
                            )
                            Text(
                                "DATA SAVER: ${if (bharatStatus.dataSaverEnabled) "ON" else "OFF"}",
                                style = NovaTypography.bodyLarge,
                                color = AlabasterInk
                            )
                            Text(
                                "ELDER-FRIENDLY SCALE: ${if (bharatStatus.elderFontScaleEnabled) "ON" else "OFF"}",
                                style = NovaTypography.bodyLarge,
                                color = AlabasterInk
                            )
                            Text(
                                "TRACKER REQUESTS BLOCKED: ${privacyStats.trackersBlocked}",
                                style = NovaTypography.bodyLarge,
                                color = AlabasterInk
                            )
                            Text(
                                "IPv4 DNS filtering only. IPv6, direct-IP, and encrypted DNS may bypass it.",
                                style = NovaTypography.bodyMedium,
                                color = AlabasterInk
                            )
                            bharatStatus.lastError?.let { statusMessage ->
                                Text(
                                    statusMessage,
                                    style = NovaTypography.bodyMedium,
                                    color = SensorAmber
                                )
                            }
                        }
                    }
                } else {
                    bharatStatus.lastError?.let { statusMessage ->
                        Text(
                            statusMessage,
                            style = NovaTypography.bodyMedium,
                            color = SensorAmber
                        )
                    }
                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "LIVE ACTION TRACE & PIPELINE",
                                style = NovaTypography.labelLarge,
                                color = ElectricCyan
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            val latestTrace = traces.firstOrNull()
                            val traceStatus = if (latestTrace != null) {
                                "[${latestTrace.actionType}] ${latestTrace.description}"
                            } else {
                                "READING_UI -> PII_MASKED -> EXECUTING (IDLE)"
                            }
                            Text(
                                text = traceStatus,
                                style = NovaTypography.labelMedium,
                                color = AlabasterInk
                            )
                        }
                    }

                    Card(
                        shape = RoundedCornerShape(20.dp),
                        colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "PRIVACY ACCOUNTING",
                                style = NovaTypography.labelLarge,
                                color = IndigoPulse
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "${privacyStats.trackersBlocked} TRACKERS BLOCKED • " +
                                    "${privacyStats.sensitiveBytesKeptLocal} SENSITIVE BYTES KEPT LOCAL",
                                style = NovaTypography.bodyMedium,
                                color = AlabasterInk
                            )
                        }
                    }
                }
            }

            NovaAgentPill(
                onQuerySubmitted = { query ->
                    coroutineScope.launch {
                        executionResult = router.executePrompt(query)
                    }
                },
                executionResult = executionResult,
                onConfirmAction = {
                    executionResult?.taskId?.let { taskId ->
                        coroutineScope.launch {
                            executionResult = router.confirmPendingAction(taskId, humanConfirmed = true)
                        }
                    }
                },
                onDeclineAction = {
                    executionResult?.taskId?.let { taskId ->
                        executionResult = router.declinePendingAction(taskId)
                    }
                }
            )
        }

        AnimatedVisibility(
            visible = isDrawerOpen,
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(ObsidianCanvas.copy(alpha = 0.95f))
                    .padding(20.dp)
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "APPLICATIONS",
                            style = NovaTypography.displayMedium,
                            color = AlabasterInk
                        )
                        TextButton(onClick = { isDrawerOpen = false }) {
                            Text("CLOSE", color = ElectricCyan, fontFamily = NovaMono)
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("Search installed apps...", color = SlateMuted) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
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

                    Spacer(modifier = Modifier.height(16.dp))

                    val filteredApps = remember(appsList, searchQuery) {
                        appsList.filter {
                            it.loadLabel(context.packageManager).toString()
                                .contains(searchQuery, ignoreCase = true)
                        }.sortedBy { it.loadLabel(context.packageManager).toString() }
                    }

                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(filteredApps) { resolveInfo ->
                            val appName = resolveInfo.loadLabel(context.packageManager).toString()
                            val packageName = resolveInfo.activityInfo.packageName
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = CarbonElevated),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp))
                                    .clickable {
                                        haptics(HapticType.ACTION_EXECUTE)
                                        runCatching {
                                            val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
                                            if (launchIntent != null) {
                                                context.startActivity(launchIntent)
                                                isDrawerOpen = false
                                            }
                                        }
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = appName,
                                        style = NovaTypography.bodyLarge,
                                        color = AlabasterInk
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
