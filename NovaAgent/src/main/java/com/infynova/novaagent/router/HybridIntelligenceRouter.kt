package com.infynova.novaagent.router

import android.content.Context
import com.infynova.novaagent.NovaAgentApplication
import com.infynova.novaagent.agent.InstinctExecutionResult
import com.infynova.novaagent.agent.InstinctFourTierRouter
import java.io.Closeable

typealias IntentExecutionResult = InstinctExecutionResult

class HybridIntelligenceRouter(context: Context) : Closeable {
    private val sharedRouter = (context.applicationContext as? NovaAgentApplication)?.instinctRouter
    private val router = sharedRouter ?: InstinctFourTierRouter(context)

    suspend fun routeCommand(rawInput: String): InstinctExecutionResult =
        router.executePrompt(rawInput)

    suspend fun confirmPendingAction(
        taskId: String,
        humanConfirmed: Boolean
    ): InstinctExecutionResult = router.confirmPendingAction(taskId, humanConfirmed)

    fun declinePendingAction(taskId: String): InstinctExecutionResult =
        router.declinePendingAction(taskId)

    override fun close() {
        if (sharedRouter == null) router.close()
    }
}
