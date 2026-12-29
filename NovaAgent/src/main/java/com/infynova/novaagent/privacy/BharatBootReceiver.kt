package com.infynova.novaagent.privacy

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.UserManager
import android.util.Log
import com.infynova.novaagent.NovaAgentApplication
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BharatBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in BOOT_ACTIONS) return
        if (context.getSystemService(UserManager::class.java)?.isUserUnlocked != true) return

        val pendingResult = goAsync()
        val application = context.applicationContext as? NovaAgentApplication
        if (application == null) {
            Log.e(TAG, "NovaAgent application is unavailable; Bharat Mode was not restored.")
            pendingResult.finish()
            return
        }

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                application.initializeAfterUnlock()
                val result = application.bharatModeController.restoreAfterBoot()
                if (result != null && !result.success) {
                    Log.e(TAG, result.message)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e(TAG, "Bharat Mode could not be restored after boot.", error)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BharatBootReceiver"
        val BOOT_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_LOCKED_BOOT_COMPLETED
        )
    }
}
