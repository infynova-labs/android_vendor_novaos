package com.infynova.novaagent.ui.launcher

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ResolveInfo
import android.app.NotificationManager
import android.os.BatteryManager
import android.provider.Settings
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.agent.NotificationReplyAction
import com.infynova.novaagent.agent.SensitiveSurfaceGuard
import com.infynova.novaagent.agent.InstinctExecutionResult
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.triage.NotificationCategory
import com.infynova.novaagent.triage.TriagedNotification
import com.infynova.novaagent.triage.NotificationTriageRepository
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.PrivacyEmerald
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun NovaHomeCanvas(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier,
    refreshGeneration: Int = 0,
    onOpenCaptureSpace: () -> Unit = {},
    onOpenReceipts: () -> Unit = {},
    onOpenAbout: () -> Unit = {},
    commuteMode: Boolean = false
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val router = application.instinctRouter
    val coroutineScope = rememberCoroutineScope()
    val taskState by InstinctStateBus.taskState.collectAsState()
    val receipts by InstinctStateBus.receipts.collectAsState()
    val partialTranscript by InstinctStateBus.partialTranscript.collectAsState()
    val audioRmsDb by InstinctStateBus.audioRmsDb.collectAsState()
    val privacyStats by LocalPrivacyFilter.stats.collectAsState()
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val notifications by NotificationTriageRepository.notifications.collectAsState()
    val isKillSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val haptics = rememberNovaHaptics()
    var command by remember { mutableStateOf("") }
    var speechLanguageTag by remember {
        mutableStateOf(if (Locale.getDefault().language == "hi") "hi-IN" else "en-IN")
    }
    var executionResult by remember { mutableStateOf<InstinctExecutionResult?>(null) }
    var currentTime by remember { mutableStateOf(Date()) }
    var batteryPercent by remember { mutableStateOf<Int?>(null) }
    var drawerOpen by remember { mutableStateOf(false) }
    var appSearch by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<ResolveInfo>>(emptyList()) }
    var drawerError by remember { mutableStateOf<String?>(null) }
    var briefError by remember { mutableStateOf<String?>(null) }
    var notificationReplyStatus by remember { mutableStateOf<String?>(null) }
    var showCommuteReplyDialog by remember { mutableStateOf(false) }
    var commuteReplyStatus by remember { mutableStateOf<String?>(null) }
    val notificationAccessGranted = remember(refreshGeneration) {
        context.getSystemService(NotificationManager::class.java)
            ?.isNotificationListenerAccessGranted(
                ComponentName(context, com.infynova.novaagent.triage.NovaNotificationTriage::class.java)
            ) == true
    }

    LaunchedEffect(Unit) {
        while (true) {
            currentTime = Date()
            delay(1_000)
        }
    }
    DisposableEffect(context) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: android.content.Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                batteryPercent = if (level >= 0 && scale > 0) {
                    (level * 100 / scale).coerceIn(0, 100)
                } else {
                    null
                }
            }
        }
        @Suppress("DEPRECATION")
        context.registerReceiver(receiver, filter)
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(drawerOpen) {
        if (drawerOpen && installedApps.isEmpty()) {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            installedApps = context.packageManager.queryIntentActivities(launcherIntent, 0)
                .sortedBy { it.loadLabel(context.packageManager).toString().lowercase(Locale.ROOT) }
        }
    }

    val memories by application.memoryVault.allMemories.collectAsState()
    val activeReminders = remember(memories) {
        memories
            .filter { it.kind == MemoryKind.VOICE_REMINDER }
            .sortedByDescending(MemoryItem::createdAt)
            .take(3)
    }
    val needsAction = notifications.count { it.category == NotificationCategory.NEEDS_ACTION }
    val people = notifications.count { it.category == NotificationCategory.PEOPLE }
    val latestReceipt = receipts.lastOrNull()
    val showSafetyGate = taskState == InstinctTaskState.PAUSED
    val pendingConfirmation = executionResult?.takeIf { it.requiresConfirmation }

    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    fun submitCommand(value: String) {
        if (value.isBlank() || isKillSwitchActive) return
        haptics(HapticType.ACTION_EXECUTE)
        coroutineScope.launch {
            executionResult = router.executePrompt(value)
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .pointerInput(drawerOpen) {
                detectVerticalDragGestures { _, dragAmount ->
                    if (dragAmount < -28f) {
                        haptics(HapticType.SUBTLE_TICK)
                        drawerOpen = true
                    } else if (dragAmount > 28f) {
                        drawerOpen = false
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 22.dp, end = 22.dp, top = 18.dp, bottom = 8.dp)
            ) {
                Text(
                    text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(currentTime),
                    style = NovaTypography.displayLarge.copy(
                        fontSize = if (commuteMode) 68.sp else 58.sp,
                        lineHeight = if (commuteMode) 72.sp else 62.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = AlabasterInk
                )
                if (commuteMode) {
                    Text(
                        "COMMUTE MODE  ·  VOICE FIRST",
                        style = NovaTypography.labelMedium,
                        color = ElectricCyan
                    )
                }
                Text(
                    text = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
                        .format(currentTime)
                        .uppercase(Locale.ROOT),
                    style = NovaTypography.labelMedium,
                    color = SlateMuted
                )
                Spacer(Modifier.height(9.dp))
                Text(
                    text = "PRIVACY_GUARD: ON • ${privacyStats.totalPiiMasked} PII MASKED • " +
                        "${privacyStats.trackersBlocked} TRACKERS BLOCKED",
                    style = NovaTypography.labelSmall.copy(fontSize = 10.sp),
                    color = PrivacyEmerald,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            CommandBar(
                command = command,
                onCommandChange = { command = it },
                taskState = taskState,
                partialTranscript = partialTranscript,
                audioRmsDb = audioRmsDb,
                speechLanguageTag = speechLanguageTag,
                enabled = !isKillSwitchActive,
                onSpeechLanguageChange = { speechLanguageTag = it },
                onSubmit = {
                    val submitted = command
                    command = ""
                    submitCommand(submitted)
                },
                onMic = {
                    haptics(HapticType.SUBTLE_TICK)
                    onVoiceInput(speechLanguageTag) { recognized ->
                        command = recognized
                        submitCommand(recognized)
                    }
                },
                commuteMode = commuteMode,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp)
            )

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (commuteMode) {
                    item(key = "commute-assist") {
                        CommuteAssistCard(
                            replyStatus = commuteReplyStatus,
                            onVoiceCommand = {
                                haptics(HapticType.SUBTLE_TICK)
                                onVoiceInput(speechLanguageTag) { recognized ->
                                    command = recognized
                                    submitCommand(recognized)
                                }
                            },
                            onPrepareReply = { showCommuteReplyDialog = true }
                        )
                    }
                }
                if (showSafetyGate) {
                    item(key = "safety-gate") {
                        SafetyGateCard(
                            result = pendingConfirmation,
                            killSwitchActive = isKillSwitchActive,
                            onConfirm = {
                                val taskId = pendingConfirmation?.taskId ?: return@SafetyGateCard
                                haptics(HapticType.ACTION_EXECUTE)
                                coroutineScope.launch {
                                    executionResult = router.confirmPendingAction(
                                        taskId,
                                        humanConfirmed = true
                                    )
                                }
                            },
                            onCancel = {
                                val result = executionResult
                                if (result?.requiresConfirmation == true && result.taskId != null) {
                                    executionResult = router.declinePendingAction(result.taskId)
                                } else if (!isKillSwitchActive) {
                                    executionResult = null
                                    InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
                                }
                            }
                        )
                    }
                }

                item(key = "todays-brief") {
                    TodaysBriefCard(
                        needsAction = needsAction,
                        people = people,
                        reminders = activeReminders,
                        batteryPercent = batteryPercent,
                        notificationPreview = notifications
                            .filter {
                                it.category == NotificationCategory.NEEDS_ACTION ||
                                    it.category == NotificationCategory.PEOPLE
                            }
                            .take(2),
                        notificationSummary = buildNotificationSummary(
                            notifications = notifications,
                            needsAction = needsAction,
                            people = people
                        ),
                        onQuickReply = { action, reply ->
                            try {
                                application.appShortcutsAndNotificationEngine
                                    .sendNotificationReply(action, reply)
                                notificationReplyStatus = "Quick reply sent by ${action.packageName}."
                                true
                            } catch (error: Exception) {
                                notificationReplyStatus =
                                    "Quick reply was not sent: ${error.message ?: "notification action unavailable."}"
                                false
                            }
                        },
                        quickReplyStatus = notificationReplyStatus,
                        quickRepliesEnabled = !isKillSwitchActive,
                        notificationAccessGranted = notificationAccessGranted,
                        accessError = briefError,
                        onEnableNotificationAccess = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                )
                                briefError = null
                            } catch (error: ActivityNotFoundException) {
                                briefError = "Notification access settings are unavailable."
                            } catch (error: SecurityException) {
                                briefError = "Android denied opening notification settings."
                            }
                        }
                    )
                }

                item(key = "bharat-mode") {
                    BharatModeCard(
                        enabled = bharatStatus.enabled,
                        filteringActive = bharatStatus.trackerFilteringActive,
                        dataSaverEnabled = bharatStatus.dataSaverEnabled,
                        fontScaleEnabled = bharatStatus.elderFontScaleEnabled,
                        error = bharatStatus.lastError,
                        enabledForInput = !isKillSwitchActive,
                        onToggle = {
                            if (!isKillSwitchActive) submitCommand("toggle Bharat Mode")
                        }
                    )
                }

                executionResult?.takeIf { !it.requiresConfirmation }?.let { result ->
                    item(key = "latest-result") {
                        ResultCard(result.message, latestReceipt?.status?.name)
                    }
                }

                item(key = "shortcuts") {
                    HomeShortcuts(
                        onOpenCaptureSpace = onOpenCaptureSpace,
                        onOpenReceipts = onOpenReceipts,
                        onOpenAbout = onOpenAbout
                    )
                }

                item(key = "drawer-hint") {
                    Text(
                        "SWIPE UP FOR APPS",
                        style = NovaTypography.labelSmall,
                        color = SlateMuted,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                haptics(HapticType.SUBTLE_TICK)
                                drawerOpen = true
                            }
                            .padding(vertical = 12.dp),
                        textAlign = TextAlign.Center
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = drawerOpen,
            modifier = Modifier.fillMaxSize(),
            enter = slideInVertically(
                animationSpec = spring(
                    dampingRatio = 0.78f,
                    stiffness = 420f
                ),
                initialOffsetY = { it }
            ) + fadeIn()
        ) {
            AppDrawer(
                apps = installedApps,
                search = appSearch,
                onSearchChange = { appSearch = it },
                error = drawerError,
                onClose = { drawerOpen = false },
                onLaunch = { resolveInfo ->
                    val packageName = resolveInfo.activityInfo?.packageName
                    val launchIntent = packageName?.let {
                        context.packageManager.getLaunchIntentForPackage(it)
                    }
                    if (launchIntent == null) {
                        drawerError = "This app does not expose a launchable Home activity."
                    } else {
                        try {
                            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(launchIntent)
                            drawerOpen = false
                            drawerError = null
                        } catch (error: ActivityNotFoundException) {
                            drawerError = "The selected app is no longer available."
                        } catch (error: SecurityException) {
                            drawerError = "Android denied opening this app."
                        }
                    }
                }
            )
        }

        if (showCommuteReplyDialog) {
            AlertDialog(
                onDismissRequest = { showCommuteReplyDialog = false },
                title = { Text("Prepare a reply?", color = AlabasterInk) },
                text = {
                    Text(
                        "NovaOS will open WhatsApp with a short reply prefilled. It will not send anything; review and send it yourself. Use only when safely parked or hands-free where legal.",
                        color = SlateMuted
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        showCommuteReplyDialog = false
                        try {
                            val text = "I'm driving right now. I'll get back to you soon."
                            context.startActivity(
                                Intent(
                                    Intent.ACTION_VIEW,
                                    Uri.parse("https://wa.me/?text=${Uri.encode(text)}")
                                )
                            )
                            commuteReplyStatus = "WhatsApp opened. Review and send the reply yourself."
                        } catch (error: ActivityNotFoundException) {
                            commuteReplyStatus = "No app can open the WhatsApp reply link."
                        } catch (error: SecurityException) {
                            commuteReplyStatus = "Android denied opening the WhatsApp reply link."
                        }
                    }) {
                        Text("OPEN WHATSAPP", color = ElectricCyan)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showCommuteReplyDialog = false }) {
                        Text("CANCEL", color = SlateMuted)
                    }
                },
                containerColor = CarbonElevated
            )
        }
    }
}

@Composable
private fun CommuteAssistCard(
    replyStatus: String?,
    onVoiceCommand: () -> Unit,
    onPrepareReply: () -> Unit
) {
    SectionCard(title = "COMMUTE ASSIST", accent = ElectricCyan, border = 1.5.dp) {
        Text(
            "Hands-free voice controls are enlarged. Never read or operate the screen while driving.",
            style = NovaTypography.bodyMedium,
            color = AlabasterInk
        )
        Button(
            onClick = onVoiceCommand,
            modifier = Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(vertical = 16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
        ) {
            Text("TAP TO SPEAK", style = NovaTypography.titleMedium, color = ObsidianCanvas)
        }
        Button(
            onClick = onPrepareReply,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(
                containerColor = CarbonElevated,
                contentColor = AlabasterInk
            )
        ) {
            Text("PREPARE WHATSAPP REPLY")
        }
        replyStatus?.let {
            Text(it, style = NovaTypography.bodySmall, color = SlateMuted)
        }
    }
}

@Composable
private fun CommandBar(
    command: String,
    onCommandChange: (String) -> Unit,
    taskState: InstinctTaskState,
    partialTranscript: String,
    audioRmsDb: Float,
    speechLanguageTag: String,
    enabled: Boolean,
    onSpeechLanguageChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onMic: () -> Unit,
    commuteMode: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(22.dp)),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated.copy(alpha = 0.94f))
    ) {
        Column(Modifier.padding(horizontal = 13.dp, vertical = 10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = command,
                    onValueChange = onCommandChange,
                    modifier = Modifier.weight(1f),
                    enabled = enabled,
                    placeholder = {
                        Text(
                            "Ask Instinct or speak a command…",
                            color = SlateMuted,
                            style = NovaTypography.bodyMedium
                        )
                    },
                    textStyle = NovaTypography.bodyLarge.copy(
                        fontSize = if (commuteMode) 19.sp else NovaTypography.bodyLarge.fontSize
                    ),
                    shape = RoundedCornerShape(16.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSubmit() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = HairlineStroke,
                        focusedTextColor = AlabasterInk,
                        unfocusedTextColor = AlabasterInk,
                        focusedContainerColor = ObsidianCanvas,
                        unfocusedContainerColor = ObsidianCanvas,
                        disabledTextColor = SlateMuted
                    )
                )
                Button(
                    onClick = onMic,
                    enabled = enabled,
                    modifier = Modifier.size(if (commuteMode) 64.dp else 50.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GraphiteSurface,
                        contentColor = ElectricCyan
                    )
                ) {
                    Text("MIC", style = NovaTypography.labelSmall, color = ElectricCyan)
                }
                Button(
                    onClick = onSubmit,
                    enabled = enabled && command.isNotBlank(),
                    modifier = Modifier.size(if (commuteMode) 64.dp else 50.dp),
                    shape = CircleShape,
                    contentPadding = PaddingValues(0.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text("GO", style = NovaTypography.labelMedium, color = ObsidianCanvas)
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (taskState == InstinctTaskState.THINKING ||
                    taskState == InstinctTaskState.EXECUTING ||
                    taskState == InstinctTaskState.LISTENING
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 2.dp,
                        color = ElectricCyan
                    )
                    Spacer(Modifier.size(7.dp))
                }
                Text(
                    taskState.name,
                    style = NovaTypography.labelSmall,
                    color = when (taskState) {
                        InstinctTaskState.PAUSED -> SensorAmber
                        InstinctTaskState.COMPLETED -> PrivacyEmerald
                        else -> ElectricCyan
                    }
                )
                Text(
                    "  •  ${if (speechLanguageTag == "hi-IN") "HINDI" else "ENGLISH / HINGLISH"}",
                    style = NovaTypography.labelSmall.copy(fontSize = 9.sp),
                    color = SlateMuted
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                TextButton(
                    onClick = { onSpeechLanguageChange("en-IN") },
                    enabled = enabled
                ) {
                    Text(
                        "EN-IN",
                        style = NovaTypography.labelSmall,
                        color = if (speechLanguageTag == "en-IN") ElectricCyan else SlateMuted
                    )
                }
                TextButton(
                    onClick = { onSpeechLanguageChange("hi-IN") },
                    enabled = enabled
                ) {
                    Text(
                        "HI-IN",
                        style = NovaTypography.labelSmall,
                        color = if (speechLanguageTag == "hi-IN") ElectricCyan else SlateMuted
                    )
                }
                if (taskState == InstinctTaskState.LISTENING) {
                    Text(
                        "MIC ${audioRmsDb.toInt()} dB",
                        style = NovaTypography.labelSmall.copy(fontSize = 9.sp),
                        color = PrivacyEmerald
                    )
                }
            }
            if (partialTranscript.isNotBlank()) {
                Text(
                    partialTranscript,
                    style = NovaTypography.bodySmall,
                    color = AlabasterInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun TodaysBriefCard(
    needsAction: Int,
    people: Int,
    reminders: List<MemoryItem>,
    batteryPercent: Int?,
    notificationPreview: List<TriagedNotification>,
    notificationSummary: String,
    onQuickReply: (NotificationReplyAction, String) -> Boolean,
    quickReplyStatus: String?,
    quickRepliesEnabled: Boolean,
    notificationAccessGranted: Boolean,
    accessError: String?,
    onEnableNotificationAccess: () -> Unit
) {
    SectionCard(title = "TODAY'S BRIEF", accent = ElectricCyan) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            BriefMetric("NEEDS ACTION", needsAction.toString(), SensorAmber, Modifier.weight(1f))
            BriefMetric("PEOPLE", people.toString(), ElectricCyan, Modifier.weight(1f))
            BriefMetric("BATTERY", batteryPercent?.let { "$it%" } ?: "—", PrivacyEmerald, Modifier.weight(1f))
        }
        Spacer(Modifier.height(12.dp))
        Text("ACTIVE REMINDERS", style = NovaTypography.labelSmall, color = SlateMuted)
        if (reminders.isEmpty()) {
            Text(
                "No saved voice reminders.",
                style = NovaTypography.bodyMedium,
                color = AlabasterInk,
                modifier = Modifier.padding(top = 5.dp)
            )
        } else {
            reminders.forEach { reminder ->
                Text(
                    "•  ${reminder.content}",
                    style = NovaTypography.bodyMedium,
                    color = AlabasterInk,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
        }
        if (!notificationAccessGranted) {
            Text(
                "Notification access is off. Enable it to populate this brief.",
                style = NovaTypography.bodySmall,
                color = SlateMuted,
                modifier = Modifier.padding(top = 8.dp)
            )
            TextButton(onClick = onEnableNotificationAccess) {
                Text("ENABLE NOTIFICATION ACCESS", style = NovaTypography.labelSmall, color = ElectricCyan)
            }
        }
        accessError?.let {
            Text(it, style = NovaTypography.bodySmall, color = SensorAmber)
        }
        Text(
            notificationSummary,
            style = NovaTypography.bodySmall,
            color = SlateMuted,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (notificationPreview.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            notificationPreview.forEach { notification ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        "${notification.title}: ${notification.text}",
                        style = NovaTypography.bodySmall,
                        color = SlateMuted,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val protectedNotification =
                        SensitiveSurfaceGuard.isProtectedPackage(notification.packageName) ||
                            SensitiveSurfaceGuard.isProtectedText(notification.title) ||
                            SensitiveSurfaceGuard.isProtectedText(notification.text)
                    if (!protectedNotification) {
                        notification.replyActions.forEach { action ->
                            Text(
                                action.label,
                                style = NovaTypography.labelSmall,
                                color = ElectricCyan
                            )
                            action.choices.take(MAX_QUICK_REPLY_CHOICES).forEach { choice ->
                                TextButton(
                                    onClick = { onQuickReply(action, choice) },
                                    enabled = quickRepliesEnabled
                                ) {
                                    Text(
                                        choice,
                                        style = NovaTypography.bodySmall,
                                        color = ElectricCyan,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (action.allowsFreeFormInput) {
                                var replyText by remember(action.id) { mutableStateOf("") }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = replyText,
                                        onValueChange = { replyText = it.take(2_000) },
                                        modifier = Modifier.weight(1f),
                                        enabled = quickRepliesEnabled,
                                        singleLine = true,
                                        placeholder = {
                                            Text("Reply…", color = SlateMuted)
                                        },
                                        textStyle = NovaTypography.bodySmall,
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedBorderColor = ElectricCyan,
                                            unfocusedBorderColor = HairlineStroke,
                                            focusedTextColor = AlabasterInk,
                                            unfocusedTextColor = AlabasterInk,
                                            focusedContainerColor = ObsidianCanvas,
                                            unfocusedContainerColor = ObsidianCanvas
                                        )
                                    )
                                    TextButton(
                                        onClick = {
                                            if (onQuickReply(action, replyText)) {
                                                replyText = ""
                                            }
                                        },
                                        enabled = replyText.isNotBlank() && quickRepliesEnabled
                                    ) {
                                        Text("SEND", color = ElectricCyan)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        quickReplyStatus?.let { status ->
            Text(
                status,
                style = NovaTypography.bodySmall,
                color = if (status.startsWith("Quick reply sent")) PrivacyEmerald else SensorAmber,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
    }

    private const val MAX_QUICK_REPLY_CHOICES = 3

    private fun buildNotificationSummary(
        notifications: List<TriagedNotification>,
        needsAction: Int,
        people: Int
    ): String {
        if (notifications.isEmpty()) return "Active notification digest: no notifications available."
        val recent = notifications
            .asSequence()
            .filter {
                it.category == NotificationCategory.NEEDS_ACTION ||
                    it.category == NotificationCategory.PEOPLE
            }
            .take(2)
            .joinToString(separator = " · ") { "${it.title}: ${it.text}" }
        return buildString {
            append("Active notification digest: ")
            append(notifications.size)
            append(" notifications; ")
            append(needsAction)
            append(" need action; ")
            append(people)
            append(" from people.")
            if (recent.isNotBlank()) {
                append(" Latest: ")
                append(recent)
            }
        }
    }
}

@Composable
private fun BriefMetric(label: String, value: String, accent: Color, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(ObsidianCanvas.copy(alpha = 0.75f))
            .padding(10.dp)
    ) {
        Text(value, style = NovaTypography.titleLarge.copy(fontFeatureSettings = "tnum"), color = accent)
        Text(label, style = NovaTypography.labelSmall.copy(fontSize = 9.sp), color = SlateMuted)
    }
}

@Composable
private fun BharatModeCard(
    enabled: Boolean,
    filteringActive: Boolean,
    dataSaverEnabled: Boolean,
    fontScaleEnabled: Boolean,
    error: String?,
    enabledForInput: Boolean,
    onToggle: () -> Unit
) {
    SectionCard(
        title = "BHARAT MODE",
        accent = if (enabled) ElectricCyan else AlabasterInk,
        border = if (enabled) 2.dp else 1.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (enabled) "Protection suite active" else "Privacy. Data. Readability.",
                    style = NovaTypography.titleMedium,
                    color = AlabasterInk
                )
                Spacer(Modifier.height(5.dp))
                Text(
                    "DNS FILTER ${if (filteringActive) "ON" else "OFF"}  ·  " +
                        "DATA SAVER ${if (dataSaverEnabled) "ON" else "OFF"}  ·  " +
                        "TYPE ${if (fontScaleEnabled) "1.25×" else "STANDARD"}",
                    style = NovaTypography.labelSmall.copy(fontSize = 9.sp),
                    color = SlateMuted
                )
            }
            Switch(
                checked = enabled,
                onCheckedChange = { onToggle() },
                enabled = enabledForInput,
                colors = androidx.compose.material3.SwitchDefaults.colors(
                    checkedThumbColor = ObsidianCanvas,
                    checkedTrackColor = ElectricCyan,
                    uncheckedThumbColor = SlateMuted,
                    uncheckedTrackColor = GraphiteSurface
                )
            )
        }
        Text(
            "IPv4 DNS filtering only; IPv6, direct-IP, and encrypted DNS can bypass it.",
            style = NovaTypography.bodySmall,
            color = SlateMuted,
            modifier = Modifier.padding(top = 8.dp)
        )
        if (!error.isNullOrBlank()) {
            Text(error, style = NovaTypography.bodySmall, color = SensorAmber, modifier = Modifier.padding(top = 7.dp))
        }
    }
}

@Composable
private fun SafetyGateCard(
    result: InstinctExecutionResult?,
    killSwitchActive: Boolean,
    onConfirm: () -> Unit,
    onCancel: () -> Unit
) {
    var slideProgress by remember(result?.taskId) { mutableFloatStateOf(0f) }
    var confirmationFired by remember(result?.taskId) { mutableStateOf(false) }
    val canConfirm = result?.requiresConfirmation == true && result.taskId != null && !killSwitchActive

    SectionCard(title = "HUMAN CONFIRMATION REQUIRED", accent = SensorAmber, border = 2.dp) {
        Text(
            result?.message ?: "Instinct paused. Review the action before continuing.",
            style = NovaTypography.bodyLarge,
            color = AlabasterInk
        )
        Text(
            if (canConfirm) {
                "Nothing happens until you complete the slide."
            } else if (killSwitchActive) {
                "Kill switch is active. No action will continue."
            } else {
                "Blocked by safety policy. No action was performed."
            },
            style = NovaTypography.bodySmall,
            color = SensorAmber,
            modifier = Modifier.padding(top = 5.dp)
        )
        if (canConfirm) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp)
                    .padding(top = 8.dp)
                    .clip(RoundedCornerShape(27.dp))
                    .background(ObsidianCanvas)
                    .border(1.dp, SensorAmber, RoundedCornerShape(27.dp))
                    .pointerInput(result.taskId) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                if (!confirmationFired && size.width > 0) {
                                    slideProgress =
                                        (slideProgress + dragAmount / size.width).coerceIn(0f, 1f)
                                }
                                if (!confirmationFired && slideProgress >= 0.88f) {
                                    confirmationFired = true
                                    onConfirm()
                                }
                            },
                            onDragEnd = { if (!confirmationFired) slideProgress = 0f },
                            onDragCancel = { if (!confirmationFired) slideProgress = 0f }
                        )
                    }
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(slideProgress)
                        .background(SensorAmber.copy(alpha = 0.24f))
                )
                Text(
                    "SLIDE TO CONTINUE",
                    modifier = Modifier.align(Alignment.Center),
                    style = NovaTypography.labelMedium,
                    color = SensorAmber
                )
            }
        }
        TextButton(
            onClick = onCancel,
            modifier = Modifier.align(Alignment.End),
            enabled = result?.requiresConfirmation == true || !killSwitchActive
        ) {
            Text(
                if (result?.requiresConfirmation == true) "CANCEL ACTION" else "CLOSE",
                color = AlabasterInk,
                style = NovaTypography.labelMedium
            )
        }
    }
}

@Composable
private fun ResultCard(message: String, status: String?) {
    SectionCard(title = status ?: "INSTINCT", accent = PrivacyEmerald) {
        Text(message, style = NovaTypography.bodyLarge, color = AlabasterInk)
    }
}

@Composable
private fun HomeShortcuts(
    onOpenCaptureSpace: () -> Unit,
    onOpenReceipts: () -> Unit,
    onOpenAbout: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("YOUR SPACE", style = NovaTypography.labelSmall, color = SlateMuted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ShortcutPill("CAPTURE", onOpenCaptureSpace, Modifier.weight(1f))
            ShortcutPill("RECEIPTS", onOpenReceipts, Modifier.weight(1f))
            ShortcutPill("ABOUT", onOpenAbout, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ShortcutPill(label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        modifier = modifier
            .border(1.dp, HairlineStroke, RoundedCornerShape(16.dp))
            .background(CarbonElevated.copy(alpha = 0.75f), RoundedCornerShape(16.dp))
    ) {
        Text(
            label,
            style = NovaTypography.labelSmall.copy(fontSize = 9.sp),
            color = ElectricCyan,
            maxLines = 1
        )
    }
}

@Composable
private fun AppDrawer(
    apps: List<ResolveInfo>,
    search: String,
    onSearchChange: (String) -> Unit,
    error: String?,
    onClose: () -> Unit,
    onLaunch: (ResolveInfo) -> Unit
) {
    val context = LocalContext.current
    val filteredApps = remember(apps, search) {
        apps.filter {
            it.loadLabel(context.packageManager).toString().contains(search, ignoreCase = true)
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianCanvas.copy(alpha = 0.98f))
            .padding(horizontal = 20.dp, vertical = 18.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column {
                Text("APP DRAWER", style = NovaTypography.titleLarge, color = AlabasterInk)
                Text("${filteredApps.size} APPS", style = NovaTypography.labelSmall, color = SlateMuted)
            }
            TextButton(onClick = onClose) {
                Text("CLOSE", style = NovaTypography.labelMedium, color = ElectricCyan)
            }
        }
        OutlinedTextField(
            value = search,
            onValueChange = onSearchChange,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp),
            singleLine = true,
            placeholder = { Text("Search apps", color = SlateMuted) },
            textStyle = NovaTypography.bodyLarge,
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = ElectricCyan,
                unfocusedBorderColor = HairlineStroke,
                focusedTextColor = AlabasterInk,
                unfocusedTextColor = AlabasterInk,
                focusedContainerColor = CarbonElevated,
                unfocusedContainerColor = CarbonElevated
            )
        )
        error?.let { Text(it, style = NovaTypography.bodySmall, color = SensorAmber) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filteredApps, key = { "${it.activityInfo?.packageName}:${it.activityInfo?.name}" }) { app ->
                Text(
                    app.loadLabel(context.packageManager).toString(),
                    style = NovaTypography.bodyLarge,
                    color = AlabasterInk,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(13.dp))
                        .background(CarbonElevated.copy(alpha = 0.8f))
                        .clickable { onLaunch(app) }
                        .padding(horizontal = 15.dp, vertical = 13.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    accent: Color,
    modifier: Modifier = Modifier,
    border: androidx.compose.ui.unit.Dp = 1.dp,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier
            .fillMaxWidth()
            .border(border, HairlineStroke, RoundedCornerShape(20.dp)),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated.copy(alpha = 0.94f))
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = NovaTypography.labelMedium, color = accent)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
}
