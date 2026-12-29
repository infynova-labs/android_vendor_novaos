package com.infynova.novaagent.agent

import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Bundle
import android.os.Process
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import java.util.Locale

data class AvailableAppShortcut(
    val packageName: String,
    val shortcutId: String,
    val label: String
)

data class ShortcutLaunchResult(
    val launched: Boolean,
    val message: String,
    val shortcut: AvailableAppShortcut? = null
)

data class NotificationReplyAction(
    val id: String,
    val label: String,
    val packageName: String,
    val choices: List<String>,
    val allowsFreeFormInput: Boolean,
    val safetyBlocked: Boolean,
    val pendingIntent: PendingIntent,
    val remoteInputs: List<RemoteInput>
)

class AppShortcutsAndNotificationEngine(context: Context) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(LauncherApps::class.java)
        ?: throw IllegalStateException("LauncherApps is unavailable on this device.")

    fun findMatchingShortcuts(query: String): List<AvailableAppShortcut> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isBlank()) return emptyList()
        val tokens = normalizedQuery.split(WHITESPACE).filter(String::isNotBlank)
        return queryInstalledShortcuts()
            .asSequence()
            .filterNot { SensitiveSurfaceGuard.isProtectedPackage(it.packageName) }
            .mapNotNull { shortcut ->
                val appLabel = try {
                    appContext.packageManager.getApplicationLabel(
                        appContext.packageManager.getApplicationInfo(shortcut.`package`, 0)
                    ).toString()
                } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                    return@mapNotNull null
                }
                val actionLabel = shortcut.shortLabelText()
                val longLabel = shortcut.longLabel?.toString().orEmpty()
                if (
                    SensitiveSurfaceGuard.isProtectedText(appLabel) ||
                    SensitiveSurfaceGuard.isProtectedText(actionLabel) ||
                    SensitiveSurfaceGuard.isProtectedText(longLabel) ||
                    REQUIRES_REVIEW_SHORTCUT.containsMatchIn("$actionLabel $longLabel")
                ) {
                    return@mapNotNull null
                }
                val combined = normalize("$appLabel $actionLabel $longLabel")
                if (tokens.all(combined::contains)) {
                    AvailableAppShortcut(
                        packageName = shortcut.`package`,
                        shortcutId = shortcut.id,
                        label = LocalPrivacyFilter.sanitize("$appLabel · $actionLabel").maskedText
                    )
                } else {
                    null
                }
            }
            .distinctBy { "${it.packageName}:${it.shortcutId}" }
            .toList()
    }

    fun launchMatchingShortcut(query: String): ShortcutLaunchResult {
        KillSwitchController.checkActive()
        val matches = findMatchingShortcuts(query)
        if (matches.isEmpty()) {
            return ShortcutLaunchResult(
                launched = false,
                message = "No safe app shortcut matched “${query.take(MAX_QUERY_LENGTH)}”."
            )
        }
        if (matches.size != 1) {
            val labels = matches.take(MAX_AMBIGUOUS_RESULTS).joinToString { it.label }
            return ShortcutLaunchResult(
                launched = false,
                message = "Several shortcuts matched: $labels. Specify the app or action."
            )
        }

        val shortcut = matches.single()
        if (
            SensitiveSurfaceGuard.isProtectedPackage(shortcut.packageName) ||
            SensitiveSurfaceGuard.isProtectedText(shortcut.label)
        ) {
            return ShortcutLaunchResult(
                launched = false,
                message = "This shortcut is blocked by NovaOS safety policy."
            )
        }
        KillSwitchController.checkActive()
        launcherApps.startShortcut(
            shortcut.packageName,
            shortcut.shortcutId,
            null,
            null,
            Process.myUserHandle()
        )
        return ShortcutLaunchResult(
            launched = true,
            message = "Opened “${shortcut.label}” from ${shortcut.packageName}.",
            shortcut = shortcut
        )
    }

    fun sendNotificationReply(action: NotificationReplyAction, response: String) {
        KillSwitchController.checkActive()
        val reply = response.trim()
        require(reply.isNotEmpty()) { "A quick reply cannot be blank." }
        require(reply.length <= MAX_REPLY_LENGTH) { "The quick reply is too long." }
        check(!SensitiveSurfaceGuard.isProtectedPackage(action.packageName)) {
            "Quick replies are disabled for protected payment or credential apps."
        }
        check(!action.safetyBlocked) {
            "Quick replies are disabled for this protected notification."
        }
        check(action.remoteInputs.isNotEmpty()) { "This notification no longer supports a text reply." }

        val fillInIntent = android.content.Intent()
        val results = Bundle()
        action.remoteInputs
            .filter(RemoteInput::getAllowFreeFormInput)
            .forEach { remoteInput -> results.putCharSequence(remoteInput.resultKey, reply) }
        if (results.isEmpty) {
            check(action.choices.any { it == reply }) {
                "Choose one of the reply suggestions offered by this notification."
            }
            action.remoteInputs.forEach { remoteInput ->
                if (remoteInput.choices.orEmpty().any { it.toString() == reply }) {
                    results.putCharSequence(remoteInput.resultKey, reply)
                }
            }
        }
        check(!results.isEmpty) { "The notification did not accept this reply value." }
        RemoteInput.addResultsToIntent(
            action.remoteInputs.toTypedArray(),
            fillInIntent,
            results
        )
        KillSwitchController.checkActive()
        action.pendingIntent.send(appContext, 0, fillInIntent)
    }

    private fun queryInstalledShortcuts(): List<ShortcutInfo> {
        val query = LauncherApps.ShortcutQuery().apply {
            setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_CACHED
            )
        }
        return launcherApps.getShortcuts(query, Process.myUserHandle()).orEmpty()
            .filter(ShortcutInfo::isEnabled)
    }

    private fun ShortcutInfo.shortLabelText(): String = shortLabel?.toString().orEmpty()

    private fun normalize(value: String): String =
        value.lowercase(Locale.ROOT).replace(WHITESPACE, " ").trim()

    companion object {
        private const val MAX_QUERY_LENGTH = 96
        private const val MAX_REPLY_LENGTH = 2_000
        private const val MAX_AMBIGUOUS_RESULTS = 5
        private val WHITESPACE = Regex("\\s+")
        private val REQUIRES_REVIEW_SHORTCUT = Regex(
            "(?i)\\b(send|reply|message|text|call|pay|transfer|delete|erase|remove|wipe|" +
                "checkout|confirm|appointment|event)\\b"
        )
    }
}
