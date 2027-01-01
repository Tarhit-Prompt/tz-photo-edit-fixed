package com.tzerone.tzphotoedit.view

import android.view.MotionEvent
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import kotlin.math.hypot
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode

internal fun CanvasStageView.handleSelectActionUp(event: MotionEvent): Boolean {
    val tappedMultiId = pendingMultiTapSingleId
    pendingMultiTapSingleId = null
    cancelPendingContextMenu()
    if (dragMode == DragMode.RADIAL_WIDGET) {
        dragMode = DragMode.NONE
        activeRadialWidget = com.tzerone.tzphotoedit.engine.RadialRepeatMath.RadialWidgetHit.NONE
        radialWidgetOrigLayer = null
        RenderCacheManager.setInteractiveDrag(false)
        if (dragSnapshotSent) {
            onTransformEnd?.invoke()
            dragSnapshotSent = false
        }
        postInvalidateOnAnimation()
        return true
    }
    if (dragMode == DragMode.MARQUEE) {
        finalizeMarqueeSelection(applySelection = event.actionMasked == MotionEvent.ACTION_UP)
        return true
    }
    if (!lockLayerSelectionOnCanvas && tappedMultiId != null && !dragSlopPassed && !dragSnapshotSent && !doubleTapConsumedGesture &&
        event.actionMasked == MotionEvent.ACTION_UP &&
        hypot(event.x - touchStartViewX, event.y - touchStartViewY) < moveTouchSlopPx()
    ) {
        val (grpIds, singleId) = MultiSelectAndArtboardMath.resolveCanvasTapSelection(
            project = project,
            tappedLayerId = tappedMultiId,
            activeEnteredGroupId = activeEnteredGroupId
        )
        if (grpIds.size >= 2) {
            selectedLayerIds = grpIds
            onMultiLayerSelected?.invoke(grpIds)
        } else {
            selectedLayerIds = emptySet()
            onLayerSelected?.invoke(singleId ?: tappedMultiId)
        }
    }
    activeSmartGuides = emptyList()
    activeSmartSpacingGuides = emptyList()
    onActiveSnapGuidesChanged?.invoke(null, null)
    sizeSnapMatchedW = false
    sizeSnapMatchedH = false
    sizeSnapRefWBounds = null
    sizeSnapRefHBounds = null
    if (!lockLayerSelectionOnCanvas && emptyTapPending && event.actionMasked == MotionEvent.ACTION_UP) {
        if (activeEnteredGroupId != null) {
            activeEnteredGroupId = null
            onEnteredGroupChanged?.invoke(null)
        }
        selectedLayerIds = emptySet()
        onLayerSelected?.invoke(null)
    }
    emptyTapPending = false
    multiMoveOrigins = emptyMap()
    multiTransformOrigins = emptyList()
    multiPadOrigins = emptyMap()
    multiRadialRadiusOrigins = emptyMap()
    multiGroupActiveW = 0f
    multiGroupActiveH = 0f
    multiGroupPreviewRot = 0f
    multiRotateSnappedDeg = null
    singleRotateSnappedDeg = null
    lastRotateSnapDeg = null
    multiOriginRotations = emptyList()
    multiScaleEdgeMode = 0
    if (dragSnapshotSent) {
        RenderCacheManager.setInteractiveDrag(false)
        onTransformEnd?.invoke()
    }
    dragMode = DragMode.NONE
    activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    dragSnapshotSent = false
    clearDragBoundsCache()
    invalidate()
    return true
}

internal fun CanvasStageView.finalizeMarqueeSelection(applySelection: Boolean) {
    val finalRect = marqueeRect
    marqueeRect = null
    dragMode = DragMode.NONE
    emptyTapPending = false
    if (applySelection && finalRect != null) {
        val gMap = project.groupMap()
        tempSelectableLayers.clear()
        for (l in project.layers) {
            if (!project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)) {
                tempSelectableLayers.add(l)
            }
        }
        val hitIds = MultiSelectAndArtboardMath.selectIntersectingLayers(
            tempSelectableLayers, finalRect.left, finalRect.top, finalRect.right, finalRect.bottom
        )
        if (hitIds.size >= 2) {
            selectedLayerIds = hitIds
            onMultiLayerSelected?.invoke(hitIds)
        } else if (hitIds.size == 1) {
            selectedLayerIds = emptySet()
            onLayerSelected?.invoke(hitIds.first())
        } else {
            selectedLayerIds = emptySet()
            onLayerSelected?.invoke(null)
        }
    } else {
        selectedLayerIds = emptySet()
    }
    invalidate()
}
