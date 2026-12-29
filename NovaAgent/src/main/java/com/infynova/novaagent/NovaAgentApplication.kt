package com.infynova.novaagent

import android.app.Application
import com.infynova.novaagent.agent.AppShortcutsAndNotificationEngine
import com.infynova.novaagent.agent.InstinctFourTierRouter
import com.infynova.novaagent.memory.TransparentMemoryVault
import com.infynova.novaagent.privacy.NovaBharatModeController
import com.infynova.novaagent.privacy.LocalPrivacyFilter
import com.infynova.novaagent.power.NovaContextAndPowerEngine

class NovaAgentApplication : Application() {
    val memoryVault: TransparentMemoryVault by lazy { TransparentMemoryVault(this) }
    val appShortcutsAndNotificationEngine: AppShortcutsAndNotificationEngine by lazy {
        AppShortcutsAndNotificationEngine(this)
    }
    val bharatModeController: NovaBharatModeController by lazy { NovaBharatModeController(this) }
    val contextAndPowerEngine: NovaContextAndPowerEngine by lazy {
        NovaContextAndPowerEngine(this, bharatModeController)
    }
    val instinctRouter: InstinctFourTierRouter by lazy {
        InstinctFourTierRouter(this, memoryVault, bharatModeController)
    }

    override fun onCreate() {
        super.onCreate()
        LocalPrivacyFilter.initialize(this)
        instinctRouter
    }
}
