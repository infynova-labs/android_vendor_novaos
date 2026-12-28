package com.infynova.novaagent.agent

import android.app.AlarmClock
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.provider.Settings
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.privacy.PrivacyAuditEvent

sealed interface IntentExecutionResult {
    data class LocalImmediate(val actionName: String, val message: String) : IntentExecutionResult
    data class SanitizedCloudRoute(val auditEvent: PrivacyAuditEvent, val payload: String) : IntentExecutionResult
    data class Error(val reason: String) : IntentExecutionResult
}

class HybridIntelligenceRouter(private val context: Context) {

    fun routeCommand(rawInput: String): IntentExecutionResult {
        if (ActionTraceRepository.isKillSwitchActive.value) {
            return IntentExecutionResult.Error("Kill Switch active. All executions blocked.")
        }

        val lower = rawInput.lowercase().trim()

        when {
            lower.contains("wifi") || lower.contains("wi-fi") -> {
                val intent = Intent(Settings.Panel.ACTION_WIFI).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Executed local Wi-Fi panel intent")
                return IntentExecutionResult.LocalImmediate("Wi-Fi Control", "Opened Wi-Fi settings panel.")
            }
            lower.contains("bluetooth") -> {
                val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Executed local Bluetooth settings intent")
                return IntentExecutionResult.LocalImmediate("Bluetooth Control", "Opened Bluetooth settings.")
            }
            lower.contains("flashlight") || lower.contains("torch") -> {
                val success = toggleFlashlight(lower.contains("on") || !lower.contains("off"))
                ActionTraceRepository.addTrace("ROUTER", "Executed hardware flashlight toggle: $success")
                return IntentExecutionResult.LocalImmediate("Flashlight", if (success) "Toggled hardware torch." else "Flashlight toggle failed.")
            }
            lower.contains("dnd") || lower.contains("do not disturb") -> {
                val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Executed Do Not Disturb settings intent")
                return IntentExecutionResult.LocalImmediate("Do Not Disturb", "Opened Do Not Disturb policy settings.")
            }
            lower.contains("volume") || lower.contains("sound") -> {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, AudioManager.FLAG_SHOW_UI)
                ActionTraceRepository.addTrace("ROUTER", "Adjusted audio volume stream with UI")
                return IntentExecutionResult.LocalImmediate("Volume Control", "Audio volume panel displayed.")
            }
            lower.contains("brightness") -> {
                val intent = Intent(Settings.ACTION_DISPLAY_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Opened display brightness settings")
                return IntentExecutionResult.LocalImmediate("Display Brightness", "Opened display settings.")
            }
            lower.contains("alarm") || lower.contains("timer") -> {
                val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
                    putExtra(AlarmClock.EXTRA_MESSAGE, "NovaOS Agent Alarm")
                    putExtra(AlarmClock.EXTRA_HOUR, 7)
                    putExtra(AlarmClock.EXTRA_MINUTES, 0)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Scheduled alarm/timer intent")
                return IntentExecutionResult.LocalImmediate("Alarm & Timer", "Alarm creation panel opened.")
            }
            lower.startsWith("launch ") || lower.startsWith("open ") -> {
                val appName = lower.removePrefix("launch ").removePrefix("open ").trim()
                val launched = launchAppByName(appName)
                return if (launched) {
                    IntentExecutionResult.LocalImmediate("App Launch", "Successfully launched $appName.")
                } else {
                    IntentExecutionResult.Error("Could not find installed package matching '$appName'.")
                }
            }
            lower.contains("settings") -> {
                val intent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                runCatching { context.startActivity(intent) }
                ActionTraceRepository.addTrace("ROUTER", "Opened System Settings")
                return IntentExecutionResult.LocalImmediate("System Settings", "Opened Android Settings.")
            }
        }

        val auditEvent = LocalPrivacyFilter.sanitize(rawInput)
        ActionTraceRepository.addTrace("ROUTER", "Sanitized prompt for cloud reasoning: ${auditEvent.redactionSummary}")
        return IntentExecutionResult.SanitizedCloudRoute(
            auditEvent = auditEvent,
            payload = auditEvent.maskedText
        )
    }

    private fun toggleFlashlight(turnOn: Boolean): Boolean {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            val cameraId = cameraManager?.cameraIdList?.firstOrNull() ?: return false
            cameraManager.setTorchMode(cameraId, turnOn)
            true
        } catch (e: Exception) {
            false
        }
    }

    private fun launchAppByName(name: String): Boolean {
        val pm = context.packageManager
        val packages = pm.getInstalledPackages(0)
        val match = packages.firstOrNull { pkg ->
            val appLabel = pm.getApplicationLabel(pkg.applicationInfo).toString().lowercase()
            appLabel.contains(name) || pkg.packageName.lowercase().contains(name)
        } ?: return false

        val launchIntent = pm.getLaunchIntentForPackage(match.packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching {
            context.startActivity(launchIntent)
            ActionTraceRepository.addTrace("ROUTER", "Launched package: ${match.packageName}")
            return true
        }
        return false
    }
}
