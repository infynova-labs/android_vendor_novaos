package com.infynova.novaagent.core

import android.util.Log
import com.infynova.novaagent.perception.ActionTraceRepository
import java.io.Closeable
import java.util.Collections
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class InstinctTaskState(val displayText: String) {
    IDLE("Ready"),
    LISTENING("Listening…"),
    THINKING("Thinking…"),
    EXECUTING("Executing…"),
    PAUSED("Paused — Awaiting Confirmation / Kill Switch"),
    COMPLETED("Done")
}

enum class InstinctTier {
    TIER_1_SYSTEM,
    TIER_2_TYPED_ACTION,
    TIER_3_DEEP_LINK,
    TIER_4_GUI_FALLBACK
}

enum class ActionReceiptStatus {
    COMPLETED,
    HANDED_OFF,
    ABORTED,
    BLOCKED,
    FAILED
}

data class ActionReceipt(
    val id: String,
    val userPrompt: String,
    val tierUsed: InstinctTier?,
    val stepsExecuted: List<String>,
    val permissionsUsed: List<String>,
    val piiMaskedCount: Int,
    val timestamp: Long,
    val status: ActionReceiptStatus
)

data class AbortHandlerFailure(
    val handlerId: Long,
    val description: String,
    val message: String
)

object InstinctStateBus {
    private data class ActiveTask(
        val id: String,
        val userPrompt: String,
        val piiMaskedCount: Int,
        val steps: MutableList<String> = mutableListOf(),
        val permissions: MutableSet<String> = linkedSetOf()
    )

    private val lock = Any()
    private var activeTask: ActiveTask? = null
    private val _taskState = MutableStateFlow(InstinctTaskState.IDLE)
    private val _receipts = MutableStateFlow<List<ActionReceipt>>(emptyList())
    private val _partialTranscript = MutableStateFlow("")
    private val _audioRmsDb = MutableStateFlow(-2f)

    val taskState: StateFlow<InstinctTaskState> = _taskState.asStateFlow()
    val receipts: StateFlow<List<ActionReceipt>> = _receipts.asStateFlow()
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()
    val audioRmsDb: StateFlow<Float> = _audioRmsDb.asStateFlow()

    fun beginTask(sanitizedPrompt: String, piiMaskedCount: Int): String =
        synchronized(lock) {
            check(activeTask == null) { "An Instinct task is already active." }
            val task = ActiveTask(
                id = UUID.randomUUID().toString(),
                userPrompt = sanitizedPrompt,
                piiMaskedCount = piiMaskedCount.coerceAtLeast(0)
            )
            activeTask = task
            _taskState.value = InstinctTaskState.THINKING
            task.id
        }

    fun setTaskState(state: InstinctTaskState) {
        _taskState.value = state
    }

    fun publishPartialTranscript(value: String) {
        _partialTranscript.value = value.take(MAX_RECEIPT_TEXT_LENGTH)
    }

    fun publishAudioRmsDb(value: Float) {
        _audioRmsDb.value = value.takeIf { it.isFinite() } ?: -2f
    }

    fun clearVoiceTelemetry() {
        _partialTranscript.value = ""
        _audioRmsDb.value = -2f
    }

    fun recordStep(step: String, permissionUsed: String? = null) {
        synchronized(lock) {
            val task = activeTask ?: return
            task.steps += step.take(MAX_RECEIPT_TEXT_LENGTH)
            permissionUsed
                ?.takeIf(String::isNotBlank)
                ?.let { task.permissions += it.take(MAX_RECEIPT_TEXT_LENGTH) }
        }
    }

    fun finishTask(
        tierUsed: InstinctTier?,
        status: ActionReceiptStatus,
        finalStep: String? = null
    ): ActionReceipt? = synchronized(lock) {
        val task = activeTask ?: return@synchronized null
        finalStep?.takeIf(String::isNotBlank)?.let {
            task.steps += it.take(MAX_RECEIPT_TEXT_LENGTH)
        }
        val receipt = ActionReceipt(
            id = task.id,
            userPrompt = task.userPrompt,
            tierUsed = tierUsed,
            stepsExecuted = immutableCopy(task.steps),
            permissionsUsed = immutableCopy(task.permissions.toList()),
            piiMaskedCount = task.piiMaskedCount,
            timestamp = System.currentTimeMillis(),
            status = status
        )
        _receipts.value = immutableCopy(_receipts.value + receipt)
        activeTask = null
        _taskState.value = if (status == ActionReceiptStatus.ABORTED) {
            InstinctTaskState.PAUSED
        } else {
            InstinctTaskState.COMPLETED
        }
        receipt
    }

    fun recordTerminalReceipt(
        sanitizedPrompt: String,
        piiMaskedCount: Int,
        tierUsed: InstinctTier?,
        status: ActionReceiptStatus,
        stepsExecuted: List<String> = emptyList(),
        permissionsUsed: List<String> = emptyList()
    ): ActionReceipt {
        val receipt = ActionReceipt(
            id = UUID.randomUUID().toString(),
            userPrompt = sanitizedPrompt,
            tierUsed = tierUsed,
            stepsExecuted = immutableCopy(stepsExecuted),
            permissionsUsed = immutableCopy(permissionsUsed),
            piiMaskedCount = piiMaskedCount.coerceAtLeast(0),
            timestamp = System.currentTimeMillis(),
            status = status
        )
        synchronized(lock) {
            _receipts.value = immutableCopy(_receipts.value + receipt)
            _taskState.value = if (status == ActionReceiptStatus.ABORTED) {
                InstinctTaskState.PAUSED
            } else {
                InstinctTaskState.COMPLETED
            }
        }
        return receipt
    }

    private fun <T> immutableCopy(values: Collection<T>): List<T> =
        Collections.unmodifiableList(ArrayList(values))

    private const val MAX_RECEIPT_TEXT_LENGTH = 2_048
}

object KillSwitchController {
    private data class RegisteredHandler(
        val id: Long,
        val description: String,
        val abort: () -> Unit
    )

    private val active = AtomicBoolean(false)
    private val handlerIds = AtomicLong()
    private val handlers = ConcurrentHashMap<Long, RegisteredHandler>()
    private val _handlerFailures = MutableStateFlow<List<AbortHandlerFailure>>(emptyList())

    val isActive: StateFlow<Boolean> = ActionTraceRepository.isKillSwitchActive
    val handlerFailures: StateFlow<List<AbortHandlerFailure>> = _handlerFailures.asStateFlow()

    fun abortAll(): Boolean {
        if (!active.compareAndSet(false, true)) return false
        ActionTraceRepository.applyKillSwitchState(true)
        InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
        handlers.values.toList().forEach(::invokeAbortHandler)
        return true
    }

    fun reset() {
        active.set(false)
        ActionTraceRepository.applyKillSwitchState(false)
        if (InstinctStateBus.taskState.value == InstinctTaskState.PAUSED) {
            InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
        }
    }

    fun checkActive() {
        if (active.get() || isActive.value) {
            throw CancellationException("Instinct execution aborted by the kill switch.")
        }
    }

    fun registerAbortHandler(description: String, handler: () -> Unit): Closeable {
        val id = handlerIds.incrementAndGet()
        val registered = RegisteredHandler(id, description, handler)
        handlers[id] = registered
        if (active.get() || isActive.value) invokeAbortHandler(registered)
        return Closeable { handlers.remove(id) }
    }

    fun registerJob(description: String, job: Job): Closeable =
        registerAbortHandler(description) {
            job.cancel(CancellationException("Aborted by the Instinct kill switch."))
        }

    private fun invokeAbortHandler(handler: RegisteredHandler) {
        try {
            handler.abort()
        } catch (error: RuntimeException) {
            Log.e(TAG, "Abort handler ${handler.description} failed.", error)
            val failure = AbortHandlerFailure(
                handlerId = handler.id,
                description = handler.description,
                message = error.message ?: error.javaClass.simpleName
            )
            _handlerFailures.value = Collections.unmodifiableList(
                _handlerFailures.value + failure
            )
        }
    }

    private const val TAG = "InstinctKillSwitch"
}
