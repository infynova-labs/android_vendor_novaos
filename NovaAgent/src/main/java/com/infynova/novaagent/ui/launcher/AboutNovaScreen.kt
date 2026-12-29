package com.infynova.novaagent.ui.launcher

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SlateMuted
import java.util.Locale

@Composable
fun AboutNovaScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val status by application.bharatModeController.status.collectAsState()

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(22.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("ABOUT NOVAOS", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "A quieter, more private operating system.",
            style = NovaTypography.bodyLarge,
            color = SlateMuted
        )
        AboutCard("NOVAOS", "NovaOS 1.0-Alpha", "Engineered by InfYNova Labs")
        AboutCard(
            "INSTINCT",
            "On-device command parsing and user-controlled actions.",
            "Sensitive actions remain blocked or require explicit handoff."
        )
        AboutCard(
            "PRIVACY GUARD",
            if (status.trackerFilteringActive) {
                "Local IPv4 DNS tracker filtering is active."
            } else {
                "Local DNS tracker filtering is not active."
            },
            "IPv6, direct-IP, and encrypted DNS may bypass filtering."
        )
        AboutCard(
            "SOFTWARE",
            "Android ${android.os.Build.VERSION.RELEASE} · API ${android.os.Build.VERSION.SDK_INT}",
            "NovaAgent ${appVersion(context)}"
        )
    }
}

@Composable
private fun AboutCard(title: String, primary: String, secondary: String) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, style = NovaTypography.labelMedium, color = ElectricCyan)
            Spacer(Modifier.height(7.dp))
            Text(primary, style = NovaTypography.titleMedium, color = AlabasterInk)
            Text(secondary, style = NovaTypography.bodySmall, color = SlateMuted, modifier = Modifier.padding(top = 4.dp))
        }
    }
}

private fun appVersion(context: Context): String =
    try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
            ?: "version unavailable"
    } catch (error: android.content.pm.PackageManager.NameNotFoundException) {
        "version unavailable (${error.message ?: "package metadata missing"})"
    }.uppercase(Locale.ROOT)
