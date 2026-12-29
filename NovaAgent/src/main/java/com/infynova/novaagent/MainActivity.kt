package com.infynova.novaagent

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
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
import com.infynova.novaagent.dialer.NovaInCallService
import com.infynova.novaagent.perception.RealVoiceAndOcrEngine
import java.io.Closeable
import com.infynova.novaagent.ui.launcher.NovaOSNavigationHost

class MainActivity : ComponentActivity() {
    private var resumeGeneration by mutableIntStateOf(0)
    private var voiceAndOcrEngine: RealVoiceAndOcrEngine? = null
    private var voiceResultCallback: ((String) -> Unit)? = null
    private var pendingSpeechLanguage = "en-IN"
    private var openCallMonitor by mutableStateOf(false)
    private var initialDialNumber by mutableStateOf("")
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
        openCallMonitor = isCallMonitorIntent(intent)
        initialDialNumber = intent?.data?.schemeSpecificPart.orEmpty()
        updateLockscreenVisibility(openCallMonitor)
        voiceAndOcrEngine = RealVoiceAndOcrEngine(this, applicationContext)
        killSwitchRegistration = KillSwitchController.registerAbortHandler("Home speech recognition") {
            runOnUiThread {
                voiceAndOcrEngine?.cancelListening()
                voiceResultCallback = null
            }
        }
        setContent {
            NovaOSNavigationHost(
                onVoiceInput = ::requestVoiceInput,
                voiceAndOcrEngine = requireNotNull(voiceAndOcrEngine),
                refreshGeneration = resumeGeneration,
                openCallMonitor = openCallMonitor,
                initialDialNumber = initialDialNumber
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openCallMonitor = isCallMonitorIntent(intent)
        initialDialNumber = intent.data?.schemeSpecificPart.orEmpty()
        updateLockscreenVisibility(openCallMonitor)
    }

    override fun onResume() {
        super.onResume()
        resumeGeneration++
    }

    private fun requestVoiceInput(languageTag: String, onResult: (String) -> Unit) {
        require(languageTag in RealVoiceAndOcrEngine.SUPPORTED_SPEECH_LANGUAGES)
        pendingSpeechLanguage = languageTag
        voiceResultCallback = onResult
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
        voiceAndOcrEngine?.startListening(
            languageTag = pendingSpeechLanguage,
            onResult = {
                voiceResultCallback = null
                callback(it)
            },
            onError = { message ->
                voiceResultCallback = null
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
        ) ?: run {
            voiceResultCallback = null
            setReadyState()
            Toast.makeText(this, "Voice engine is unavailable.", Toast.LENGTH_LONG).show()
        }
    }

    private fun setReadyState() {
        InstinctStateBus.setTaskState(
            if (KillSwitchController.isActive.value) InstinctTaskState.PAUSED
            else InstinctTaskState.IDLE
        )
    }

    private fun isCallMonitorIntent(intent: Intent?): Boolean =
        intent?.action == NovaInCallService.ACTION_SHOW_CALL ||
            intent?.action == Intent.ACTION_DIAL

    private fun updateLockscreenVisibility(visible: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(visible)
            setTurnScreenOn(visible)
        }
    }

    override fun onDestroy() {
        voiceAndOcrEngine?.cancelListening()
        voiceAndOcrEngine = null
        voiceResultCallback = null
        killSwitchRegistration?.close()
        killSwitchRegistration = null
        super.onDestroy()
    }
}
