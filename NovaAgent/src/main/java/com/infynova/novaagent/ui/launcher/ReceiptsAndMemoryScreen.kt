package com.infynova.novaagent.ui.launcher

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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.core.ActionReceipt
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryVaultStatus
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.LockdownCrimson
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.PrivacyEmerald
import com.infynova.novaagent.ui.theme.SlateMuted
import com.infynova.novaagent.ui.theme.SensorAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
fun ReceiptsAndMemoryScreen(modifier: Modifier = Modifier) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val receipts by InstinctStateBus.receipts.collectAsState()
    val memories by application.memoryVault.allMemories.collectAsState()
    val vaultStatus by application.memoryVault.status.collectAsState()
    val vaultError by application.memoryVault.lastError.collectAsState()
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var wipeDialogOpen by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("RECEIPTS & MEMORY", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Your history stays visible. Your memories stay yours.",
            style = NovaTypography.bodyMedium,
            color = SlateMuted,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp)
        )
        TabRow(
            selectedTabIndex = selectedTab,
            containerColor = ObsidianCanvas,
            contentColor = ElectricCyan
        ) {
            listOf("ACTION RECEIPTS", "LOCAL MEMORY").forEachIndexed { index, label ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = {
                        Text(
                            label,
                            style = NovaTypography.labelSmall.copy(fontSize = 10.sp),
                            color = if (selectedTab == index) ElectricCyan else SlateMuted
                        )
                    }
                )
            }
        }
        statusMessage?.let { message ->
            Text(message, style = NovaTypography.bodySmall, color = SensorAmber, modifier = Modifier.padding(vertical = 8.dp))
        }

        if (selectedTab == 0) {
            if (receipts.isEmpty()) {
                EmptyLedgerMessage("No Instinct receipts yet. Every completed or aborted task will appear here.")
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(9.dp)
                ) {
                    items(receipts.asReversed(), key = ActionReceipt::id) { receipt ->
                        ReceiptCard(receipt)
                    }
                }
            }
        } else {
            if (vaultStatus != MemoryVaultStatus.READY) {
                EmptyLedgerMessage(
                    if (vaultStatus == MemoryVaultStatus.LOADING) {
                        "Opening encrypted memory…"
                    } else {
                        "Encrypted memory could not be opened. ${vaultError.orEmpty()}"
                    }
                )
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp, bottom = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${memories.size} ITEMS · ENCRYPTED ON DEVICE",
                        style = NovaTypography.labelSmall,
                        color = SlateMuted
                    )
                    TextButton(
                        onClick = { wipeDialogOpen = true },
                        enabled = memories.isNotEmpty()
                    ) {
                        Text("WIPE ALL MEMORY", style = NovaTypography.labelSmall, color = LockdownCrimson)
                    }
                }
                if (memories.isEmpty()) {
                    EmptyLedgerMessage("No local memories stored.")
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(vertical = 7.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(memories.sortedByDescending(MemoryItem::createdAt), key = MemoryItem::id) { item ->
                            MemoryCard(
                                item = item,
                                onDelete = {
                                    scope.launch {
                                        try {
                                            val deleted = application.memoryVault.deleteMemory(item.id)
                                            statusMessage = if (deleted) {
                                                "Memory item deleted."
                                            } else {
                                                "Memory item was already removed."
                                            }
                                        } catch (error: CancellationException) {
                                            throw error
                                        } catch (error: Exception) {
                                            statusMessage =
                                                "Memory item was not deleted: ${error.message ?: "storage unavailable."}"
                                        }
                                    }
                                }
                            )
                        }
                    }
                }
            }
        }
    }

    if (wipeDialogOpen) {
        AlertDialog(
            onDismissRequest = { wipeDialogOpen = false },
            title = { Text("Wipe all local memory?", color = AlabasterInk) },
            text = {
                Text(
                    "This permanently removes all encrypted notes, reminders, clipboard captures, and screenshot references from this device.",
                    color = SlateMuted
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        wipeDialogOpen = false
                        scope.launch {
                            try {
                                application.memoryVault.wipeAllMemory()
                                statusMessage = "All local memory was wiped."
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                statusMessage =
                                    "Memory was not wiped: ${error.message ?: "storage unavailable."}"
                            }
                        }
                    }
                ) {
                    Text("WIPE MEMORY", color = LockdownCrimson)
                }
            },
            dismissButton = {
                TextButton(onClick = { wipeDialogOpen = false }) {
                    Text("KEEP MEMORY", color = ElectricCyan)
                }
            },
            containerColor = CarbonElevated
        )
    }
}

@Composable
private fun ReceiptCard(receipt: ActionReceipt) {
    val statusColor = when (receipt.status.name) {
        "COMPLETED" -> PrivacyEmerald
        "HANDED_OFF" -> ElectricCyan
        "BLOCKED", "FAILED" -> LockdownCrimson
        else -> SensorAmber
    }
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(15.dp)),
        shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(13.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(receipt.status.name, style = NovaTypography.labelMedium, color = statusColor)
                Text(
                    formatTimestamp(receipt.timestamp),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted
                )
            }
            Text(
                receipt.userPrompt,
                style = NovaTypography.bodyMedium,
                color = AlabasterInk,
                modifier = Modifier.padding(top = 7.dp)
            )
            Text(
                "TIER  ${receipt.tierUsed?.name ?: "NONE"}    PII MASKED  ${receipt.piiMaskedCount}",
                style = NovaTypography.labelSmall,
                color = ElectricCyan,
                modifier = Modifier.padding(top = 7.dp)
            )
            if (receipt.stepsExecuted.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                receipt.stepsExecuted.forEach { step ->
                    Text(
                        "›  $step",
                        style = NovaTypography.bodySmall.copy(fontFamily = NovaTypography.labelSmall.fontFamily),
                        color = SlateMuted,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (receipt.permissionsUsed.isNotEmpty()) {
                Text(
                    "PERMISSIONS  ${receipt.permissionsUsed.joinToString(", ")}",
                    style = NovaTypography.labelSmall,
                    color = SensorAmber,
                    modifier = Modifier.padding(top = 7.dp)
                )
            }
        }
    }
}

@Composable
private fun MemoryCard(item: MemoryItem, onDelete: () -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(15.dp)),
        shape = RoundedCornerShape(15.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(start = 13.dp, top = 12.dp, end = 7.dp, bottom = 11.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(item.kind.name.replace('_', ' '), style = NovaTypography.labelSmall, color = ElectricCyan)
                Text(
                    formatTimestamp(item.createdAt),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    item.content,
                    style = NovaTypography.bodyMedium,
                    color = AlabasterInk,
                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis
                )
                TextButton(
                    onClick = onDelete,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                ) {
                    Text("DELETE", style = NovaTypography.labelSmall, color = LockdownCrimson)
                }
            }
            if (item.tags.isNotEmpty()) {
                Text(
                    item.tags.joinToString(" · "),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 5.dp)
                )
            }
        }
    }
}

@Composable
private fun EmptyLedgerMessage(message: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(message, style = NovaTypography.bodyLarge, color = SlateMuted)
    }
}

private fun formatTimestamp(timestamp: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(timestamp))
