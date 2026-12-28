package com.infynova.novaagent

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import com.infynova.novaagent.ui.launcher.NovaIntentCanvas
import com.infynova.novaagent.ui.theme.NovaOSTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val bharatStatus by
                (application as NovaAgentApplication).bharatModeController.status.collectAsState()
            NovaOSTheme(highContrast = bharatStatus.enabled) {
                NovaIntentCanvas(modifier = Modifier.fillMaxSize())
            }
        }
    }
}
