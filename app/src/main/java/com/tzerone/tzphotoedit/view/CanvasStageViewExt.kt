package com.tzerone.tzphotoedit.view

import com.tzerone.tzphotoedit.view.CanvasStageView.CropTarget
import com.tzerone.tzphotoedit.view.CanvasStageView.WarpCommitResult
import com.tzerone.tzphotoedit.view.CanvasStageView.CutoutCommitResult
import com.tzerone.tzphotoedit.view.CanvasStageView.DragMode
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.CropBounds
import com.tzerone.tzphotoedit.engine.CropHandle
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapeBuilderCutMode
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun CanvasStageView.dpPx(dpVal: Float): Float = dpPxImpl(dpVal)
internal fun CanvasStageView.uiDensityScale(): Float = uiDensityScaleImpl()
internal fun CanvasStageView.getViewportMetrics(): FloatArray = getViewportMetricsImpl()
internal fun CanvasStageView.computeSelectionViewBoundsRect(): RectF? = computeSelectionViewBoundsRectImpl()
internal fun CanvasStageView.notifyViewportOrGridChanged() = notifyViewportOrGridChangedImpl()
internal fun CanvasStageView.notifyZoomChanged() = notifyZoomChangedImpl()
internal fun CanvasStageView.computeFitScale(vw: Float, vh: Float): Float = computeFitScaleImpl(vw, vh)
internal fun CanvasStageView.computePanWorkspaceExtent(): Pair<Float, Float> = computePanWorkspaceExtentImpl()
internal fun CanvasStageView.clampPan() = clampPanImpl()
internal fun CanvasStageView.fitToScreen() = fitToScreenImpl()
internal fun CanvasStageView.zoomAt(viewX: Float, viewY: Float, targetZoom: Float) = zoomAtImpl(viewX, viewY, targetZoom)
internal fun CanvasStageView.zoomIn() = zoomInImpl()
internal fun CanvasStageView.zoomOut() = zoomOutImpl()
internal fun CanvasStageView.zoomTo100() = zoomTo100Impl()
internal fun CanvasStageView.resetZoomToFit() = resetZoomToFitImpl()
internal fun CanvasStageView.resetZoom() = resetZoomImpl()
internal fun CanvasStageView.resetViewportAndTransientState(fitToCanvas: Boolean = true) = resetViewportAndTransientStateImpl(fitToCanvas)
internal fun CanvasStageView.getImageCropOriginFrame(sel: ImageLayer): FloatArray = getImageCropOriginFrameImpl(sel)
internal fun CanvasStageView.getCanvasCropOriginMetrics(ab: ArtboardState): FloatArray = getCanvasCropOriginMetricsImpl(ab)
internal fun CanvasStageView.getCropImageDimensions(): Pair<Float, Float> = getCropImageDimensionsImpl()
internal fun CanvasStageView.initCrop(target: CropTarget) = initCropImpl(target)
internal fun CanvasStageView.enableManualCropMode() = enableManualCropModeImpl()
internal fun CanvasStageView.setCropAspectRatio(ratio: Float?) = setCropAspectRatioImpl(ratio)
internal fun CanvasStageView.setStraightenAngle(deg: Float) = setStraightenAngleImpl(deg)
internal fun CanvasStageView.resetCrop() = resetCropImpl()
internal fun CanvasStageView.clearCropState() = clearCropStateImpl()
internal fun CanvasStageView.ensureLiveDrawBitmap(ptX: Float = Float.NaN, ptY: Float = Float.NaN): Bitmap? = ensureLiveDrawBitmapImpl(ptX, ptY)
internal fun CanvasStageView.rebuildLiveDrawBitmap() = rebuildLiveDrawBitmapImpl()
internal fun CanvasStageView.canUndoDrawStroke(): Boolean = pendingStrokes.isNotEmpty()
internal fun CanvasStageView.canRedoDrawStroke(): Boolean = redoPendingStrokes.isNotEmpty()
internal fun CanvasStageView.canUndoVectorStroke(): Boolean = vectorUndoStack.isNotEmpty()
internal fun CanvasStageView.canRedoVectorStroke(): Boolean = vectorRedoStack.isNotEmpty()
internal fun CanvasStageView.pushVectorHistorySnapshot(snapshot: ProjectState) {
    if (vectorUndoStack.size >= 40) vectorUndoStack.removeFirst()
    vectorUndoStack.addLast(snapshot)
    vectorRedoStack.clear()
    onDrawStrokeCountChanged?.invoke(vectorUndoStack.size)
}
internal fun CanvasStageView.popVectorUndo(current: ProjectState): ProjectState? {
    val prev = vectorUndoStack.pollLast() ?: return null
    if (vectorRedoStack.size >= 40) vectorRedoStack.removeFirst()
    vectorRedoStack.addLast(current)
    onDrawStrokeCountChanged?.invoke(vectorUndoStack.size)
    return prev
}
internal fun CanvasStageView.popVectorRedo(current: ProjectState): ProjectState? {
    val next = vectorRedoStack.pollLast() ?: return null
    if (vectorUndoStack.size >= 40) vectorUndoStack.removeFirst()
    vectorUndoStack.addLast(current)
    onDrawStrokeCountChanged?.invoke(vectorUndoStack.size)
    return next
}
internal fun CanvasStageView.clearVectorHistory() {
    vectorEraseStrokeSnapshotPushed = false
    if (vectorUndoStack.isEmpty() && vectorRedoStack.isEmpty()) return
    vectorUndoStack.clear()
    vectorRedoStack.clear()
    onDrawStrokeCountChanged?.invoke(0)
}
internal fun CanvasStageView.undoPendingStroke() = undoPendingStrokeImpl()
internal fun CanvasStageView.redoPendingStroke() = redoPendingStrokeImpl()
internal fun CanvasStageView.clearPendingDrawing() = clearPendingDrawingImpl()
internal fun CanvasStageView.finishDrawingLayer(): DrawingLayer? = finishDrawingLayerImpl()
internal fun CanvasStageView.hasWarpSession(): Boolean = hasWarpSessionImpl()
internal fun CanvasStageView.initWarp(layer: ImageLayer): Boolean = initWarpImpl(layer)
internal fun CanvasStageView.initWarpAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initWarpAsyncImpl(layer, onComplete)
internal fun CanvasStageView.switchWarpMode(mode: WarpEngine.WarpMode) = switchWarpModeImpl(mode)
internal fun CanvasStageView.switchWarpModeAsync(mode: WarpEngine.WarpMode, onComplete: (() -> Unit)? = null) = switchWarpModeAsyncImpl(mode, onComplete)
internal fun CanvasStageView.showBrushCenterPreview(diameterPx: Float, label: String? = "${diameterPx.roundToInt()} px") = showBrushCenterPreviewImpl(diameterPx, label)
internal fun CanvasStageView.hideBrushCenterPreview() = hideBrushCenterPreviewImpl()
internal fun CanvasStageView.canUndoWarp(): Boolean = canUndoWarpImpl()
internal fun CanvasStageView.canRedoWarp(): Boolean = canRedoWarpImpl()
internal fun CanvasStageView.undoWarp(): Boolean = undoWarpImpl()
internal fun CanvasStageView.redoWarp(): Boolean = redoWarpImpl()
internal fun CanvasStageView.resetWarp() = resetWarpImpl()
internal fun CanvasStageView.resetWarpAsync(onComplete: (() -> Unit)? = null) = resetWarpAsyncImpl(onComplete)
internal fun CanvasStageView.commitWarp(): WarpCommitResult? = commitWarpImpl()
internal fun CanvasStageView.commitWarpAsync(onComplete: (WarpCommitResult?) -> Unit) = commitWarpAsyncImpl(onComplete)
internal fun CanvasStageView.clearWarpState() = clearWarpStateImpl()
internal fun CanvasStageView.syncCutoutAntsLoop() = syncCutoutAntsLoopImpl()
internal fun CanvasStageView.trimCutoutStack(stack: ArrayDeque<CutoutEngine.CutoutUndoSnapshot>) = trimCutoutStackImpl(stack)
internal fun CanvasStageView.pushCutoutUndoSnapshot() = pushCutoutUndoSnapshotImpl()
internal fun CanvasStageView.canUndoCutout(): Boolean = canUndoCutoutImpl()
internal fun CanvasStageView.canRedoCutout(): Boolean = canRedoCutoutImpl()
internal fun CanvasStageView.undoCutoutStep(): Boolean = undoCutoutStepImpl()
internal fun CanvasStageView.redoCutoutStep(): Boolean = redoCutoutStepImpl()
internal fun CanvasStageView.hasCutoutSession(): Boolean = hasCutoutSessionImpl()
internal fun CanvasStageView.initCutout(layer: ImageLayer): Boolean = initCutoutImpl(layer)
internal fun CanvasStageView.initCutoutAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initCutoutAsyncImpl(layer, onComplete)
internal fun CanvasStageView.hasCutoutSelection(): Boolean = hasCutoutSelectionImpl()
internal fun CanvasStageView.hasCutoutImageChanges(): Boolean = hasCutoutImageChangesImpl()
internal fun CanvasStageView.cutoutPolyPointCount(): Int = cutoutPolyPointCountImpl()
internal fun CanvasStageView.applyPendingCutoutModifiers(sess: CutoutEngine.CutoutSession) = applyPendingCutoutModifiersImpl(sess)
internal fun CanvasStageView.closePolygonCutoutSelection(pushUndo: Boolean = true): Boolean = closePolygonCutoutSelectionImpl(pushUndo)
internal fun CanvasStageView.ensurePendingPolygonClosedIfReady(): Boolean = ensurePendingPolygonClosedIfReadyImpl()
internal fun CanvasStageView.clearPolygonPoints() = clearPolygonPointsImpl()
internal fun CanvasStageView.setCutoutRubylithOverlay(enabled: Boolean) = setCutoutRubylithOverlayImpl(enabled)
internal fun CanvasStageView.runAutoBgRemoval(
    applyTransparentNow: Boolean = true,
    onStart: (() -> Unit)? = null
) = runAutoBgRemovalImpl(applyTransparentNow, onStart)
internal fun CanvasStageView.invertCutoutSelection() = invertCutoutSelectionImpl()
internal fun CanvasStageView.clearCutoutSelection() = clearCutoutSelectionImpl()
internal fun CanvasStageView.hasColorRangeSample(): Boolean = hasColorRangeSampleImpl()
internal fun CanvasStageView.updateColorRangeToleranceLive(newTolerance: Int) = updateColorRangeToleranceLiveImpl(newTolerance)
internal fun CanvasStageView.updateCutoutModifiers(
    featherPx: Int = cutoutFeather,
    expandPx: Int = cutoutExpand,
    smoothPx: Int = cutoutSmooth,
    contrastPct: Int = cutoutContrast
) = updateCutoutModifiersImpl(featherPx, expandPx, smoothPx, contrastPct)
internal fun CanvasStageView.keepInsideCutout(): Boolean = keepInsideCutoutImpl()
internal fun CanvasStageView.eraseInsideCutout(): Boolean = eraseInsideCutoutImpl()
internal fun CanvasStageView.extractCutoutAsNewImageLayer(offsetPx: Float = 24f): ImageLayer? = extractCutoutAsNewImageLayerImpl(offsetPx)
internal fun CanvasStageView.cutToNewImageLayer(): ImageLayer? = cutToNewImageLayerImpl()
internal fun CanvasStageView.resetCutout() = resetCutoutImpl()
internal fun CanvasStageView.commitCutout(): CutoutCommitResult? = commitCutoutImpl()
internal fun CanvasStageView.commitCutoutAsync(onComplete: (CutoutCommitResult?) -> Unit) = commitCutoutAsyncImpl(onComplete)
internal fun CanvasStageView.clearCutoutState() = clearCutoutStateImpl()
internal fun CanvasStageView.computeEyedropperWorldBounds(projSnap: ProjectState = project): FloatArray = computeEyedropperWorldBoundsImpl(projSnap)
internal fun CanvasStageView.getEyedropperCoords(): Pair<Float, Float> = getEyedropperCoordsImpl()
internal fun CanvasStageView.setEyedropperPositionAndSample(px: Float, py: Float, notifyCallbacks: Boolean = true): Int = setEyedropperPositionAndSampleImpl(px, py, notifyCallbacks)
internal fun CanvasStageView.extractGradientAtPoint(px: Float, py: Float): GradientFill? = extractGradientAtPointImpl(px, py)
internal fun CanvasStageView.prewarmEyedropperBitmapAsync() = prewarmEyedropperBitmapAsyncImpl()
internal fun CanvasStageView.ensureEyedropperBitmap() = ensureEyedropperBitmapImpl()
internal fun CanvasStageView.addGuide(horizontal: Boolean): GridState = addGuideImpl(horizontal)
internal fun CanvasStageView.deleteSelectedGuide(): GridState? = deleteSelectedGuideImpl()
internal fun CanvasStageView.removeGuide(horizontal: Boolean): GridState? = removeGuideImpl(horizontal)
internal fun CanvasStageView.clearAxisGuides(horizontal: Boolean): GridState = clearAxisGuidesImpl(horizontal)
internal fun CanvasStageView.getSelectedGuidePosition(): Float? = getSelectedGuidePositionImpl()
internal fun CanvasStageView.setSelectedGuidePosition(normPos: Float): GridState? = setSelectedGuidePositionImpl(normPos)
internal fun CanvasStageView.applyGuideCount(hCount: Int, vCount: Int): GridState = applyGuideCountImpl(hCount, vCount)
internal fun CanvasStageView.hasRetouchSession(): Boolean = hasRetouchSessionImpl()
internal fun CanvasStageView.initRetouch(layer: ImageLayer): Boolean = initRetouchImpl(layer)
internal fun CanvasStageView.initRetouchAsync(layer: ImageLayer, onComplete: (Boolean) -> Unit) = initRetouchAsyncImpl(layer, onComplete)
internal fun CanvasStageView.resetRetouch() = resetRetouchImpl()
internal fun CanvasStageView.commitRetouch(): String? = commitRetouchImpl()
internal fun CanvasStageView.commitRetouchAsync(onComplete: (String?) -> Unit) = commitRetouchAsyncImpl(onComplete)
internal fun CanvasStageView.clearRetouchState() = clearRetouchStateImpl()
internal fun CanvasStageView.reconcilePanAfterArtboardDrag() = reconcilePanAfterArtboardDragImpl()
internal fun CanvasStageView.updateStageMetrics() = updateStageMetricsImpl()
internal fun CanvasStageView.initShapeBuilder(layers: List<CanvasLayer>): Boolean = initShapeBuilderImpl(layers)
internal fun CanvasStageView.getShapeBuilderSession(): VectorBooleanEngine.ShapeBuilderSession? = getShapeBuilderSessionImpl()
internal fun CanvasStageView.setShapeBuilderMode(mode: ShapeBuilderMode) = setShapeBuilderModeImpl(mode)
internal fun CanvasStageView.getShapeBuilderMode(): ShapeBuilderMode = getShapeBuilderModeImpl()
internal fun CanvasStageView.setShapeBuilderCutStraight(enabled: Boolean) = setShapeBuilderCutStraightImpl(enabled)
internal fun CanvasStageView.isShapeBuilderCutStraight(): Boolean = isShapeBuilderCutStraightImpl()
internal fun CanvasStageView.setShapeBuilderColor(color: Int) = setShapeBuilderColorImpl(color)
internal fun CanvasStageView.getShapeBuilderColor(): Int = getShapeBuilderColorImpl()
internal fun CanvasStageView.setShapeBuilderFillNone() = setShapeBuilderFillNoneImpl()
internal fun CanvasStageView.isShapeBuilderFillEnabled(): Boolean = isShapeBuilderFillEnabledImpl()
internal fun CanvasStageView.setShapeBuilderStrokeNone() = setShapeBuilderStrokeNoneImpl()
internal fun CanvasStageView.setShapeBuilderStrokeColor(color: Int) = setShapeBuilderStrokeColorImpl(color)
internal fun CanvasStageView.setShapeBuilderStrokeWidth(widthPx: Float) = setShapeBuilderStrokeWidthImpl(widthPx)
internal fun CanvasStageView.isShapeBuilderStrokeEnabled(): Boolean = isShapeBuilderStrokeEnabledImpl()
internal fun CanvasStageView.getShapeBuilderStrokeColor(): Int = getShapeBuilderStrokeColorImpl()
internal fun CanvasStageView.getShapeBuilderStrokeWidth(): Float = getShapeBuilderStrokeWidthImpl()
internal fun CanvasStageView.setShapeBuilderCutMode(mode: ShapeBuilderCutMode) = setShapeBuilderCutModeImpl(mode)
internal fun CanvasStageView.getShapeBuilderCutMode(): ShapeBuilderCutMode = getShapeBuilderCutModeImpl()
internal fun CanvasStageView.canUndoShapeBuilder(): Boolean = canUndoShapeBuilderImpl()
internal fun CanvasStageView.canRedoShapeBuilder(): Boolean = canRedoShapeBuilderImpl()
internal fun CanvasStageView.undoShapeBuilder(): Boolean = undoShapeBuilderImpl()
internal fun CanvasStageView.redoShapeBuilder(): Boolean = redoShapeBuilderImpl()
internal fun CanvasStageView.commitShapeBuilder(): Pair<ProjectState, Set<String>>? = commitShapeBuilderImpl()
internal fun CanvasStageView.clearShapeBuilderState() = clearShapeBuilderStateImpl()
internal fun CanvasStageView.viewToProject(vx: Float, vy: Float): Pair<Float, Float> = viewToProjectImpl(vx, vy)
internal fun CanvasStageView.projectToLayerNormalized(layer: CanvasLayer, px: Float, py: Float): DrawPoint = projectToLayerNormalizedImpl(layer, px, py)
internal fun CanvasStageView.cancelSingleFingerInteractions(preserveInteractiveDrag: Boolean = false) = cancelSingleFingerInteractionsImpl(preserveInteractiveDrag)
internal fun CanvasStageView.handleShapeBuilderTouch(event: MotionEvent, px: Float, py: Float) = handleShapeBuilderTouchImpl(event, px, py)
internal fun CanvasStageView.handleSelectArtboardTouch(event: MotionEvent, px: Float, py: Float) = handleSelectArtboardTouchImpl(event, px, py)
internal fun CanvasStageView.handleShadowOffsetTouch(event: MotionEvent, px: Float, py: Float) = handleShadowOffsetTouchImpl(event, px, py)
internal fun CanvasStageView.handleCropTouch(event: MotionEvent, px: Float, py: Float) = handleCropTouchImpl(event, px, py)
internal fun CanvasStageView.handleFreehandDraw(event: MotionEvent, px: Float, py: Float) = handleFreehandDrawImpl(event, px, py)
internal fun CanvasStageView.handleWarpTouch(event: MotionEvent, px: Float, py: Float) = handleWarpTouchImpl(event, px, py)
internal fun CanvasStageView.canvasToCutoutBmp(layer: ImageLayer, sess: CutoutEngine.CutoutSession, px: Float, py: Float): PointF = canvasToCutoutBmpImpl(layer, sess, px, py)
internal fun CanvasStageView.maybeSnapProjectPoint(px: Float, py: Float): Pair<Float, Float> = maybeSnapProjectPointImpl(px, py)
internal fun CanvasStageView.handleCutoutTouch(event: MotionEvent, px: Float, py: Float) = handleCutoutTouchImpl(event, px, py)
internal fun CanvasStageView.handleRetouchTouch(event: MotionEvent, px: Float, py: Float) = handleRetouchTouchImpl(event, px, py)
internal fun CanvasStageView.handlePerspectiveTouch(event: MotionEvent, px: Float, py: Float) = handlePerspectiveTouchImpl(event, px, py)
internal fun CanvasStageView.handleMaskTouch(event: MotionEvent, px: Float, py: Float) = handleMaskTouchImpl(event, px, py)
internal fun CanvasStageView.handleShapeMaskTouch(event: MotionEvent, px: Float, py: Float) = handleShapeMaskTouchImpl(event, px, py)
internal fun CanvasStageView.handleGradCropTouch(event: MotionEvent, px: Float, py: Float) = handleGradCropTouchImpl(event, px, py)
internal fun CanvasStageView.handleRealisticShadowTouch(event: MotionEvent, px: Float, py: Float) = handleRealisticShadowTouchImpl(event, px, py)
internal fun CanvasStageView.handleBezierTouch(event: MotionEvent, px: Float, py: Float) = handleBezierTouchImpl(event, px, py)
internal fun CanvasStageView.handleBitmapEraserTouch(event: MotionEvent, px: Float, py: Float) = handleBitmapEraserTouchImpl(event, px, py)
internal fun CanvasStageView.expandRetouchDirtyBounds(
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    radius: Float,
    bmpW: Float,
    bmpH: Float
) = expandRetouchDirtyBoundsImpl(x0, y0, x1, y1, radius, bmpW, bmpH)
internal fun CanvasStageView.collectOtherLayerBounds(excludeLayerId: String): List<LayerTransformMath.LayerBounds> = collectOtherLayerBoundsImpl(excludeLayerId)
internal fun CanvasStageView.getCachedOtherBoundsWorld(
    excludeLayerId: String,
    ab: ArtboardState,
    snapLayers: Boolean,
    snapArtboards: Boolean,
    excludeActiveArtboard: Boolean
): List<LayerTransformMath.LayerBounds> = getCachedOtherBoundsWorldImpl(excludeLayerId, ab, snapLayers, snapArtboards, excludeActiveArtboard)
internal fun CanvasStageView.getCachedOtherBoundsRelative(
    excludeLayerId: String,
    ab: ArtboardState,
    snapLayers: Boolean,
    snapArtboards: Boolean,
    excludeActiveArtboard: Boolean
): List<LayerTransformMath.LayerBounds> = getCachedOtherBoundsRelativeImpl(excludeLayerId, ab, snapLayers, snapArtboards, excludeActiveArtboard)
internal fun CanvasStageView.snapLocalEdge(
    layerId: String,
    rawLocalEdge: Float,
    isLocalXEdge: Boolean,
    isPositiveSide: Boolean
): Float = snapLocalEdgeImpl(layerId, rawLocalEdge, isLocalXEdge, isPositiveSide)
internal fun CanvasStageView.projectToOriginLocal(px: Float, py: Float): Pair<Float, Float> = projectToOriginLocalImpl(px, py)
internal fun CanvasStageView.originLocalShiftToCanvas(cxLocal: Float, cyLocal: Float): Pair<Float, Float> = originLocalShiftToCanvasImpl(cxLocal, cyLocal)
internal fun CanvasStageView.projectToLayerLocal(layer: CanvasLayer, px: Float, py: Float): Pair<Float, Float> = projectToLayerLocalImpl(layer, px, py)
internal fun CanvasStageView.hitTestMultiTransformHandle(px: Float, py: Float): LayerTransformMath.StageHandleHit = hitTestMultiTransformHandleImpl(px, py)
internal fun CanvasStageView.resolveHandleHitEnum(layer: CanvasLayer, px: Float, py: Float): LayerTransformMath.StageHandleHit = resolveHandleHitEnumImpl(layer, px, py)
internal fun CanvasStageView.handleHitToDragMode(hit: LayerTransformMath.StageHandleHit): DragMode = handleHitToDragModeImpl(hit)
internal fun CanvasStageView.isPointNearLayer(l: CanvasLayer, px: Float, py: Float, pad: Float): Boolean = isPointNearLayerImpl(l, px, py, pad)
internal fun CanvasStageView.hitTestLayer(px: Float, py: Float, preferIds: Set<String> = emptySet()): CanvasLayer? = hitTestLayerImpl(px, py, preferIds)
internal fun CanvasStageView.moveTouchSlopPx(): Float {
    return max(ViewConfiguration.get(context).scaledTouchSlop.toFloat(), dpPx(8f))
}
internal fun CanvasStageView.cancelPendingContextMenu() {
    pendingContextMenuRunnable?.let { removeCallbacks(it) }
    pendingContextMenuRunnable = null
}
internal fun CanvasStageView.scheduleContextMenuHold() {
    cancelPendingContextMenu()
    if (toolMode == StageToolMode.NORMAL && !zoomModeEnabled) {
        val ctxRunnable = Runnable {
            pendingContextMenuRunnable = null
            val movedDist = hypot(lastTouchViewX - touchStartViewX, lastTouchViewY - touchStartViewY)
            if (toolMode != StageToolMode.NORMAL || zoomModeEnabled) return@Runnable
            if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return@Runnable
            if (dragSlopPassed || movedDist >= dpPx(4f) || dragMode != DragMode.MOVE) return@Runnable
            if (activeSelectionHandle != LayerTransformMath.StageHandleHit.NONE) return@Runnable
            val (px, py) = viewToProject(touchStartViewX, touchStartViewY)
            val hit = hitTestLayer(px, py) ?: return@Runnable
            val gMap = project.groupMap()
            if (project.isLayerEffectivelyHidden(hit, gMap)) return@Runnable
            val isCurrentSel = (selectedLayerIds.size >= 2 && hit.id in selectedLayerIds) ||
                (selectedLayerIds.size <= 1 && hit.id == selectedLayerId)
            if (lockLayerSelectionOnCanvas && !isCurrentSel) return@Runnable
            cancelSingleFingerInteractions()
            if (!lockLayerSelectionOnCanvas && !(selectedLayerIds.size >= 2 && hit.id in selectedLayerIds)) {
                selectedLayerIds = emptySet()
                onLayerSelected?.invoke(hit.id)
            }
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
            onLayerLongPressContextMenu?.invoke(touchStartViewX, touchStartViewY)
        }
        pendingContextMenuRunnable = ctxRunnable
        postDelayed(ctxRunnable, 400L)
    }
}

internal fun canvasStageRecomputeBezierBoundsImpl(layer: BezierLayer): BezierLayer {
    if (layer.anchors.isEmpty()) return layer
    var minLx = Float.MAX_VALUE
    var maxLx = -Float.MAX_VALUE
    var minLy = Float.MAX_VALUE
    var maxLy = -Float.MAX_VALUE
    for (a in layer.anchors) {
        val vx0 = (a.x - 0.5f) * layer.width
        val vy0 = (a.y - 0.5f) * layer.height
        minLx = min(minLx, vx0); maxLx = max(maxLx, vx0)
        minLy = min(minLy, vy0); maxLy = max(maxLy, vy0)

        val vx1 = (a.ctrlInX - 0.5f) * layer.width
        val vy1 = (a.ctrlInY - 0.5f) * layer.height
        minLx = min(minLx, vx1); maxLx = max(maxLx, vx1)
        minLy = min(minLy, vy1); maxLy = max(maxLy, vy1)

        val vx2 = (a.ctrlOutX - 0.5f) * layer.width
        val vy2 = (a.ctrlOutY - 0.5f) * layer.height
        minLx = min(minLx, vx2); maxLx = max(maxLx, vx2)
        minLy = min(minLy, vy2); maxLy = max(maxLy, vy2)
    }
    val pad = max(12f, layer.stroke.width * 0.75f)
    minLx -= pad
    maxLx += pad
    minLy -= pad
    maxLy += pad
    val newW = (maxLx - minLx).coerceAtLeast(0.5f)
    val newH = (maxLy - minLy).coerceAtLeast(0.5f)
    val cxLocal = (minLx + maxLx) * 0.5f
    val cyLocal = (minLy + maxLy) * 0.5f
    val rad = layer.rotation * PI / 180.0
    val newCenterX = layer.x + (cxLocal * cos(rad) - cyLocal * sin(rad)).toFloat()
    val newCenterY = layer.y + (cxLocal * sin(rad) + cyLocal * cos(rad)).toFloat()

    fun mapX(nx: Float): Float {
        val vx = (nx - 0.5f) * layer.width
        return ((vx - minLx) / newW)
    }
    fun mapY(ny: Float): Float {
        val vy = (ny - 0.5f) * layer.height
        return ((vy - minLy) / newH)
    }

    val remapped = layer.anchors.map { a ->
        BezierAnchor(
            x = mapX(a.x),
            y = mapY(a.y),
            ctrlInX = mapX(a.ctrlInX),
            ctrlInY = mapY(a.ctrlInY),
            ctrlOutX = mapX(a.ctrlOutX),
            ctrlOutY = mapY(a.ctrlOutY)
        )
    }
    return layer.copy(
        x = newCenterX,
        y = newCenterY,
        width = newW,
        height = newH,
        anchors = remapped
    )
}
