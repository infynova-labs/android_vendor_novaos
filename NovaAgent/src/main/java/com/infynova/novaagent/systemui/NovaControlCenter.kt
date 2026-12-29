package com.infynova.novaagent.systemui

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.Settings
import android.media.AudioManager
import android.os.Build
import android.provider.Settings.SettingNotFoundException
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberLauncherForActivityResult
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.activity.result.contract.ActivityResultContracts
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.privacy.TrackerVpnState
import com.infynova.novaagent.privacy.TrackerVpnStatusBus
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun NovaControlCenter(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val application = remember {
        context.applicationContext as NovaAgentApplication
    }
    val scope = rememberCoroutineScope()
    val haptics = rememberNovaHaptics()
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val firewallStatus by TrackerVpnStatusBus.status.collectAsState()
    var wifiEnabled by remember { mutableStateOf<Boolean?>(null) }
    var bluetoothEnabled by remember { mutableStateOf<Boolean?>(null) }
    var brightness by remember { mutableFloatStateOf(0.5f) }
    var brightnessAvailable by remember { mutableStateOf(false) }
    var volume by remember { mutableFloatStateOf(0.5f) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val wifiManager = remember { context.getSystemService(WifiManager::class.java) }
    val bluetoothManager = remember { context.getSystemService(BluetoothManager::class.java) }
    val audioManager = remember { context.getSystemService(AudioManager::class.java) }

    fun toggleBluetooth() {
        val adapter = bluetoothManager?.adapter
        if (adapter == null) {
            message = "Bluetooth is unavailable."
            return
        }
        if (bluetoothEnabled == null) {
            openSystemPanel(
                context,
                Settings.ACTION_BLUETOOTH_SETTINGS,
                "Bluetooth state is unavailable; use Android Settings."
            ) { message = it }
            return
        }
        try {
            val accepted = if (bluetoothEnabled == true) adapter.disable() else adapter.enable()
            if (accepted) message = "Bluetooth change requested."
            else openSystemPanel(
                context,
                Settings.ACTION_BLUETOOTH_SETTINGS,
                "Android requires a user-confirmed Bluetooth change."
            ) { message = it }
        } catch (error: SecurityException) {
            openSystemPanel(
                context,
                Settings.ACTION_BLUETOOTH_SETTINGS,
                "Bluetooth control was handed to Android Settings."
            ) { message = it }
        }
    }

    val bluetoothPermissionRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) toggleBluetooth()
        else openSystemPanel(
            context,
            Settings.ACTION_BLUETOOTH_SETTINGS,
            "Bluetooth permission was denied; use Android Settings."
        ) { message = it }
    }

    fun refreshSystemState() {
        wifiEnabled = try {
            wifiManager?.isWifiEnabled
        } catch (error: SecurityException) {
            null
        }
        bluetoothEnabled = try {
            bluetoothManager?.adapter?.isEnabled
        } catch (error: SecurityException) {
            null
        }
        readBrightness(context)?.let {
            brightness = it
            brightnessAvailable = true
        } ?: run {
            brightnessAvailable = false
        }
        volume = audioManager?.let { manager ->
            val maximum = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            if (maximum > 0) {
                manager.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / maximum
            } else {
                0f
            }
        } ?: 0f
    }

    LaunchedEffect(Unit) {
        while (true) {
            refreshSystemState()
            delay(1_000)
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(Color(0xFF05070B))
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("CONTROL CENTER", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "System controls · changes are verified against Android state",
            style = NovaTypography.bodySmall,
            color = SlateMuted
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ControlPill(
                title = "WI-FI",
                detail = when (wifiEnabled) {
                    true -> "ON"
                    false -> "OFF"
                    null -> "UNAVAILABLE"
                },
                selected = wifiEnabled == true,
                enabled = !busy,
                modifier = Modifier.weight(1f)
            ) {
                haptics(HapticType.PRIVACY_TOGGLE)
                val manager = wifiManager
                if (manager == null) {
                    message = "Wi-Fi service is unavailable."
                } else if (wifiEnabled == null) {
                    openSystemPanel(
                        context,
                        Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                        "Wi-Fi state is unavailable; use Android Settings."
                    ) { message = it }
                } else {
                    try {
                        val accepted = manager.setWifiEnabled(wifiEnabled != true)
                        if (accepted) message = "Wi-Fi change requested."
                        else openSystemPanel(
                            context,
                            Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                            "Android requires a user-confirmed Wi-Fi change."
                        ) { message = it }
                    } catch (error: SecurityException) {
                        openSystemPanel(
                            context,
                            Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                            "Wi-Fi control was handed to Android Settings."
                        ) { message = it }
                    }
                }
            }
            ControlPill(
                title = "BLUETOOTH",
                detail = when (bluetoothEnabled) {
                    true -> "ON"
                    false -> "OFF"
                    null -> "UNAVAILABLE"
                },
                selected = bluetoothEnabled == true,
                enabled = !busy,
                modifier = Modifier.weight(1f)
            ) {
                haptics(HapticType.PRIVACY_TOGGLE)
                if (
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) !=
                    android.content.pm.PackageManager.PERMISSION_GRANTED
                ) {
                    bluetoothPermissionRequest.launch(Manifest.permission.BLUETOOTH_CONNECT)
                } else {
                    toggleBluetooth()
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            ControlPill(
                title = "HOTSPOT",
                detail = "SYSTEM PANEL",
                selected = false,
                enabled = !busy,
                modifier = Modifier.weight(1f)
            ) {
                haptics(HapticType.SUBTLE_TICK)
                openSystemPanel(
                    context,
                    Settings.Panel.ACTION_INTERNET_CONNECTIVITY,
                    "Choose Hotspot in Android's Internet panel."
                ) { message = it }
            }
            ControlPill(
                title = "BHARAT MODE",
                detail = if (bharatStatus.enabled) "ACTIVE" else "INACTIVE",
                selected = bharatStatus.enabled,
                enabled = !busy,
                modifier = Modifier.weight(1f)
            ) {
                haptics(HapticType.PRIVACY_TOGGLE)
                scope.launch {
                    busy = true
                    try {
                        val result = application.bharatModeController.toggle()
                        message = result.message
                    } catch (error: SecurityException) {
                        message = "Android denied a Bharat Mode system setting."
                    } finally {
                        busy = false
                    }
                }
            }
        }

        ControlPill(
            title = "PRIVACY FIREWALL",
            detail = when (firewallStatus.state) {
                TrackerVpnState.RUNNING -> "FILTERING"
                TrackerVpnState.STARTING -> "STARTING"
                TrackerVpnState.ERROR -> "ERROR"
                TrackerVpnState.STOPPED -> "OFF"
            },
            selected = firewallStatus.state == TrackerVpnState.RUNNING,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth()
        ) {
            haptics(HapticType.PRIVACY_TOGGLE)
            scope.launch {
                busy = true
                try {
                    val result = application.bharatModeController.toggleTrackerFiltering()
                    message = result.message
                } catch (error: SecurityException) {
                    message = "Android denied the local VPN operation."
                } finally {
                    busy = false
                }
            }
        }

        SliderCard(
            title = "DISPLAY BRIGHTNESS",
            value = brightness,
            valueText = if (brightnessAvailable) "${(brightness * 100).toInt()}%" else "—",
            enabled = brightnessAvailable,
            onValueChange = { brightness = it },
            onValueChangeFinished = {
                if (!brightnessAvailable) {
                    message = "Brightness state could not be read; slider is disabled."
                } else if (!Settings.System.canWrite(context)) {
                    openSystemPanel(
                        context,
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        "Grant NovaAgent write access to adjust brightness."
                    ) { message = it }
                } else {
                    try {
                        val applied = Settings.System.putInt(
                            context.contentResolver,
                            Settings.System.SCREEN_BRIGHTNESS,
                            (brightness * MAX_BRIGHTNESS).toInt().coerceIn(1, MAX_BRIGHTNESS)
                        )
                        message = if (applied) "Brightness updated."
                        else "Android rejected the brightness change."
                    } catch (error: SecurityException) {
                        message = "Android denied the brightness change."
                    }
                }
            }
        )
        SliderCard(
            title = "MEDIA VOLUME",
            value = volume,
            valueText = "${(volume * 100).toInt()}%",
            enabled = true,
            onValueChange = { volume = it },
            onValueChangeFinished = {
                val manager = audioManager
                if (manager == null) {
                    message = "Audio service is unavailable."
                } else {
                    val max = manager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    manager.setStreamVolume(
                        AudioManager.STREAM_MUSIC,
                        (volume * max).toInt().coerceIn(0, max),
                        0
                    )
                    message = "Media volume updated."
                }
            }
        )
        message?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = SensorAmber,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun ControlPill(
    title: String,
    detail: String,
    selected: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scale by animateFloatAsState(
        targetValue = if (selected) 1f else 0.97f,
        animationSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
        label = "control-pill-scale"
    )
    Card(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .border(1.dp, if (selected) ElectricCyan else HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) Color(0xFF0C2529).copy(alpha = 0.88f)
            else CarbonElevated.copy(alpha = 0.82f)
        )
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 13.dp)) {
            Text(title, style = NovaTypography.labelSmall, color = if (selected) ElectricCyan else AlabasterInk)
            Text(
                detail,
                modifier = Modifier.padding(top = 5.dp),
                style = NovaTypography.labelSmall.copy(fontSize = 10.sp),
                color = SlateMuted
            )
        }
    }
}

@Composable
private fun SliderCard(
    title: String,
    value: Float,
    valueText: String,
    enabled: Boolean,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated.copy(alpha = 0.82f))
    ) {
        Column(Modifier.padding(horizontal = 15.dp, vertical = 9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(title, style = NovaTypography.labelSmall, color = AlabasterInk)
                Text(valueText, style = NovaTypography.labelSmall, color = ElectricCyan)
            }
            Slider(
                value = value.coerceIn(0f, 1f),
                onValueChange = onValueChange,
                onValueChangeFinished = onValueChangeFinished,
                enabled = enabled
            )
        }
    }
}

private fun readBrightness(context: Context): Float? =
    try {
        (Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
            .toFloat() / MAX_BRIGHTNESS).coerceIn(0f, 1f)
    } catch (error: SettingNotFoundException) {
        null
    } catch (error: SecurityException) {
        null
    }

private fun openSystemPanel(
    context: Context,
    action: String,
    successMessage: String,
    onMessage: (String) -> Unit
) {
    try {
        context.startActivity(
            Intent(action).apply {
                if (action == Settings.ACTION_MANAGE_WRITE_SETTINGS) {
                    data = Uri.parse("package:${context.packageName}")
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        )
        onMessage(successMessage)
    } catch (error: ActivityNotFoundException) {
        onMessage("The corresponding Android Settings panel is unavailable.")
    } catch (error: SecurityException) {
        onMessage("Android did not allow opening that Settings panel.")
    }
}

private const val MAX_BRIGHTNESS = 255
