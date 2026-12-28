package com.infynova.novaagent.service

import android.app.Notification
import android.app.NotificationManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NotificationTriageBuckets(
    val needsAction: List<StatusBarNotification> = emptyList(),
    val people: List<StatusBarNotification> = emptyList(),
    val silentDigest: List<StatusBarNotification> = emptyList()
)

class NovaNotificationTriage : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        val currentNotifications = activeNotifications.orEmpty()
        synchronized(stateLock) {
            notifications.clear()
            rankings.clear()
            currentNotifications.forEach { notifications[it.key] = it }
            currentNotifications.forEach { notification ->
                getRanking(notification.key)?.let { rankings[notification.key] = it.importance }
            }
            publishBuckets()
        }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        synchronized(stateLock) {
            notifications[sbn.key] = sbn
            getRanking(sbn.key)?.let { rankings[sbn.key] = it.importance }
            publishBuckets()
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        synchronized(stateLock) {
            notifications.remove(sbn.key)
            rankings.remove(sbn.key)
            publishBuckets()
        }
    }

    override fun onNotificationRankingUpdate(rankingMap: RankingMap) {
        synchronized(stateLock) {
            notifications.keys.forEach { key ->
                val ranking = Ranking()
                if (rankingMap.getRanking(key, ranking)) {
                    rankings[key] = ranking.importance
                } else {
                    rankings.remove(key)
                }
            }
            publishBuckets()
        }
    }

    override fun onListenerDisconnected() {
        synchronized(stateLock) {
            notifications.clear()
            rankings.clear()
            mutableBuckets.value = NotificationTriageBuckets()
        }
        super.onListenerDisconnected()
    }

    private fun getRanking(key: String): Ranking? {
        val ranking = Ranking()
        return getCurrentRanking().takeIf { it.getRanking(key, ranking) }?.let { ranking }
    }

    private fun publishBuckets() {
        val needsAction = mutableListOf<StatusBarNotification>()
        val people = mutableListOf<StatusBarNotification>()
        val silentDigest = mutableListOf<StatusBarNotification>()

        notifications.values
            .sortedByDescending { it.postTime }
            .forEach { notification ->
                when (bucketFor(notification)) {
                    Bucket.NEEDS_ACTION -> needsAction += notification
                    Bucket.PEOPLE -> people += notification
                    Bucket.SILENT_DIGEST -> silentDigest += notification
                }
            }

        mutableBuckets.value = NotificationTriageBuckets(
            needsAction = needsAction,
            people = people,
            silentDigest = silentDigest
        )
    }

    private fun bucketFor(sbn: StatusBarNotification): Bucket {
        val notification = sbn.notification
        if (isPeopleNotification(notification)) return Bucket.PEOPLE

        val importance = rankings[sbn.key]
        if (
            importance == NotificationManager.IMPORTANCE_MIN ||
            importance == NotificationManager.IMPORTANCE_LOW ||
            isSilent(notification)
        ) {
            return Bucket.SILENT_DIGEST
        }

        return Bucket.NEEDS_ACTION
    }

    private fun isPeopleNotification(notification: Notification): Boolean {
        return when (notification.category) {
            Notification.CATEGORY_MESSAGE,
            Notification.CATEGORY_SOCIAL,
            Notification.CATEGORY_CALL -> true
            else -> notification.extras.containsKey(Notification.EXTRA_PEOPLE_LIST) ||
                notification.extras.containsKey(Notification.EXTRA_PEOPLE)
        }
    }

    private fun isSilent(notification: Notification): Boolean {
        val hasSound = notification.sound != null ||
            notification.defaults and Notification.DEFAULT_SOUND != 0
        val hasVibration = notification.vibrate != null ||
            notification.defaults and Notification.DEFAULT_VIBRATE != 0
        return !hasSound && !hasVibration
    }

    private enum class Bucket {
        NEEDS_ACTION,
        PEOPLE,
        SILENT_DIGEST
    }

    companion object {
        private val stateLock = Any()
        private val notifications = linkedMapOf<String, StatusBarNotification>()
        private val rankings = mutableMapOf<String, Int>()
        private val mutableBuckets = MutableStateFlow(NotificationTriageBuckets())

        val buckets: StateFlow<NotificationTriageBuckets> = mutableBuckets.asStateFlow()
    }
}

val notificationTriageBuckets: StateFlow<NotificationTriageBuckets>
    get() = NovaNotificationTriage.buckets
