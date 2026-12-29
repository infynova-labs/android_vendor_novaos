package com.infynova.novaagent.systemui

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.BatteryManager
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.triage.NovaNotificationTriage
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object NovaIslandStatusBus {
    private val _timerActive = MutableStateFlow(false)
    val timerActive: StateFlow<Boolean> = _timerActive.asStateFlow()

    fun updateTimerActive(active: Boolean) {
        _timerActive.value = active
    }
}

@Composable
fun NovaIslandAndLockscreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember {
        context.applicationContext as NovaAgentApplication
    }
    val scope = rememberCoroutineScope()
    val taskState by InstinctStateBus.taskState.collectAsState()
    val timerActive by NovaIslandStatusBus.timerActive.collectAsState()
    val mediaStatus by rememberMediaStatus(context)
    val haptics = rememberNovaHaptics()
    var now by remember { mutableStateOf(Date()) }
    var battery by remember { mutableStateOf(BatteryReading()) }
    var torchEnabled by remember { mutableStateOf(false) }
    var actionMessage by remember { mutableStateOf<String?>(null) }
    val cameraManager = remember {
        context.getSystemService(CameraManager::class.java)
    }
    val cameraPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) toggleTorch(
            cameraManager,
            torchEnabled,
            onChanged = { torchEnabled = it },
            onMessage = { actionMessage = it }
        ) else {
            actionMessage = "Camera permission is needed to use the torch."
        }
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = Date()
            delay(1_000)
        }
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent == null) return
                val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
                val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
                battery = BatteryReading(
                    percent = if (level >= 0 && scale > 0) {
                        (level * 100 / scale).coerceIn(0, 100)
                    } else {
                        null
                    },
                    charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                        status == BatteryManager.BATTERY_STATUS_FULL
                )
            }
        }
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        onDispose { context.unregisterReceiver(receiver) }
    }
    DisposableEffect(cameraManager) {
        if (cameraManager == null) return@DisposableEffect onDispose { }
        val callback = object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                torchEnabled = enabled
            }

            override fun onTorchModeUnavailable(cameraId: String) {
                torchEnabled = false
            }
        }
        cameraManager.registerTorchCallback(
            callback,
            Handler(Looper.getMainLooper())
        )
        onDispose { cameraManager.unregisterTorchCallback(callback) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 24.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault())
                .format(now)
                .uppercase(Locale.ROOT),
            style = NovaTypography.labelMedium,
            color = Color(0xFF8A929D),
            letterSpacing = 1.5.sp
        )
        Text(
            text = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now),
            color = AlabasterInk,
            style = NovaTypography.displayLarge.copy(
                fontSize = 88.sp,
                lineHeight = 92.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-4).sp,
                fontFeatureSettings = "tnum"
            ),
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(22.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, HairlineStroke, RoundedCornerShape(28.dp))
                .background(Color(0xFF080A0F), RoundedCornerShape(28.dp))
                .padding(horizontal = 18.dp, vertical = 15.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "NOVA ISLAND",
                    style = NovaTypography.labelSmall,
                    color = ElectricCyan,
                    letterSpacing = 1.2.sp
                )
                Text(
                    when {
                        timerActive -> "TIMER ACTIVE  ·  $mediaStatus"
                        else -> mediaStatus
                    },
                    modifier = Modifier.padding(top = 5.dp),
                    style = NovaTypography.bodySmall,
                    color = AlabasterInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = battery.percent?.let {
                    "$it%${if (battery.charging) " · CHARGING" else ""}"
                }
                    ?: "—",
                style = NovaTypography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = if (battery.charging) ElectricCyan else AlabasterInk
            )
        }

        Text(
            text = "INSTINCT  ·  ${taskState.displayText.uppercase(Locale.ROOT)}",
            modifier = Modifier.padding(top = 18.dp),
            style = NovaTypography.labelSmall,
            color = if (taskState == InstinctTaskState.IDLE) {
                Color(0xFF8A929D)
            } else {
                ElectricCyan
            }
        )
        Spacer(Modifier.height(28.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LockActionButton(
                label = if (torchEnabled) "TORCH ON" else "TORCH",
                selected = torchEnabled,
                onClick = {
                    haptics(HapticType.SUBTLE_TICK)
                    if (context.checkSelfPermission(Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        toggleTorch(
                            cameraManager,
                            torchEnabled,
                            onChanged = { torchEnabled = it },
                            onMessage = { actionMessage = it }
                        )
                    } else {
                        cameraPermission.launch(Manifest.permission.CAMERA)
                    }
                }
            )
            LockActionButton(
                label = "VOICE",
                selected = false,
                onClick = {
                    haptics(HapticType.AGENT_INVOKE)
                    actionMessage = "Listening privately…"
                    onVoiceInput("en-IN") { prompt ->
                        scope.launch {
                            try {
                                actionMessage = "Command received."
                                val result = application.instinctRouter.executePrompt(prompt)
                                actionMessage = result.message
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                actionMessage =
                                    "Command was not completed: ${error.message ?: "Instinct unavailable."}"
                            }
                        }
                    }
                }
            )
        }
        actionMessage?.let { message ->
            Text(
                message,
                modifier = Modifier.padding(top = 16.dp),
                style = NovaTypography.bodySmall,
                color = Color(0xFF8A929D),
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun LockActionButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) ElectricCyan else Color(0xFF11151B),
            contentColor = if (selected) Color.Black else AlabasterInk
        ),
        modifier = Modifier.border(
            1.dp,
            if (selected) ElectricCyan else HairlineStroke,
            CircleShape
        )
    ) {
        Text(label, style = NovaTypography.labelMedium)
    }
}

@Composable
private fun rememberMediaStatus(context: Context): androidx.compose.runtime.State<String> {
    val status = remember { mutableStateOf("MEDIA OFF") }
    DisposableEffect(context) {
        val manager = context.getSystemService(MediaSessionManager::class.java)
        if (manager == null) {
            status.value = "MEDIA STATUS UNAVAILABLE"
            return@DisposableEffect onDispose { }
        }
        val listenerComponent = ComponentName(context, NovaNotificationTriage::class.java)
        val handler = Handler(Looper.getMainLooper())
        val listener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            status.value = controllers.mediaStatus()
        }
        try {
            manager.addOnActiveSessionsChangedListener(listener, listenerComponent, handler)
            status.value = manager.getActiveSessions(listenerComponent).mediaStatus()
        } catch (error: SecurityException) {
            status.value = "MEDIA ACCESS LOCKED"
        }
        onDispose {
            try {
                manager.removeOnActiveSessionsChangedListener(listener)
            } catch (error: SecurityException) {
                Log.w(TAG, "Media-session listener could not be removed.", error)
            }
        }
    }
    return status
}

private fun List<MediaController>?.mediaStatus(): String {
    val sessions = this.orEmpty()
    return when {
        sessions.any {
            it.playbackState?.state == android.media.session.PlaybackState.STATE_PLAYING ||
                it.playbackState?.state == android.media.session.PlaybackState.STATE_BUFFERING
        } -> "MEDIA PLAYING"
        sessions.any { it.playbackState != null } -> "MEDIA PAUSED"
        else -> "MEDIA OFF"
    }
}

private fun toggleTorch(
    manager: CameraManager?,
    enabled: Boolean,
    onChanged: (Boolean) -> Unit,
    onMessage: (String) -> Unit
) {
    if (manager == null) {
        onMessage("Camera service is unavailable.")
        return
    }
    try {
        val cameraId = manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (cameraId == null) {
            onMessage("This device has no torch.")
            return
        }
        manager.setTorchMode(cameraId, !enabled)
        onChanged(!enabled)
        onMessage(if (enabled) "Torch switched off." else "Torch switched on.")
    } catch (error: CameraAccessException) {
        onMessage("Camera hardware is busy; torch state was not changed.")
    } catch (error: SecurityException) {
        onMessage("Android denied camera access.")
    }
}

private data class BatteryReading(
    val percent: Int? = null,
    val charging: Boolean = false
)

private const val TAG = "NovaIsland"
