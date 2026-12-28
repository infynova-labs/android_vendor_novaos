package com.infynova.novaagent.service

import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong

data class SemanticNode(
    val className: String,
    val text: String?,
    val viewId: String?,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isPassword: Boolean,
    val bounds: Rect
)

data class ActionTraceEvent(
    val id: Long,
    val action: String,
    val details: String,
    val timestamp: Long = System.currentTimeMillis(),
    val succeeded: Boolean? = null,
    val blocked: Boolean = false
)

object ActionTraceBus {
    private const val MAX_EVENTS = 128
    private val sequence = AtomicLong()
    private val _events = MutableStateFlow<List<ActionTraceEvent>>(emptyList())
    val events: StateFlow<List<ActionTraceEvent>> = _events.asStateFlow()

    fun publish(
        action: String,
        details: String,
        succeeded: Boolean? = null,
        blocked: Boolean = false
    ) {
        val safeDetails = details.take(512)
        val event = ActionTraceEvent(
            id = sequence.incrementAndGet(),
            action = action,
            details = safeDetails,
            succeeded = succeeded,
            blocked = blocked
        )
        _events.update { current -> (listOf(event) + current).take(MAX_EVENTS) }
        ActionTraceRepository.addTrace(action, safeDetails, blocked)
    }
}

object KillSwitchState {
    val isTriggered: StateFlow<Boolean> = ActionTraceRepository.isKillSwitchActive

    fun trigger() {
        if (!isTriggered.value) {
            ActionTraceRepository.setKillSwitch(true)
            ActionTraceBus.publish(
                action = "KILL_SWITCH",
                details = "Emergency stop engaged",
                blocked = true
            )
        }
    }

    fun reset() {
        ActionTraceRepository.setKillSwitch(false)
    }
}

class NovaScreenPerceptionService : AccessibilityService() {
    private data class NodeDepth(val node: AccessibilityNodeInfo, val depth: Int)

    private data class NodeSnapshot(
        val className: String,
        val text: String?,
        val viewId: String?,
        val isClickable: Boolean,
        val isEditable: Boolean,
        val isPassword: Boolean,
        val isScrollable: Boolean,
        val bounds: Rect
    )

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (KillSwitchState.isTriggered.value || event == null) return

        val source = event.source ?: return
        try {
            if (KillSwitchState.isTriggered.value) return
            when (event.eventType) {
                AccessibilityEvent.TYPE_VIEW_CLICKED,
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                    val snapshot = readNodeSnapshot(source) ?: return
                    if (KillSwitchState.isTriggered.value) return
                    val action = if (event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
                        "CLICK"
                    } else {
                        "INPUT"
                    }
                    ActionTraceBus.publish(
                        action = action,
                        details = describeNode(snapshot),
                        succeeded = true
                    )
                }
            }
        } finally {
            source.recycle()
        }
    }

    override fun onInterrupt() {
        if (!KillSwitchState.isTriggered.value) {
            ActionTraceBus.publish("SYSTEM", "Accessibility service interrupted")
        }
    }

    fun parseSemanticTree(): List<SemanticNode> {
        if (KillSwitchState.isTriggered.value) return emptyList()
        val root = rootInActiveWindow ?: return emptyList()
        val result = mutableListOf<SemanticNode>()
        val pending = ArrayDeque<NodeDepth>()
        pending.addLast(NodeDepth(root, 0))
        var enqueuedCount = 1

        try {
            while (pending.isNotEmpty() && !KillSwitchState.isTriggered.value) {
                val (node, depth) = pending.removeLast()
                try {
                    if (!node.isVisibleToUser || KillSwitchState.isTriggered.value) continue
                    val snapshot = readNodeSnapshot(node) ?: break
                    result += snapshot.toSemanticNode()

                    if (!snapshot.isPassword && depth < MAX_DEPTH) {
                        for (childIndex in node.childCount - 1 downTo 0) {
                            if (
                                KillSwitchState.isTriggered.value ||
                                enqueuedCount >= MAX_NODES
                            ) {
                                break
                            }
                            node.getChild(childIndex)?.let { child ->
                                pending.addLast(NodeDepth(child, depth + 1))
                                enqueuedCount++
                            }
                        }
                    }
                } finally {
                    node.recycle()
                }
            }
        } finally {
            recyclePending(pending)
        }
        return result
    }

    fun tapNodeByText(targetText: String): Boolean {
        if (KillSwitchState.isTriggered.value || targetText.isBlank()) return false
        val safeTarget = LocalPrivacyFilter.sanitize(targetText).maskedText.trim()
        if (KillSwitchState.isTriggered.value) return false

        val root = rootInActiveWindow ?: return false
        var target: AccessibilityNodeInfo? = null
        try {
            target = findNode(root) { node, snapshot ->
                node.isClickable &&
                    !snapshot.isPassword &&
                    snapshot.text?.trim()?.equals(safeTarget, ignoreCase = true) == true
            }
            if (KillSwitchState.isTriggered.value) return false

            val succeeded = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            if (!KillSwitchState.isTriggered.value) {
                ActionTraceBus.publish(
                    action = "CLICK",
                    details = "text=\"$safeTarget\"",
                    succeeded = succeeded,
                    blocked = !succeeded
                )
            }
            return succeeded
        } finally {
            if (target != null && target !== root) target.recycle()
            root.recycle()
        }
    }

    fun inputTextIntoFocused(text: String): Boolean {
        if (KillSwitchState.isTriggered.value) return false
        val root = rootInActiveWindow ?: return false
        var focused: AccessibilityNodeInfo? = null

        try {
            if (KillSwitchState.isTriggered.value) return false
            focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return false
            if (KillSwitchState.isTriggered.value) return false

            if (focused.isPassword) {
                ActionTraceBus.publish(
                    action = "INPUT",
                    details = "Input blocked for password field",
                    succeeded = false,
                    blocked = true
                )
                return false
            }

            val safeText = LocalPrivacyFilter.sanitize(text).maskedText
            if (KillSwitchState.isTriggered.value) return false
            val arguments = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    safeText
                )
            }
            val succeeded = focused.performAction(
                AccessibilityNodeInfo.ACTION_SET_TEXT,
                arguments
            )
            if (!KillSwitchState.isTriggered.value) {
                ActionTraceBus.publish(
                    action = "INPUT",
                    details = "Focused field received sanitized text: \"$safeText\"",
                    succeeded = succeeded,
                    blocked = !succeeded
                )
            }
            return succeeded
        } finally {
            focused?.recycle()
            root.recycle()
        }
    }

    fun scrollForward(): Boolean {
        if (KillSwitchState.isTriggered.value) return false
        val root = rootInActiveWindow ?: return false
        var scrollTarget: AccessibilityNodeInfo? = null

        try {
            scrollTarget = findNode(root) { _, snapshot ->
                snapshot.isScrollable && !snapshot.isPassword
            }
            if (KillSwitchState.isTriggered.value) return false
            val succeeded = scrollTarget?.performAction(
                AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
            ) == true
            if (!KillSwitchState.isTriggered.value) {
                ActionTraceBus.publish(
                    action = "SCROLL_FORWARD",
                    details = "Forward scroll requested",
                    succeeded = succeeded,
                    blocked = !succeeded
                )
            }
            return succeeded
        } finally {
            if (scrollTarget != null && scrollTarget !== root) scrollTarget.recycle()
            root.recycle()
        }
    }

    fun performGlobalBack(): Boolean {
        if (KillSwitchState.isTriggered.value) return false
        val succeeded = performGlobalAction(GLOBAL_ACTION_BACK)
        if (!KillSwitchState.isTriggered.value) {
            ActionTraceBus.publish(
                action = "GLOBAL_BACK",
                details = "Global back requested",
                succeeded = succeeded,
                blocked = !succeeded
            )
        }
        return succeeded
    }

    private fun findNode(
        root: AccessibilityNodeInfo,
        matches: (AccessibilityNodeInfo, NodeSnapshot) -> Boolean
    ): AccessibilityNodeInfo? {
        if (KillSwitchState.isTriggered.value) return null
        val pending = ArrayDeque<NodeDepth>()
        var enqueuedCount = 0
        var found: AccessibilityNodeInfo? = null

        try {
            if (root.isVisibleToUser) {
                val snapshot = readNodeSnapshot(root) ?: return null
                if (matches(root, snapshot)) return root
                if (!snapshot.isPassword) {
                    enqueuedCount = enqueueChildren(root, 1, pending, enqueuedCount)
                }
            }

            while (
                pending.isNotEmpty() &&
                enqueuedCount <= MAX_NODES &&
                !KillSwitchState.isTriggered.value
            ) {
                val (node, depth) = pending.removeLast()
                var retainNode = false
                try {
                    if (!node.isVisibleToUser || KillSwitchState.isTriggered.value) continue
                    val snapshot = readNodeSnapshot(node) ?: break
                    if (matches(node, snapshot)) {
                        found = node
                        retainNode = true
                        break
                    }
                    if (!snapshot.isPassword && depth < MAX_DEPTH) {
                        enqueuedCount = enqueueChildren(
                            node,
                            depth + 1,
                            pending,
                            enqueuedCount
                        )
                    }
                } finally {
                    if (!retainNode) node.recycle()
                }
            }
            return found
        } finally {
            recyclePending(pending)
        }
    }

    private fun enqueueChildren(
        node: AccessibilityNodeInfo,
        depth: Int,
        pending: ArrayDeque<NodeDepth>,
        currentCount: Int
    ): Int {
        var count = currentCount
        for (childIndex in node.childCount - 1 downTo 0) {
            if (KillSwitchState.isTriggered.value || count >= MAX_NODES) break
            node.getChild(childIndex)?.let { child ->
                pending.addLast(NodeDepth(child, depth))
                count++
            }
        }
        return count
    }

    private fun readNodeSnapshot(node: AccessibilityNodeInfo): NodeSnapshot? {
        if (KillSwitchState.isTriggered.value) return null

        val className = node.className?.toString() ?: "Unknown"
        val viewId = node.viewIdResourceName
        val isPassword = node.isPassword
        val text = if (isPassword) {
            PASSWORD_MASK
        } else {
            val rawText = node.text?.toString() ?: node.contentDescription?.toString()
            if (rawText.isNullOrBlank()) {
                null
            } else {
                LocalPrivacyFilter.sanitize(rawText.take(MAX_RAW_TEXT_LENGTH)).maskedText
                    .take(MAX_SAFE_TEXT_LENGTH)
            }
        }
        if (KillSwitchState.isTriggered.value) return null

        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val snapshot = NodeSnapshot(
            className = className,
            text = text,
            viewId = viewId,
            isClickable = node.isClickable,
            isEditable = node.isEditable,
            isPassword = isPassword,
            isScrollable = node.isScrollable,
            bounds = bounds
        )
        ActionTraceBus.publish("READ", describeNode(snapshot), succeeded = true)
        return snapshot
    }

    private fun describeNode(snapshot: NodeSnapshot): String =
        "class=${snapshot.className} viewId=${snapshot.viewId ?: "none"} " +
            "text=${snapshot.text ?: "none"}"

    private fun NodeSnapshot.toSemanticNode() = SemanticNode(
        className = className,
        text = text,
        viewId = viewId,
        isClickable = isClickable,
        isEditable = isEditable,
        isPassword = isPassword,
        bounds = Rect(bounds)
    )

    private fun recyclePending(pending: ArrayDeque<NodeDepth>) {
        while (pending.isNotEmpty()) {
            pending.removeLast().node.recycle()
        }
    }

    companion object {
        private const val MAX_NODES = 200
        private const val MAX_DEPTH = 20
        private const val MAX_RAW_TEXT_LENGTH = 4_096
        private const val MAX_SAFE_TEXT_LENGTH = 512
        private const val PASSWORD_MASK = "[PASSWORD REDACTED]"
    }
}
