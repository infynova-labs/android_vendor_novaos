package com.infynova.novaagent.dialer

import android.Manifest
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.os.SystemClock
import android.telecom.VideoProfile
import android.telecom.Call
import android.telecom.CallScreeningService
import android.telecom.Connection
import android.telecom.InCallService
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.net.Uri
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.content.Intent
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.memory.MemoryDraft
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.memory.TransparentMemoryVault
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.io.IOException
import java.security.KeyStore
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LocalCallRisk {
    CLEAR,
    UNVERIFIED,
    SUSPECTED_SPAM,
    CHECK_UNAVAILABLE
}

data class NovaCallSnapshot(
    val direction: String,
    val state: Int,
    val maskedNumber: String,
    val contactName: String?,
    val risk: LocalCallRisk,
    val riskLabel: String,
    val notes: String,
    val startedAtElapsed: Long
)

data class NovaCallSummary(
    val text: String,
    val reminder: String?,
    val saved: Boolean,
    val error: String? = null
)

data class NovaScreeningResult(
    val maskedNumber: String,
    val risk: LocalCallRisk,
    val riskLabel: String
)

object NovaCallMonitorRepository {
    private val _activeCall = MutableStateFlow<NovaCallSnapshot?>(null)
    private val _lastSummary = MutableStateFlow<NovaCallSummary?>(null)
    private val _lastScreening = MutableStateFlow<NovaScreeningResult?>(null)
    private val persistenceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val activeCall: StateFlow<NovaCallSnapshot?> = _activeCall.asStateFlow()
    val lastSummary: StateFlow<NovaCallSummary?> = _lastSummary.asStateFlow()
    val lastScreening: StateFlow<NovaScreeningResult?> = _lastScreening.asStateFlow()

    internal fun publish(call: NovaCallSnapshot?) {
        _activeCall.value = call
    }

    internal fun updateNotes(notes: String) {
        _activeCall.value = _activeCall.value?.copy(notes = notes.take(MAX_NOTE_LENGTH))
    }

    internal fun markCurrentNumberAsSpam(context: Context): Boolean {
        val number = NovaInCallService.currentCall?.details?.handle?.schemeSpecificPart
            ?: return false
        LocalCallRiskStore.reportNumber(context, number)
        val current = _activeCall.value ?: return false
        _activeCall.value = current.copy(
            risk = LocalCallRisk.SUSPECTED_SPAM,
            riskLabel = "USER-FLAGGED SUSPECTED SPAM"
        )
        return true
    }

    internal fun publishSummary(summary: NovaCallSummary) {
        _lastSummary.value = summary
    }

    internal fun publishScreening(result: NovaScreeningResult) {
        _lastScreening.value = result
    }

    internal fun persistSummary(
        memoryVault: TransparentMemoryVault,
        summaryText: String,
        reminder: String?
    ) {
        val safeSummary = LocalPrivacyFilter.sanitize(summaryText).maskedText
        val safeReminder = reminder?.let {
            LocalPrivacyFilter.sanitize(it).maskedText
        }
        _lastSummary.value = NovaCallSummary(safeSummary, safeReminder, saved = false)
        persistenceScope.launch {
            try {
                val drafts = buildList {
                    add(
                        MemoryDraft(
                            kind = MemoryKind.NOTE,
                            content = safeSummary,
                            tags = listOf("call_summary", "local_call_monitor")
                        )
                    )
                    safeReminder?.let {
                        add(
                            MemoryDraft(
                                kind = MemoryKind.VOICE_REMINDER,
                                content = it,
                                tags = listOf("from_call_note", "review_before_action")
                            )
                        )
                    }
                }
                memoryVault.addMemories(drafts)
                _lastSummary.value = NovaCallSummary(safeSummary, safeReminder, saved = true)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _lastSummary.value = NovaCallSummary(
                    safeSummary,
                    safeReminder,
                    saved = false,
                    error = error.message ?: "Memory vault unavailable."
                )
            }
        }
    }

    private const val MAX_NOTE_LENGTH = 2_000
}

class NovaCallScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        val safeAllowResponse = CallResponse.Builder()
            .setDisallowCall(false)
            .setRejectCall(false)
            .setSkipCallLog(false)
            .setSkipNotification(false)
            .build()
        respondToCall(details, safeAllowResponse)

        val number = details.handle?.schemeSpecificPart
        val assessment = assessCallRisk(
            context = this,
            number = number,
            verificationFailed =
                details.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
        )
        NovaCallMonitorRepository.publishScreening(
            NovaScreeningResult(
                maskedNumber = maskNumber(number),
                risk = assessment.first,
                riskLabel = assessment.second
            )
        )
    }
}

class NovaInCallService : InCallService() {
    private val callCallbacks = java.util.concurrent.ConcurrentHashMap<Call, Call.Callback>()

    override fun onCallAdded(call: Call) {
        super.onCallAdded(call)
        currentCall = call
        val callback = object : Call.Callback() {
            override fun onStateChanged(call: Call, state: Int) {
                publishCall(call)
            }

            override fun onDetailsChanged(call: Call, details: Call.Details) {
                publishCall(call)
            }

            override fun onCallDestroyed(call: Call) {
                publishCall(call)
            }
        }
        callCallbacks[call] = callback
        call.registerCallback(callback)
        publishCall(call)
        try {
            startActivity(
                Intent(this, com.infynova.novaagent.MainActivity::class.java)
                    .setAction(ACTION_SHOW_CALL)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP
                    )
            )
        } catch (error: ActivityNotFoundException) {
            NovaCallMonitorRepository.publishSummary(
                NovaCallSummary(
                    text = "Call is active. Open NovaAgent to use call controls and notes.",
                    reminder = null,
                    saved = false,
                    error = "Call screen is unavailable."
                )
            )
        } catch (error: SecurityException) {
            NovaCallMonitorRepository.publishSummary(
                NovaCallSummary(
                    text = "Call is active. Open NovaAgent to use call controls and notes.",
                    reminder = null,
                    saved = false,
                    error = "Android did not allow opening the call screen."
                )
            )
        }
    }

    override fun onCallRemoved(call: Call) {
        val callback = callCallbacks.remove(call)
        if (callback != null) call.unregisterCallback(callback)
        val snapshot = NovaCallMonitorRepository.activeCall.value
            .takeIf { currentCall === call }
        if (snapshot != null) {
            val durationSeconds = ((SystemClock.elapsedRealtime() - snapshot.startedAtElapsed) / 1_000)
                .coerceAtLeast(0)
            val disconnectLabel = call.details.disconnectCause?.label?.toString()
                ?.takeIf(String::isNotBlank)
                ?: "Call ended"
            val summaryText = buildString {
                append(snapshot.direction)
                append(" call · ")
                append(formatDuration(durationSeconds))
                append(" · ")
                append(disconnectLabel)
                if (snapshot.notes.isNotBlank()) {
                    append("\nNotes: ")
                    append(snapshot.notes)
                }
            }
            val reminder = snapshot.notes.takeIf(::looksLikeReminder)
            NovaCallMonitorRepository.persistSummary(
                memoryVault = applicationMemoryVault(),
                summaryText = summaryText,
                reminder = reminder
            )
        }
        if (currentCall === call) currentCall = callCallbacks.keys.firstOrNull()
        NovaCallMonitorRepository.publish(null)
        currentCall?.let(::publishCall)
        super.onCallRemoved(call)
    }

    override fun onDestroy() {
        callCallbacks.forEach { (call, callback) -> call.unregisterCallback(callback) }
        callCallbacks.clear()
        currentCall = null
        NovaCallMonitorRepository.publish(null)
        super.onDestroy()
    }

    private fun publishCall(call: Call) {
        val details = call.details
        val number = details.handle?.schemeSpecificPart
        val failedVerification =
            details.callerNumberVerificationStatus == Connection.VERIFICATION_STATUS_FAILED
        val assessment = assessCallRisk(this, number, failedVerification)
        val prior = NovaCallMonitorRepository.activeCall.value
        val snapshot = NovaCallSnapshot(
            direction = if (details.callDirection == Call.Details.DIRECTION_OUTGOING) {
                "Outgoing"
            } else {
                "Incoming"
            },
            state = call.state,
            maskedNumber = maskNumber(number),
            contactName = details.contactDisplayName
                ?.let { LocalPrivacyFilter.sanitize(it).maskedText }
                ?.takeIf(String::isNotBlank),
            risk = assessment.first,
            riskLabel = assessment.second,
            notes = prior?.notes.orEmpty(),
            startedAtElapsed = prior?.startedAtElapsed ?: SystemClock.elapsedRealtime()
        )
        NovaCallMonitorRepository.publish(snapshot)
    }

    private fun applicationMemoryVault(): TransparentMemoryVault =
        (application as NovaAgentApplication).memoryVault

    companion object {
        const val ACTION_SHOW_CALL = "com.infynova.novaagent.action.SHOW_CALL_MONITOR"

        @Volatile
        internal var currentCall: Call? = null

        fun answerCurrent() {
            currentCall?.answer(VideoProfile.STATE_AUDIO_ONLY)
        }

        fun rejectCurrent() {
            currentCall?.reject(false, null)
        }

        fun disconnectCurrent() {
            currentCall?.disconnect()
        }

        fun toggleHoldCurrent() {
            when (currentCall?.state) {
                Call.STATE_ACTIVE -> currentCall?.hold()
                Call.STATE_HOLDING -> currentCall?.unhold()
            }
        }
    }
}

@Composable
fun NovaSmartCallMonitor(
    modifier: Modifier = Modifier,
    initialDialNumber: String = ""
) {
    val context = LocalContext.current
    val application = remember {
        context.applicationContext as NovaAgentApplication
    }
    val roleManager = remember { context.getSystemService(RoleManager::class.java) }
    val activeCall by NovaCallMonitorRepository.activeCall.collectAsState()
    val lastSummary by NovaCallMonitorRepository.lastSummary.collectAsState()
    val lastScreening by NovaCallMonitorRepository.lastScreening.collectAsState()
    var screeningRoleHeld by remember {
        mutableStateOf(roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true)
    }
    var dialerRoleHeld by remember {
        mutableStateOf(roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true)
    }
    var noteText by remember(activeCall?.startedAtElapsed) {
        mutableStateOf(activeCall?.notes.orEmpty())
    }
    var roleMessage by remember { mutableStateOf<String?>(null) }
    var dialNumber by remember(initialDialNumber) { mutableStateOf(initialDialNumber) }
    var pendingDialNumber by remember { mutableStateOf<String?>(null) }
    val dialerPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val number = pendingDialNumber
        pendingDialNumber = null
        if (granted && number != null) {
            placeCall(context, number) { roleMessage = it }
        } else if (!granted) {
            roleMessage = "Call permission was not granted."
        }
    }
    val roleRequest = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        screeningRoleHeld = roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) == true
        dialerRoleHeld = roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) == true
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .verticalScroll(rememberScrollState())
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("SMART CALL MONITOR", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "All screening is on-device. Calls are always allowed; NovaOS only flags risk.",
            style = NovaTypography.bodySmall,
            color = SlateMuted
        )
        CallRoleCard(
            title = "CALL SCREENING",
            detail = if (screeningRoleHeld) "ACTIVE" else "OFF · USER ROLE REQUIRED",
            selected = screeningRoleHeld,
            onClick = {
                val manager = roleManager
                if (manager == null || !manager.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING)) {
                    roleMessage = "Android call screening is unavailable on this device."
                } else {
                    roleRequest.launch(manager.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING))
                }
            }
        )
        CallRoleCard(
            title = "IN-CALL NOTES",
            detail = if (dialerRoleHeld) "DEFAULT DIALER" else "REPLACES PHONE UI · USER ROLE REQUIRED",
            selected = dialerRoleHeld,
            onClick = {
                val manager = roleManager
                if (manager == null || !manager.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    roleMessage = "Android's default dialer role is unavailable."
                } else {
                    roleRequest.launch(manager.createRequestRoleIntent(RoleManager.ROLE_DIALER))
                }
            }
        )
        roleMessage?.let { Text(it, style = NovaTypography.bodySmall, color = SensorAmber) }
        lastScreening?.let { screening ->
            Text(
                "LAST SCREENED  ·  ${screening.maskedNumber}  ·  ${screening.riskLabel}",
                style = NovaTypography.labelSmall,
                color = if (screening.risk == LocalCallRisk.SUSPECTED_SPAM) {
                    SensorAmber
                } else {
                    SlateMuted
                }
            )
        }

        activeCall?.let { call ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineStroke, RoundedCornerShape(20.dp))
                    .background(CarbonElevated, RoundedCornerShape(20.dp))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "${call.direction.uppercase()} CALL  ·  ${callStateLabel(call.state)}",
                    style = NovaTypography.labelMedium,
                    color = ElectricCyan
                )
                Text(
                    call.contactName ?: call.maskedNumber,
                    style = NovaTypography.headlineSmall,
                    color = AlabasterInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    call.riskLabel,
                    style = NovaTypography.labelSmall,
                    color = if (
                        call.risk == LocalCallRisk.SUSPECTED_SPAM ||
                        call.risk == LocalCallRisk.CHECK_UNAVAILABLE
                    ) SensorAmber else SlateMuted
                )
                OutlinedTextField(
                    value = noteText,
                    onValueChange = {
                        val bounded = it.take(2_000)
                        noteText = bounded
                        NovaCallMonitorRepository.updateNotes(bounded)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Private call note") },
                    placeholder = { Text("Add a reminder or key detail…") },
                    minLines = 2,
                    maxLines = 4,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ElectricCyan,
                        unfocusedBorderColor = HairlineStroke,
                        focusedTextColor = AlabasterInk,
                        unfocusedTextColor = AlabasterInk,
                        focusedLabelColor = ElectricCyan,
                        unfocusedLabelColor = SlateMuted
                    )
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (call.state == Call.STATE_RINGING) {
                        Button(onClick = { NovaInCallService.answerCurrent() }) {
                            Text("ANSWER")
                        }
                        Button(
                            onClick = { NovaInCallService.rejectCurrent() },
                            colors = ButtonDefaults.buttonColors(containerColor = SensorAmber)
                        ) {
                            Text("DECLINE")
                        }
                    } else {
                        TextButton(onClick = { NovaInCallService.toggleHoldCurrent() }) {
                            Text(if (call.state == Call.STATE_HOLDING) "RESUME" else "HOLD")
                        }
                        Button(
                            onClick = { NovaInCallService.disconnectCurrent() },
                            colors = ButtonDefaults.buttonColors(containerColor = SensorAmber)
                        ) {
                            Text("END CALL")
                        }
                    }
                }
                TextButton(
                    onClick = {
                        try {
                            if (!NovaCallMonitorRepository.markCurrentNumberAsSpam(context)) {
                                roleMessage = "No callable number is available to flag."
                            } else {
                                roleMessage = "This number will be flagged locally on future calls."
                            }
                        } catch (error: GeneralSecurityException) {
                            roleMessage = "Local spam report could not be protected: ${error.message}"
                        } catch (error: IOException) {
                            roleMessage = "Local spam report could not be saved: ${error.message}"
                        } catch (error: SecurityException) {
                            roleMessage = "Android denied saving the local spam report."
                        } catch (error: IllegalArgumentException) {
                            roleMessage = error.message ?: "This number cannot be safely reported."
                        } catch (error: IllegalStateException) {
                            roleMessage = error.message ?: "Local spam report could not be saved."
                        }
                    }
                ) {
                    Text("FLAG NUMBER AS SUSPECTED SPAM", color = SensorAmber)
                }
            }
        } ?: Text(
            "No active call. Call notes are saved locally after a call ends.",
            style = NovaTypography.bodyMedium,
            color = SlateMuted
        )
        if (activeCall == null) {
            OutlinedTextField(
                value = dialNumber,
                onValueChange = { dialNumber = it.filter { character ->
                    character.isDigit() || character == '+' || character == '*' || character == '#'
                }.take(24) },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Phone number") },
                singleLine = true,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = ElectricCyan,
                    unfocusedBorderColor = HairlineStroke,
                    focusedTextColor = AlabasterInk,
                    unfocusedTextColor = AlabasterInk,
                    focusedLabelColor = ElectricCyan,
                    unfocusedLabelColor = SlateMuted
                )
            )
            Button(
                onClick = {
                    val normalized = PhoneNumberUtils.normalizeNumber(dialNumber)
                    if (normalized.length !in 7..15) {
                        roleMessage = "Enter a valid phone number."
                    } else if (
                        context.checkSelfPermission(Manifest.permission.CALL_PHONE) ==
                        android.content.pm.PackageManager.PERMISSION_GRANTED
                    ) {
                        placeCall(context, normalized) { roleMessage = it }
                    } else {
                        pendingDialNumber = normalized
                        dialerPermission.launch(Manifest.permission.CALL_PHONE)
                    }
                },
                enabled = dialNumber.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
            ) {
                Text("CALL", color = ObsidianCanvas)
            }
        }

        lastSummary?.let { summary ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp))
                    .padding(14.dp)
            ) {
                Text(
                    if (summary.saved) "POST-CALL SUMMARY · SAVED"
                    else "POST-CALL SUMMARY · ${summary.error ?: "SAVING"}",
                    style = NovaTypography.labelSmall,
                    color = if (summary.saved) ElectricCyan else SensorAmber
                )
                Text(
                    summary.text,
                    modifier = Modifier.padding(top = 6.dp),
                    style = NovaTypography.bodySmall,
                    color = AlabasterInk
                )
                summary.reminder?.let {
                    Text(
                        "REMINDER FOR REVIEW  ·  $it",
                        modifier = Modifier.padding(top = 6.dp),
                        style = NovaTypography.labelSmall,
                        color = SensorAmber
                    )
                }
            }
        }
    }
}

private fun assessCallRisk(
    context: Context,
    number: String?,
    verificationFailed: Boolean
): Pair<LocalCallRisk, String> =
    try {
        LocalCallRiskStore.assess(context, number, verificationFailed)
    } catch (error: GeneralSecurityException) {
        LocalCallRisk.CHECK_UNAVAILABLE to "LOCAL RISK CHECK FAILED"
    } catch (error: IOException) {
        LocalCallRisk.CHECK_UNAVAILABLE to "LOCAL RISK CHECK FAILED"
    } catch (error: SecurityException) {
        LocalCallRisk.CHECK_UNAVAILABLE to "LOCAL RISK CHECK FAILED"
    } catch (error: IllegalStateException) {
        LocalCallRisk.CHECK_UNAVAILABLE to "LOCAL RISK CHECK FAILED"
    }

private fun placeCall(context: Context, number: String, onMessage: (String) -> Unit) {
    val telecomManager = context.getSystemService(TelecomManager::class.java)
    if (telecomManager == null) {
        onMessage("Telecom service is unavailable.")
        return
    }
    try {
        telecomManager.placeCall(Uri.fromParts("tel", number, null), Bundle())
        onMessage("Call requested.")
    } catch (error: SecurityException) {
        onMessage("Android denied permission to place the call.")
    } catch (error: IllegalArgumentException) {
        onMessage("Android rejected the phone number.")
    }
}

@Composable
private fun CallRoleCard(
    title: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, if (selected) ElectricCyan else HairlineStroke, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = CarbonElevated,
            contentColor = AlabasterInk
        ),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(14.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Text(title, style = NovaTypography.labelMedium, color = ElectricCyan)
            Text(
                detail,
                modifier = Modifier.padding(top = 4.dp),
                style = NovaTypography.labelSmall,
                color = SlateMuted
            )
        }
    }
}

private object LocalCallRiskStore {
    private const val PREFERENCES = "local_call_risk"
    private const val KEY_REPORTED = "reported_hmacs"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "com.infynova.novaagent.call-risk.v1"
    private const val HMAC_ALGORITHM = "HmacSHA256"

    @Synchronized
    fun reportNumber(context: Context, rawNumber: String) {
        val normalized = normalizeNumber(rawNumber)
        require(normalized.length in MIN_NUMBER_LENGTH..MAX_NUMBER_LENGTH) {
            "This number cannot be safely normalized."
        }
        val hashed = hmac(normalized)
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
        val updated = preferences.getStringSet(KEY_REPORTED, emptySet())
            .orEmpty()
            .toMutableSet()
            .apply { add(hashed) }
        check(preferences.edit().putStringSet(KEY_REPORTED, updated).commit()) {
            "The local spam report could not be saved."
        }
    }

    @Synchronized
    fun assess(
        context: Context,
        number: String?,
        verificationFailed: Boolean
    ): Pair<LocalCallRisk, String> {
        if (verificationFailed) {
            return LocalCallRisk.SUSPECTED_SPAM to "CALLER ID FAILED NETWORK VERIFICATION"
        }
        val normalized = number?.let(::normalizeNumber).orEmpty()
        if (normalized.length !in MIN_NUMBER_LENGTH..MAX_NUMBER_LENGTH) {
            return LocalCallRisk.UNVERIFIED to "CALLER ID UNAVAILABLE"
        }
        val reported = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet(KEY_REPORTED, emptySet())
            .orEmpty()
        if (hmac(normalized) in reported) {
            return LocalCallRisk.SUSPECTED_SPAM to "USER-FLAGGED SUSPECTED SPAM"
        }
        return LocalCallRisk.UNVERIFIED to "NUMBER NOT VERIFIED BY NOVAOS"
    }

    private fun hmac(number: String): String {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        val secret = keyStore.getKey(KEY_ALIAS, null) as? SecretKey ?: createKey()
        val bytes = Mac.getInstance(HMAC_ALGORITHM).run {
            init(secret)
            doFinal(number.toByteArray(Charsets.UTF_8))
        }
        return bytes.joinToString("") { byte -> "%02x".format(byte.toInt() and 0xFF) }
    }

    private fun createKey(): SecretKey {
        val generator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
            KEYSTORE
        )
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
        )
        return generator.generateKey()
    }

    private fun normalizeNumber(value: String): String {
        val trimmed = value.trim()
        val normalized = PhoneNumberUtils.normalizeNumber(trimmed)
        return (if (trimmed.startsWith("+")) "+" else "") + normalized
    }

    private const val MIN_NUMBER_LENGTH = 7
    private const val MAX_NUMBER_LENGTH = 16
}

private fun maskNumber(number: String?): String {
    val digits = number.orEmpty().filter(Char::isDigit)
    if (digits.isEmpty()) return "Unknown caller"
    return "•••• ${digits.takeLast(4)}"
}

private fun callStateLabel(state: Int): String = when (state) {
    Call.STATE_RINGING -> "RINGING"
    Call.STATE_DIALING -> "DIALING"
    Call.STATE_CONNECTING -> "CONNECTING"
    Call.STATE_ACTIVE -> "ACTIVE"
    Call.STATE_HOLDING -> "HOLD"
    Call.STATE_DISCONNECTING -> "ENDING"
    Call.STATE_DISCONNECTED -> "ENDED"
    else -> "CONNECTING"
}

private fun formatDuration(seconds: Long): String {
    val minutes = seconds / 60
    val remainingSeconds = seconds % 60
    return String.format(java.util.Locale.ROOT, "%02d:%02d", minutes, remainingSeconds)
}

private fun looksLikeReminder(note: String): Boolean =
    REMINDER_PATTERN.containsMatchIn(note)

private val REMINDER_PATTERN = Regex(
    "(?i)\\b(remind(?:er)?|todo|to-do|follow[ -]?up|call back|याद दिलाना|करना है)\\b"
)
