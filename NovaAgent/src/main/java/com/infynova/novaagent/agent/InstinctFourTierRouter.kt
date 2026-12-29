package com.infynova.novaagent.agent

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import android.util.Log
import com.infynova.novaagent.core.ActionReceipt
import com.infynova.novaagent.core.ActionReceiptStatus
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.core.InstinctTier
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.memory.MemoryVaultStatus
import com.infynova.novaagent.memory.TransparentMemoryVault
import com.infynova.novaagent.nlp.IntentAction
import com.infynova.novaagent.nlp.IntentCategory
import com.infynova.novaagent.nlp.MultilingualIntentParser
import com.infynova.novaagent.nlp.ParsedIntent
import com.infynova.novaagent.nlp.SensitiveIntentKind
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.triage.NotificationCategory
import com.infynova.novaagent.triage.NovaNotificationTriage
import com.infynova.novaagent.triage.NotificationTriageRepository
import java.io.Closeable
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun interface BharatModeController {
    suspend fun toggle(): BharatModeOperationResult
}

data class BharatModeOperationResult(
    val success: Boolean,
    val message: String,
    val steps: List<String> = emptyList(),
    val permissionsUsed: List<String> = emptyList(),
    val handoff: Boolean = false
)

data class SafeGuiResult(
    val succeeded: Boolean,
    val blocked: Boolean = false,
    val message: String? = null
)

fun interface SafeGuiFallback {
    suspend fun clickSafeTarget(
        target: String,
        publishNodeEvent: (String) -> Unit
    ): SafeGuiResult
}

object SafeGuiFallbackRegistry {
    private val current = AtomicReference<SafeGuiFallback?>(null)

    fun register(fallback: SafeGuiFallback): Closeable {
        current.set(fallback)
        return Closeable { current.compareAndSet(fallback, null) }
    }

    internal fun active(): SafeGuiFallback? = current.get()
}

object SensitiveSurfaceGuard {
    private val sensitiveText = Regex(
        "(?i)\\b(upi|bank(?:ing)?|payment|pay(?:\\s+now)?|payee|transaction|otp|" +
            "one[ -]?time password|verification code|security code|verify|" +
            "password|passcode|pin|delete|erase|remove|wipe|format)\\b|" +
            "\\[REDACTED_(?:OTP|UPI|CARD|AADHAAR|PAN|PASSWORD|PIN)\\]|" +
            "भुगतान|बैंक|पासवर्ड|ओटीपी|मिटा|हटाओ"
    )
    private val sensitivePackageMarkers = listOf(
        "bank",
        "upi",
        "pay",
        "wallet",
        "paisa",
        "axis",
        "sbi",
        "icici",
        "hdfc",
        "kotak",
        "idfc",
        "indus",
        "rbl",
        "yesbank",
        "canara",
        "unionbank",
        "federal",
        "baroda",
        "pnb",
        "phonepe",
        "paytm",
        "gpay",
        "google.android.apps.nbu.paisa",
        "bhim",
        "cred",
        "mobikwik",
        "otp",
        "password"
    )

    fun isProtectedText(value: String?): Boolean =
        !value.isNullOrBlank() && sensitiveText.containsMatchIn(value)

    fun isProtectedPackage(packageName: String?): Boolean {
        val normalized = packageName?.lowercase(Locale.ROOT) ?: return false
        return sensitivePackageMarkers.any(normalized::contains)
    }

    fun isProtectedIntent(intent: ParsedIntent): Boolean =
        intent.category == IntentCategory.SENSITIVE ||
            intent.sensitiveKind != SensitiveIntentKind.NONE ||
            isProtectedText(intent.target) ||
            isProtectedText(intent.payload)
}

data class InstinctExecutionResult(
    val taskId: String?,
    val state: InstinctTaskState,
    val message: String,
    val tierUsed: InstinctTier?,
    val receipt: ActionReceipt? = null,
    val requiresConfirmation: Boolean = false,
    val memoryResults: List<MemoryItem> = emptyList()
)

class InstinctFourTierRouter(
    context: Context,
    private val memoryVault: TransparentMemoryVault = TransparentMemoryVault(context),
    private val bharatModeController: BharatModeController? = null
) : Closeable {
    private enum class PendingKind {
        MESSAGE_HANDOFF,
        CALENDAR_HANDOFF,
        UPI_HANDOFF,
        GUI_FALLBACK
    }

    private data class PendingAction(
        val taskId: String,
        val sanitizedPrompt: String,
        val piiMaskedCount: Int,
        val intent: ParsedIntent,
        val tier: InstinctTier,
        val kind: PendingKind
    )

    private val appContext = context.applicationContext
    private val parser = MultilingualIntentParser()
    private val appShortcutsEngine by lazy { AppShortcutsAndNotificationEngine(appContext) }
    private val taskMutex = Mutex()
    private val pendingAction = AtomicReference<PendingAction?>(null)
    private val killSwitchRegistration = KillSwitchController.registerAbortHandler(
        "Instinct pending action"
    ) {
        val pending = pendingAction.getAndSet(null)
        if (pending != null) {
            InstinctStateBus.finishTask(
                tierUsed = pending.tier,
                status = ActionReceiptStatus.ABORTED,
                finalStep = "Pending action aborted by the kill switch."
            )
        }
    }

    suspend fun executePrompt(rawPrompt: String): InstinctExecutionResult = taskMutex.withLock {
        abortUnconfirmedPreviousTask()
        val auditEvent = LocalPrivacyFilter.sanitize(rawPrompt)
        val sanitizedPrompt = auditEvent.maskedText
        if (sanitizedPrompt.isBlank()) {
            val receipt = InstinctStateBus.recordTerminalReceipt(
                sanitizedPrompt = sanitizedPrompt,
                piiMaskedCount = auditEvent.piiMaskedCount,
                tierUsed = null,
                status = ActionReceiptStatus.FAILED,
                stepsExecuted = listOf("Empty prompt rejected.")
            )
            return@withLock result(receipt.id, "Enter a command before submitting.", receipt)
        }
        val taskId = InstinctStateBus.beginTask(sanitizedPrompt, auditEvent.piiMaskedCount)
        var currentTier: InstinctTier? = null
        val currentJob = currentCoroutineContext()[Job]
            ?: throw IllegalStateException("Instinct execution requires a coroutine job.")
        val jobRegistration = KillSwitchController.registerJob("Instinct task $taskId", currentJob)

        try {
            KillSwitchController.checkActive()
            InstinctStateBus.recordStep("Prompt sanitized on device.")
            val intent = parser.parse(sanitizedPrompt)
            KillSwitchController.checkActive()
            if (intent.action == IntentAction.BLOCKED_SENSITIVE) {
                InstinctStateBus.finishTask(
                    tierUsed = null,
                    status = ActionReceiptStatus.BLOCKED,
                    finalStep = blockedMessage(intent.sensitiveKind)
                )
                InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
                return@withLock result(
                    taskId = taskId,
                    message = blockedMessage(intent.sensitiveKind),
                    receipt = InstinctStateBus.receipts.value.lastOrNull()
                )
            }
            if (intent.action == IntentAction.UPI_HANDOFF) {
                val tier = InstinctTier.TIER_3_DEEP_LINK
                currentTier = tier
                return@withLock requestConfirmation(
                    taskId,
                    sanitizedPrompt,
                    auditEvent.piiMaskedCount,
                    intent,
                    tier,
                    PendingKind.UPI_HANDOFF,
                    "This opens a blank UPI handoff only. NovaOS will not prepare or submit a payment."
                )
            }
            if (SensitiveSurfaceGuard.isProtectedIntent(intent)) {
                return@withLock blockSensitiveTask(
                    taskId,
                    intent,
                    "Sensitive target detected. Instinct will not act on it."
                )
            }
            return@withLock executeParsedIntent(
                taskId,
                sanitizedPrompt,
                auditEvent.piiMaskedCount,
                intent
            ) { selectedTier -> currentTier = selectedTier }
        } catch (error: CancellationException) {
            val receipt = InstinctStateBus.finishTask(
                tierUsed = currentTier,
                status = ActionReceiptStatus.ABORTED,
                finalStep = "Execution aborted before the next action."
            )
            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
            result(taskId, "Paused by the kill switch.", receipt)
        } catch (error: Exception) {
            Log.e(TAG, "Instinct task $taskId failed.", error)
            val receipt = InstinctStateBus.finishTask(
                tierUsed = currentTier,
                status = ActionReceiptStatus.FAILED,
                finalStep = "Execution failed: ${error.message ?: error.javaClass.simpleName}"
            )
            result(taskId, "Action failed; no success was reported.", receipt)
        } finally {
            jobRegistration.close()
        }
    }

    suspend fun confirmPendingAction(
        taskId: String,
        humanConfirmed: Boolean
    ): InstinctExecutionResult = taskMutex.withLock {
        val pending = pendingAction.get()
        if (pending == null || pending.taskId != taskId) {
            return@withLock result(null, "No matching action is awaiting confirmation.")
        }
        if (!humanConfirmed) {
            return@withLock result(
                taskId,
                "Confirmation is required before this action can continue.",
                requiresConfirmation = true,
                tierUsed = pending.tier
            )
        }

        try {
            KillSwitchController.checkActive()
            if (SensitiveSurfaceGuard.isProtectedIntent(pending.intent) &&
                pending.kind != PendingKind.UPI_HANDOFF
            ) {
                return@withLock blockPendingSensitive(pending)
            }
            InstinctStateBus.setTaskState(InstinctTaskState.EXECUTING)
            val outcome = when (pending.kind) {
                PendingKind.MESSAGE_HANDOFF -> prepareMessageHandoff(pending.intent)
                PendingKind.CALENDAR_HANDOFF -> prepareCalendarHandoff(pending.intent)
                PendingKind.UPI_HANDOFF -> openBlankUpiHandoff()
                PendingKind.GUI_FALLBACK -> runGuiFallback(pending.intent)
            }
            if (outcome.blocked) {
                pendingAction.compareAndSet(pending, null)
                val receipt = InstinctStateBus.finishTask(
                    pending.tier,
                    ActionReceiptStatus.BLOCKED,
                    outcome.message
                )
                InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
                return@withLock result(taskId, outcome.message, receipt, pending.tier)
            }
            if (!outcome.success) {
                pendingAction.compareAndSet(pending, null)
                val receipt = InstinctStateBus.finishTask(
                    pending.tier,
                    ActionReceiptStatus.FAILED,
                    outcome.message
                )
                return@withLock result(taskId, outcome.message, receipt, pending.tier)
            }
            pendingAction.compareAndSet(pending, null)
            val receipt = InstinctStateBus.finishTask(
                pending.tier,
                ActionReceiptStatus.HANDED_OFF,
                outcome.message
            )
            result(taskId, outcome.message, receipt, pending.tier)
        } catch (error: CancellationException) {
            pendingAction.compareAndSet(pending, null)
            val receipt = InstinctStateBus.finishTask(
                pending.tier,
                ActionReceiptStatus.ABORTED,
                "Confirmed action was stopped by the kill switch."
            )
            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
            result(taskId, "Action stopped by the kill switch.", receipt, pending.tier)
        } catch (error: Exception) {
            Log.e(TAG, "Confirmed action $taskId failed.", error)
            pendingAction.compareAndSet(pending, null)
            val receipt = InstinctStateBus.finishTask(
                pending.tier,
                ActionReceiptStatus.FAILED,
                "Action failed: ${error.message ?: error.javaClass.simpleName}"
            )
            result(taskId, "Action failed; no success was reported.", receipt, pending.tier)
        }
    }

    fun declinePendingAction(taskId: String): InstinctExecutionResult {
        val pending = pendingAction.get()
        if (pending == null || pending.taskId != taskId) {
            return result(null, "No matching action is awaiting confirmation.")
        }
        if (!pendingAction.compareAndSet(pending, null)) {
            return result(taskId, "The pending action changed; nothing was executed.")
        }
        val receipt = InstinctStateBus.finishTask(
            pending.tier,
            ActionReceiptStatus.ABORTED,
            "User declined the pending action."
        )
        InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
        return result(taskId, "Pending action cancelled.", receipt, pending.tier)
    }

    override fun close() {
        killSwitchRegistration.close()
    }

    private suspend fun executeParsedIntent(
        taskId: String,
        prompt: String,
        piiMaskedCount: Int,
        intent: ParsedIntent,
        onTierSelected: (InstinctTier) -> Unit
    ): InstinctExecutionResult {
        KillSwitchController.checkActive()
        InstinctStateBus.setTaskState(InstinctTaskState.EXECUTING)
        return when (intent.action) {
            IntentAction.FLASHLIGHT_ON,
            IntentAction.FLASHLIGHT_OFF,
            IntentAction.WIFI_ON,
            IntentAction.WIFI_OFF,
            IntentAction.BLUETOOTH_ON,
            IntentAction.BLUETOOTH_OFF,
            IntentAction.DND_ON,
            IntentAction.DND_OFF,
            IntentAction.ADJUST_BRIGHTNESS,
            IntentAction.ADJUST_VOLUME,
            IntentAction.TOGGLE_BHARAT_MODE -> {
                onTierSelected(InstinctTier.TIER_1_SYSTEM)
                executeSystemControl(taskId, intent)
            }
            IntentAction.SET_ALARM,
            IntentAction.SET_TIMER -> {
                onTierSelected(InstinctTier.TIER_1_SYSTEM)
                handoffAlarmOrTimer(taskId, intent)
            }
            IntentAction.REMEMBER -> {
                onTierSelected(InstinctTier.TIER_2_TYPED_ACTION)
                if (intent.payload.isNullOrBlank()) {
                    failTask(
                        taskId,
                        InstinctTier.TIER_2_TYPED_ACTION,
                        "Say “remember” followed by the note you want stored."
                    )
                } else {
                    saveMemory(taskId, intent)
                }
            }
            IntentAction.SEARCH_MEMORY -> {
                onTierSelected(InstinctTier.TIER_2_TYPED_ACTION)
                searchMemory(taskId, intent)
            }
            IntentAction.LAUNCH_APP_SHORTCUT -> {
                onTierSelected(InstinctTier.TIER_2_TYPED_ACTION)
                launchAppShortcut(taskId, intent)
            }
            IntentAction.SUMMARIZE_NOTIFICATIONS -> {
                onTierSelected(InstinctTier.TIER_1_SYSTEM)
                summarizeNotifications(taskId)
            }
            IntentAction.LOOKUP_CONTACT -> {
                onTierSelected(InstinctTier.TIER_2_TYPED_ACTION)
                lookupContact(taskId, intent)
            }
            IntentAction.CREATE_CALENDAR_EVENT -> {
                onTierSelected(InstinctTier.TIER_2_TYPED_ACTION)
                requestConfirmation(
                    taskId,
                    prompt,
                    piiMaskedCount,
                    intent,
                    InstinctTier.TIER_2_TYPED_ACTION,
                    PendingKind.CALENDAR_HANDOFF,
                    "Review the event in Calendar before saving it."
                )
            }
            IntentAction.PREPARE_MESSAGE -> {
                onTierSelected(InstinctTier.TIER_3_DEEP_LINK)
                requestConfirmation(
                    taskId,
                    prompt,
                    piiMaskedCount,
                    intent,
                    InstinctTier.TIER_3_DEEP_LINK,
                    PendingKind.MESSAGE_HANDOFF,
                    "Review the pre-filled message. Instinct will not press Send."
                )
            }
            IntentAction.NAVIGATE -> {
                onTierSelected(InstinctTier.TIER_3_DEEP_LINK)
                openMaps(taskId, intent)
            }
            IntentAction.UNMATCHED -> {
                onTierSelected(InstinctTier.TIER_4_GUI_FALLBACK)
                requestConfirmation(
                    taskId,
                    prompt,
                    piiMaskedCount,
                    intent,
                    InstinctTier.TIER_4_GUI_FALLBACK,
                    PendingKind.GUI_FALLBACK,
                    "Review the target before allowing a single safe UI action."
                )
            }
            IntentAction.UPI_HANDOFF,
            IntentAction.BLOCKED_SENSITIVE -> blockSensitiveTask(
                taskId,
                intent,
                "Sensitive action blocked."
            )
        }
    }

    private suspend fun executeSystemControl(
        taskId: String,
        intent: ParsedIntent
    ): InstinctExecutionResult {
        KillSwitchController.checkActive()
        InstinctStateBus.setTaskState(InstinctTaskState.EXECUTING)
        return when (intent.action) {
            IntentAction.FLASHLIGHT_ON,
            IntentAction.FLASHLIGHT_OFF -> setFlashlight(taskId, intent.action)
            IntentAction.WIFI_ON,
            IntentAction.WIFI_OFF -> openSettingsHandoff(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY),
                "Opened connectivity controls; confirm the Wi-Fi change there."
            )
            IntentAction.BLUETOOTH_ON,
            IntentAction.BLUETOOTH_OFF -> openSettingsHandoff(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                Intent(Settings.ACTION_BLUETOOTH_SETTINGS),
                "Opened Bluetooth settings; confirm the change there."
            )
            IntentAction.DND_ON,
            IntentAction.DND_OFF -> setDoNotDisturb(taskId, intent.action)
            IntentAction.ADJUST_BRIGHTNESS -> setBrightness(taskId, intent.payload)
            IntentAction.ADJUST_VOLUME -> adjustVolume(taskId, intent.payload)
            IntentAction.TOGGLE_BHARAT_MODE -> toggleBharatMode(taskId)
            else -> failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Unsupported system action.")
        }
    }

    private fun setFlashlight(taskId: String, action: IntentAction): InstinctExecutionResult {
        KillSwitchController.checkActive()
        if (!hasPermission(Manifest.permission.CAMERA)) {
            return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Camera permission is required before changing the flashlight."
            )
        }
        val manager = appContext.getSystemService(CameraManager::class.java)
            ?: return failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Camera service is unavailable.")
        return try {
            val cameraId = manager.cameraIdList.firstOrNull { id ->
                manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "No flashlight is available on this device."
            )
            KillSwitchController.checkActive()
            val enabled = action == IntentAction.FLASHLIGHT_ON
            manager.setTorchMode(cameraId, enabled)
            completeTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                if (enabled) "Flashlight enabled." else "Flashlight disabled.",
                permission = Manifest.permission.CAMERA
            )
        } catch (error: CameraAccessException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Camera hardware rejected the request.")
        } catch (error: SecurityException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Camera permission was denied.")
        }
    }

    private fun setDoNotDisturb(
        taskId: String,
        action: IntentAction
    ): InstinctExecutionResult {
        val manager = appContext.getSystemService(NotificationManager::class.java)
            ?: return failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Notification service is unavailable.")
        if (!manager.isNotificationPolicyAccessGranted) {
            return openSettingsHandoff(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS),
                "Grant Do Not Disturb access in Settings, then retry."
            )
        }
        return try {
            KillSwitchController.checkActive()
            manager.setInterruptionFilter(
                if (action == IntentAction.DND_ON) {
                    NotificationManager.INTERRUPTION_FILTER_NONE
                } else {
                    NotificationManager.INTERRUPTION_FILTER_ALL
                }
            )
            completeTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                if (action == IntentAction.DND_ON) "Do Not Disturb enabled."
                else "Do Not Disturb disabled.",
                permission = "Notification policy access"
            )
        } catch (error: SecurityException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Do Not Disturb access was denied.")
        }
    }

    private fun setBrightness(taskId: String, percentage: String?): InstinctExecutionResult {
        val level = percentage?.toIntOrNull()
        if (level == null || level !in 0..100) {
            return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Specify a brightness percentage from 0 to 100."
            )
        }
        if (!Settings.System.canWrite(appContext)) {
            return openSettingsHandoff(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${appContext.packageName}")
                ),
                "Grant display-setting access, then retry the brightness change."
            )
        }
        return try {
            KillSwitchController.checkActive()
            val maximum = MAX_SCREEN_BRIGHTNESS
            val value = level * maximum / 100
            check(
                Settings.System.putInt(
                    appContext.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    value
                )
            ) { "System rejected the brightness value." }
            completeTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Brightness set to $level percent.",
                permission = Manifest.permission.WRITE_SETTINGS
            )
        } catch (error: SecurityException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Display-setting access was denied.")
        } catch (error: IllegalStateException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, error.message ?: "Brightness change failed.")
        }
    }

    private fun adjustVolume(taskId: String, direction: String?): InstinctExecutionResult {
        val audio = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Audio service is unavailable.")
        val adjustment = when (direction) {
            "up" -> AudioManager.ADJUST_RAISE
            "down" -> AudioManager.ADJUST_LOWER
            "mute" -> AudioManager.ADJUST_MUTE
            "unmute" -> AudioManager.ADJUST_UNMUTE
            else -> return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Say volume up, volume down, mute, or unmute."
            )
        }
        return try {
            KillSwitchController.checkActive()
            audio.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                adjustment,
                AudioManager.FLAG_SHOW_UI
            )
            completeTask(taskId, InstinctTier.TIER_1_SYSTEM, "Media volume adjusted.")
        } catch (error: SecurityException) {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, "The system denied the volume request.")
        }
    }

    private suspend fun toggleBharatMode(taskId: String): InstinctExecutionResult {
        val controller = bharatModeController
            ?: return failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Bharat Mode is unavailable.")
        KillSwitchController.checkActive()
        val operation = try {
            controller.toggle()
        } catch (error: SecurityException) {
            return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Android denied a Bharat Mode system permission."
            )
        }
        operation.steps.forEach { InstinctStateBus.recordStep(it) }
        operation.permissionsUsed.forEach { permission ->
            InstinctStateBus.recordStep("Used system permission: $permission.", permission)
        }
        return if (operation.handoff) {
            val receipt = InstinctStateBus.finishTask(
                InstinctTier.TIER_1_SYSTEM,
                ActionReceiptStatus.HANDED_OFF,
                operation.message
            )
            result(taskId, operation.message, receipt, InstinctTier.TIER_1_SYSTEM)
        } else if (operation.success) {
            completeTask(taskId, InstinctTier.TIER_1_SYSTEM, operation.message)
        } else {
            failTask(taskId, InstinctTier.TIER_1_SYSTEM, operation.message)
        }
    }

    private fun handoffAlarmOrTimer(
        taskId: String,
        intent: ParsedIntent
    ): InstinctExecutionResult {
        val actionIntent = when (intent.action) {
            IntentAction.SET_ALARM -> buildAlarmIntent(intent.payload)
            IntentAction.SET_TIMER -> buildTimerIntent(intent.payload)
            else -> return failTask(taskId, InstinctTier.TIER_1_SYSTEM, "Invalid clock action.")
        }
        return openSettingsHandoff(
            taskId,
            InstinctTier.TIER_1_SYSTEM,
            actionIntent,
            if (intent.action == IntentAction.SET_ALARM) {
                "Opened the system alarm editor. Review and save the alarm there."
            } else {
                "Opened the system timer. Review and start it there."
            },
            permission = "com.android.alarm.permission.SET_ALARM"
        )
    }

    private fun buildAlarmIntent(timeText: String?): Intent {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM)
        if (!timeText.isNullOrBlank()) {
            val match = ALARM_TIME.find(timeText)
                ?: throw IllegalArgumentException("Could not understand the alarm time.")
            var hour = match.groupValues[1].toInt()
            val minute = match.groupValues[2].toIntOrNull() ?: 0
            val meridiem = match.groupValues[3].filter(Char::isLetter).lowercase(Locale.ROOT)
            require(minute in 0..59) { "Alarm minutes must be from 0 to 59." }
            if (meridiem == "am" || meridiem == "pm") {
                require(hour in 1..12) { "Alarm hour must be from 1 to 12." }
                hour = (hour % 12) + if (meridiem == "pm") 12 else 0
            } else {
                require(hour in 0..23) { "Alarm hour must be from 0 to 23." }
            }
            intent.putExtra(AlarmClock.EXTRA_HOUR, hour)
            intent.putExtra(AlarmClock.EXTRA_MINUTES, minute)
        }
        intent.putExtra(AlarmClock.EXTRA_MESSAGE, "NovaOS alarm")
        intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        return intent
    }

    private fun buildTimerIntent(durationText: String?): Intent {
        if (durationText.isNullOrBlank()) return Intent(AlarmClock.ACTION_SET_TIMER)
        val match = TIMER_DURATION.find(durationText)
            ?: throw IllegalArgumentException("Could not understand the timer duration.")
        val amount = match.groupValues[1].toLongOrNull()
            ?: throw IllegalArgumentException("Timer duration is invalid.")
        val unit = match.groupValues[2].lowercase(Locale.ROOT)
        val multiplier = when {
            unit.startsWith("hour") || unit.startsWith("hr") || unit == "घंटे" -> 3_600L
            unit.startsWith("min") || unit == "मिनट" -> 60L
            else -> 1L
        }
        val seconds = Math.multiplyExact(amount, multiplier)
        require(seconds in 1L..MAX_TIMER_SECONDS) {
            "Timer duration must be from 1 second to 24 hours."
        }
        return Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds.toInt())
            .putExtra(AlarmClock.EXTRA_MESSAGE, "NovaOS timer")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, false)
    }

    private suspend fun saveMemory(
        taskId: String,
        intent: ParsedIntent
    ): InstinctExecutionResult {
        val content = intent.payload?.takeIf(String::isNotBlank)
            ?: return failTask(taskId, InstinctTier.TIER_2_TYPED_ACTION, "There is no note to remember.")
        KillSwitchController.checkActive()
        val item = memoryVault.addMemory(MemoryKind.NOTE, content)
        return completeTask(
            taskId,
            InstinctTier.TIER_2_TYPED_ACTION,
            "Saved a private note on this device.",
            memoryResults = listOf(item)
        )
    }

    private fun searchMemory(taskId: String, intent: ParsedIntent): InstinctExecutionResult {
        KillSwitchController.checkActive()
        if (memoryVault.status.value != MemoryVaultStatus.READY) {
            return failTask(taskId, InstinctTier.TIER_2_TYPED_ACTION, "Local memory is not ready.")
        }

        private fun launchAppShortcut(
            taskId: String,
            intent: ParsedIntent
        ): InstinctExecutionResult {
            val query = intent.target?.takeIf(String::isNotBlank)
                ?: return failTask(
                    taskId,
                    InstinctTier.TIER_2_TYPED_ACTION,
                    "Name the app shortcut you want to open."
                )
            val launchResult = appShortcutsEngine.launchMatchingShortcut(query)
            return if (launchResult.launched) {
                completeTask(
                    taskId,
                    InstinctTier.TIER_2_TYPED_ACTION,
                    launchResult.message,
                    permission = Manifest.permission.QUERY_ALL_PACKAGES
                )
            } else {
                failTask(taskId, InstinctTier.TIER_2_TYPED_ACTION, launchResult.message)
            }
        }
        val matches = memoryVault.searchMemories(intent.payload.orEmpty())
        return completeTask(
            taskId,
            InstinctTier.TIER_2_TYPED_ACTION,
            "Found ${matches.size} matching local memory item(s).",
            memoryResults = matches
        )
    }

    private fun summarizeNotifications(taskId: String): InstinctExecutionResult {
        KillSwitchController.checkActive()
        val manager = appContext.getSystemService(NotificationManager::class.java)
            ?: return failTask(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                "Notification service is unavailable."
            )
        val listener = ComponentName(appContext, NovaNotificationTriage::class.java)
        if (!manager.isNotificationListenerAccessGranted(listener)) {
            return openSettingsHandoff(
                taskId,
                InstinctTier.TIER_1_SYSTEM,
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                "Enable NovaAgent notification access in Settings, then retry."
            )
        }
        val notifications = NotificationTriageRepository.notifications.value
        val summary = "Notifications: " +
            "${notifications.count { it.category == NotificationCategory.NEEDS_ACTION }} need attention, " +
            "${notifications.count { it.category == NotificationCategory.PEOPLE }} from people, " +
            "${notifications.count { it.category == NotificationCategory.SILENT_DIGEST }} silent."
        return completeTask(taskId, InstinctTier.TIER_1_SYSTEM, summary)
    }

    private fun lookupContact(
        taskId: String,
        intent: ParsedIntent
    ): InstinctExecutionResult {
        val name = intent.target?.takeIf(String::isNotBlank)
            ?: return failTask(taskId, InstinctTier.TIER_2_TYPED_ACTION, "Name a contact to look up.")
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return failTask(
                taskId,
                InstinctTier.TIER_2_TYPED_ACTION,
                "Contacts permission is not granted; no contact data was read."
            )
        }
        findContactPhone(name)
            ?: return failTask(taskId, InstinctTier.TIER_2_TYPED_ACTION, "No matching contact was found.")
        return completeTask(
            taskId,
            InstinctTier.TIER_2_TYPED_ACTION,
            "Found a matching contact. The number remains on-device.",
            permission = Manifest.permission.READ_CONTACTS
        )
    }

    private fun openMaps(taskId: String, intent: ParsedIntent): InstinctExecutionResult {
        val destination = intent.target?.takeIf(String::isNotBlank)
            ?: return failTask(taskId, InstinctTier.TIER_3_DEEP_LINK, "Provide a destination.")
        val uri = Uri.parse("geo:0,0?q=${Uri.encode(destination)}")
        return openSettingsHandoff(
            taskId,
            InstinctTier.TIER_3_DEEP_LINK,
            Intent(Intent.ACTION_VIEW, uri),
            "Opened Maps with the requested destination."
        )
    }

    private suspend fun requestConfirmation(
        taskId: String,
        prompt: String,
        piiMaskedCount: Int,
        intent: ParsedIntent,
        tier: InstinctTier,
        kind: PendingKind,
        message: String
    ): InstinctExecutionResult {
        KillSwitchController.checkActive()
        val pending = PendingAction(taskId, prompt, piiMaskedCount, intent, tier, kind)
        pendingAction.set(pending)
        KillSwitchController.checkActive()
        InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
        InstinctStateBus.recordStep("Awaiting explicit human confirmation.")
        return result(taskId, message, tierUsed = tier, requiresConfirmation = true)
    }

    private suspend fun prepareMessageHandoff(intent: ParsedIntent): HandoffOutcome {
        val recipient = intent.target?.takeIf(String::isNotBlank)
            ?: return HandoffOutcome(false, "Specify a contact before preparing the message.")
        val message = intent.payload?.takeIf(String::isNotBlank)
            ?: return HandoffOutcome(false, "Specify message text before preparing the message.")
        if (!hasPermission(Manifest.permission.READ_CONTACTS)) {
            return HandoffOutcome(false, "Contacts permission is not granted; no message was opened.")
        }
        KillSwitchController.checkActive()
        val number = findContactPhone(recipient)
            ?: return HandoffOutcome(false, "No matching contact was found; no message was opened.")
        InstinctStateBus.recordStep(
            "Resolved the recipient using on-device contacts.",
            Manifest.permission.READ_CONTACTS
        )
        val rawDigits = number.filter(Char::isDigit)
        val digits = when {
            rawDigits.length == 10 -> "91$rawDigits"
            rawDigits.length == 11 && rawDigits.startsWith('0') -> "91${rawDigits.drop(1)}"
            rawDigits.length in 8..15 -> rawDigits
            else -> null
        } ?: return HandoffOutcome(
            false,
            "The contact number is not suitable for a WhatsApp handoff."
        )
        val url = Uri.parse("https://wa.me/$digits?text=${Uri.encode(message)}")
        return startUserHandoff(
            Intent(Intent.ACTION_VIEW, url),
            "Review the message in WhatsApp. It was not sent."
        )
    }

    private fun prepareCalendarHandoff(intent: ParsedIntent): HandoffOutcome {
        val event = intent.payload?.takeIf(String::isNotBlank)
            ?: return HandoffOutcome(false, "Event details are required.")
        val action = Intent(Intent.ACTION_INSERT).apply {
            data = CalendarContract.Events.CONTENT_URI
            putExtra(CalendarContract.Events.TITLE, event.take(MAX_EVENT_TITLE_LENGTH))
        }
        return startUserHandoff(action, "Review the event in Calendar before saving.")
    }

    private fun openBlankUpiHandoff(): HandoffOutcome {
        val action = Intent(Intent.ACTION_VIEW, Uri.parse("upi://pay"))
        return startUserHandoff(
            action,
            "Opened a blank UPI handoff. No payee, amount, or payment was submitted."
        )
    }

    private suspend fun runGuiFallback(intent: ParsedIntent): HandoffOutcome {
        if (SensitiveSurfaceGuard.isProtectedIntent(intent)) {
            return HandoffOutcome(false, "Sensitive target blocked before any UI interaction.", blocked = true)
        }
        val target = intent.target?.takeIf(String::isNotBlank)
            ?: return HandoffOutcome(false, "There is no safe target for the UI fallback.")
        val fallback = SafeGuiFallbackRegistry.active()
            ?: return HandoffOutcome(false, "Accessibility fallback is unavailable.")
        InstinctStateBus.recordStep(
            "Used the user-enabled accessibility service.",
            "Accessibility service enabled by user"
        )
        KillSwitchController.checkActive()
        val outcome = withContext(Dispatchers.Main.immediate) {
            fallback.clickSafeTarget(target) { nodeDescription ->
                InstinctStateBus.recordStep("GUI node observed: $nodeDescription")
            }
        }
        return if (outcome.blocked) {
            HandoffOutcome(false, outcome.message ?: "Sensitive screen blocked.", blocked = true)
        } else if (outcome.succeeded) {
            HandoffOutcome(true, outcome.message ?: "One reviewed UI target was activated.")
        } else {
            HandoffOutcome(false, outcome.message ?: "The UI target was not activated.")
        }
    }

    private fun startUserHandoff(intent: Intent, message: String): HandoffOutcome {
        KillSwitchController.checkActive()
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val chooser = Intent.createChooser(intent, "Continue with your confirmation").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        appContext.startActivity(chooser)
        return HandoffOutcome(true, message)
    }

    private fun openSettingsHandoff(
        taskId: String,
        tier: InstinctTier,
        intent: Intent,
        message: String,
        permission: String? = null
    ): InstinctExecutionResult {
        return try {
            KillSwitchController.checkActive()
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            InstinctStateBus.recordStep(
                "Opened a user-controlled system screen.",
                permission
            )
            val receipt = InstinctStateBus.finishTask(
                tier,
                ActionReceiptStatus.HANDED_OFF,
                message
            )
            result(taskId, message, receipt, tier)
        } catch (error: SecurityException) {
            failTask(taskId, tier, "The system denied the handoff.")
        }
    }

    private fun completeTask(
        taskId: String,
        tier: InstinctTier,
        message: String,
        permission: String? = null,
        memoryResults: List<MemoryItem> = emptyList()
    ): InstinctExecutionResult {
        InstinctStateBus.recordStep(message, permission)
        val receipt = InstinctStateBus.finishTask(tier, ActionReceiptStatus.COMPLETED)
        return result(taskId, message, receipt, tier, memoryResults = memoryResults)
    }

    private fun failTask(
        taskId: String,
        tier: InstinctTier?,
        message: String
    ): InstinctExecutionResult {
        InstinctStateBus.recordStep(message)
        val receipt = InstinctStateBus.finishTask(tier, ActionReceiptStatus.FAILED, message)
        return result(taskId, message, receipt, tier)
    }

    private fun blockSensitiveTask(
        taskId: String,
        intent: ParsedIntent,
        message: String
    ): InstinctExecutionResult {
        InstinctStateBus.finishTask(
            tierUsed = null,
            status = ActionReceiptStatus.BLOCKED,
            finalStep = message
        )
        InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
        return result(taskId, message, InstinctStateBus.receipts.value.lastOrNull())
    }

    private fun blockPendingSensitive(pending: PendingAction): InstinctExecutionResult {
        pendingAction.compareAndSet(pending, null)
        val message = "Sensitive UI target blocked. Continue manually in the foreground app."
        val receipt = InstinctStateBus.finishTask(
            pending.tier,
            ActionReceiptStatus.BLOCKED,
            message
        )
        InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
        return result(pending.taskId, message, receipt, pending.tier)
    }

    private fun result(
        taskId: String?,
        message: String,
        receipt: ActionReceipt? = null,
        tierUsed: InstinctTier? = receipt?.tierUsed,
        requiresConfirmation: Boolean = false,
        memoryResults: List<MemoryItem> = emptyList()
    ) = InstinctExecutionResult(
        taskId = taskId,
        state = InstinctStateBus.taskState.value,
        message = message,
        tierUsed = tierUsed,
        receipt = receipt,
        requiresConfirmation = requiresConfirmation,
        memoryResults = memoryResults
    )

    private fun abortUnconfirmedPreviousTask() {
        val pending = pendingAction.getAndSet(null) ?: return
        InstinctStateBus.finishTask(
            pending.tier,
            ActionReceiptStatus.ABORTED,
            "A new request replaced the unconfirmed action."
        )
    }

    private fun hasPermission(permission: String): Boolean =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun findContactPhone(name: String): String? {
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val matchedNumbers = linkedSetOf<String>()
        appContext.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} LIKE ?",
            arrayOf("%${name.take(MAX_CONTACT_QUERY_LENGTH)}%"),
            "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC"
        )?.use { cursor ->
            while (cursor.moveToNext()) {
                KillSwitchController.checkActive()
                val displayName = cursor.getString(0) ?: continue
                if (displayName.contains(name, ignoreCase = true)) {
                    cursor.getString(1)?.let(matchedNumbers::add)
                }
            }
        }
        return matchedNumbers.singleOrNull()
    }

    private data class HandoffOutcome(
        val success: Boolean,
        val message: String,
        val blocked: Boolean = false
    )

    companion object {
        private const val TAG = "InstinctRouter"
        private const val MAX_SCREEN_BRIGHTNESS = 255
        private const val MAX_TIMER_SECONDS = 24 * 60 * 60L
        private const val MAX_CONTACT_QUERY_LENGTH = 80
        private const val MAX_EVENT_TITLE_LENGTH = 120
        private val TIMER_DURATION = Regex(
            "(\\d{1,4})\\s*(seconds?|secs?|minutes?|mins?|hours?|hrs?|सेकंड|मिनट|घंटे?)",
            RegexOption.IGNORE_CASE
        )
        private val ALARM_TIME = Regex(
            "(\\d{1,2})(?::(\\d{2}))?\\s*(a\\.?m\\.?|p\\.?m\\.?)?",
            RegexOption.IGNORE_CASE
        )
    }
}
