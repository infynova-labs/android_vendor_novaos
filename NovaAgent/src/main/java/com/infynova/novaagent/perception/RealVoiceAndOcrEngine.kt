package com.infynova.novaagent.perception

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.system.Os
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.googlecode.tesseract.android.TessBaseAPI
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.memory.MemoryItem
import com.infynova.novaagent.memory.MemoryDraft
import com.infynova.novaagent.memory.MemoryKind
import com.infynova.novaagent.memory.TransparentMemoryVault
import com.infynova.novaagent.nlp.IntentAction
import com.infynova.novaagent.nlp.MultilingualIntentParser
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class ScreenshotOcrResult(
    val screenshot: MemoryItem,
    val extractedReminder: MemoryItem?,
    val piiMaskedCount: Int,
    val confidence: Int
)

typealias VoiceInputHandler = (String, (String) -> Unit) -> Unit

class RealVoiceAndOcrEngine(
    activity: Activity,
    context: Context
) {
    private val activity = activity
    private val appContext = context.applicationContext
    private val ocrMutex = Mutex()
    private val tessDataMutex = Mutex()
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceResultCallback: ((String) -> Unit)? = null
    private var speechSessionActive = false

    fun startListening(
        languageTag: String,
        onResult: (String) -> Unit,
        onError: (String) -> Unit
    ) {
        require(languageTag in SUPPORTED_SPEECH_LANGUAGES) {
            "Unsupported speech language. Choose en-IN or hi-IN."
        }
        cancelListening()
        if (KillSwitchController.isActive.value) {
            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
            onError("Instinct is halted by the kill switch.")
            return
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(activity)) {
            InstinctStateBus.clearVoiceTelemetry()
            InstinctStateBus.setTaskState(InstinctTaskState.IDLE)
            onError("On-device speech recognition is unavailable. Install an offline language model.")
            return
        }

        voiceResultCallback = onResult
        speechSessionActive = true
        try {
            speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(activity).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        if (speechSessionActive) {
                            InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
                        }
                    }

                    override fun onBeginningOfSpeech() {
                        if (speechSessionActive) {
                            InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
                        }
                    }

                    override fun onEndOfSpeech() {
                        if (speechSessionActive) {
                            InstinctStateBus.setTaskState(InstinctTaskState.THINKING)
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        if (!speechSessionActive) return
                        val callback = voiceResultCallback
                        destroyRecognizer()
                        if (KillSwitchController.isActive.value) {
                            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
                            return
                        }
                        val transcript = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (transcript.isNullOrBlank()) {
                            finishListening()
                            onError("No speech was recognized.")
                        } else {
                            InstinctStateBus.publishPartialTranscript(
                                LocalPrivacyFilter.sanitize(transcript).maskedText
                            )
                            InstinctStateBus.setTaskState(InstinctTaskState.THINKING)
                            callback?.invoke(transcript)
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        if (!speechSessionActive) return
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        InstinctStateBus.publishPartialTranscript(
                            LocalPrivacyFilter.sanitize(partial).maskedText
                        )
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        if (speechSessionActive) InstinctStateBus.publishAudioRmsDb(rmsdB)
                    }

                    override fun onError(error: Int) {
                        if (!speechSessionActive) return
                        destroyRecognizer()
                        if (KillSwitchController.isActive.value) {
                            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
                        } else {
                            finishListening()
                            onError("Speech recognition stopped (code $error).")
                        }
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            InstinctStateBus.clearVoiceTelemetry()
            InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
            speechRecognizer?.startListening(intent)
        } catch (error: SecurityException) {
            destroyRecognizer()
            finishListening()
            onError("Android denied microphone access.")
        } catch (error: IllegalStateException) {
            destroyRecognizer()
            finishListening()
            onError("Speech recognition could not start: ${error.message ?: "service unavailable."}")
        }
    }

    fun cancelListening() {
        val hadRecognizer = speechRecognizer != null
        destroyRecognizer()
        if (hadRecognizer) {
            finishListening()
            if (KillSwitchController.isActive.value) {
                InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
            }
        }
    }

    suspend fun recognizeScreenshotAndSave(
        uri: Uri,
        displayName: String,
        memoryVault: TransparentMemoryVault
    ): ScreenshotOcrResult = withContext(Dispatchers.IO) {
        KillSwitchController.checkActive()
        ocrMutex.withLock {
            KillSwitchController.checkActive()
            val bitmap = decodeScreenshot(uri)
            try {
                val tessBase = ensureTessData()
                val tesseract = TessBaseAPI()
                var initialized = false
                val ocrAbortRegistration = KillSwitchController.registerAbortHandler(
                    "Local screenshot OCR"
                ) {
                    tesseract.stop()
                }
                try {
                    KillSwitchController.checkActive()
                    initialized = tesseract.init(tessBase.absolutePath, TESSERACT_LANGUAGES)
                    if (!initialized) {
                        throw IOException("The bundled English/Hindi OCR data could not be loaded.")
                    }
                    tesseract.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO)
                    tesseract.setImage(bitmap)
                    val rawText = tesseract.getUTF8Text()?.trim().orEmpty()
                    val confidence = tesseract.meanConfidence().coerceIn(0, 100)
                    if (rawText.isBlank()) {
                        throw IOException("No readable text was found in the selected image.")
                    }

                    KillSwitchController.checkActive()
                    val audit = LocalPrivacyFilter.sanitize(rawText)
                    val parsed = MultilingualIntentParser().parse(audit.maskedText)
                    val reminderText = extractReminder(audit.maskedText, parsed.action)
                    val drafts = mutableListOf(
                        MemoryDraft(
                            kind = MemoryKind.SCREENSHOT_OCR,
                            content = buildString {
                                append("Screenshot OCR: ")
                                append(
                                    LocalPrivacyFilter.sanitize(
                                        displayName.ifBlank { "Screenshot" }
                                    ).maskedText
                                )
                                append('\n')
                                append(audit.maskedText)
                            },
                            tags = listOf(
                                "screenshot",
                                "imported",
                                "ocr_local_tesseract",
                                "parsed_${parsed.action.name.lowercase(Locale.ROOT)}",
                                "pii_masked_${audit.piiMaskedCount}"
                            )
                        )
                    )
                    reminderText?.let { text ->
                        drafts += MemoryDraft(
                            kind = MemoryKind.VOICE_REMINDER,
                            content = LocalPrivacyFilter.sanitize(text).maskedText,
                            tags = listOf("extracted_from_screenshot", "review_before_action")
                        )
                    }
                    KillSwitchController.checkActive()
                    val storedItems = memoryVault.addMemories(drafts)
                    ScreenshotOcrResult(
                        screenshot = storedItems.first(),
                        extractedReminder = storedItems.getOrNull(1),
                        piiMaskedCount = audit.piiMaskedCount,
                        confidence = confidence
                    )
                } finally {
                    ocrAbortRegistration.close()
                    if (initialized) tesseract.end()
                }
            } finally {
                bitmap.recycle()
            }
        }
    }

    private fun destroyRecognizer() {
        speechSessionActive = false
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        voiceResultCallback = null
    }

    private fun finishListening() {
        InstinctStateBus.clearVoiceTelemetry()
        InstinctStateBus.setTaskState(
            if (KillSwitchController.isActive.value) InstinctTaskState.PAUSED
            else InstinctTaskState.IDLE
        )
    }

    private suspend fun ensureTessData(): File = tessDataMutex.withLock {
        val base = File(appContext.filesDir, OCR_DATA_DIRECTORY)
        val tessData = File(base, "tessdata")
        if (!tessData.exists() && !tessData.mkdirs()) {
            throw IOException("Could not create the private OCR data directory.")
        }
        for (language in TESSERACT_LANGUAGES.split('+')) {
            val destination = File(tessData, "$language.traineddata")
            if (destination.isFile && destination.length() > 0L) continue
            val temporary = File(tessData, "$language.traineddata.tmp")
            appContext.assets.open("tessdata/$language.traineddata").use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }
            Os.rename(temporary.absolutePath, destination.absolutePath)
        }
        base
    }

    private fun decodeScreenshot(uri: Uri): Bitmap {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, bounds)
        } ?: throw IOException("Android could not open the selected image.")
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw IOException("The selected file is not a readable image.")
        }
        val options = BitmapFactory.Options().apply {
            inSampleSize = calculateSampleSize(bounds.outWidth, bounds.outHeight)
            inPreferredConfig = Bitmap.Config.RGB_565
        }
        val bitmap = appContext.contentResolver.openInputStream(uri)?.use { input ->
            BitmapFactory.decodeStream(input, null, options)
        } ?: throw IOException("The selected image could not be decoded.")
        return bitmap
    }

    private fun calculateSampleSize(width: Int, height: Int): Int {
        var sampleSize = 1
        while (width / sampleSize > MAX_IMAGE_EDGE || height / sampleSize > MAX_IMAGE_EDGE) {
            sampleSize *= 2
        }
        return sampleSize
    }

    private fun extractReminder(text: String, action: IntentAction): String? {
        if (action == IntentAction.REMEMBER) {
            return MultilingualIntentParser().parse(text).payload?.takeIf(String::isNotBlank)
        }
        return REMINDER_LINE.findAll(text)
            .map { it.groupValues[1].trim() }
            .firstOrNull(String::isNotBlank)
    }

    companion object {
        val SUPPORTED_SPEECH_LANGUAGES = setOf("en-IN", "hi-IN")

        private const val OCR_DATA_DIRECTORY = "instinct-ocr"
        private const val TESSERACT_LANGUAGES = "eng+hin"
        private const val MAX_IMAGE_EDGE = 2_500
        private val REMINDER_LINE = Regex(
            "(?im)^\\s*(?:reminder|todo|to-do|task)\\s*[:\\-]\\s*(.+?)\\s*$"
        )
    }
}
