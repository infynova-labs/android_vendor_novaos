package com.infynova.novaagent.perception

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import com.infynova.novaagent.agent.SafeGuiFallbackRegistry
import com.infynova.novaagent.agent.SafeGuiResult
import com.infynova.novaagent.agent.SensitiveSurfaceGuard
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import java.io.Closeable
import java.util.ArrayDeque

data class SemanticNode(
    val className: String,
    val text: String?,
    val viewId: String?,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val bounds: android.graphics.Rect
)

class NovaScreenPerceptionService : AccessibilityService() {
    private data class QueuedNode(val node: AccessibilityNodeInfo, val depth: Int)

    private var fallbackRegistration: Closeable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        fallbackRegistration = SafeGuiFallbackRegistry.register { target, publishNodeEvent ->
            clickOneSafeTarget(target, publishNodeEvent)
        }
    }

    override fun onDestroy() {
        fallbackRegistration?.close()
        fallbackRegistration = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (ActionTraceRepository.isKillSwitchActive.value) return
        val source = event?.source ?: return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                val text = source.text?.toString() ?: source.contentDescription?.toString() ?: "Unknown"
                val sanitized = LocalPrivacyFilter.sanitize(text, source.isPassword)
                ActionTraceRepository.addTrace("TAP", "Clicked node: '${sanitized.maskedText}' (${sanitized.redactionSummary})")
            }
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                val text = source.text?.toString() ?: ""
                val sanitized = LocalPrivacyFilter.sanitize(text, source.isPassword)
                ActionTraceRepository.addTrace("INPUT", "Text input in [${source.viewId ?: source.className}]: '${sanitized.maskedText}'")
            }
            else -> {}
        }
        source.recycle()
    }

    override fun onInterrupt() {
        ActionTraceRepository.addTrace("SYSTEM", "Accessibility service interrupted.")
    }

    fun parseSemanticTree(): List<SemanticNode> {
        val rootNode = rootInActiveWindow ?: return emptyList()
        val nodes = mutableListOf<SemanticNode>()
        traverseNode(rootNode, nodes)
        rootNode.recycle()
        return nodes
    }

    private fun traverseNode(node: AccessibilityNodeInfo, outList: MutableList<SemanticNode>) {
        if (!node.isVisibleToUser) return
        val rawText = node.text?.toString() ?: node.contentDescription?.toString()
        val sanitizedText = rawText?.let { LocalPrivacyFilter.sanitize(it, node.isPassword).maskedText }
        
        val bounds = android.graphics.Rect()
        node.getBoundsInScreen(bounds)

        outList.add(
            SemanticNode(
                className = node.className?.toString() ?: "Unknown",
                text = sanitizedText,
                viewId = node.viewIdResourceName,
                isClickable = node.isClickable,
                isEditable = node.isEditable,
                bounds = bounds
            )
        )

        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                traverseNode(child, outList)
                child.recycle()
            }
        }
    }

    private fun clickOneSafeTarget(
        targetText: String,
        publishNodeEvent: (String) -> Unit
    ): SafeGuiResult {
        KillSwitchController.checkActive()
        val root = rootInActiveWindow
            ?: return SafeGuiResult(false, message = "No active app window is available.")
        val packageName = root.packageName?.toString()
        if (SensitiveSurfaceGuard.isProtectedPackage(packageName)) {
            root.recycle()
            return blockSensitiveFallback("Protected app detected; no UI action was taken.")
        }

        val pending = ArrayDeque<QueuedNode>()
        var enqueued = 1
        var protectedSurface = false
        var candidate: AccessibilityNodeInfo? = null
        pending.addLast(QueuedNode(root, 0))
        try {
            while (pending.isNotEmpty() && !KillSwitchController.isActive.value) {
                KillSwitchController.checkActive()
                val (node, depth) = pending.removeLast()
                try {
                    if (!node.isVisibleToUser) continue
                    KillSwitchController.checkActive()
                    val rawText = node.text?.toString() ?: node.contentDescription?.toString()
                    val safeText = rawText?.let {
                        LocalPrivacyFilter.sanitize(it.take(MAX_NODE_TEXT_LENGTH), node.isPassword)
                            .maskedText
                            .take(MAX_NODE_TEXT_LENGTH)
                    }
                    val viewId = node.viewIdResourceName
                    val description = "package=${packageName ?: "unknown"} " +
                        "viewId=${viewId ?: "none"} text=${safeText ?: "none"}"
                    publishNodeEvent(description)

                    if (
                        node.isPassword ||
                        SensitiveSurfaceGuard.isProtectedText(safeText) ||
                        SensitiveSurfaceGuard.isProtectedText(viewId)
                    ) {
                        protectedSurface = true
                    }

                    if (
                        candidate == null &&
                        !node.isPassword &&
                        !node.isEditable &&
                        node.isClickable &&
                        !SensitiveSurfaceGuard.isProtectedText(safeText) &&
                        safeText?.contains(targetText, ignoreCase = true) == true
                    ) {
                        candidate = AccessibilityNodeInfo.obtain(node)
                    }

                    if (depth < MAX_NODE_DEPTH && !node.isPassword) {
                        for (index in node.childCount - 1 downTo 0) {
                            if (enqueued >= MAX_NODE_COUNT) break
                            KillSwitchController.checkActive()
                            node.getChild(index)?.let { child ->
                                pending.addLast(QueuedNode(child, depth + 1))
                                enqueued++
                            }
                        }
                    }
                } finally {
                    node.recycle()
                }
            }

            KillSwitchController.checkActive()
            if (protectedSurface) {
                candidate?.recycle()
                candidate = null
                return blockSensitiveFallback(
                    "Protected payment, credential, OTP, password, or deletion surface detected."
                )
            }
            val clickableTarget = candidate
                ?: return SafeGuiResult(false, message = "No matching safe clickable target was found.")
            val activeRoot = rootInActiveWindow
            val activePackage = activeRoot?.packageName?.toString()
            activeRoot?.recycle()
            if (activePackage != packageName) {
                clickableTarget.recycle()
                candidate = null
                return SafeGuiResult(false, message = "The foreground app changed; no UI action was taken.")
            }
            KillSwitchController.checkActive()
            val clicked = clickableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            publishNodeEvent(
                "click package=${packageName ?: "unknown"} " +
                    "result=${if (clicked) "activated" else "not activated"}"
            )
            return SafeGuiResult(
                succeeded = clicked,
                message = if (clicked) {
                    "One reviewed UI target was activated."
                } else {
                    "The reviewed UI target rejected the click."
                }
            )
        } finally {
            candidate?.recycle()
            while (pending.isNotEmpty()) pending.removeLast().node.recycle()
        }
    }

    private fun blockSensitiveFallback(message: String): SafeGuiResult {
        InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
        ActionTraceRepository.addTrace("GUI_BLOCKED", message, blocked = true)
        return SafeGuiResult(false, blocked = true, message = message)
    }

    companion object {
        private const val MAX_NODE_COUNT = 200
        private const val MAX_NODE_DEPTH = 20
        private const val MAX_NODE_TEXT_LENGTH = 512
    }
}
