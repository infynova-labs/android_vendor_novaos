package com.infynova.novaagent.triage

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class TriagedNotification(
    val id: String,
    val title: String,
    val text: String,
    val packageName: String,
    val category: NotificationCategory
)

enum class NotificationCategory {
    NEEDS_ACTION,
    PEOPLE,
    SILENT_DIGEST
}

object NotificationTriageRepository {
    private val _notifications = MutableStateFlow<List<TriagedNotification>>(emptyList())
    val notifications: StateFlow<List<TriagedNotification>> = _notifications.asStateFlow()

    fun updateNotifications(list: List<TriagedNotification>) {
        _notifications.value = list
    }
}

class NovaNotificationTriage : NotificationListenerService() {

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
                category = cat
            )
        }
        NotificationTriageRepository.updateNotifications(triaged)
    }
}
