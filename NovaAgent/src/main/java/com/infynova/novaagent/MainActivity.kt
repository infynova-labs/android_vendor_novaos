package com.infynova.novaagent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.infynova.novaagent.core.InstinctStateBus
import com.infynova.novaagent.core.InstinctTaskState
import com.infynova.novaagent.core.KillSwitchController
import java.io.Closeable
import com.infynova.novaagent.ui.launcher.NovaOSNavigationHost
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var resumeGeneration by mutableIntStateOf(0)
    private var speechRecognizer: SpeechRecognizer? = null
    private var voiceResultCallback: ((String) -> Unit)? = null
    private var killSwitchRegistration: Closeable? = null

    private val audioPermissionRequest = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            beginSpeechRecognition()
        } else {
            setReadyState()
            voiceResultCallback = null
            Toast.makeText(this, "Microphone permission was not granted.", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        killSwitchRegistration = KillSwitchController.registerAbortHandler("Home speech recognition") {
            runOnUiThread {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
                speechRecognizer = null
                voiceResultCallback = null
            }
        }
        setContent {
            NovaOSNavigationHost(
                onVoiceInput = ::requestVoiceInput,
                refreshGeneration = resumeGeneration
            )
        }
    }

    override fun onResume() {
        super.onResume()
        resumeGeneration++
    }

    private fun requestVoiceInput(onResult: (String) -> Unit) {
        voiceResultCallback = onResult
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            voiceResultCallback = null
            setReadyState()
            Toast.makeText(
                this,
                "On-device speech recognition is unavailable. Use text input or install an offline language model.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            beginSpeechRecognition()
        } else {
            audioPermissionRequest.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun beginSpeechRecognition() {
        if (KillSwitchController.isActive.value) {
            voiceResultCallback = null
            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
            return
        }
        val callback = voiceResultCallback ?: return
        try {
            speechRecognizer?.cancel()
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(this).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
                    }

                    override fun onBeginningOfSpeech() {
                        InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
                    }

                    override fun onEndOfSpeech() {
                        InstinctStateBus.setTaskState(InstinctTaskState.THINKING)
                    }

                    override fun onResults(results: Bundle?) {
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                        voiceResultCallback = null
                        if (KillSwitchController.isActive.value) {
                            InstinctStateBus.setTaskState(InstinctTaskState.PAUSED)
                            return
                        }
                        val recognized = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (recognized.isNullOrBlank()) {
                            setReadyState()
                            Toast.makeText(
                                this@MainActivity,
                                "No speech was recognized.",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            InstinctStateBus.setTaskState(InstinctTaskState.THINKING)
                            callback(recognized)
                        }
                    }

                    override fun onError(error: Int) {
                        speechRecognizer?.destroy()
                        speechRecognizer = null
                        voiceResultCallback = null
                        setReadyState()
                        Toast.makeText(
                            this@MainActivity,
                            "Speech recognition stopped (code $error).",
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    override fun onRmsChanged(rmsdB: Float) = Unit
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                })
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(
                    RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                    RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                )
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, Locale.getDefault().toLanguageTag())
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            InstinctStateBus.setTaskState(InstinctTaskState.LISTENING)
            speechRecognizer?.startListening(intent)
        } catch (error: SecurityException) {
            speechRecognizer?.destroy()
            speechRecognizer = null
            voiceResultCallback = null
            setReadyState()
            Toast.makeText(this, "Android denied microphone access.", Toast.LENGTH_LONG).show()
        } catch (error: IllegalStateException) {
            speechRecognizer?.destroy()
            speechRecognizer = null
            voiceResultCallback = null
            setReadyState()
            Toast.makeText(
                this,
                "Speech recognition could not start: ${error.message ?: "service unavailable."}",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun setReadyState() {
        InstinctStateBus.setTaskState(
            if (KillSwitchController.isActive.value) InstinctTaskState.PAUSED
            else InstinctTaskState.IDLE
        )
    }

    override fun onDestroy() {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
        speechRecognizer = null
        voiceResultCallback = null
        killSwitchRegistration?.close()
        killSwitchRegistration = null
        super.onDestroy()
    }
}
