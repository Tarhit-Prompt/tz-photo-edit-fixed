package com.tzerone.tzphotoedit.view

import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId

internal fun CanvasStageView.handleRelightTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val rl = when (sel) {
        is TextLayer -> sel.relight
        is ShapeLayer -> sel.relight
        is ImageLayer -> sel.relight
        else -> return
    }
    if (!rl.enabled) return
    val lights = rl.effectiveLights()
    if (lights.isEmpty()) return

    val dx = px - sel.x
    val dy = py - sel.y
    val rad = -sel.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()
    val invScale = 1f / zoom.coerceAtLeast(0.05f)
    val hitR = 30f * invScale

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            // Find closest light handle dot
            var bestIdx = -1
            var bestDist = Float.MAX_VALUE
            for (i in lights.indices) {
                val (hx, hy) = overlayRenderer.relightLightLocalPos(sel, lights[i])
                val d = hypot(lx - hx, ly - hy)
                if (d <= hitR && d < bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
            // If user taps anywhere else on canvas, grab the currently selected light dot directly
            if (bestIdx < 0) {
                bestIdx = rl.activeSelectedIndex()
            }
            relightDraggingIndex = bestIdx
            relightSnapshotSent = false
            RenderCacheManager.setInteractiveDrag(true)
            if (bestIdx != rl.activeSelectedIndex()) {
                val nextRl = rl.copy(selectedLightIndex = bestIdx)
                val updated = when (sel) {
                    is TextLayer -> sel.copy(relight = nextRl)
                    is ShapeLayer -> sel.copy(relight = nextRl)
                    is ImageLayer -> sel.copy(relight = nextRl)
                    else -> sel
                }
                project = project.copy(layers = project.layers.map { if (it.id == sel.id) updated else it })
                onRelightChanged?.invoke(nextRl)
            }
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            val idx = relightDraggingIndex
            if (idx !in lights.indices) return
            if (!relightSnapshotSent) {
                onBeforeTransform?.invoke()
                relightSnapshotSent = true
            }
            val light = lights[idx]
            val diag = max(sel.width, sel.height).coerceAtLeast(32f)
            val distNorm = light.distance.coerceIn(0, 100) / 100f
            val span = (diag * (0.34f + distNorm * 0.44f)).coerceAtLeast(24f)
            val nextPx = ((lx / span) * 100f).roundToInt().coerceIn(-100, 100)
            val nextPy = ((-ly / span) * 100f).roundToInt().coerceIn(-100, 100)
            val nextLights = lights.toMutableList()
            nextLights[idx] = light.copy(posX = nextPx, posY = nextPy)
            val nextRl = rl.copy(enabled = true, lights = nextLights, selectedLightIndex = idx)
            val updated = when (sel) {
                is TextLayer -> sel.copy(relight = nextRl)
                is ShapeLayer -> sel.copy(relight = nextRl)
                is ImageLayer -> sel.copy(relight = nextRl)
                else -> sel
            }
            project = project.copy(layers = project.layers.map { if (it.id == sel.id) updated else it })
            onRelightChanged?.invoke(nextRl)
            postInvalidateOnAnimation()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            if (relightDraggingIndex >= 0) {
                relightDraggingIndex = -1
                relightSnapshotSent = false
                RenderCacheManager.setInteractiveDrag(false)
                invalidate()
            }
        }
    }
}
