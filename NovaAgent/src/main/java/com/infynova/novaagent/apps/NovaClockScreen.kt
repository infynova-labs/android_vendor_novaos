package com.infynova.novaagent.apps

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

@Composable
fun NovaClockScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val scope = rememberCoroutineScope()
    val haptics = rememberNovaHaptics()
    val timer by ClockTimerRuntime.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var alarmTime by rememberSaveable { mutableStateOf("6:00 AM") }
    var timerMinutes by rememberSaveable { mutableStateOf("10") }
    var status by remember { mutableStateOf<String?>(null) }
    val parsedTimerMinutes = timerMinutes.toLongOrNull()
    var stopwatchRunning by rememberSaveable { mutableStateOf(false) }
    var stopwatchAccumulated by rememberSaveable { mutableLongStateOf(0L) }
    var stopwatchStartedAt by rememberSaveable { mutableLongStateOf(0L) }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    LaunchedEffect(stopwatchRunning) {
        while (stopwatchRunning) {
            now = System.currentTimeMillis()
            delay(50)
        }
    }
    LaunchedEffect(timer.generation, timer.finished) {
        if (timer.finished) haptics(HapticType.ACTION_EXECUTE)
    }
    val stopwatchNow = SystemClock.elapsedRealtime()
    val stopwatchMillis = stopwatchAccumulated +
        if (stopwatchRunning) (stopwatchNow - stopwatchStartedAt).coerceAtLeast(0L) else 0L

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text("NOVA CLOCK", style = NovaTypography.headlineMedium, color = AlabasterInk)
        AppsInstinctCommandBar(onVoiceInput)
        Text("WORLD CLOCK", style = NovaTypography.labelMedium, color = ElectricCyan)
        ClockCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                WORLD_CLOCKS.forEach { (city, zoneId) ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(city, style = NovaTypography.bodyMedium, color = AlabasterInk)
                            Text(zoneId, style = NovaTypography.labelSmall, color = SlateMuted)
                        }
                        Text(
                            formatClock(now, zoneId),
                            style = NovaTypography.titleMedium.copy(
                                fontFamily = FontFamily.Monospace,
                                fontFeatureSettings = "tnum",
                                letterSpacing = 0.sp
                            ),
                            color = ElectricCyan
                        )
                    }
                }
            }
        }

        Text("ALARMS", style = NovaTypography.labelMedium, color = ElectricCyan)
        ClockCard {
            Text(
                "Set an alarm in the system Clock. Android shows its review screen before saving.",
                style = NovaTypography.bodySmall,
                color = SlateMuted
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = alarmTime,
                    onValueChange = { alarmTime = it.take(16) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Alarm time") },
                    singleLine = true,
                    colors = clockFieldColors()
                )
                Button(
                    onClick = {
                        if (!isValidAlarmTime(alarmTime)) {
                            status = "Enter a valid time such as 6:00 AM or 18:00."
                        } else {
                            scope.launch {
                                try {
                                    status = executeInstinctPrompt(
                                        application,
                                        "Set alarm for $alarmTime"
                                    )
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    status = "Alarm was not handed to Clock: " +
                                        (error.message ?: "local action failed.")
                                }
                            }
                        }
                    },
                    enabled = alarmTime.isNotBlank() && !KillSwitchController.isActive.value,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text("SET", color = ObsidianCanvas)
                }
            }
        }

        Text("COUNTDOWN", style = NovaTypography.labelMedium, color = ElectricCyan)
        ClockCard {
            Text(
                when {
                    timer.finished -> "TIMER COMPLETE"
                    timer.deadlineElapsed != null ->
                        "LOCAL TIMER  ·  ${formatDuration(timer.remainingSeconds)}"
                    else -> "Start an in-app countdown or hand a timer to system Clock."
                },
                style = NovaTypography.titleSmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum"
                ),
                color = if (timer.finished) SensorAmber else AlabasterInk
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = timerMinutes,
                    onValueChange = { timerMinutes = it.filter(Char::isDigit).take(4) },
                    modifier = Modifier.weight(1f),
                    label = { Text("Minutes") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    colors = clockFieldColors()
                )
                Button(
                    onClick = {
                        val minutes = timerMinutes.toLongOrNull()
                        if (minutes == null || minutes !in 1L..1_440L) {
                            status = "Choose 1 to 1440 minutes."
                        } else {
                            ClockTimerRuntime.start(minutes * 60L)
                            status = "Local countdown started; it runs while NovaAgent stays active."
                        }
                    },
                    enabled = timer.deadlineElapsed == null &&
                        !KillSwitchController.isActive.value,
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text("START", color = ObsidianCanvas)
                }
                if (timer.deadlineElapsed != null || timer.finished) {
                    Button(
                        onClick = {
                            ClockTimerRuntime.cancel()
                            status = "Countdown cleared."
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CarbonElevated,
                            contentColor = AlabasterInk
                        )
                    ) {
                        Text("STOP")
                    }
                }
            }
            Button(
                onClick = {
                    scope.launch {
                        try {
                            status = executeInstinctPrompt(
                                application,
                                "start a $timerMinutes minute timer"
                            )
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            status = "System timer was not opened: " +
                                (error.message ?: "local action failed.")
                        }
                    }
                },
                enabled = parsedTimerMinutes != null &&
                    parsedTimerMinutes in 1L..1_440L &&
                    !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = ElectricCyan
                ),
                modifier = Modifier.padding(top = 4.dp)
            ) {
                Text("OPEN SYSTEM TIMER")
            }
        }

        Text("STOPWATCH", style = NovaTypography.labelMedium, color = ElectricCyan)
        ClockCard {
            Text(
                formatStopwatch(stopwatchMillis),
                style = NovaTypography.displaySmall.copy(
                    fontFamily = FontFamily.Monospace,
                    fontFeatureSettings = "tnum",
                    letterSpacing = 0.sp
                ),
                color = AlabasterInk
            )
            Row(
                modifier = Modifier.padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(
                    onClick = {
                        if (stopwatchRunning) {
                            stopwatchAccumulated +=
                                (SystemClock.elapsedRealtime() - stopwatchStartedAt).coerceAtLeast(0L)
                            stopwatchRunning = false
                        } else {
                            stopwatchStartedAt = SystemClock.elapsedRealtime()
                            stopwatchRunning = true
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
                ) {
                    Text(if (stopwatchRunning) "PAUSE" else "START", color = ObsidianCanvas)
                }
                Button(
                    onClick = {
                        stopwatchRunning = false
                        stopwatchAccumulated = 0L
                        stopwatchStartedAt = 0L
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CarbonElevated,
                        contentColor = AlabasterInk
                    )
                ) {
                    Text("RESET")
                }
            }
        }
        status?.let {
            Text(it, style = NovaTypography.bodySmall, color = SlateMuted)
        }
    }
}

@Composable
private fun ClockCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = { content() }
        )
    }
}

@Composable
private fun clockFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ElectricCyan,
    unfocusedBorderColor = HairlineStroke,
    focusedTextColor = AlabasterInk,
    unfocusedTextColor = AlabasterInk,
    focusedLabelColor = ElectricCyan,
    unfocusedLabelColor = SlateMuted,
    cursorColor = ElectricCyan
)

private data class ClockTimerState(
    val deadlineElapsed: Long? = null,
    val remainingSeconds: Long = 0L,
    val finished: Boolean = false,
    val generation: Long = 0L
)

private object ClockTimerRuntime {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutableState = MutableStateFlow(ClockTimerState())
    private var timerJob: Job? = null
    private var generation = 0L

    val state = mutableState.asStateFlow()

    @Synchronized
    fun start(seconds: Long) {
        require(seconds in 1L..86_400L) { "Timer duration must be from 1 second to 24 hours." }
        timerJob?.cancel()
        generation += 1
        val timerGeneration = generation
        val deadline = SystemClock.elapsedRealtime() + seconds * 1_000L
        mutableState.value = ClockTimerState(deadline, seconds, generation = timerGeneration)
        timerJob = scope.launch {
            while (true) {
                val millisRemaining = (deadline - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                if (millisRemaining == 0L) {
                    mutableState.value = ClockTimerState(
                        remainingSeconds = 0L,
                        finished = true,
                        generation = timerGeneration
                    )
                    return@launch
                }
                mutableState.value = ClockTimerState(
                    deadlineElapsed = deadline,
                    remainingSeconds = (millisRemaining + 999L) / 1_000L,
                    generation = timerGeneration
                )
                delay(250L)
            }
        }
    }

    @Synchronized
    fun cancel() {
        timerJob?.cancel()
        timerJob = null
        generation += 1
        mutableState.value = ClockTimerState(generation = generation)
    }
}

private fun formatClock(timestamp: Long, zoneId: String): String =
    SimpleDateFormat("HH:mm:ss", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone(zoneId)
    }.format(Date(timestamp))

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3_600L
    val minutes = (totalSeconds % 3_600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format(Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%02d:%02d", minutes, seconds)
    }
}

private fun formatStopwatch(millis: Long): String {
    val minutes = millis / 60_000L
    val seconds = (millis / 1_000L) % 60L
    val hundredths = (millis % 1_000L) / 10L
    return String.format(Locale.ROOT, "%02d:%02d.%02d", minutes, seconds, hundredths)
}

private fun isValidAlarmTime(value: String): Boolean {
    val match = ALARM_INPUT_PATTERN.matchEntire(value.trim()) ?: return false
    val hour = match.groupValues[1].toIntOrNull() ?: return false
    val minute = match.groupValues[2].toIntOrNull() ?: 0
    val meridiem = match.groupValues[3].uppercase(Locale.ROOT)
    if (minute !in 0..59) return false
    return if (meridiem.isNotEmpty()) hour in 1..12 else hour in 0..23
}

private val ALARM_INPUT_PATTERN = Regex(
    "^(\\d{1,2})(?::(\\d{2}))?\\s*(AM|PM)?$",
    RegexOption.IGNORE_CASE
)

private val WORLD_CLOCKS = listOf(
    "NEW YORK" to "America/New_York",
    "LONDON" to "Europe/London",
    "DUBAI" to "Asia/Dubai",
    "DELHI" to "Asia/Kolkata",
    "TOKYO" to "Asia/Tokyo"
)
