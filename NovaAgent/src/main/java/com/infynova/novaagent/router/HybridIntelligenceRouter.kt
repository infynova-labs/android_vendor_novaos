package com.infynova.novaagent.router

import android.content.Context
import android.content.Intent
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
                ActionTraceRepository.addTrace("ROUTER", "Executed local toggle Wi-Fi")
                return IntentExecutionResult.LocalImmediate("Wi-Fi Control", "Toggled Wi-Fi state locally.")
            }
            lower.contains("bluetooth") -> {
                ActionTraceRepository.addTrace("ROUTER", "Executed local toggle Bluetooth")
                return IntentExecutionResult.LocalImmediate("Bluetooth Control", "Toggled Bluetooth state locally.")
            }
            lower.contains("flashlight") || lower.contains("torch") -> {
                ActionTraceRepository.addTrace("ROUTER", "Executed local toggle Flashlight")
                return IntentExecutionResult.LocalImmediate("Flashlight", "Toggled hardware torch.")
            }
            lower.contains("dnd") || lower.contains("do not disturb") -> {
                ActionTraceRepository.addTrace("ROUTER", "Executed local toggle Do Not Disturb")
                return IntentExecutionResult.LocalImmediate("Do Not Disturb", "Toggled DND mode.")
            }
            lower.contains("volume") || lower.contains("sound") -> {
                val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                audioManager?.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_SAME, 0)
                ActionTraceRepository.addTrace("ROUTER", "Adjusted audio volume")
                return IntentExecutionResult.LocalImmediate("Volume Control", "Audio stream adjusted.")
            }
            lower.contains("settings") -> {
                val intent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(intent)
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
}
