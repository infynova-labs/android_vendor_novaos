package com.infynova.novaagent.interaction

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.ui.platform.ComposeView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import android.service.voice.VoiceInteractionService
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.agent.InstinctExecutionResult
import com.infynova.novaagent.agent.InstinctFourTierRouter
import com.infynova.novaagent.core.KillSwitchController
import com.infynova.novaagent.perception.ActionTraceRepository
import com.infynova.novaagent.ui.components.NovaAgentPill
import com.infynova.novaagent.ui.theme.NovaOSTheme
import java.io.Closeable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class NovaInteractionService : VoiceInteractionService(), LifecycleOwner, SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    private var windowManager: WindowManager? = null
    private var floatingView: ComposeView? = null
    private lateinit var instinctRouter: InstinctFourTierRouter
    private var speechRecognizer: SpeechRecognizer? = null
    private val interactionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var killSwitchRegistration: Closeable? = null
    private var executionResult by mutableStateOf<InstinctExecutionResult?>(null)

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        
        windowManager = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        instinctRouter = (application as NovaAgentApplication).instinctRouter
        killSwitchRegistration = KillSwitchController.registerAbortHandler(
            "Voice interaction"
        ) {
            val stopRecognition = {
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
                speechRecognizer = null
            }
            if (Looper.myLooper() == Looper.getMainLooper()) {
                stopRecognition()
            } else {
                mainHandler.post { stopRecognition() }
            }
        }
        ActionTraceRepository.addTrace("SYSTEM", "NovaInteractionService initialized with Floating Overlay controller.")
    }

    override fun onReady() {
        super.onReady()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        showFloatingOverlay()
    }

    private fun showFloatingOverlay() {
        if (floatingView != null) return
        val wm = windowManager ?: return

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
        }

        val composeView = ComposeView(this).apply {
            setViewTreeLifecycleOwner(this@NovaInteractionService)
            setViewTreeSavedStateRegistryOwner(this@NovaInteractionService)
            setContent {
                val bharatStatus by
                    (application as NovaAgentApplication).bharatModeController.status.collectAsState()
                NovaOSTheme(highContrast = bharatStatus.enabled) {
                    NovaAgentPill(
                        onQuerySubmitted = { query ->
                            interactionScope.launch {
                                executionResult = instinctRouter.executePrompt(query)
                            }
                        },
                        executionResult = executionResult,
                        onConfirmAction = {
                            executionResult?.taskId?.let { taskId ->
                                interactionScope.launch {
                                    executionResult = instinctRouter.confirmPendingAction(
                                        taskId,
                                        humanConfirmed = true
                                    )
                                }
                            }
                        },
                        onDeclineAction = {
                            executionResult?.taskId?.let { taskId ->
                                executionResult = instinctRouter.declinePendingAction(taskId)
                            }
                        }
                    )
                }
            }
        }

        runCatching {
            wm.addView(composeView, params)
            floatingView = composeView
            ActionTraceRepository.addTrace("OVERLAY", "Floating NovaAgent Pill overlay displayed.")
        }.onFailure {
            ActionTraceRepository.addTrace("ERROR", "Failed to add floating overlay: ${it.message}", blocked = true)
        }
    }

    private fun removeFloatingOverlay() {
        val view = floatingView ?: return
        val wm = windowManager ?: return
        runCatching {
            wm.removeView(view)
            floatingView = null
            ActionTraceRepository.addTrace("OVERLAY", "Floating NovaAgent Pill overlay removed.")
        }
    }

    override fun onDestroy() {
        removeFloatingOverlay()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        speechRecognizer?.destroy()
        speechRecognizer = null
        killSwitchRegistration?.close()
        killSwitchRegistration = null
        interactionScope.cancel()
        super.onDestroy()
    }
}
