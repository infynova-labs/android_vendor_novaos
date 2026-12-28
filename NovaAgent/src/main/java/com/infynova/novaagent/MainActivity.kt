package com.infynova.novaagent

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.agent.HybridIntelligenceRouter
import com.infynova.novaagent.agent.IntentExecutionResult
import com.infynova.novaagent.ui.screens.AboutNovaScreen
import com.infynova.novaagent.ui.screens.NovaAgentPill
import com.infynova.novaagent.ui.theme.NovaOSTheme

class MainActivity : ComponentActivity() {
    private lateinit var hybridRouter: HybridIntelligenceRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hybridRouter = HybridIntelligenceRouter(this)

        setContent {
            NovaOSTheme {
                var pendingConfirmation by remember {
                    mutableStateOf<IntentExecutionResult.ConfirmationRequired?>(null)
                }

                fun handleResult(result: IntentExecutionResult) {
                    when (result) {
                        is IntentExecutionResult.ConfirmationRequired -> {
                            pendingConfirmation = result
                        }

                        is IntentExecutionResult.LocalImmediate -> {
                            Toast.makeText(
                                this@MainActivity,
                                result.message,
                                Toast.LENGTH_SHORT
                            ).show()
                        }

                        is IntentExecutionResult.SanitizedCloudRoute -> {
                            Toast.makeText(
                                this@MainActivity,
                                "Sanitized locally: ${result.auditEvent.redactionSummary}",
                                Toast.LENGTH_LONG
                            ).show()
                        }

                        is IntentExecutionResult.Error -> {
                            Toast.makeText(
                                this@MainActivity,
                                result.reason,
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    AboutNovaScreen(modifier = Modifier.fillMaxSize())

                    NovaAgentPill(
                        onQuerySubmitted = { query ->
                            handleResult(hybridRouter.routeCommand(query))
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp)
                    )
                }

                pendingConfirmation?.let { confirmation ->
                    AlertDialog(
                        onDismissRequest = {
                            hybridRouter.cancelPendingAction(confirmation.confirmationId)
                            pendingConfirmation = null
                        },
                        title = { Text("Confirm ${confirmation.actionName}") },
                        text = {
                            Text(
                                "${confirmation.message}\n\n" +
                                    "This action stays on-device and runs only after approval."
                            )
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val result = hybridRouter.confirmPendingAction(
                                        confirmation.confirmationId
                                    )
                                    pendingConfirmation = null
                                    handleResult(result)
                                }
                            ) {
                                Text("CONFIRM")
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = {
                                    hybridRouter.cancelPendingAction(confirmation.confirmationId)
                                    pendingConfirmation = null
                                }
                            ) {
                                Text("CANCEL")
                            }
                        }
                    )
                }
            }
        }
    }
}
