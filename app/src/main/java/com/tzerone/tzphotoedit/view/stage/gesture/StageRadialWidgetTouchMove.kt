package com.tzerone.tzphotoedit.view

import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.MotionEvent
import com.tzerone.tzphotoedit.engine.AdvancedGridMath
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.RadialRepeatMath
import com.tzerone.tzphotoedit.engine.RadialRepeatMath.RadialWidgetHit
import com.tzerone.tzphotoedit.engine.radialRepeatConfig
import com.tzerone.tzphotoedit.engine.withRadialRepeat
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.engine.SnapEngine
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode


internal fun CanvasStageView.handleRadialWidgetDragMove(event: MotionEvent, px: Float, py: Float): Boolean {
    val origLayer = radialWidgetOrigLayer ?: return true
    val baseLayer = project.layers.firstOrNull { it.id == origLayer.id } ?: origLayer
    val curCfg = baseLayer.radialRepeatConfig()
    if (!curCfg.isActive()) return true
    if (!dragSnapshotSent) {
        dragSnapshotSent = true
        RenderCacheManager.setInteractiveDrag(true)
    }
    val updatedCfg = when (activeRadialWidget) {
        RadialWidgetHit.INSTANCES -> {
            // Drag UP increases copy count, drag DOWN decreases copy count (matching Illustrator 00:13-00:14)
            val dyDp = (touchStartViewY - event.y) / resources.displayMetrics.density.coerceAtLeast(1f)
            val deltaCount = (dyDp / 14f).toInt()
            val nextCount = (radialWidgetStartInstances + deltaCount).coerceIn(2, 72)
            curCfg.copy(instances = nextCount)
        }
        RadialWidgetHit.RADIUS -> {
            val (lx, ly) = RadialRepeatMath.worldToLocal(baseLayer, px, py)
            val dist = hypot(lx - curCfg.centerOffsetX, ly - curCfg.centerOffsetY)
            curCfg.copy(radius = if (dist <= 12f) 0f else dist.coerceIn(0f, 800f))
        }
        RadialWidgetHit.SWEEP_START -> {
            val (lx, ly) = RadialRepeatMath.worldToLocal(baseLayer, px, py)
            val touchAng = RadialRepeatMath.angleDegFromCenter(curCfg.centerOffsetX, curCfg.centerOffsetY, lx, ly)
            val fixedEnd = if (radialWidgetStartSweepDeg >= 359.5f) 90f else radialWidgetStartEndDeg
            var newSweep = RadialRepeatMath.normalizeAngleDeg(fixedEnd - touchAng)
            if (newSweep < 15f) newSweep = 15f
            if (newSweep > 356f) newSweep = 360f
            val newStart = if (newSweep >= 359.5f) -90f else fixedEnd - newSweep
            curCfg.copy(startAngleDeg = newStart, sweepAngleDeg = newSweep)
        }
        RadialWidgetHit.SWEEP_END -> {
            val (lx, ly) = RadialRepeatMath.worldToLocal(baseLayer, px, py)
            val touchAng = RadialRepeatMath.angleDegFromCenter(curCfg.centerOffsetX, curCfg.centerOffsetY, lx, ly)
            val fixedStart = if (radialWidgetStartSweepDeg >= 359.5f) 90f else radialWidgetStartAngleDeg
            var newSweep = RadialRepeatMath.normalizeAngleDeg(touchAng - fixedStart)
            if (newSweep < 15f) newSweep = 15f
            if (newSweep > 356f) newSweep = 360f
            val newStart = if (newSweep >= 359.5f) -90f else fixedStart
            curCfg.copy(startAngleDeg = newStart, sweepAngleDeg = newSweep)
        }
        RadialWidgetHit.NONE -> curCfg
    }
    if (selectedLayerIds.size >= 2) {
        val updatedLayers = project.layers.map { l ->
            if (l.id in selectedLayerIds && l.radialRepeatConfig().isActive()) {
                l.withRadialRepeat(updatedCfg)
            } else {
                l
            }
        }
        project = project.copy(layers = updatedLayers)
        onMultiLayersTransformed?.invoke(updatedLayers)
    } else {
        val nextLayer = baseLayer.withRadialRepeat(updatedCfg)
        project = project.copy(layers = project.layers.map { if (it.id == nextLayer.id) nextLayer else it })
        onLayerTransform?.invoke(nextLayer)
    }
    postInvalidateOnAnimation()
    return true
}
