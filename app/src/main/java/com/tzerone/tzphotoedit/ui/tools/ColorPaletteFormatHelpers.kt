package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import kotlin.math.roundToInt

internal fun formatGradAngleBadge(g: GradientFill): String {
    return when (g.type) {
        GradientDirection.RADIAL -> "Radial"
        GradientDirection.LINEAR_H -> "0° H"
        GradientDirection.LINEAR_V -> "90° V"
        GradientDirection.LINEAR_DIAG -> "${g.angle.roundToInt()}°"
    }
}
