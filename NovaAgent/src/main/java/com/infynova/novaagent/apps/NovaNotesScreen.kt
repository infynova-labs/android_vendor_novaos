package com.infynova.novaagent.apps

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.memory.MemoryVaultStatus
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PINNED_TAG = "nova_notes_pinned"

@Composable
fun NovaNotesScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val vault = application.memoryVault
    val memories by vault.allMemories.collectAsState()
    val vaultStatus by vault.status.collectAsState()
    val vaultError by vault.lastError.collectAsState()
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var noteResults by remember { mutableStateOf<List<MemoryItem>>(emptyList()) }
    var selectedId by remember { mutableStateOf<String?>(null) }
    var noteText by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf(false) }
    var voiceLanguage by remember {
        mutableStateOf(if (Locale.getDefault().language == "hi") "hi-IN" else "en-IN")
    }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(searchQuery, memories) {
        noteResults = withContext(Dispatchers.Default) {
            val matching = if (searchQuery.isBlank()) {
                memories.filter { it.kind == MemoryKind.NOTE }
            } else {
                vault.searchMemories(searchQuery).filter { it.kind == MemoryKind.NOTE }
            }
            matching.sortedWith(
                compareByDescending<MemoryItem> { PINNED_TAG in it.tags }
                    .thenByDescending { it.createdAt }
            )
        }
    }

    fun saveNote() {
        val content = noteText.trim()
        if (content.isEmpty() || busy) return
        scope.launch {
            busy = true
            try {
                KillSwitchController.checkActive()
                val current = memories.firstOrNull { it.id == selectedId }
                val saved = if (current == null) {
                    vault.addMemory(MemoryKind.NOTE, content)
                } else {
                    vault.updateMemory(current.id, content, current.tags)
                        ?: error("This note no longer exists in the memory vault.")
                }
                selectedId = saved.id
                noteText = saved.content
                message = "Saved privately on this device."
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                message = "Note was not saved: ${error.message ?: "memory vault unavailable."}"
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("NOVA NOTES", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Markdown-ready notes · encrypted local memory",
            style = NovaTypography.bodySmall,
            color = SlateMuted,
            modifier = Modifier.padding(top = 3.dp, bottom = 8.dp)
        )
        AppsInstinctCommandBar(onVoiceInput)

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search notes") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = noteFieldColors()
        )
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Button(
                onClick = {
                    selectedId = null
                    noteText = ""
                    preview = false
                    message = null
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = AlabasterInk
                )
            ) {
                Text("NEW")
            }
            Button(
                onClick = {
                    preview = !preview
                    message = null
                },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = ElectricCyan
                )
            ) {
                Text(if (preview) "EDIT MARKDOWN" else "PREVIEW")
            }
            Button(
                onClick = { saveNote() },
                enabled = noteText.isNotBlank() && !busy &&
                    vaultStatus == MemoryVaultStatus.READY &&
                    !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
            ) {
                Text(if (busy) "SAVING" else "SAVE", color = ObsidianCanvas)
            }
        }

        if (preview) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp)
                    .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp)),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = CarbonElevated)
            ) {
                Text(
                    markdownPreview(noteText),
                    modifier = Modifier.padding(14.dp),
                    style = NovaTypography.bodyMedium,
                    color = AlabasterInk
                )
            }
        } else {
            OutlinedTextField(
                value = noteText,
                onValueChange = { noteText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                label = { Text("Write in Markdown") },
                placeholder = { Text("# Title\n- A thought to keep") },
                minLines = 3,
                maxLines = 6,
                colors = noteFieldColors()
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (!KillSwitchController.isActive.value) {
                        message = "Listening for a private note…"
                        onVoiceInput(voiceLanguage) { transcript ->
                            scope.launch {
                                busy = true
                                try {
                                    KillSwitchController.checkActive()
                                    val combined = listOf(noteText.trim(), transcript.trim())
                                        .filter(String::isNotEmpty)
                                        .joinToString("\n")
                                    val current = memories.firstOrNull { it.id == selectedId }
                                    val saved = if (current == null) {
                                        vault.addMemory(MemoryKind.NOTE, combined)
                                    } else {
                                        vault.updateMemory(current.id, combined, current.tags)
                                            ?: error("This note no longer exists in the memory vault.")
                                    }
                                    selectedId = saved.id
                                    noteText = saved.content
                                    preview = false
                                    message = "Voice note transcribed and saved locally."
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    message = "Voice note was not saved: " +
                                        (error.message ?: "memory vault unavailable.")
                                } finally {
                                    busy = false
                                }
                            }
                        }
                    }
                },
                enabled = !busy && !KillSwitchController.isActive.value,
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = AlabasterInk
                )
            ) {
                Text("VOICE NOTE")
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
            if (selectedId != null) {
                val selected = memories.firstOrNull { it.id == selectedId }
                Button(
                    onClick = {
                        val note = selected
                        if (note != null) {
                            scope.launch {
                                try {
                                    val pinned = PINNED_TAG in note.tags
                                    val tags = if (pinned) {
                                        note.tags - PINNED_TAG
                                    } else {
                                        note.tags + PINNED_TAG
                                    }
                                    vault.updateMemory(note.id, note.content, tags)
                                        ?: error("This note no longer exists in the memory vault.")
                                    message = if (pinned) "Note unpinned." else "Note pinned."
                                } catch (error: CancellationException) {
                                    throw error
                                } catch (error: Exception) {
                                    message = "Pin state was not saved: " +
                                        (error.message ?: "memory vault unavailable.")
                                }
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CarbonElevated,
                        contentColor = ElectricCyan
                    )
                ) {
                    Text(
                        if (selected?.tags?.contains(PINNED_TAG) == true) "UNPIN" else "PIN"
                    )
                }
            }
        }

        message?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.contains("not ", ignoreCase = true)) SensorAmber else SlateMuted,
                modifier = Modifier.padding(top = 5.dp)
            )
        }
        when (vaultStatus) {
            MemoryVaultStatus.LOADING -> Text(
                "Opening encrypted memory…",
                style = NovaTypography.bodySmall,
                color = SlateMuted,
                modifier = Modifier.padding(top = 5.dp)
            )
            MemoryVaultStatus.ERROR -> Text(
                "Memory unavailable: ${vaultError.orEmpty()}",
                style = NovaTypography.bodySmall,
                color = SensorAmber,
                modifier = Modifier.padding(top = 5.dp)
            )
            MemoryVaultStatus.READY -> Unit
        }
        Text(
            "NOTES  ·  ${noteResults.size}",
            style = NovaTypography.labelSmall,
            color = ElectricCyan,
            modifier = Modifier.padding(top = 9.dp, bottom = 5.dp)
        )
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            items(noteResults, key = MemoryItem::id) { note ->
                NoteCard(
                    note = note,
                    selected = note.id == selectedId,
                    onOpen = {
                        selectedId = note.id
                        noteText = note.content
                        preview = false
                        message = null
                    },
                    onPin = {
                        scope.launch {
                            try {
                                val tags = if (PINNED_TAG in note.tags) {
                                    note.tags - PINNED_TAG
                                } else {
                                    note.tags + PINNED_TAG
                                }
                                vault.updateMemory(note.id, note.content, tags)
                                    ?: error("This note no longer exists in the memory vault.")
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                message = "Pin state was not saved: " +
                                    (error.message ?: "memory vault unavailable.")
                            }
                        }
                    },
                    onDelete = {
                        scope.launch {
                            try {
                                if (vault.deleteMemory(note.id)) {
                                    if (selectedId == note.id) {
                                        selectedId = null
                                        noteText = ""
                                        preview = false
                                    }
                                    message = "Note deleted from encrypted memory."
                                }
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                message = "Note was not deleted: " +
                                    (error.message ?: "memory vault unavailable.")
                            }
                        }
                    }
                )
            }
        }
    }
}

@Composable
private fun NoteCard(
    note: MemoryItem,
    selected: Boolean,
    onOpen: () -> Unit,
    onPin: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .border(
                1.dp,
                if (selected) ElectricCyan else HairlineStroke,
                RoundedCornerShape(14.dp)
            ),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    note.content.lineSequence().firstOrNull()
                        ?.trimStart('#', ' ')
                        ?.ifBlank { "Untitled note" }
                        ?.take(48)
                        ?: "Untitled note",
                    style = NovaTypography.labelMedium,
                    color = if (PINNED_TAG in note.tags) ElectricCyan else AlabasterInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    android.text.format.DateFormat.format("MMM d · HH:mm", Date(note.createdAt))
                        .toString(),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted
                )
            }
            Text(
                note.content,
                style = NovaTypography.bodySmall,
                color = SlateMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 5.dp)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                NoteAction("PIN", onPin)
                NoteAction("DELETE", onDelete, destructive = true)
            }
        }
    }
}

@Composable
private fun NoteAction(
    label: String,
    onClick: () -> Unit,
    destructive: Boolean = false
) {
    Button(
        onClick = onClick,
        colors = ButtonDefaults.buttonColors(
            containerColor = CarbonElevated,
            contentColor = if (destructive) SensorAmber else ElectricCyan
        )
    ) {
        Text(label, style = NovaTypography.labelSmall)
    }
}

@Composable
private fun noteFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = ElectricCyan,
    unfocusedBorderColor = HairlineStroke,
    focusedTextColor = AlabasterInk,
    unfocusedTextColor = AlabasterInk,
    focusedLabelColor = ElectricCyan,
    unfocusedLabelColor = SlateMuted,
    cursorColor = ElectricCyan
)

private fun markdownPreview(markdown: String) = buildAnnotatedString {
    val lines = markdown.lines()
    lines.forEachIndexed { index, line ->
        val trimmed = line.trimStart()
        when {
            trimmed.startsWith("### ") -> withStyle(
                SpanStyle(color = ElectricCyan, fontWeight = FontWeight.SemiBold)
            ) { append(trimmed.removePrefix("### ")) }
            trimmed.startsWith("## ") -> withStyle(
                SpanStyle(color = ElectricCyan, fontWeight = FontWeight.SemiBold)
            ) { append(trimmed.removePrefix("## ")) }
            trimmed.startsWith("# ") -> withStyle(
                SpanStyle(color = ElectricCyan, fontWeight = FontWeight.Bold)
            ) { append(trimmed.removePrefix("# ")) }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") ->
                append("• ${trimmed.drop(2)}")
            else -> append(line)
        }
        if (index != lines.lastIndex) append('\n')
    }
}
