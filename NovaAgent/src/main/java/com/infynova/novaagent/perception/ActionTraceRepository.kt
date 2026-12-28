package com.infynova.novaagent.perception

import com.infynova.novaagent.core.KillSwitchController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class ActionTrace(
    val id: String = java.util.UUID.randomUUID().toString(),
    val actionType: String,
    val description: String,
    val timestamp: Long = System.currentTimeMillis(),
    val isBlocked: Boolean = false
)

object ActionTraceRepository {
    private val _traces = MutableStateFlow<List<ActionTrace>>(emptyList())
    val traces: StateFlow<List<ActionTrace>> = _traces.asStateFlow()

    private val _isKillSwitchActive = MutableStateFlow(false)
    val isKillSwitchActive: StateFlow<Boolean> = _isKillSwitchActive.asStateFlow()

    fun addTrace(type: String, description: String, blocked: Boolean = false) {
        if (_isKillSwitchActive.value) return
        val trace = ActionTrace(actionType = type, description = description, isBlocked = blocked)
        _traces.update { current ->
            listOf(trace) + current.take(49)
        }
    }

    fun setKillSwitch(active: Boolean) {
        if (active) KillSwitchController.abortAll() else KillSwitchController.reset()
    }

    internal fun applyKillSwitchState(active: Boolean) {
        _isKillSwitchActive.value = active
        if (active) {
            val trace = ActionTrace(
                actionType = "KILL_SWITCH",
                description = "Emergency kill switch activated; agent actions halted.",
                isBlocked = true
            )
            _traces.update { current -> listOf(trace) + current.take(49) }
        }
    }

    fun clearTraces() {
        _traces.value = emptyList()
    }
}
