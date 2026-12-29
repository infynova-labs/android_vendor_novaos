package com.infynova.novaagent.privacy

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.NetworkPolicyManager
import android.net.VpnService
import android.provider.Settings
import com.infynova.novaagent.agent.BharatModeController
import com.infynova.novaagent.agent.BharatModeOperationResult
import com.infynova.novaagent.core.KillSwitchController
import java.io.Closeable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout

data class BharatModeStatus(
    val enabled: Boolean = false,
    val trackerFilteringActive: Boolean = false,
    val dataSaverEnabled: Boolean = false,
    val elderFontScaleEnabled: Boolean = false,
    val piiScrubbingEnabled: Boolean = true,
    val lastError: String? = null
)

class NovaBharatModeController(context: Context) : BharatModeController, Closeable {
    private val appContext = context.applicationContext
    private val preferences = appContext.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val operationMutex = Mutex()
    private val _status = MutableStateFlow(BharatModeStatus())
    val status: StateFlow<BharatModeStatus> = _status.asStateFlow()

    init {
        controllerScope.launch {
            TrackerVpnStatusBus.status.collect { refreshStatus() }
        }
        refreshStatus()
    }

    override suspend fun toggle(): BharatModeOperationResult = operationMutex.withLock {
        if (preferences.getBoolean(KEY_MODE_ENABLED, false)) disableBharatMode()
        else enableBharatMode()
    }

    suspend fun toggleTrackerFiltering(): BharatModeOperationResult = operationMutex.withLock {
        if (preferences.getBoolean(KEY_MODE_ENABLED, false)) {
            failure(
                "Tracker filtering is required by Bharat Mode. Turn off Bharat Mode to disable it.",
                emptyList()
            )
        } else if (TrackerVpnStatusBus.status.value.state == TrackerVpnState.RUNNING) {
            stopTrackerVpn()
        } else {
            startTrackerVpn()
        }
    }

    suspend fun restoreAfterBoot(): BharatModeOperationResult? = operationMutex.withLock {
        if (!preferences.getBoolean(KEY_MODE_ENABLED, false)) return@withLock null

        val vpnConsent = try {
            VpnService.prepare(appContext)
        } catch (error: SecurityException) {
            val message = "Bharat Mode could not verify VPN authorization after boot."
            refreshStatus(message)
            return@withLock BharatModeOperationResult(false, message = message)
        }
        if (vpnConsent != null) {
            val result = disableBharatMode()
            val message = if (result.success) {
                "VPN authorization was revoked. Bharat Mode was disabled and prior settings were restored."
            } else {
                "VPN authorization was revoked. Bharat Mode could not fully restore prior settings: ${result.message}"
            }
            refreshStatus(message)
            return@withLock result.copy(message = message)
        }

        when (TrackerVpnStatusBus.status.value.state) {
            TrackerVpnState.RUNNING -> {
                refreshStatus()
                return@withLock if (_status.value.enabled) {
                    BharatModeOperationResult(
                        true,
                        message = "Bharat Mode was already active after boot."
                    )
                } else {
                    val message = "The VPN is running, but Bharat Mode settings are only partially active."
                    refreshStatus(message)
                    BharatModeOperationResult(false, message = message)
                }
            }
            TrackerVpnState.STARTING -> {
                return@withLock BharatModeOperationResult(
                    true,
                    message = "Bharat Mode VPN startup is already in progress."
                )
            }
            TrackerVpnState.STOPPED,
            TrackerVpnState.ERROR -> Unit
        }

        return@withLock try {
            KillSwitchController.checkActive()
            startVpnService()
            BharatModeOperationResult(
                true,
                message = "Bharat Mode VPN restart requested after boot; active status will update when verified."
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: SecurityException) {
            val message = "Android denied restarting the Bharat Mode VPN after boot."
            refreshStatus(message)
            BharatModeOperationResult(false, message = message)
        } catch (error: IllegalStateException) {
            val message = "Bharat Mode VPN could not restart after boot: " +
                (error.message ?: "Android rejected the service start.")
            refreshStatus(message)
            BharatModeOperationResult(false, message = message)
        }
    }

    override fun close() {
        controllerScope.cancel()
    }

    private suspend fun enableBharatMode(): BharatModeOperationResult {
        val steps = mutableListOf<String>()
        val permissions = mutableListOf<String>()
        val networkPolicy = appContext.getSystemService(NetworkPolicyManager::class.java)
            ?: return failure("Network policy service is unavailable.", steps)

        if (!Settings.System.canWrite(appContext)) {
            return failure(
                "Grant NovaAgent write access to system settings, then retry Bharat Mode.",
                steps,
                handoff = openWriteSettings()
            )
        }
        permissions += android.Manifest.permission.WRITE_SETTINGS
        permissions += android.Manifest.permission.ACCESS_NETWORK_STATE
        permissions += android.Manifest.permission.INTERNET

        val previousDataSaver = try {
            networkPolicy.restrictBackground
        } catch (error: SecurityException) {
            return failure(
                "NovaAgent lacks network-policy access; Bharat Mode was not changed.",
                steps,
                permission = MANAGE_NETWORK_POLICY
            )
        }
        permissions += MANAGE_NETWORK_POLICY
        permissions += android.Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE

        val previousFontScale = try {
            Settings.System.getFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                DEFAULT_FONT_SCALE
            )
        } catch (error: SecurityException) {
            return failure(
                "System font scale could not be read; Bharat Mode was not changed.",
                steps,
                permission = android.Manifest.permission.WRITE_SETTINGS
            )
        }

        val vpnConsent = try {
            VpnService.prepare(appContext)
        } catch (error: SecurityException) {
            return failure("Android denied local VPN preparation.", steps)
        }
        if (vpnConsent != null) {
            return failure(
                "Approve NovaOS Privacy Firewall in the Android VPN prompt, then retry Bharat Mode.",
                steps,
                handoff = launchSystemIntent(vpnConsent)
            )
        }

        KillSwitchController.checkActive()
        if (!preferences.edit()
                .putBoolean(KEY_PREVIOUS_DATA_SAVER, previousDataSaver)
                .putFloat(KEY_PREVIOUS_FONT_SCALE, previousFontScale)
                .putBoolean(KEY_MODE_ENABLED, true)
                .commit()
        ) {
            return failure("Could not save the settings needed to restore Bharat Mode.", steps)
        }

        try {
            KillSwitchController.checkActive()
            networkPolicy.setRestrictBackground(true)
            check(networkPolicy.restrictBackground) { "Android did not enable Data Saver." }
            steps += "Android Data Saver enabled and verified."

            KillSwitchController.checkActive()
            check(Settings.System.putFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                ELDER_FONT_SCALE
            )) { "Android rejected the elder-friendly font scale." }
            val appliedFontScale = Settings.System.getFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                DEFAULT_FONT_SCALE
            )
            check(kotlin.math.abs(appliedFontScale - ELDER_FONT_SCALE) < FONT_SCALE_EPSILON) {
                "Android did not apply the 1.25 font scale."
            }
            steps += "System font scale set to 1.25 and verified."

            KillSwitchController.checkActive()
            startVpnService()
            awaitVpnState(TrackerVpnState.RUNNING)
            steps += "Local DNS tracker filtering VPN is running."

            KillSwitchController.checkActive()
            check(preferences.edit().putBoolean(KEY_MODE_ENABLED, true).commit()) {
                "Could not persist Bharat Mode state."
            }
            refreshStatus()
            return BharatModeOperationResult(
                success = true,
                message = "Bharat Mode is active: local IPv4 DNS filtering, Data Saver, and 1.25 font scale verified. IPv6, direct-IP, and encrypted-DNS trackers may bypass filtering.",
                steps = steps,
                permissionsUsed = permissions
            )
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                rollbackEnable(networkPolicy, previousDataSaver, previousFontScale, steps)
            }
            throw error
        } catch (error: Exception) {
            val rollbackErrors = rollbackEnable(networkPolicy, previousDataSaver, previousFontScale, steps)
            val detail = error.message ?: "An Android system operation failed."
            return BharatModeOperationResult(
                success = false,
                message = if (rollbackErrors.isEmpty()) {
                    "Bharat Mode failed and prior settings were restored: $detail"
                } else {
                    "Bharat Mode failed: $detail. Restore incomplete: ${rollbackErrors.joinToString("; ")}"
                },
                steps = steps,
                permissionsUsed = permissions
            ).also { refreshStatus(it.message) }
        }
    }

    private suspend fun disableBharatMode(): BharatModeOperationResult {
        val steps = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val networkPolicy = appContext.getSystemService(NetworkPolicyManager::class.java)

        try {
            KillSwitchController.checkActive()
            stopVpnService()
            steps += "Local DNS tracker filtering VPN stopped."
        } catch (error: CancellationException) {
            refreshStatus("Bharat Mode was paused; re-run the command to finish restoring prior settings.")
            throw error
        } catch (error: Exception) {
            errors += "VPN: ${error.message ?: "could not stop"}"
        }

        if (networkPolicy == null) {
            errors += "Network policy service is unavailable."
        } else {
            try {
                KillSwitchController.checkActive()
                val previous = preferences.getBoolean(KEY_PREVIOUS_DATA_SAVER, false)
                networkPolicy.setRestrictBackground(previous)
                check(networkPolicy.restrictBackground == previous) {
                    "Data Saver restore could not be verified."
                }
                steps += "Data Saver restored to its prior setting."
            } catch (error: CancellationException) {
                refreshStatus("Bharat Mode was paused; re-run the command to finish restoring prior settings.")
                throw error
            } catch (error: Exception) {
                errors += "Data Saver: ${error.message ?: "could not restore"}"
            }
        }

        try {
            KillSwitchController.checkActive()
            val previousFontScale = preferences.getFloat(KEY_PREVIOUS_FONT_SCALE, DEFAULT_FONT_SCALE)
            check(Settings.System.putFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                previousFontScale
            )) { "System rejected the previous font scale." }
            val restoredFontScale = Settings.System.getFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                DEFAULT_FONT_SCALE
            )
            check(kotlin.math.abs(restoredFontScale - previousFontScale) < FONT_SCALE_EPSILON) {
                "Font scale restore could not be verified."
            }
            steps += "Font scale restored to its prior value."
        } catch (error: CancellationException) {
            refreshStatus("Bharat Mode was paused; re-run the command to finish restoring prior settings.")
            throw error
        } catch (error: Exception) {
            errors += "Font scale: ${error.message ?: "could not restore"}"
        }

        if (errors.isEmpty()) {
            check(preferences.edit()
                .remove(KEY_PREVIOUS_DATA_SAVER)
                .remove(KEY_PREVIOUS_FONT_SCALE)
                .putBoolean(KEY_MODE_ENABLED, false)
                .commit()
            ) { "Could not persist Bharat Mode disabled state." }
            refreshStatus()
            return BharatModeOperationResult(
                success = true,
                message = "Bharat Mode disabled; prior Data Saver and font scale settings were restored.",
                steps = steps,
                permissionsUsed = listOf(
                    MANAGE_NETWORK_POLICY,
                    android.Manifest.permission.WRITE_SETTINGS
                )
            )
        }

        val message = "Bharat Mode is only partially disabled: ${errors.joinToString("; ")}"
        refreshStatus(message)
        return BharatModeOperationResult(
            success = false,
            message = message,
            steps = steps + errors,
            permissionsUsed = listOf(
                MANAGE_NETWORK_POLICY,
                android.Manifest.permission.WRITE_SETTINGS
            )
        )
    }

    private suspend fun startTrackerVpn(): BharatModeOperationResult {
        val consent = try {
            VpnService.prepare(appContext)
        } catch (error: SecurityException) {
            return failure("Android denied local VPN preparation.", emptyList())
        }
        if (consent != null) {
            val launched = launchSystemIntent(consent)
            return BharatModeOperationResult(
                success = false,
                handoff = launched,
                message = if (launched) {
                    "Approve the Android VPN prompt, then tap Privacy Firewall again. Filtering is not active yet."
                } else {
                    "The Android VPN consent screen could not be opened."
                },
                steps = listOf("Requested Android VPN consent; filtering remains off.")
            )
        }

        return try {
            KillSwitchController.checkActive()
            startVpnService()
            awaitVpnState(TrackerVpnState.RUNNING)
            refreshStatus()
            BharatModeOperationResult(
                success = true,
                message = "Local IPv4 DNS tracker filtering is running. IPv6, direct-IP, and encrypted-DNS trackers may bypass it.",
                steps = listOf("Local DNS tracker filtering VPN started and verified."),
                permissionsUsed = listOf(
                    android.Manifest.permission.FOREGROUND_SERVICE_SPECIAL_USE,
                    android.Manifest.permission.ACCESS_NETWORK_STATE,
                    android.Manifest.permission.INTERNET
                )
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val message = "Tracker filtering did not start: ${error.message ?: "Android rejected the request."}"
            refreshStatus(message)
            BharatModeOperationResult(false, message = message, steps = listOf(message))
        }
    }

    private suspend fun stopTrackerVpn(): BharatModeOperationResult =
        try {
            KillSwitchController.checkActive()
            stopVpnService()
            refreshStatus()
            BharatModeOperationResult(
                success = true,
                message = "Local DNS tracker filtering stopped.",
                steps = listOf("Local tracker filtering VPN stopped.")
            )
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val message = "Tracker filtering could not be stopped: ${error.message ?: "Android rejected the request."}"
            refreshStatus(message)
            BharatModeOperationResult(false, message = message, steps = listOf(message))
        }

    private suspend fun rollbackEnable(
        networkPolicy: NetworkPolicyManager,
        previousDataSaver: Boolean,
        previousFontScale: Float,
        steps: MutableList<String>
    ): List<String> {
        val errors = mutableListOf<String>()
        try {
            stopVpnService()
            steps += "Rollback stopped the local filtering VPN."
        } catch (error: Exception) {
            errors += "VPN stop: ${error.message ?: "failed"}"
        }
        try {
            networkPolicy.setRestrictBackground(previousDataSaver)
            check(networkPolicy.restrictBackground == previousDataSaver)
            steps += "Rollback restored the previous Data Saver setting."
        } catch (error: Exception) {
            errors += "Data Saver restore: ${error.message ?: "failed"}"
        }
        try {
            check(Settings.System.putFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                previousFontScale
            ))
            val restoredFontScale = Settings.System.getFloat(
                appContext.contentResolver,
                Settings.System.FONT_SCALE,
                DEFAULT_FONT_SCALE
            )
            check(kotlin.math.abs(restoredFontScale - previousFontScale) < FONT_SCALE_EPSILON)
            steps += "Rollback restored the previous font scale."
        } catch (error: Exception) {
            errors += "Font scale restore: ${error.message ?: "failed"}"
        }
        val editor = preferences.edit()
        if (errors.isEmpty()) {
            editor.remove(KEY_PREVIOUS_DATA_SAVER)
                .remove(KEY_PREVIOUS_FONT_SCALE)
                .putBoolean(KEY_MODE_ENABLED, false)
        } else {
            editor.putBoolean(KEY_MODE_ENABLED, true)
        }
        check(editor.commit()) { "Could not persist Bharat Mode rollback state." }
        return errors
    }

    private fun startVpnService() {
        val intent = Intent(appContext, NovaTrackerVpnService::class.java)
            .setAction(NovaTrackerVpnService.ACTION_START)
        appContext.startForegroundService(intent)
    }

    private suspend fun stopVpnService() {
        if (TrackerVpnStatusBus.status.value.state == TrackerVpnState.STOPPED) return
        val intent = Intent(appContext, NovaTrackerVpnService::class.java)
            .setAction(NovaTrackerVpnService.ACTION_STOP)
        appContext.startService(intent)
        awaitVpnState(TrackerVpnState.STOPPED)
    }

    private suspend fun awaitVpnState(expected: TrackerVpnState) {
        try {
            withTimeout(VPN_STATE_TIMEOUT_MILLIS) {
                TrackerVpnStatusBus.status.first { it.state == expected || it.state == TrackerVpnState.ERROR }
                    .also { status ->
                        if (status.state == TrackerVpnState.ERROR) {
                            error(status.error ?: "The local VPN reported an error.")
                        }
                    }
            }
        } catch (error: TimeoutCancellationException) {
            throw IllegalStateException("Timed out waiting for the local VPN to become $expected.", error)
        }
    }

    private fun launchSystemIntent(intent: Intent): Boolean =
        try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (error: ActivityNotFoundException) {
            false
        } catch (error: SecurityException) {
            false
        }

    private fun openWriteSettings(): Boolean =
        try {
            val intent = Intent(
                Settings.ACTION_MANAGE_WRITE_SETTINGS,
                android.net.Uri.parse("package:${appContext.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (error: ActivityNotFoundException) {
            false
        } catch (error: SecurityException) {
            false
        }

    private fun failure(
        message: String,
        steps: List<String>,
        handoff: Boolean = false,
        permission: String? = null
    ): BharatModeOperationResult {
        val permissions = permission?.let(::listOf) ?: emptyList()
        refreshStatus(message)
        return BharatModeOperationResult(
            success = false,
            handoff = handoff,
            message = message,
            steps = steps,
            permissionsUsed = permissions
        )
    }

    private fun refreshStatus(error: String? = null) {
        val trackerFilteringActive =
            TrackerVpnStatusBus.status.value.state == TrackerVpnState.RUNNING
        val statusErrors = mutableListOf<String>()
        val dataSaverEnabled = try {
            appContext.getSystemService(NetworkPolicyManager::class.java)?.restrictBackground == true
        } catch (readError: SecurityException) {
            statusErrors += "Data Saver status is unavailable: ${readError.message ?: "permission denied"}"
            false
        }
        val elderFontScaleEnabled = try {
            kotlin.math.abs(
                Settings.System.getFloat(
                    appContext.contentResolver,
                    Settings.System.FONT_SCALE,
                    DEFAULT_FONT_SCALE
                ) - ELDER_FONT_SCALE
            ) < FONT_SCALE_EPSILON
        } catch (readError: SecurityException) {
            statusErrors += "Font scale status is unavailable: ${readError.message ?: "permission denied"}"
            false
        }
        val modeRequested = preferences.getBoolean(KEY_MODE_ENABLED, false)
        val isEnabled = modeRequested && trackerFilteringActive &&
            dataSaverEnabled && elderFontScaleEnabled
        _status.value = BharatModeStatus(
            enabled = isEnabled,
            trackerFilteringActive = trackerFilteringActive,
            dataSaverEnabled = dataSaverEnabled,
            elderFontScaleEnabled = elderFontScaleEnabled,
            piiScrubbingEnabled = true,
            lastError = error
                ?: statusErrors.takeIf { it.isNotEmpty() }?.joinToString("; ")
                ?: TrackerVpnStatusBus.status.value.error
                ?: if (modeRequested && !isEnabled) {
                    "Bharat Mode is only partially active. Toggle it again to restore the saved settings."
                } else {
                    null
                }
        )
    }

    companion object {
        private const val PREFERENCES_NAME = "nova_bharat_mode"
        private const val KEY_MODE_ENABLED = "enabled"
        private const val KEY_PREVIOUS_DATA_SAVER = "previous_data_saver"
        private const val KEY_PREVIOUS_FONT_SCALE = "previous_font_scale"
        private const val MANAGE_NETWORK_POLICY = "android.permission.MANAGE_NETWORK_POLICY"
        private const val DEFAULT_FONT_SCALE = 1.0f
        private const val ELDER_FONT_SCALE = 1.25f
        private const val FONT_SCALE_EPSILON = 0.001f
        private const val VPN_STATE_TIMEOUT_MILLIS = 10_000L
    }
}
