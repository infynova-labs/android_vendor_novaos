package com.infynova.novaagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.agent.HybridIntelligenceRouter
import com.infynova.novaagent.ui.components.NovaAgentPill
import com.infynova.novaagent.ui.screens.AboutNovaScreen
import com.infynova.novaagent.ui.theme.NovaOSTheme

class MainActivity : ComponentActivity() {
    private lateinit var hybridRouter: HybridIntelligenceRouter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        hybridRouter = HybridIntelligenceRouter(this)

        setContent {
            NovaOSTheme {
                Box(modifier = Modifier.fillMaxSize()) {
                    AboutNovaScreen(modifier = Modifier.fillMaxSize())

                    NovaAgentPill(
                        onQuerySubmitted = { query ->
                            hybridRouter.routeCommand(query)
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(bottom = 24.dp)
                    )
                }
            }
        }
    }
}
