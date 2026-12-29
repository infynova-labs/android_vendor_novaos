package com.infynova.novaagent.memory

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.core.KillSwitchController
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

enum class MemoryKind {
    NOTE,
    VOICE_REMINDER,
    CLIPBOARD,
    SCREENSHOT_OCR
}

enum class MemoryVaultStatus {
    LOADING,
    READY,
    ERROR
}

data class MemoryItem(
    val id: String,
    val kind: MemoryKind,
    val content: String,
    val createdAt: Long,
    val tags: List<String> = emptyList()
)

data class MemoryDraft(
    val kind: MemoryKind,
    val content: String,
    val tags: List<String> = emptyList()
)

class TransparentMemoryVault(context: Context) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fileLock = Mutex()
    private val loadFinished = CompletableDeferred<Unit>()
    private val storeFile = File(appContext.filesDir, STORE_RELATIVE_PATH)
    private val temporaryFile = File(appContext.filesDir, "$STORE_RELATIVE_PATH.tmp")
    private var loadFailure: Exception? = null

    private val _allMemories = MutableStateFlow<List<MemoryItem>>(emptyList())
    private val _status = MutableStateFlow(MemoryVaultStatus.LOADING)
    private val _lastError = MutableStateFlow<String?>(null)

    val allMemories: StateFlow<List<MemoryItem>> = _allMemories.asStateFlow()
    val status: StateFlow<MemoryVaultStatus> = _status.asStateFlow()
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    init {
        scope.launch {
            try {
                val loaded = readStore()
                _allMemories.value = immutableMemories(loaded)
                _status.value = MemoryVaultStatus.READY
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                loadFailure = error
                _lastError.value = error.message ?: error.javaClass.simpleName
                _status.value = MemoryVaultStatus.ERROR
            } finally {
                loadFinished.complete(Unit)
            }
        }
    }

    suspend fun addMemory(
        kind: MemoryKind,
        content: String,
        tags: List<String> = emptyList()
    ): MemoryItem = addMemories(listOf(MemoryDraft(kind, content, tags))).single()

    suspend fun addMemories(drafts: List<MemoryDraft>): List<MemoryItem> =
        withContext(Dispatchers.IO) {
            require(drafts.isNotEmpty()) { "At least one memory item is required." }
            val items = drafts.map { draft ->
                require(draft.content.isNotBlank()) { "Memory content cannot be blank." }
                val sanitizedContent = LocalPrivacyFilter.sanitize(draft.content).maskedText
                val sanitizedTags = draft.tags
                    .asSequence()
                    .map { LocalPrivacyFilter.sanitize(it).maskedText.trim() }
                    .filter(String::isNotEmpty)
                    .distinct()
                    .take(MAX_TAGS)
                    .toList()
                MemoryItem(
                    id = java.util.UUID.randomUUID().toString(),
                    kind = draft.kind,
                    content = sanitizedContent,
                    createdAt = System.currentTimeMillis(),
                    tags = sanitizedTags
                )
            }
            fileLock.withLock {
                ensureReady()
                val updated = _allMemories.value + items
                writeStore(updated)
                _allMemories.value = immutableMemories(updated)
            }
            immutableMemories(items)
        }

    suspend fun updateMemory(
        id: String,
        content: String,
        tags: List<String>
    ): MemoryItem? = withContext(Dispatchers.IO) {
        require(content.isNotBlank()) { "Memory content cannot be blank." }
        val sanitizedContent = LocalPrivacyFilter.sanitize(content).maskedText
        val sanitizedTags = tags
            .asSequence()
            .map { LocalPrivacyFilter.sanitize(it).maskedText.trim() }
            .filter(String::isNotEmpty)
            .distinct()
            .take(MAX_TAGS)
            .toList()
        fileLock.withLock {
            ensureReady()
            val current = _allMemories.value
            val existing = current.firstOrNull { it.id == id } ?: return@withLock null
            val updatedItem = existing.copy(
                content = sanitizedContent,
                tags = sanitizedTags
            )
            val updated = current.map { item ->
                if (item.id == id) updatedItem else item
            }
            writeStore(updated)
            _allMemories.value = immutableMemories(updated)
            updatedItem
        }
    }

    fun searchMemories(query: String): List<MemoryItem> {
        val normalizedQuery = normalize(query)
        if (normalizedQuery.isBlank()) return emptyList()
        val queryAlternatives = normalizedQuery
            .split(OR_CONNECTOR)
            .map { alternative -> alternative.split(WHITESPACE).filter(String::isNotBlank) }
            .filter { it.isNotEmpty() }
        if (queryAlternatives.isEmpty()) return emptyList()
        return _allMemories.value
            .mapNotNull { item ->
                val searchable = normalize(
                    listOf(item.content, item.kind.name, item.tags.joinToString(" "))
                        .joinToString(" ")
                )
                val score = queryAlternatives.maxOfOrNull { tokens ->
                    scoreMatch(searchable, tokens)
                } ?: 0
                if (score == 0) null else item to score
            }
            .sortedWith(
                compareByDescending<Pair<MemoryItem, Int>> { it.second }
                    .thenByDescending { it.first.createdAt }
            )
            .map { it.first }
    }

    suspend fun deleteMemory(id: String): Boolean = withContext(Dispatchers.IO) {
        fileLock.withLock {
            ensureReady()
            val updated = _allMemories.value.filterNot { it.id == id }
            if (updated.size == _allMemories.value.size) return@withLock false
            writeStore(updated)
            _allMemories.value = immutableMemories(updated)
            true
        }
    }

    suspend fun wipeAllMemory() = withContext(Dispatchers.IO) {
        loadFinished.await()
        fileLock.withLock {
            if (temporaryFile.exists() && !temporaryFile.delete()) {
                throw IOException("Could not remove the incomplete memory-store file.")
            }
            if (storeFile.exists() && !storeFile.delete()) {
                throw IOException("Could not wipe the encrypted memory store.")
            }
            loadFailure = null
            _allMemories.value = emptyList()
            _lastError.value = null
            _status.value = MemoryVaultStatus.READY
        }
    }

    private suspend fun ensureReady() {
        loadFinished.await()
        val failure = loadFailure
        if (failure != null) {
            throw IllegalStateException("The encrypted memory store is unavailable.", failure)
        }
        if (_status.value != MemoryVaultStatus.READY) {
            throw IllegalStateException("The encrypted memory store is not ready.")
        }
    }

    private fun readStore(): List<MemoryItem> {
        if (!storeFile.exists()) return emptyList()
        val encrypted = storeFile.readBytes()
        if (encrypted.size <= NONCE_SIZE + TAG_SIZE) {
            throw IOException("Encrypted memory store is truncated.")
        }
        val nonce = encrypted.copyOfRange(0, NONCE_SIZE)
        val ciphertext = encrypted.copyOfRange(NONCE_SIZE, encrypted.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_SIZE * 8, nonce))
        cipher.updateAAD(ASSOCIATED_DATA)
        val plaintext = cipher.doFinal(ciphertext)
        return decodeMemories(String(plaintext, Charsets.UTF_8))
    }

    private fun writeStore(items: List<MemoryItem>) {
        KillSwitchController.checkActive()
        val plaintext = encodeMemories(items).toByteArray(Charsets.UTF_8)
        val nonce = ByteArray(NONCE_SIZE).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey(), GCMParameterSpec(TAG_SIZE * 8, nonce))
        cipher.updateAAD(ASSOCIATED_DATA)
        val encrypted = nonce + cipher.doFinal(plaintext)
        KillSwitchController.checkActive()

        temporaryFile.parentFile?.let { parent ->
            if (!parent.exists() && !parent.mkdirs()) {
                throw IOException("Could not create the private memory directory.")
            }
        }
        FileOutputStream(temporaryFile).use { output ->
            KillSwitchController.checkActive()
            output.write(encrypted)
            KillSwitchController.checkActive()
            output.fd.sync()
        }
        KillSwitchController.checkActive()
        try {
            Files.move(
                temporaryFile.toPath(),
                storeFile.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (error: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(
                temporaryFile.toPath(),
                storeFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    private fun encodeMemories(items: List<MemoryItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            array.put(
                JSONObject()
                    .put("id", item.id)
                    .put("kind", item.kind.name)
                    .put("content", item.content)
                    .put("createdAt", item.createdAt)
                    .put("tags", JSONArray(item.tags))
            )
        }
        return array.toString()
    }

    private fun decodeMemories(encoded: String): List<MemoryItem> {
        try {
            val array = JSONArray(encoded)
            return buildList(array.length()) {
                for (index in 0 until array.length()) {
                    val json = array.getJSONObject(index)
                    val tags = json.optJSONArray("tags") ?: JSONArray()
                    add(
                        MemoryItem(
                            id = json.getString("id"),
                            kind = MemoryKind.valueOf(json.getString("kind")),
                            content = json.getString("content"),
                            createdAt = json.getLong("createdAt"),
                            tags = buildList(tags.length()) {
                                for (tagIndex in 0 until tags.length()) {
                                    add(tags.getString(tagIndex))
                                }
                            }
                        )
                    )
                }
            }
        } catch (error: JSONException) {
            throw IOException("Encrypted memory content is not valid JSON.", error)
        } catch (error: IllegalArgumentException) {
            throw IOException("Encrypted memory content contains an unknown record type.", error)
        }
    }

    private fun scoreMatch(searchable: String, queryTokens: List<String>): Int {
        var score = 0
        for (token in queryTokens) {
            if (searchable.contains(token)) {
                score += 3
            } else if (token.length >= MIN_FUZZY_TOKEN_LENGTH && hasFuzzyMatch(searchable, token)) {
                score += 1
            } else {
                return 0
            }
        }
        return score
    }

    private fun hasFuzzyMatch(searchable: String, token: String): Boolean {
        val maximumDistance = (token.length / 4).coerceIn(1, 2)
        return searchable.split(WHITESPACE).any { candidate ->
            candidate.length >= MIN_FUZZY_TOKEN_LENGTH &&
                kotlin.math.abs(candidate.length - token.length) <= maximumDistance &&
                editDistanceWithin(candidate, token, maximumDistance)
        }
    }

    private fun editDistanceWithin(left: String, right: String, maximum: Int): Boolean {
        if (kotlin.math.abs(left.length - right.length) > maximum) return false
        var previous = IntArray(right.length + 1) { it }
        for (leftIndex in left.indices) {
            val current = IntArray(right.length + 1)
            current[0] = leftIndex + 1
            var rowMinimum = current[0]
            for (rightIndex in right.indices) {
                val substitution = previous[rightIndex] +
                    if (left[leftIndex] == right[rightIndex]) 0 else 1
                current[rightIndex + 1] = minOf(
                    previous[rightIndex + 1] + 1,
                    current[rightIndex] + 1,
                    substitution
                )
                rowMinimum = minOf(rowMinimum, current[rightIndex + 1])
            }
            if (rowMinimum > maximum) return false
            previous = current
        }
        return previous[right.length] <= maximum
    }

    private fun normalize(value: String): String =
        value.lowercase(java.util.Locale.ROOT).replace(WHITESPACE, " ").trim()

    private fun immutableMemories(items: List<MemoryItem>): List<MemoryItem> =
        java.util.Collections.unmodifiableList(items.map { it.copy(tags = it.tags.toList()) })

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "com.infynova.novaagent.memory.v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val STORE_RELATIVE_PATH = "instinct/memories.json.enc"
        private const val NONCE_SIZE = 12
        private const val TAG_SIZE = 16
        private const val MAX_TAGS = 64
        private const val MIN_FUZZY_TOKEN_LENGTH = 5
        private val ASSOCIATED_DATA = "InfYNova Instinct Memory v1".toByteArray(Charsets.UTF_8)
        private val WHITESPACE = Regex("\\s+")
        private val OR_CONNECTOR = Regex("\\s+or\\s+")
    }
}
