package com.infynova.novaagent.agent

import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.Settings
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.privacy.PrivacyAuditEvent
import java.util.Locale
import java.util.UUID

sealed interface IntentExecutionResult {
    data class LocalImmediate(val actionName: String, val message: String) : IntentExecutionResult
    data class SanitizedCloudRoute(
        val auditEvent: PrivacyAuditEvent,
        val payload: String
    ) : IntentExecutionResult
    data class ConfirmationRequired(
        val confirmationId: String,
        val actionName: String,
        val message: String
    ) : IntentExecutionResult
    data class Error(val reason: String) : IntentExecutionResult
}

class HybridIntelligenceRouter(private val context: Context) {
    private data class PendingAction(
        val confirmationId: String,
        val actionName: String,
        val message: String,
        val createdAt: Long,
        val execute: () -> IntentExecutionResult
    )

    private val pendingActionLock = Any()
    private var pendingAction: PendingAction? = null

    fun routeCommand(rawInput: String): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) {
            synchronized(pendingActionLock) { pendingAction = null }
            return IntentExecutionResult.Error("Kill Switch active. All executions blocked.")
        }

        val command = rawInput.trim()
        if (command.isEmpty()) return IntentExecutionResult.Error("Command is empty.")
        val normalized = command.lowercase(Locale.ROOT)

        return when {
            normalized.contains("wi-fi") || normalized.contains("wifi") ->
                requireConfirmation(
                    actionName = "Wi-Fi",
                    message = "Open Wi-Fi controls on this device."
                ) {
                    openSettings(
                        intent = Intent(Settings.Panel.ACTION_WIFI),
                        actionName = "Wi-Fi",
                        message = "Opened Wi-Fi controls."
                    )
                }

            normalized.contains("bluetooth") ->
                requireConfirmation(
                    actionName = "Bluetooth",
                    message = "Open Bluetooth settings on this device."
                ) {
                    openSettings(
                        intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                        actionName = "Bluetooth",
                        message = "Opened Bluetooth settings."
                    )
                }

            normalized.contains("flashlight") || normalized.contains("torch") ->
                requireConfirmation(
                    actionName = "Flashlight",
                    message = if (hasAny(normalized, "off", "disable", "stop")) {
                        "Turn off the device flashlight."
                    } else {
                        "Turn on the device flashlight."
                    }
                ) {
                    setFlashlight(enabled = !hasAny(normalized, "off", "disable", "stop"))
                }

            normalized.contains("do not disturb") || Regex("\\bdnd\\b").containsMatchIn(normalized) ->
                requireConfirmation(
                    actionName = "Do Not Disturb",
                    message = describeDoNotDisturbAction(normalized)
                ) { setDoNotDisturb(normalized) }

            normalized.contains("volume") || normalized.contains("sound") ->
                requireConfirmation(
                    actionName = "Volume",
                    message = describeVolumeAction(normalized)
                ) { adjustVolume(normalized) }

            normalized.contains("brightness") ->
                requireConfirmation(
                    actionName = "Brightness",
                    message = describeBrightnessAction(normalized)
                ) { adjustBrightness(normalized) }

            normalized.contains("timer") ->
                requireConfirmation(
                    actionName = "Timer",
                    message = describeTimerAction(normalized)
                ) { setTimer(normalized) }

            normalized.contains("alarm") ->
                requireConfirmation(
                    actionName = "Alarm",
                    message = describeAlarmAction(normalized)
                ) { setAlarm(normalized) }

            normalized.contains("settings") ->
                requireConfirmation(
                    actionName = "System Settings",
                    message = "Open Android system settings."
                ) {
                    openSettings(
                        intent = Intent(Settings.ACTION_SETTINGS),
                        actionName = "System Settings",
                        message = "Opened Android settings."
                    )
                }

            normalized.startsWith("open ") ||
                normalized.startsWith("launch ") ||
                normalized.startsWith("start ") ->
                requestAppLaunch(command.substringAfter(' ').trim())

            else -> routeComplexQuery(command)
        }
    }

    fun confirmPendingAction(confirmationId: String): IntentExecutionResult {
        val pending = synchronized(pendingActionLock) {
            pendingAction?.takeIf { it.confirmationId == confirmationId }
                ?.also { pendingAction = null }
        } ?: return IntentExecutionResult.Error("Confirmation is no longer available.")

        if (SystemClock.elapsedRealtime() - pending.createdAt > CONFIRMATION_TIMEOUT_MS) {
            ActionTraceRepository.addTrace(
                "CONFIRMATION_EXPIRED",
                "Approval expired for ${pending.actionName}",
                blocked = true
            )
            return IntentExecutionResult.Error("Confirmation expired. Submit the command again.")
        }
        if (ActionTraceRepository.isKillSwitchActive.value) {
            return IntentExecutionResult.Error("Kill Switch active. All executions blocked.")
        }

        ActionTraceRepository.addTrace(
            "CONFIRMATION_APPROVED",
            "User approved ${pending.actionName}."
        )
        return pending.execute()
    }

    fun cancelPendingAction(confirmationId: String) {
        val cancelled = synchronized(pendingActionLock) {
            if (pendingAction?.confirmationId == confirmationId) {
                pendingAction = null
                true
            } else {
                false
            }
        }
        if (cancelled) {
            ActionTraceRepository.addTrace(
                "CONFIRMATION_CANCELLED",
                "User cancelled the pending action."
            )
        }
    }

    private fun requireConfirmation(
        actionName: String,
        message: String,
        execute: () -> IntentExecutionResult
    ): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()

        val pending = PendingAction(
            confirmationId = UUID.randomUUID().toString(),
            actionName = actionName,
            message = message,
            createdAt = SystemClock.elapsedRealtime(),
            execute = execute
        )
        synchronized(pendingActionLock) {
            if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
            pendingAction = pending
        }
        ActionTraceRepository.addTrace(
            "CONFIRMATION_REQUIRED",
            "Awaiting user approval for $actionName."
        )
        return IntentExecutionResult.ConfirmationRequired(
            confirmationId = pending.confirmationId,
            actionName = pending.actionName,
            message = pending.message
        )
    }

    private fun routeComplexQuery(rawInput: String): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) {
            return IntentExecutionResult.Error("Kill Switch active. All executions blocked.")
        }
        val auditEvent = LocalPrivacyFilter.sanitize(rawInput)
        ActionTraceRepository.addTrace(
            "ROUTER",
            "Query sanitized locally before model routing: ${auditEvent.redactionSummary}"
        )
        return IntentExecutionResult.SanitizedCloudRoute(
            auditEvent = auditEvent,
            payload = auditEvent.maskedText
        )
    }

    private fun setFlashlight(enabled: Boolean): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        val cameraManager = context.getSystemService(CameraManager::class.java)
            ?: return failure("Flashlight", "Camera service is unavailable.")

        val cameraId = try {
            cameraManager.cameraIdList.firstOrNull { id ->
                cameraManager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
        } catch (_: CameraAccessException) {
            return failure("Flashlight", "Camera hardware could not be accessed.")
        } catch (_: SecurityException) {
            return failure("Flashlight", "Camera permission is unavailable.")
        } ?: return failure("Flashlight", "No flashlight is available on this device.")

        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        return try {
            cameraManager.setTorchMode(cameraId, enabled)
            val message = if (enabled) "Flashlight turned on." else "Flashlight turned off."
            recordLocalAction("Flashlight", message)
            IntentExecutionResult.LocalImmediate("Flashlight", message)
        } catch (_: CameraAccessException) {
            failure("Flashlight", "Camera hardware rejected the flashlight request.")
        } catch (_: SecurityException) {
            failure("Flashlight", "Camera permission is unavailable.")
        }
    }

    private fun setDoNotDisturb(command: String): IntentExecutionResult {
        val notificationManager = context.getSystemService(NotificationManager::class.java)
            ?: return failure("Do Not Disturb", "Notification service is unavailable.")

        if (!notificationManager.isNotificationPolicyAccessGranted) {
            return openSettings(
                intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                actionName = "Do Not Disturb",
                message = "Opened Do Not Disturb access settings."
            )
        }
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()

        val currentFilter = notificationManager.currentInterruptionFilter
        val nextFilter = when {
            hasAny(command, "off", "disable", "stop", "turn off") ->
                NotificationManager.INTERRUPTION_FILTER_ALL

            hasAny(command, "toggle") ->
                if (currentFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
                    NotificationManager.INTERRUPTION_FILTER_NONE
                } else {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                }

            hasAny(command, "alarm only", "alarms only") ->
                NotificationManager.INTERRUPTION_FILTER_ALARMS

            hasAny(command, "priority") ->
                NotificationManager.INTERRUPTION_FILTER_PRIORITY

            else -> NotificationManager.INTERRUPTION_FILTER_NONE
        }

        return try {
            notificationManager.setInterruptionFilter(nextFilter)
            val enabled = nextFilter != NotificationManager.INTERRUPTION_FILTER_ALL
            val message = if (enabled) "Do Not Disturb enabled." else "Do Not Disturb disabled."
            recordLocalAction("Do Not Disturb", message)
            IntentExecutionResult.LocalImmediate("Do Not Disturb", message)
        } catch (_: SecurityException) {
            failure("Do Not Disturb", "Do Not Disturb access was revoked.")
        }
    }

    private fun adjustVolume(command: String): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return failure("Volume", "Audio service is unavailable.")

        val adjustment = when {
            hasAny(command, "unmute", "sound on") -> AudioManager.ADJUST_UNMUTE
            hasAny(command, "mute", "silence") -> AudioManager.ADJUST_MUTE
            hasAny(command, "down", "lower", "decrease", "quieter") -> AudioManager.ADJUST_LOWER
            hasAny(command, "up", "raise", "increase", "louder") -> AudioManager.ADJUST_RAISE
            else -> AudioManager.ADJUST_SAME
        }
        return try {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                adjustment,
                AudioManager.FLAG_SHOW_UI
            )
            val message = when (adjustment) {
                AudioManager.ADJUST_MUTE -> "Media volume muted."
                AudioManager.ADJUST_UNMUTE -> "Media volume unmuted."
                AudioManager.ADJUST_LOWER -> "Media volume lowered."
                AudioManager.ADJUST_RAISE -> "Media volume raised."
                else -> "Media volume controls opened."
            }
            recordLocalAction("Volume", message)
            IntentExecutionResult.LocalImmediate("Volume", message)
        } catch (_: SecurityException) {
            failure("Volume", "The system denied the volume request.")
        }
    }

    private fun describeDoNotDisturbAction(command: String): String = when {
        hasAny(command, "off", "disable", "stop", "turn off") ->
            "Disable Do Not Disturb on this device."

        hasAny(command, "toggle") ->
            "Toggle Do Not Disturb on this device."

        hasAny(command, "alarm only", "alarms only") ->
            "Enable alarms-only Do Not Disturb."

        hasAny(command, "priority") ->
            "Enable priority Do Not Disturb."

        else -> "Enable Do Not Disturb on this device."
    }

    private fun describeVolumeAction(command: String): String = when {
        hasAny(command, "unmute", "sound on") -> "Unmute media volume."
        hasAny(command, "mute", "silence") -> "Mute media volume."
        hasAny(command, "down", "lower", "decrease", "quieter") ->
            "Lower media volume by one step."

        hasAny(command, "up", "raise", "increase", "louder") ->
            "Raise media volume by one step."

        else -> "Open media volume controls."
    }

    private fun describeBrightnessAction(command: String): String {
        val percent = BRIGHTNESS_PERCENT.find(command)?.groupValues?.getOrNull(1)
        if (percent != null) return "Set display brightness to $percent percent."
        return when {
            hasAny(command, "up", "increase", "brighter", "raise", "max") ->
                "Increase display brightness by one step."

            hasAny(command, "down", "decrease", "dimmer", "lower", "min") ->
                "Decrease display brightness by one step."

            else -> "Open display brightness settings."
        }
    }

    private fun describeTimerAction(command: String): String {
        val duration = TIMER_DURATION.find(command)?.value?.trim()
        return if (duration == null) {
            "Open the system timer."
        } else {
            "Set a timer for $duration."
        }
    }

    private fun describeAlarmAction(command: String): String {
        val time = ALARM_TIME.find(command)?.value?.trim()
        return if (time == null) {
            "Open alarm setup in the system clock app."
        } else {
            "Open alarm setup for $time."
        }
    }

    private fun adjustBrightness(command: String): IntentExecutionResult {
        if (!Settings.System.canWrite(context)) {
            return openSettings(
                intent = Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ),
                actionName = "Brightness",
                message = "Allow NovaAgent to change system brightness."
            )
        }

        val currentBrightness = try {
            Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS
            )
        } catch (_: Settings.SettingNotFoundException) {
            return failure("Brightness", "Current system brightness is unavailable.")
        }

        val requestedPercent = BRIGHTNESS_PERCENT.find(command)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (requestedPercent != null && requestedPercent !in 0..100) {
            return failure("Brightness", "Brightness must be between 0 and 100 percent.")
        }

        val targetBrightness = when {
            requestedPercent != null -> requestedPercent * MAX_BRIGHTNESS / 100
            hasAny(command, "up", "increase", "brighter", "raise", "max") ->
                (currentBrightness + BRIGHTNESS_STEP).coerceAtMost(MAX_BRIGHTNESS)

            hasAny(command, "down", "decrease", "dimmer", "lower", "min") ->
                (currentBrightness - BRIGHTNESS_STEP).coerceAtLeast(0)

            else -> {
                return openSettings(
                    intent = Intent(Settings.ACTION_DISPLAY_SETTINGS),
                    actionName = "Brightness",
                    message = "Opened display settings."
                )
            }
        }

        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        return try {
            val modeChanged = Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            if (!modeChanged) {
                return failure("Brightness", "The system rejected manual brightness mode.")
            }
            val brightnessChanged = Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                targetBrightness
            )
            if (!brightnessChanged) {
                return failure("Brightness", "The system rejected the brightness value.")
            }
            val percentage = targetBrightness * 100 / MAX_BRIGHTNESS
            val message = "Brightness set to $percentage percent."
            recordLocalAction("Brightness", message)
            IntentExecutionResult.LocalImmediate("Brightness", message)
        } catch (_: SecurityException) {
            failure("Brightness", "System write access was revoked.")
        }
    }

    private fun setTimer(command: String): IntentExecutionResult {
        val durationMatch = TIMER_DURATION.find(command)
            ?: return openSettings(
                intent = Intent(AlarmClock.ACTION_SET_TIMER),
                actionName = "Timer",
                message = "Opened the system timer."
            )
        val amount = durationMatch.groupValues[1].toLongOrNull()
            ?: return failure("Timer", "Timer duration is invalid.")
        val unit = durationMatch.groupValues[2].lowercase(Locale.ROOT)
        val multiplier = when {
            unit.startsWith("hour") || unit.startsWith("hr") -> 3_600L
            unit.startsWith("min") -> 60L
            else -> 1L
        }
        val durationSeconds = try {
            Math.multiplyExact(amount, multiplier)
        } catch (_: ArithmeticException) {
            return failure("Timer", "Timer duration is too long.")
        }
        if (durationSeconds !in 1L..MAX_TIMER_SECONDS) {
            return failure("Timer", "Timer duration must be from 1 second to 24 hours.")
        }

        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, durationSeconds.toInt())
            .putExtra(AlarmClock.EXTRA_MESSAGE, "NovaAgent Timer")
        return openSettings(
            intent = intent,
            actionName = "Timer",
            message = "Opened a ${durationMatch.value.trim()} timer."
        )
    }

    private fun setAlarm(command: String): IntentExecutionResult {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
        val time = ALARM_TIME.find(command)
        if (time != null) {
            val groups = time.groupValues
            val hourText = groups[1].ifEmpty { groups[4].ifEmpty { groups[6] } }
            val minuteText = groups[2].ifEmpty { groups[5] }
            var hour = hourText.toIntOrNull()
                ?: return failure("Alarm", "Alarm hour is invalid.")
            val minute = minuteText.toIntOrNull() ?: 0
            val meridiem = groups[3].lowercase(Locale.ROOT)
            if (minute !in 0..59) return failure("Alarm", "Alarm minute must be from 0 to 59.")
            if (meridiem.isNotEmpty()) {
                if (hour !in 1..12) return failure("Alarm", "Alarm hour must be from 1 to 12.")
                hour = (hour % 12) + if (meridiem == "pm") 12 else 0
            } else if (hour !in 0..23) {
                return failure("Alarm", "Alarm hour must be from 0 to 23.")
            }
            intent.putExtra(AlarmClock.EXTRA_HOUR, hour)
            intent.putExtra(AlarmClock.EXTRA_MINUTES, minute)
        }
        intent.putExtra(AlarmClock.EXTRA_MESSAGE, "NovaAgent Alarm")
        return openSettings(
            intent = intent,
            actionName = "Alarm",
            message = if (time == null) {
                "Opened the system alarm setup."
            } else {
                "Opened alarm setup for the requested time."
            }
        )
    }

    private fun requestAppLaunch(requestedName: String): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        val name = requestedName.removePrefix("app ").trim()
        if (name.isEmpty()) return failure("App Launch", "Specify an installed app to open.")

        val packageManager = context.packageManager
        val app = try {
            findInstalledApp(packageManager, name)
        } catch (_: SecurityException) {
            return failure("App Launch", "Installed apps cannot be queried.")
        } ?: return failure("App Launch", "No matching installed app was found.")

        val appLabel = LocalPrivacyFilter.sanitize(
            packageManager.getApplicationLabel(app).toString()
        ).maskedText
        return requireConfirmation(
            actionName = "App launch",
            message = "Open $appLabel on this device."
        ) {
            launchResolvedApp(app, appLabel)
        }
    }

    private fun launchResolvedApp(
        app: ApplicationInfo,
        appLabel: String
    ): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        val launchIntent = try {
            context.packageManager.getLaunchIntentForPackage(app.packageName)
        } catch (_: SecurityException) {
            return failure("App Launch", "The system denied access to the selected app.")
        } ?: return failure("App Launch", "The selected app has no launch activity.")
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(launchIntent)
            val message = "Opened $appLabel."
            recordLocalAction("App Launch", "Launched package ${app.packageName}")
            IntentExecutionResult.LocalImmediate("App Launch", message)
        } catch (_: ActivityNotFoundException) {
            failure("App Launch", "The selected app could not be opened.")
        } catch (_: SecurityException) {
            failure("App Launch", "The system denied the app launch.")
        }
    }

    private fun findInstalledApp(
        packageManager: android.content.pm.PackageManager,
        requestedName: String
    ): ApplicationInfo? {
        val apps = packageManager.getInstalledApplications(0)
        val normalizedName = requestedName.lowercase(Locale.ROOT)
        return apps
            .asSequence()
            .filter { it.enabled }
            .map { app ->
                app to packageManager.getApplicationLabel(app).toString().lowercase(Locale.ROOT)
            }
            .filter { (app, label) ->
                label == normalizedName || app.packageName.equals(normalizedName, ignoreCase = true) ||
                    label.startsWith(normalizedName) ||
                    app.packageName.lowercase(Locale.ROOT).startsWith(normalizedName)
            }
            .sortedWith(
                compareBy<Pair<ApplicationInfo, String>> {
                    if (
                        it.second == normalizedName ||
                        it.first.packageName.equals(normalizedName, ignoreCase = true)
                    ) {
                        0
                    } else {
                        1
                    }
                }.thenBy { it.second }.thenBy { it.first.packageName }
            )
            .map { it.first }
            .firstOrNull()
    }

    private fun openSettings(
        intent: Intent,
        actionName: String,
        message: String
    ): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) return blocked()
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            recordLocalAction(actionName, message)
            IntentExecutionResult.LocalImmediate(actionName, message)
        } catch (_: ActivityNotFoundException) {
            failure(actionName, "No local system screen is available for this control.")
        } catch (_: SecurityException) {
            failure(actionName, "The system denied this control request.")
        }
    }

    private fun recordLocalAction(actionName: String, description: String) {
        if (!ActionTraceRepository.isKillSwitchActive.value) {
            ActionTraceRepository.addTrace("LOCAL_CONTROL", "$actionName: $description")
        }
    }

    private fun failure(actionName: String, reason: String): IntentExecutionResult.Error {
        ActionTraceRepository.addTrace("CONTROL_ERROR", "$actionName: $reason", blocked = true)
        return IntentExecutionResult.Error(reason)
    }

    private fun blocked() =
        IntentExecutionResult.Error("Kill Switch active. All executions blocked.")

    private fun hasAny(text: String, vararg tokens: String): Boolean =
        tokens.any { token ->
            Regex(
                "(?<![\\p{L}\\p{N}])${Regex.escape(token)}(?![\\p{L}\\p{N}])"
            ).containsMatchIn(text)
        }

    private companion object {
        const val MAX_BRIGHTNESS = 255
        const val BRIGHTNESS_STEP = 32
        const val MAX_TIMER_SECONDS = 86_400L
        const val CONFIRMATION_TIMEOUT_MS = 60_000L

        val BRIGHTNESS_PERCENT = Regex("\\b(\\d+)\\s*%?(?!\\d)")
        val TIMER_DURATION =
            Regex("\\b(\\d+)\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?)\\b")
        val ALARM_TIME =
            Regex(
                "\\b(?:at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm)\\b|" +
                    "\\b(?:at\\s+)?(\\d{1,2}):(\\d{2})\\b|\\bat\\s+(\\d{1,2})\\b"
            )
    }
}
