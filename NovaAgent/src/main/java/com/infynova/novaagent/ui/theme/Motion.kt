package com.infynova.novaagent.ui.theme

import androidx.compose.animation.core.spring

object NovaMotion {
    val ExpressiveSpring = spring<Float>(
        dampingRatio = 0.78f,
        stiffness = 420f
    )
    
    val SnappySpring = spring<Float>(
        dampingRatio = 0.85f,
        stiffness = 600f
    )
    
    val BouncySpring = spring<Float>(
        dampingRatio = 0.65f,
        stiffness = 300f
    )
}
