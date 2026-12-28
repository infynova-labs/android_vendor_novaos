package com.infynova.novaagent.perception

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityEvent
import com.infynova.novaagent.privacy.LocalPrivacyFilter

data class SemanticNode(
    val className: String,
    val text: String?,
    val viewId: String?,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val bounds: android.graphics.Rect
)

class NovaScreenPerceptionService : AccessibilityService() {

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

    fun tapNodeByText(targetText: String): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        val root = rootInActiveWindow ?: return false
        val found = findNodeByTextRecursive(root, targetText)
        val success = found?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        ActionTraceRepository.addTrace("ACTION", "Tap node by text '$targetText': ${if (success) "SUCCESS" else "FAILED"}")
        found?.recycle()
        root.recycle()
        return success
    }

    private fun findNodeByTextRecursive(node: AccessibilityNodeInfo, targetText: String): AccessibilityNodeInfo? {
        val text = node.text?.toString() ?: node.contentDescription?.toString()
        if (text != null && text.contains(targetText, ignoreCase = true)) {
            if (node.isClickable) return node
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            if (child != null) {
                val matched = findNodeByTextRecursive(child, targetText)
                if (matched != null) {
                    child.recycle()
                    return matched
                }
                child.recycle()
            }
        }
        return null
    }

    fun tapNodeById(resourceId: String): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        val root = rootInActiveWindow ?: return false
        val nodes = root.findAccessibilityNodeInfosByViewId(resourceId)
        val target = nodes.firstOrNull { it.isClickable } ?: nodes.firstOrNull()
        val success = target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        ActionTraceRepository.addTrace("ACTION", "Tap node by ID '$resourceId': ${if (success) "SUCCESS" else "FAILED"}")
        target?.recycle()
        nodes.forEach { it.recycle() }
        root.recycle()
        return success
    }

    fun inputTextIntoFocused(text: String): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        val root = rootInActiveWindow ?: return false
        val focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        val sanitized = LocalPrivacyFilter.sanitize(text, focused?.isPassword == true)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, sanitized.maskedText)
        }
        val success = focused?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true
        ActionTraceRepository.addTrace("ACTION", "Input text into focused node: '${sanitized.maskedText}'")
        focused?.recycle()
        root.recycle()
        return success
    }

    fun scrollForward(): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        val root = rootInActiveWindow ?: return false
        val success = root.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
        ActionTraceRepository.addTrace("ACTION", "Scroll forward")
        root.recycle()
        return success
    }

    fun performGlobalBackAction(): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        val success = performGlobalAction(GLOBAL_ACTION_BACK)
        ActionTraceRepository.addTrace("ACTION", "Perform Global BACK")
        return success
    }

    fun launchAppByPackage(packageName: String): Boolean {
        if (ActionTraceRepository.isKillSwitchActive.value) return false
        return try {
            val intent = packageManager.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                ActionTraceRepository.addTrace("ACTION", "Launched app: $packageName")
                true
            } else {
                false
            }
        } catch (e: Exception) {
            ActionTraceRepository.addTrace("ERROR", "Failed to launch $packageName: ${e.message}", blocked = true)
            false
        }
    }
}
