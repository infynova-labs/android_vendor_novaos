package com.infynova.novaagent.power

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context<
import android.content.Intent
import android.content.IntentFilter
import android.net.NetworkPolicyManager
import android.os.BatteryManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.weight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.triage.NotificationTriageRepository
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.util.Calendar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class NovaContextProfile(val displayName: String) {
    NONE("STANDARD"),
    WORK_COLLEGE("WORK / COLLEGE"),
    COMMUTE_DRIVING("COMMUTE / DRIVING"),
    NIGHT_SLEEP("NIGHT / SLEEP")
}

data class BatteryTelemetry(
    val levelPercent: Int? = null,
    val temperatureCelsius: Float? = null,
    val voltageMillivolts: Int? = null,
    val charging: Boolean = false,
    val updatedAtMillis: Long? = null
)

data class NovaProfileState(
    val profile: NovaContextProfile = NovaContextProfile.NONE,
    val dndActive: Boolean = false
)

data class ProfileOperationResult(
    val success: Boolean,
    val message: String
)

class NovaContextAndPowerEngine(
    context: Context,
    private val bharatController: com.infynova.novaagent.privacy.NovaBharatModeController
) {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val notificationManager = appContext.getSystemService(NotificationManager::class.java)
    private val profileMutex = Mutex()
    private val _battery = MutableStateFlow(BatteryTelemetry())
    private val _profileState = MutableStateFlow(NovaProfileState(readSavedProfile()))

    val battery: StateFlow<BatteryTelemetry> = _battery.asStateFlow()
    val profileState: StateFlow<NovaProfileState> = _profileState.asStateFlow()

    init {
        NotificationTriageRepository.setWorkFocusEnabled(
            _profileState.value.profile == NovaContextProfile.WORK_COLLEGE
        )
        refreshDndState()
    }

    fun updateBattery(intent: Intent, batteryManager: BatteryManager?) {
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        val managerCapacity =
            batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val temperature = intent.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val voltage = intent.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1)
        val percent = if (level >= 0 && scale > 0) {
            (level * 100 / scale).coerceIn(0, 100)
        } else {
            managerCapacity?.takeIf { it in 0..100 }
        }
        _battery.value = BatteryTelemetry(
            levelPercent = percent,
            temperatureCelsius = temperature.takeIf { it != Int.MIN_VALUE }?.div(10f),
            voltageMillivolts = voltage.takeIf { it > 0 },
            charging = plugged != 0 && (
                status == BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == BatteryManager.BATTERY_STATUS_FULL
                ),
            updatedAtMillis = System.currentTimeMillis()
        )
    }

    fun refreshDndState() {
        val active = try {
            val manager = notificationManager
            manager != null &&
                manager.isNotificationPolicyAccessGranted &&
                manager.currentInterruptionFilter ==
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } catch (_: SecurityException) {
            false
        }
        val current = _profileState.value
        val dndActive =
            current.profile == NovaContextProfile.WORK_COLLEGE && active
        if (current.dndActive != dndActive) {
            _profileState.value = current.copy(dndActive = dndActive)
        }
    }

    suspend fun activateProfile(target: NovaContextProfile): ProfileOperationResult =
        withContext(Dispatchers.IO) {
            profileMutex.withLock {
                KillSwitchController.checkActive()
                val current = _profileState.value.profile
                if (target == current) {
                    return@withLock ProfileOperationResult(
                        success = true,
                        message = "${target.displayName} is already active."
                    )
                }

                var enabledBharatForNight = false
                if (target == NovaContextProfile.NIGHT_SLEEP &&
                    !bharatController.status.value.enabled
                ) {
                    val result = bharatController.toggle()
                    if (!result.success || !bharatController.status.value.enabled) {
                        return@withLock ProfileOperationResult(
                            success = false,
                            message = "Night profile was not activated. ${result.message}"
                        )
                    }
                    enabledBharatForNight = true
                }

                var appliedWorkDnd = false
                var restoredWorkDnd = false
                if (target == NovaContextProfile.WORK_COLLEGE) {
                    val dndFailure = enableWorkDnd()
                    if (dndFailure != null) {
                        return@withLock ProfileOperationResult(false, dndFailure)
                    }
                    appliedWorkDnd = true
                } else if (current == NovaContextProfile.WORK_COLLEGE) {
                    val restoreFailure = restorePreviousDnd()
                    if (restoreFailure != null) {
                        return@withLock ProfileOperationResult(false, restoreFailure)
                    }
                    restoredWorkDnd = true
                }

                if (!preferences.edit().putString(KEY_PROFILE, target.name).commit()) {
                    val rollbackFailures = mutableListOf<String>()
                    if (appliedWorkDnd) {
                        restorePreviousDnd()?.let { rollbackFailures += it }
                    }
                    if (restoredWorkDnd) {
                        enableWorkDnd()?.let { rollbackFailures += it }
                    }
                    if (enabledBharatForNight) {
                        val rollback = bharatController.toggle()
                        if (!rollback.success || bharatController.status.value.enabled) {
                            rollbackFailures += "Bharat Mode rollback failed: ${rollback.message}"
                        }
                    }
                    return@withLock ProfileOperationResult(
                        false,
                        buildString {
                            append("Could not save the selected OS profile.")
                            if (rollbackFailures.isNotEmpty()) {
                                append(" Rollback incomplete: ")
                                append(rollbackFailures.joinToString("; "))
                            }
                        }
                    )
                }
                _profileState.value = NovaProfileState(
                    profile = target,
                    dndActive = target == NovaContextProfile.WORK_COLLEGE &&
                        isPriorityDndActive()
                )
                NotificationTriageRepository.setWorkFocusEnabled(
                    target == NovaContextProfile.WORK_COLLEGE
                )
                ProfileOperationResult(
                    success = true,
                    message = when (target) {
                        NovaContextProfile.NONE ->
                            if (current == NovaContextProfile.NIGHT_SLEEP) {
                                "Standard profile active. Bharat Mode remains enabled until you turn it off."
                            } else {
                                "Standard profile active."
                            }
                        NovaContextProfile.WORK_COLLEGE ->
                            "Work / College profile active. DND and NEEDS_ACTION / PEOPLE filtering verified."
                        NovaContextProfile.COMMUTE_DRIVING ->
                            "Commute profile active. Home is now high-contrast and voice-first."
                        NovaContextProfile.NIGHT_SLEEP ->
                            "Night / Sleep profile active. Bharat Mode tracker lockdown is verified."
                    }
                )
            }
        }

    private fun enableWorkDnd(): String? {
        KillSwitchController.checkActive()
        val manager = notificationManager
            ?: return "Notification policy service is unavailable; Work mode was not changed."
        if (!manager.isNotificationPolicyAccessGranted) {
            return "Grant NovaAgent Do Not Disturb access in Android settings, then retry Work mode."
        }
        val previousFilter = try {
            manager.currentInterruptionFilter
        } catch (error: SecurityException) {
            return "Android denied the current DND state; Work mode was not changed."
        }
        val saved = preferences.edit()
            .putInt(KEY_PREVIOUS_DND_FILTER, previousFilter)
            .putBoolean(KEY_DND_SNAPSHOT, true)
            .commit()
        if (!saved) return "Could not save the prior DND state; Work mode was not changed."
        return try {
            manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            if (manager.currentInterruptionFilter !=
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            ) {
                throw IllegalStateException("Android did not apply Priority Do Not Disturb.")
            }
            null
        } catch (error: SecurityException) {
            val rollback = restorePreviousDnd()
            "Android denied Do Not Disturb. Work mode was not activated." +
                (rollback?.let { " $it" } ?: "")
        } catch (error: IllegalStateException) {
            val rollback = restorePreviousDnd()
            (error.message ?: "Android did not apply Do Not Disturb.") +
                (rollback?.let { " $it" } ?: "")
        }
    }

    private fun restorePreviousDnd(): String? {
        if (!preferences.getBoolean(KEY_DND_SNAPSHOT, false)) return null
        val manager = notificationManager
            ?: return "Notification policy service is unavailable; Work mode remains active."
        if (!manager.isNotificationPolicyAccessGranted) {
            return "DND access was revoked. Restore Android notification-policy access before leaving Work mode."
        }
        return try {
            val previous = preferences.getInt(
                KEY_PREVIOUS_DND_FILTER,
                NotificationManager.INTERRUPTION_FILTER_ALL
            )
            if (manager.currentInterruptionFilter ==
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
            ) {
                manager.setInterruptionFilter(previous)
            }
            if (!preferences.edit()
                    .remove(KEY_PREVIOUS_DND_FILTER)
                    .putBoolean(KEY_DND_SNAPSHOT, false)
                    .commit()
            ) {
                return "Android DND was restored, but the prior-state record could not be cleared."
            }
            null
        } catch (error: SecurityException) {
            "Android denied restoring the prior DND state."
        }
    }

    private fun isPriorityDndActive(): Boolean = try {
        notificationManager?.let { manager ->
            manager.isNotificationPolicyAccessGranted &&
                manager.currentInterruptionFilter ==
                NotificationManager.INTERRUPTION_FILTER_PRIORITY
        } == true
    } catch (_: SecurityException) {
        false
    }

    private fun readSavedProfile(): NovaContextProfile {
        val stored = preferences.getString(KEY_PROFILE, null) ?: return NovaContextProfile.NONE
        return try {
            NovaContextProfile.valueOf(stored)
        } catch (error: IllegalArgumentException) {
            Log.w(TAG, "Discarding an unknown saved context profile.", error)
            preferences.edit().remove(KEY_PROFILE).commit()
            NovaContextProfile.NONE
        }
    }

    companion object {
        private const val PREFERENCES_NAME = "nova_context_profiles"
        private const val KEY_PROFILE = "active_profile"
        private const val KEY_PREVIOUS_DND_FILTER = "previous_dnd_filter"
        private const val KEY_DND_SNAPSHOT = "dnd_snapshot_saved"
        private const val TAG = "NovaPowerEngine"
    }
}

@Composable
fun NovaContextAndPowerScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val engine = remember { application.contextAndPowerEngine }
    val killSwitchActive by KillSwitchController.isActive.collectAsState()
    val battery by engine.battery.collectAsState()
    val profileState by engine.profileState.collectAsState()
    val bharatStatus by application.bharatModeController.status.collectAsState()
    val scope = rememberCoroutineScope()
    val batteryManager = remember { context.getSystemService(BatteryManager::class.java) }
    val notificationManager = remember { context.getSystemService(NotificationManager::class.java) }
    val networkPolicy = remember { context.getSystemService(NetworkPolicyManager::class.java) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var dndAccess by remember {
        mutableStateOf(notificationManager?.isNotificationPolicyAccessGranted == true)
    }
    var dataRestricted by remember { mutableStateOf<Boolean?>(null) }
    var backgroundSyncEnabled by remember { mutableStateOf<Boolean?>(null) }
    var busy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    val dndSettingsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        dndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
        engine.refreshDndState()
    }

    fun refreshSystemControls() {
        dndAccess = notificationManager?.isNotificationPolicyAccessGranted == true
        dataRestricted = try {
            networkPolicy?.restrictBackground
        } catch (_: SecurityException) {
            null
        }
        backgroundSyncEnabled = try {
            ContentResolver.getMasterSyncAutomatically()
        } catch (_: SecurityException) {
            null
        }
        engine.refreshDndState()
    }

    fun requestDndAccess() {
        try {
            dndSettingsLauncher.launch(
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
            )
            statusMessage = "Enable Do Not Disturb access for NovaAgent, then activate Work mode."
        } catch (error: android.content.ActivityNotFoundException) {
            statusMessage = "Android notification-policy settings are unavailable."
        } catch (error: SecurityException) {
            statusMessage = "Android denied opening notification-policy settings."
        }
    }

    fun activateProfile(profile: NovaContextProfile) {
        if (profile == NovaContextProfile.WORK_COLLEGE && !dndAccess) {
            requestDndAccess()
            return
        }
        scope.launch {
            busy = true
            try {
                val result = engine.activateProfile(profile)
                statusMessage = result.message
            } catch (error: CancellationException) {
                throw error
            } catch (error: SecurityException) {
                statusMessage = "Profile was not changed: Android denied a required system operation."
            } catch (error: IllegalStateException) {
                statusMessage = "Profile was not changed: ${error.message ?: "system operation failed."}"
            } finally {
                busy = false
                refreshSystemControls()
            }
        }
    }

    DisposableEffect(context) {
        val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent != null) engine.updateBattery(intent, batteryManager)
            }
        }
        val sticky = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            context.registerReceiver(receiver, filter)
        }
        sticky?.let { receiver.onReceive(context, it) }
        onDispose { context.unregisterReceiver(receiver) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            refreshSystemControls()
            kotlinx.coroutines.delay(2_000L)
        }
    }

    val suggestion = suggestedProfile(now, battery.charging, profileState.profile)
    val temperature = battery.temperatureCelsius
    val thermalMessage = when {
        temperature == null -> "Thermal sensor data is unavailable."
        temperature >= CRITICAL_TEMPERATURE_C ->
            "CRITICAL THERMAL LOAD  ·  Pause intensive work and disconnect power if safe."
        temperature >= WARM_TEMPERATURE_C ->
            "THERMAL WARNING  ·  Device is warmer than the normal operating range."
        else -> "THERMAL STATE  ·  WITHIN NORMAL RANGE"
    }
    val thermalWarning = temperature != null && temperature >= WARM_TEMPERATURE_C

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("CONTEXT & POWER", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Hardware readings are local. Profiles change only the controls listed below.",
            style = NovaTypography.bodySmall,
            color = SlateMuted
        )
        com.infynova.novaagent.apps.AppsInstinctCommandBar(onVoiceInput)

        PowerCard("HARDWARE TELEMETRY") {
            Text(
                battery.levelPercent?.let { "BATTERY  ·  $it%" } ?: "BATTERY  ·  UNAVAILABLE",
                style = telemetryStyle(),
                color = ElectricCyan
            )
            Text(
                temperature?.let { "TEMPERATURE  ·  ${String.format(java.util.Locale.ROOT, "%.1f", it)} °C" }
                    ?: "TEMPERATURE  ·  UNAVAILABLE",
                style = telemetryStyle(),
                color = if (thermalWarning) SensorAmber else AlabasterInk
            )
            Text(
                battery.voltageMillivolts?.let { "VOLTAGE  ·  $it mV" }
                    ?: "VOLTAGE  ·  UNAVAILABLE",
                style = telemetryStyle(),
                color = AlabasterInk
            )
            Text(
                "CHARGING  ·  ${if (battery.charging) "YES" else "NO"}",
                style = telemetryStyle(),
                color = if (battery.charging) ElectricCyan else SlateMuted
            )
            Text(
                thermalMessage,
                style = NovaTypography.bodySmall,
                color = if (thermalWarning) SensorAmber else SlateMuted,
                modifier = Modifier.padding(top = 3.dp)
            )
            if (battery.charging && profileState.profile == NovaContextProfile.NIGHT_SLEEP) {
                Text(
                    "OVERNIGHT CHARGE MONITOR  ·  NovaOS has no charger hardware limit control; charging remains managed by Android and the device.",
                    style = NovaTypography.bodySmall,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
            if (battery.charging &&
                profileState.profile == NovaContextProfile.NIGHT_SLEEP &&
                (battery.levelPercent == 100 || (temperature ?: 0f) >= WARM_TEMPERATURE_C)
            ) {
                Text(
                    "OVERNIGHT CHARGE ALERT  ·  Battery is full or warm. NovaOS cannot limit charger hardware; check the device and unplug if appropriate.",
                    style = NovaTypography.bodySmall,
                    color = SensorAmber,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
            Text(
                battery.updatedAtMillis?.let {
                    "UPDATED  ·  ${android.text.format.DateFormat.format("HH:mm:ss", it)}"
                }?.toString() ?: "Waiting for battery telemetry…",
                style = NovaTypography.labelSmall,
                color = SlateMuted
            )
        }

        PowerCard("BACKGROUND ACTIVITY") {
            PowerSwitchRow(
                title = "BACKGROUND SYNC",
                detail = when (backgroundSyncEnabled) {
                    true -> "Account sync is allowed by Android."
                    false -> "Background account sync is restricted."
                    null -> "Sync state is unavailable."
                },
                checked = backgroundSyncEnabled == true,
                enabled = backgroundSyncEnabled != null && !busy && !killSwitchActive
            ) { requested ->
                scope.launch {
                    busy = true
                    try {
                        KillSwitchController.checkActive()
                        withContext(Dispatchers.IO) {
                            ContentResolver.setMasterSyncAutomatically(requested)
                            check(ContentResolver.getMasterSyncAutomatically() == requested) {
                                "Android did not apply the sync setting."
                            }
                        }
                        statusMessage = if (requested) "Background sync enabled." else "Background sync restricted."
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: SecurityException) {
                        statusMessage = "Background sync was not changed: Android denied permission."
                    } catch (error: IllegalStateException) {
                        statusMessage = "Background sync was not changed: " +
                            (error.message ?: "permission unavailable.")
                    } finally {
                        busy = false
                        refreshSystemControls()
                    }
                }
            }
            PowerSwitchRow(
                title = "RESTRICT BACKGROUND DATA",
                detail = when (dataRestricted) {
                    true -> "Android Data Saver is restricting background network use."
                    false -> "Background data is not restricted."
                    null -> "Network policy state is unavailable."
                },
                checked = dataRestricted == true,
                enabled = dataRestricted != null && !busy &&
                    !bharatStatus.enabled && !killSwitchActive
            ) { requested ->
                val manager = networkPolicy
                if (manager == null) {
                    statusMessage = "Network policy service is unavailable."
                } else {
                    scope.launch {
                        busy = true
                        try {
                            KillSwitchController.checkActive()
                            withContext(Dispatchers.IO) {
                                manager.setRestrictBackground(requested)
                                check(manager.restrictBackground == requested) {
                                    "Android did not apply the background data policy."
                                }
                            }
                            statusMessage = if (requested) {
                                "Background data restriction enabled."
                            } else {
                                "Background data restriction disabled."
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: SecurityException) {
                            statusMessage = "Background data policy was not changed: Android denied permission."
                        } catch (error: IllegalStateException) {
                            statusMessage = "Background data policy was not changed: " +
                                (error.message ?: "system permission unavailable.")
                        } finally {
                            busy = false
                            refreshSystemControls()
                        }
                    }
                }
            }
            if (bharatStatus.enabled) {
                Text(
                    "Background data restriction is managed by Bharat Mode while it is active.",
                    style = NovaTypography.bodySmall,
                    color = ElectricCyan
                )
            }
        }

        PowerCard("CONTEXT PROFILES") {
            Text(
                "ACTIVE  ·  ${profileState.profile.displayName}",
                style = telemetryStyle(),
                color = ElectricCyan
            )
            if (profileState.profile == NovaContextProfile.WORK_COLLEGE) {
                Text(
                    "DND  ·  ${if (profileState.dndActive) "VERIFIED" else "NOT ACTIVE"}  ·  " +
                        "notifications filtered to NEEDS_ACTION and PEOPLE",
                    style = NovaTypography.bodySmall,
                    color = if (profileState.dndActive) ElectricCyan else SensorAmber
                )
            }
            if (suggestion != null) {
                Text(
                    triggerDescription(suggestion),
                    style = NovaTypography.bodySmall,
                    color = SlateMuted
                )
                Button(
                    onClick = { activateProfile(suggestion) },
                    enabled = !busy && !killSwitchActive,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text("REVIEW & ACTIVATE ${suggestion.displayName}", color = ObsidianCanvas)
                }
            }
            Text(
                "Trigger suggestions use only local time and charging state; they never activate a profile without your tap. Commute mode is manual and does not use location or activity tracking.",
                style = NovaTypography.bodySmall,
                color = SlateMuted
            )
            ProfileButton(
                profile = NovaContextProfile.WORK_COLLEGE,
                selected = profileState.profile == NovaContextProfile.WORK_COLLEGE,
                enabled = !busy && !killSwitchActive,
                detail = "Priority DND + NEEDS_ACTION / PEOPLE notification filter"
            ) { activateProfile(toggleTarget(profileState.profile, NovaContextProfile.WORK_COLLEGE)) }
            ProfileButton(
                profile = NovaContextProfile.COMMUTE_DRIVING,
                selected = profileState.profile == NovaContextProfile.COMMUTE_DRIVING,
                enabled = !busy && !killSwitchActive,
                detail = "High-contrast, large voice controls on NovaOS Home"
            ) { activateProfile(toggleTarget(profileState.profile, NovaContextProfile.COMMUTE_DRIVING)) }
            ProfileButton(
                profile = NovaContextProfile.NIGHT_SLEEP,
                selected = profileState.profile == NovaContextProfile.NIGHT_SLEEP,
                enabled = !busy && !killSwitchActive,
                detail = "OLED dim / monochrome hint + Bharat Mode tracker lockdown"
            ) { activateProfile(toggleTarget(profileState.profile, NovaContextProfile.NIGHT_SLEEP)) }
            if (!dndAccess) {
                Button(
                    onClick = { requestDndAccess() },
                    enabled = !killSwitchActive,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CarbonElevated,
                        contentColor = AlabasterInk
                    )
                ) {
                    Text("GRANT DND ACCESS")
                }
            }
            if (profileState.profile == NovaContextProfile.NIGHT_SLEEP) {
                if (!bharatStatus.enabled) {
                    Text(
                        "TRACKER LOCKDOWN OFF  ·  Bharat Mode was turned off separately.",
                        style = NovaTypography.bodySmall,
                        color = SensorAmber
                    )
                }
                Text(
                    "Display hint only: NovaOS does not silently change system brightness or accessibility grayscale settings.",
                    style = NovaTypography.bodySmall,
                    color = SlateMuted
                )
            }
        }

        statusMessage?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.contains("not ", true) ||
                    it.contains("denied", true) ||
                    it.contains("unavailable", true)
                ) SensorAmber else SlateMuted
            )
        }
    }
}

@Composable
private fun PowerCard(
    title: String,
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
            content()
        }
    }
}

@Composable
private fun PowerSwitchRow(
    title: String,
    detail: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, style = NovaTypography.labelSmall, color = AlabasterInk)
            Text(detail, style = NovaTypography.bodySmall, color = SlateMuted)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@Composable
private fun ProfileButton(
    profile: NovaContextProfile,
    selected: Boolean,
    enabled: Boolean,
    detail: String,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.5.dp,
                if (selected) ElectricCyan else HairlineStroke,
                RoundedCornerShape(14.dp)
            ),
        shape = RoundedCornerShape(14.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color(0xFF0C2529) else CarbonElevated,
            contentColor = if (selected) ElectricCyan else AlabasterInk
        )
    ) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                if (selected) "${profile.displayName} · ACTIVE" else profile.displayName,
                style = NovaTypography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(detail, style = NovaTypography.bodySmall, color = SlateMuted)
        }
    }
}

@Composable
private fun telemetryStyle() = NovaTypography.labelMedium.copy(
    fontFamily = FontFamily.Monospace,
    fontFeatureSettings = "tnum",
    letterSpacing = 0.sp
)

private fun toggleTarget(
    current: NovaContextProfile,
    target: NovaContextProfile
): NovaContextProfile =
    if (current == target) NovaContextProfile.NONE else target

private fun suggestedProfile(
    nowMillis: Long,
    charging: Boolean,
    activeProfile: NovaContextProfile
): NovaContextProfile? {
    val calendar = Calendar.getInstance().apply { timeInMillis = nowMillis }
    val hour = calendar.get(Calendar.HOUR_OF_DAY)
    if (charging && (hour >= 22 || hour < 6) &&
        activeProfile != NovaContextProfile.NIGHT_SLEEP
    ) {
        return NovaContextProfile.NIGHT_SLEEP
    }
    val dayOfWeek = calendar.get(Calendar.DAY_OF_WEEK)
    val weekday = dayOfWeek != Calendar.SATURDAY && dayOfWeek != Calendar.SUNDAY
    return if (
        weekday && hour in 8..17 &&
        activeProfile == NovaContextProfile.NONE
    ) {
        NovaContextProfile.WORK_COLLEGE
    } else {
        null
    }
}

private fun triggerDescription(profile: NovaContextProfile): String = when (profile) {
    NovaContextProfile.WORK_COLLEGE ->
        "LOCAL SUGGESTION  ·  Weekday work/college hours detected."
    NovaContextProfile.NIGHT_SLEEP ->
        "LOCAL SUGGESTION  ·  Night hours and charging detected."
    else -> "LOCAL CONTEXT SUGGESTION"
}

private const val WARM_TEMPERATURE_C = 40f
private const val CRITICAL_TEMPERATURE_C = 45f
