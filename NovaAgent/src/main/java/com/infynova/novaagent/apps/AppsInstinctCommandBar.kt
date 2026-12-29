package com.infynova.novaagent.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun AppsInstinctCommandBar(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember {
        context.applicationContext as NovaAgentApplication
    }
    val scope = rememberCoroutineScope()
    val taskState by InstinctStateBus.taskState.collectAsState()
    var command by remember { mutableStateOf("") }
    var voiceLanguage by remember {
        mutableStateOf(if (Locale.getDefault().language == "hi") "hi-IN" else "en-IN")
    }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    fun execute(prompt: String) {
        if (prompt.isBlank() || busy) return
        scope.launch {
            busy = true
            try {
                KillSwitchController.checkActive()
                message = application.instinctRouter.executePrompt(prompt).message
                command = ""
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = "Instinct did not complete the command: " +
                    (error.message ?: "local execution failed.")
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Text(
            "INSTINCT  ·  ${taskState.displayText.uppercase()}",
            style = NovaTypography.labelSmall,
            color = ElectricCyan
        )
        OutlinedTextField(
            value = command,
            onValueChange = { command = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Command") },
            placeholder = { Text("Ask Instinct…") },
            singleLine = true,
            enabled = !busy && !KillSwitchController.isActive.value,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { execute(command) }),
            shape = RoundedCornerShape(14.dp),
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
            Button(
                onClick = { execute(command) },
                enabled = command.isNotBlank() && !busy && !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text(if (busy) "WORKING" else "RUN", color = CarbonElevated)
            }
            Button(
                onClick = {
                    voiceLanguage = if (voiceLanguage == "hi-IN") "en-IN" else "hi-IN"
                },
                enabled = !busy && !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = ElectricCyan
                )
            ) {
                Text(if (voiceLanguage == "hi-IN") "हिंदी" else "EN/HI")
            }
            Button(
                onClick = {
                    if (!busy && !KillSwitchController.isActive.value) {
                        onVoiceInput(voiceLanguage, ::execute)
                    }
                },
                enabled = !busy && !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = AlabasterInk
                ),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("VOICE")
            }
        }
        message?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.contains("failed", ignoreCase = true)) SensorAmber else SlateMuted
            )
        }
    }
}

internal suspend fun executeInstinctPrompt(
    application: NovaAgentApplication,
    prompt: String
): String {
    KillSwitchController.checkActive()
    return application.instinctRouter.executePrompt(prompt).message
}
