package com.infynova.novaagent.ui.launcher

import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.memory.MemoryVaultStatus
import com.infynova.novaagent.nlp.IntentAction
import com.infynova.novaagent.nlp.MultilingualIntentParser
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.HapticType
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.rememberNovaHaptics
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun CaptureSpaceScreen(
    onVoiceInput: ((String) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val vault = application.memoryVault
    val memories by vault.allMemories.collectAsState()
    val vaultStatus by vault.status.collectAsState()
    val vaultError by vault.lastError.collectAsState()
    val killSwitchActive by ActionTraceRepository.isKillSwitchActive.collectAsState()
    val coroutineScope = rememberCoroutineScope()
    val haptics = rememberNovaHaptics()
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                try {
                    KillSwitchController.checkActive()
                    context.contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                    val displayName = queryDisplayName(context, uri)
                    vault.addMemory(
                        kind = MemoryKind.SCREENSHOT_OCR,
                        content = "Screenshot reference: $displayName\nSource: ${encodeUriForVault(uri)}",
                        tags = listOf("screenshot", "imported", "ocr-not-available")
                    )
                    statusMessage =
                        "Screenshot reference saved in encrypted memory. OCR text extraction is not available in this build."
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    statusMessage = "Screenshot was not saved: ${error.message ?: "Android denied access."}"
                }
            }
        }
    }

    val capturedItems = remember(memories) {
        memories
            .filter { it.kind != MemoryKind.NOTE }
            .sortedByDescending(MemoryItem::createdAt)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text("CAPTURE SPACE", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Save a thought, link, or screenshot privately on this device.",
            style = NovaTypography.bodyMedium,
            color = SlateMuted,
            modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)
        )

        CaptureActionCard(
            title = "QUICK VOICE NOTE",
            description = "Speak in English, Hinglish, or Hindi. Nothing is executed automatically.",
            actionLabel = "START LISTENING",
            enabled = !killSwitchActive,
            onClick = {
                haptics(HapticType.SUBTLE_TICK)
                statusMessage = "Listening for a private voice note…"
                onVoiceInput { transcription ->
                    coroutineScope.launch {
                        try {
                            KillSwitchController.checkActive()
                            val intent = MultilingualIntentParser().parse(transcription)
                            val item = vault.addMemory(
                                MemoryKind.VOICE_REMINDER,
                                transcription,
                                captureTags(intent.action)
                            )
                            val detected = if (intent.action == IntentAction.UNMATCHED) {
                                "Saved as a reminder."
                            } else {
                                "Saved reminder; detected a possible ${intent.category.name.lowercase(Locale.ROOT)} command. Review it before taking action."
                            }
                            statusMessage = "$detected ${item.content.take(96)}"
                            InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            if (!KillSwitchController.isActive.value) {
                                InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
                            }
                            statusMessage =
                                "Voice note was not saved: ${error.message ?: "memory is unavailable."}"
                        }
                    }
                }
            }
        )

        CaptureActionCard(
            title = "SAVE CLIPBOARD / LINK",
            description = "Copy a link or text first. Sensitive content is scrubbed locally before storage.",
            actionLabel = "SAVE CLIPBOARD",
            enabled = !killSwitchActive,
            onClick = {
                haptics(HapticType.ACTION_EXECUTE)
                coroutineScope.launch {
                    try {
                        KillSwitchController.checkActive()
                        val clipboard = context.getSystemService(ClipboardManager::class.java)
                        val clip = clipboard?.primaryClip
                        val value = clip?.takeIf { it.itemCount > 0 }
                            ?.getItemAt(0)
                            ?.coerceToText(context)
                            ?.toString()
                            ?.trim()
                        if (value.isNullOrBlank()) {
                            statusMessage = "Clipboard is empty; copy text or a link, then retry."
                        } else {
                            val parsed = MultilingualIntentParser().parse(value)
                            vault.addMemory(
                                MemoryKind.CLIPBOARD,
                                value,
                                captureTags(parsed.action) + "clipboard"
                            )
                            statusMessage = "Clipboard saved locally. No action was taken."
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (error: Exception) {
                        statusMessage =
                            "Clipboard was not saved: ${error.message ?: "memory is unavailable."}"
                    }
                }
            }
        )

        CaptureActionCard(
            title = "IMPORT RECENT SCREENSHOT",
            description = "Choose an image. NovaOS saves a private, persistent reference to it.",
            actionLabel = "CHOOSE IMAGE",
            enabled = !killSwitchActive,
            onClick = {
                haptics(HapticType.ACTION_EXECUTE)
                picker.launch(arrayOf("image/*"))
            }
        )

        statusMessage?.let { message ->
            Text(
                message,
                style = NovaTypography.bodySmall,
                color = if (message.startsWith("Screenshot reference saved")) ElectricCyan else SensorAmber,
                modifier = Modifier.padding(vertical = 10.dp)
            )
        }

        Text(
            "RECENT CAPTURES  ·  ${capturedItems.size}",
            style = NovaTypography.labelMedium,
            color = ElectricCyan,
            modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)
        )
        when {
            vaultStatus == MemoryVaultStatus.LOADING -> Text(
                "Opening encrypted memory…",
                style = NovaTypography.bodyMedium,
                color = SlateMuted
            )
            vaultStatus == MemoryVaultStatus.ERROR -> Text(
                "Encrypted memory is unavailable. ${vaultError.orEmpty()}",
                style = NovaTypography.bodyMedium,
                color = SensorAmber
            )
            capturedItems.isEmpty() -> Text(
                "Your captures will appear here.",
                style = NovaTypography.bodyMedium,
                color = SlateMuted
            )
            else -> LazyColumn(
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(capturedItems, key = MemoryItem::id) { item ->
                    CapturedMemoryCard(
                        item = item,
                        onOpenScreenshot = if (item.kind == MemoryKind.SCREENSHOT_OCR) {
                            {
                                val encodedUri = item.content.lineSequence()
                                    .firstOrNull { it.startsWith("Source: ") }
                                    ?.removePrefix("Source: ")
                                if (encodedUri.isNullOrBlank()) {
                                    statusMessage = "This memory item has no saved screenshot reference."
                                } else {
                                    try {
                                        val source = Uri.parse(Uri.decode(encodedUri))
                                        context.startActivity(
                                            Intent(Intent.ACTION_VIEW, source)
                                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        )
                                        statusMessage = null
                                    } catch (error: android.content.ActivityNotFoundException) {
                                        statusMessage = "No image viewer is available."
                                    } catch (error: SecurityException) {
                                        statusMessage = "Android denied opening the screenshot reference."
                                    }
                                }
                            }
                        } else {
                            null
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun CaptureActionCard(
    title: String,
    description: String,
    actionLabel: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .border(1.dp, HairlineStroke, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated.copy(alpha = 0.94f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(15.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f).padding(end = 10.dp)) {
                Text(title, style = NovaTypography.labelMedium, color = ElectricCyan)
                Text(
                    description,
                    style = NovaTypography.bodySmall,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
            Button(
                onClick = onClick,
                enabled = enabled,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text(actionLabel, style = NovaTypography.labelSmall, color = ObsidianCanvas)
            }
        }
    }
}

@Composable
private fun CapturedMemoryCard(item: MemoryItem, onOpenScreenshot: (() -> Unit)?) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(item.kind.name.replace('_', ' '), style = NovaTypography.labelSmall, color = ElectricCyan)
                Text(
                    android.text.format.DateFormat.format("MMM d, HH:mm", Date(item.createdAt)).toString(),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted
                )
            }
            Text(
                item.content,
                style = NovaTypography.bodyMedium,
                color = AlabasterInk,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 6.dp)
            )
            if (item.tags.isNotEmpty()) {
                Text(
                    item.tags.joinToString("  ·  ").uppercase(Locale.ROOT),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
            if (onOpenScreenshot != null) {
                TextButton(onClick = onOpenScreenshot) {
                    Text("OPEN SCREENSHOT", style = NovaTypography.labelSmall, color = ElectricCyan)
                }
            }
        }
    }
}

private fun captureTags(action: IntentAction): List<String> = buildList {
    add("captured")
    add("parsed_${action.name.lowercase(Locale.ROOT)}")
    if (action != IntentAction.UNMATCHED) add("actionable_review_required")
}

private fun encodeUriForVault(uri: Uri): String =
    uri.toString().map { char ->
        if (char == '%') {
            "%25"
        } else if (char.isDigit()) {
            "%${char.code.toString(16).uppercase(Locale.ROOT).padStart(2, '0')}"
        } else {
            char.toString()
        }
    }.joinToString("")

private fun queryDisplayName(context: android.content.Context, uri: Uri): String {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameColumn = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameColumn >= 0) return cursor.getString(nameColumn)
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Screenshot"
}
