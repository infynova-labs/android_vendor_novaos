package com.infynova.novaagent.ui.theme

import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalView

object NovaHaptics {
    fun trigger(view: View, type: HapticType) {
        when (type) {
            HapticType.AGENT_INVOKE -> view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            HapticType.PRIVACY_TOGGLE -> view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            HapticType.ACTION_EXECUTE -> view.performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            HapticType.KILL_SWITCH -> view.performHapticFeedback(HapticFeedbackConstants.REJECT)
            HapticType.SUBTLE_TICK -> view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }
}

enum class HapticType {
    AGENT_INVOKE,
    PRIVACY_TOGGLE,
    ACTION_EXECUTE,
    KILL_SWITCH,
    SUBTLE_TICK
}

@Composable
fun rememberNovaHaptics(): (HapticType) -> Unit {
    val view = LocalView.current
    return { type -> NovaHaptics.trigger(view, type) }
}
