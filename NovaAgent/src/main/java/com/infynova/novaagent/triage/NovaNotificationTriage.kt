package com.infynova.novaagent.triage

import android.app.Notification
import android.app.RemoteInput
import android.service.notification.StatusBarNotification
import android.service.notification.NotificationListenerService
import com.infynova.novaagent.agent.NotificationReplyAction
import com.infynova.novaagent.agent.SensitiveSurfaceGuard
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.systemui.NovaIslandStatusBus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TriagedNotification(
    val id: String,
    val title: String,
    val text: String,
    val packageName: String,
    val category: NotificationCategory,
    val replyActions: List<NotificationReplyAction> = emptyList()
)

enum class NotificationCategory {
    NEEDS_ACTION,
    PEOPLE,
    SILENT_DIGEST
}

object NotificationTriageRepository {
    private val _notifications = MutableStateFlow<List<TriagedNotification>>(emptyList())
    private val _workFocusEnabled = MutableStateFlow(false)
    private var allNotifications: List<TriagedNotification> = emptyList()

    val notifications: StateFlow<List<TriagedNotification>> = _notifications.asStateFlow()
    val workFocusEnabled: StateFlow<Boolean> = _workFocusEnabled.asStateFlow()

    @Synchronized
    fun updateNotifications(list: List<TriagedNotification>) {
        allNotifications = list.toList()
        publishVisibleNotifications()
    }

    @Synchronized
    fun setWorkFocusEnabled(enabled: Boolean) {
        _workFocusEnabled.value = enabled
        publishVisibleNotifications()
    }

    private fun publishVisibleNotifications() {
        _notifications.value = if (_workFocusEnabled.value) {
            allNotifications.filter {
                it.category == NotificationCategory.NEEDS_ACTION ||
                    it.category == NotificationCategory.PEOPLE
            }
        } else {
            allNotifications
        }
    }
}

class NovaNotificationTriage : NotificationListenerService() {

    override fun onListenerConnected() {
        super.onListenerConnected()
        recalculateTriage()
    }

    override fun onListenerDisconnected() {
        NotificationTriageRepository.updateNotifications(emptyList())
        NovaIslandStatusBus.updateTimerActive(false)
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        recalculateTriage()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        recalculateTriage()
    }

    private fun recalculateTriage() {
        val active = activeNotifications ?: return
        NovaIslandStatusBus.updateTimerActive(
            active.any { sbn ->
                sbn.isOngoing &&
                    sbn.packageName.endsWith(".deskclock", ignoreCase = true) &&
                    sbn.notification.showsChronometer()
            }
        )
        val triaged = active.map { sbn ->
            val extras = sbn.notification.extras
            val title = LocalPrivacyFilter.sanitize(
                extras.getString(android.app.Notification.EXTRA_TITLE) ?: "Notification"
            ).maskedText
            val text = LocalPrivacyFilter.sanitize(
                extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty()
            ).maskedText
            val categoryStr = sbn.notification.category

            val cat = when {
                categoryStr == android.app.Notification.CATEGORY_MESSAGE ||
                        categoryStr == android.app.Notification.CATEGORY_CALL -> NotificationCategory.PEOPLE
                text.contains("otp", true) || text.contains("verify", true) ||
                        text.contains("action", true) -> NotificationCategory.NEEDS_ACTION
                else -> NotificationCategory.SILENT_DIGEST
            }

            TriagedNotification(
                id = sbn.key,
                title = title,
                text = text,
                packageName = sbn.packageName,
                category = cat,
                replyActions = extractReplyActions(sbn, title, text)
            )
        }
        NotificationTriageRepository.updateNotifications(triaged)
    }

    private fun extractReplyActions(
        sbn: StatusBarNotification,
        sanitizedTitle: String,
        sanitizedText: String
    ): List<NotificationReplyAction> {
        return sbn.notification.actions.orEmpty().mapIndexedNotNull { index, action ->
            val pendingIntent = action.actionIntent ?: return@mapIndexedNotNull null
            val inputs = action.remoteInputs.orEmpty()
                .filter { remoteInput ->
                    !remoteInput.resultKey.isNullOrBlank() &&
                        (remoteInput.allowFreeFormInput || !remoteInput.choices.isNullOrEmpty())
                }
            if (inputs.isEmpty()) return@mapIndexedNotNull null
            val choices = inputs
                .flatMap { it.choices.orEmpty().asList() }
                .map { LocalPrivacyFilter.sanitize(it.toString()).maskedText }
                .distinct()
            NotificationReplyAction(
                id = "${sbn.key}:$index",
                label = LocalPrivacyFilter.sanitize(
                    action.title?.toString()?.takeIf(String::isNotBlank) ?: "Reply"
                ).maskedText,
                packageName = sbn.packageName,
                choices = choices,
                allowsFreeFormInput = inputs.any(RemoteInput::getAllowFreeFormInput),
                safetyBlocked =
                    SensitiveSurfaceGuard.isProtectedPackage(sbn.packageName) ||
                        SensitiveSurfaceGuard.isProtectedText(sanitizedTitle) ||
                        SensitiveSurfaceGuard.isProtectedText(sanitizedText),
                pendingIntent = pendingIntent,
                remoteInputs = inputs
            )
        }
    }
}
