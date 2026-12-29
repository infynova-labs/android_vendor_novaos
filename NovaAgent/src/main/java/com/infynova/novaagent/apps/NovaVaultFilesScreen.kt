package com.infynova.novaagent.apps

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.perception.VoiceInputHandler
import com.infynova.novaagent.ui.theme.AlabasterInk
import com.infynova.novaagent.ui.theme.CarbonElevated
import com.infynova.novaagent.ui.theme.ElectricCyan
import com.infynova.novaagent.ui.theme.HairlineStroke
import com.infynova.novaagent.ui.theme.NovaTypography
import com.infynova.novaagent.ui.theme.ObsidianCanvas
import com.infynova.novaagent.ui.theme.SensorAmber
import com.infynova.novaagent.ui.theme.SlateMuted
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun NovaVaultFilesScreen(
    onVoiceInput: VoiceInputHandler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val application = remember { context.applicationContext as NovaAgentApplication }
    val memories by application.memoryVault.allMemories.collectAsState()
    val scope = rememberCoroutineScope()
    var searchQuery by remember { mutableStateOf("") }
    var assets by remember { mutableStateOf<List<VaultAsset>>(emptyList()) }
    var selectedDocuments by remember { mutableStateOf<List<VaultAsset>>(emptyList()) }
    var ocrResults by remember { mutableStateOf<List<MemoryItem>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    var hasImageAccess by remember { mutableStateOf(hasMediaPermission(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasImageAccess = hasMediaPermission(context)
        status = if (hasImageAccess) {
            "Media access is limited to the permissions selected in Android."
        } else {
            "Photo access was not granted; choose individual files with Open File."
        }
    }
    val documentPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val persisted = try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                true
            } catch (_: SecurityException) {
                false
            } catch (error: UnsupportedOperationException) {
                false
            }
            val name = queryDisplayName(context, uri)
            selectedDocuments = (listOf(
                VaultAsset(
                    uri = uri,
                    title = name,
                    mimeType = context.contentResolver.getType(uri) ?: "application/octet-stream",
                    modifiedSeconds = 0L,
                    sizeBytes = null
                )
            ) + selectedDocuments.filterNot { it.uri == uri }).take(MAX_SELECTED_DOCUMENTS)
            status = if (persisted) {
                "Added $name to the file list with persistent read access."
            } else {
                "Added $name for this session; the provider did not grant persistent access."
            }
        }
    }

    LaunchedEffect(hasImageAccess) {
        if (!hasImageAccess) {
            assets = emptyList()
            return@LaunchedEffect
        }
        busy = true
        try {
            assets = withContext(Dispatchers.IO) { queryImages(context) }
            status = null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            status = "MediaStore could not read images: ${error.message ?: "access unavailable."}"
        } finally {
            busy = false
        }
    }

    LaunchedEffect(searchQuery, memories) {
        ocrResults = withContext(Dispatchers.Default) {
            val matches = if (searchQuery.isBlank()) {
                memories.filter { it.kind == MemoryKind.SCREENSHOT_OCR }
            } else {
                application.memoryVault.searchMemories(searchQuery)
                    .filter { it.kind == MemoryKind.SCREENSHOT_OCR }
            }
            matches.sortedByDescending(MemoryItem::createdAt).take(MAX_OCR_RESULTS)
        }
    }

    val filteredAssets = remember(assets, searchQuery) {
        if (searchQuery.isBlank()) assets
        else assets.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }
    val filteredDocuments = remember(selectedDocuments, searchQuery) {
        if (searchQuery.isBlank()) selectedDocuments
        else selectedDocuments.filter { it.title.contains(searchQuery, ignoreCase = true) }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(ObsidianCanvas)
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Text("NOVA VAULT", style = NovaTypography.headlineMedium, color = AlabasterInk)
        Text(
            "Offline gallery, selected files, and locally indexed OCR",
            style = NovaTypography.bodySmall,
            color = SlateMuted,
            modifier = Modifier.padding(top = 3.dp, bottom = 8.dp)
        )
        AppsInstinctCommandBar(onVoiceInput)
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Search photos, notes, OCR tags") },
            singleLine = true,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(
                onClick = {
                    if (hasImageAccess) {
                        scope.launch {
                            busy = true
                            try {
                                assets = withContext(Dispatchers.IO) { queryImages(context) }
                                status = "Gallery refreshed from MediaStore."
                            } catch (error: CancellationException) {
                                throw error
                            } catch (error: Exception) {
                                status = "Gallery refresh failed: ${error.message ?: "access unavailable."}"
                            } finally {
                                busy = false
                            }
                        }
                    } else {
                        permissionLauncher.launch(requiredMediaPermissions())
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(containerColor = ElectricCyan)
            ) {
                Text(if (hasImageAccess) "REFRESH GALLERY" else "ALLOW PHOTOS", color = ObsidianCanvas)
            }
            Button(
                onClick = { documentPicker.launch(arrayOf("*/*")) },
                colors = ButtonDefaults.buttonColors(
                    containerColor = CarbonElevated,
                    contentColor = AlabasterInk
                )
            ) {
                Text("OPEN FILE")
            }
        }
        status?.let {
            Text(
                it,
                style = NovaTypography.bodySmall,
                color = if (it.contains("failed", ignoreCase = true) ||
                    it.contains("not ", ignoreCase = true)
                ) SensorAmber else SlateMuted,
                modifier = Modifier.padding(bottom = 5.dp)
            )
        }
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(7.dp)
        ) {
            item {
                VaultSectionHeader(
                    "OCR INDEX  ·  ${ocrResults.size}",
                    if (searchQuery.isBlank()) "Recent on-device scan text" else "Local text and tag matches"
                )
            }
            if (ocrResults.isEmpty()) {
                item {
                    Text(
                        "No indexed OCR matches. Scan a document or screenshot in Capture Space.",
                        style = NovaTypography.bodySmall,
                        color = SlateMuted,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 6.dp)
                    )
                }
            } else {
                items(ocrResults, key = { "ocr:${it.id}" }) { item ->
                    OcrIndexCard(item)
                }
            }
            item {
                VaultSectionHeader(
                    "PHOTOS  ·  ${filteredAssets.size}",
                    if (hasImageAccess) "Read-only MediaStore gallery" else "Photo permission required"
                )
            }
            if (filteredAssets.isEmpty()) {
                item {
                    Text(
                        if (hasImageAccess) "No matching photos." else "Photo library access is off.",
                        style = NovaTypography.bodySmall,
                        color = SlateMuted,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 6.dp)
                    )
                }
            } else {
                items(filteredAssets, key = { "media:${it.uri}" }) { asset ->
                    VaultAssetCard(asset) { openAsset(context, asset) { status = it } }
                }
            }
            item {
                VaultSectionHeader(
                    "SELECTED FILES  ·  ${filteredDocuments.size}",
                    "Granted by the Android document picker"
                )
            }
            items(filteredDocuments, key = { "document:${it.uri}" }) { asset ->
                VaultAssetCard(asset) { openAsset(context, asset) { status = it } }
            }
        }
    }
}

@Composable
private fun VaultSectionHeader(title: String, subtitle: String) {
    Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
        Text(title, style = NovaTypography.labelMedium, color = ElectricCyan)
        Text(subtitle, style = NovaTypography.labelSmall, color = SlateMuted)
    }
}

@Composable
private fun OcrIndexCard(item: MemoryItem) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                item.tags.joinToString("  ·  ").ifBlank { "LOCAL OCR" }.uppercase(),
                style = NovaTypography.labelSmall,
                color = ElectricCyan
            )
            Text(
                item.content,
                modifier = Modifier.padding(top = 5.dp),
                style = NovaTypography.bodySmall,
                color = AlabasterInk,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun VaultAssetCard(asset: VaultAsset, onOpen: () -> Unit) {
    Card(
        onClick = onOpen,
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, HairlineStroke, RoundedCornerShape(14.dp)),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = CarbonElevated)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    asset.title,
                    style = NovaTypography.bodyMedium,
                    color = AlabasterInk,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    listOfNotNull(
                        asset.mimeType,
                        asset.sizeBytes?.let(::formatFileSize),
                        asset.modifiedSeconds.takeIf { it > 0L }?.let {
                            android.text.format.DateFormat.format("MMM d · HH:mm", it * 1_000L).toString()
                        }
                    ).joinToString("  ·  "),
                    style = NovaTypography.labelSmall,
                    color = SlateMuted,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            Text(
                "OPEN",
                style = NovaTypography.labelSmall,
                color = ElectricCyan,
                modifier = Modifier.padding(start = 8.dp)
            )
        }
    }
}

private data class VaultAsset(
    val uri: Uri,
    val title: String,
    val mimeType: String,
    val modifiedSeconds: Long,
    val sizeBytes: Long?
)

private fun hasMediaPermission(context: Context): Boolean = when {
    Build.VERSION.SDK_INT >= 34 ->
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    Build.VERSION.SDK_INT >= 33 ->
        context.checkSelfPermission(Manifest.permission.READ_MEDIA_IMAGES) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    else ->
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}

private fun requiredMediaPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= 34 -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= 33 -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

private fun queryImages(context: Context): List<VaultAsset> {
    val projection = arrayOf(
        MediaStore.Images.Media._ID,
        MediaStore.Images.Media.DISPLAY_NAME,
        MediaStore.Images.Media.MIME_TYPE,
        MediaStore.Images.Media.DATE_MODIFIED,
        MediaStore.Images.Media.SIZE
    )
    val result = mutableListOf<VaultAsset>()
    context.contentResolver.query(
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
        projection,
        null,
        null,
        "${MediaStore.Images.Media.DATE_MODIFIED} DESC"
    )?.use { cursor ->
        val idColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
        val nameColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
        val mimeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
        val modifiedColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_MODIFIED)
        val sizeColumn = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
        while (cursor.moveToNext() && result.size < MAX_GALLERY_ITEMS) {
            val id = cursor.getLong(idColumn)
            result += VaultAsset(
                uri = ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                    id
                ),
                title = cursor.getString(nameColumn) ?: "Untitled image",
                mimeType = cursor.getString(mimeColumn) ?: "image/*",
                modifiedSeconds = cursor.getLong(modifiedColumn),
                sizeBytes = cursor.getLong(sizeColumn).takeIf { it >= 0L }
            )
        }
    } ?: throw IOException("MediaStore returned no image cursor.")
    return result
}

private fun queryDisplayName(context: Context, uri: Uri): String {
    context.contentResolver.query(
        uri,
        arrayOf(OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null
    )?.use { cursor ->
        if (cursor.moveToFirst()) {
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0) return cursor.getString(index) ?: "Selected file"
        }
    }
    return uri.lastPathSegment?.substringAfterLast('/') ?: "Selected file"
}

private fun openAsset(context: Context, asset: VaultAsset, onError: (String) -> Unit) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(asset.uri, asset.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        )
    } catch (error: android.content.ActivityNotFoundException) {
        onError("No installed viewer supports ${asset.mimeType}.")
    } catch (error: SecurityException) {
        onError("Android denied access to this item.")
    }
}

private fun formatFileSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(java.util.Locale.ROOT, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000L -> String.format(java.util.Locale.ROOT, "%.1f MB", bytes / 1e6)
    bytes >= 1_000L -> String.format(java.util.Locale.ROOT, "%.1f KB", bytes / 1e3)
    else -> "$bytes B"
}

private const val MAX_GALLERY_ITEMS = 250
private const val MAX_SELECTED_DOCUMENTS = 100
private const val MAX_OCR_RESULTS = 40
