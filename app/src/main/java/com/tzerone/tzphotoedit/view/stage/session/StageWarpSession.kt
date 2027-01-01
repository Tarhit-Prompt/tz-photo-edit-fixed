package com.tzerone.tzphotoedit.view

import android.graphics.Bitmap
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode
import com.tzerone.tzphotoedit.view.CanvasStageView.WarpCommitResult
import kotlin.math.roundToInt

internal fun CanvasStageView.hasWarpSessionImpl(): Boolean = warpSession != null

internal fun CanvasStageView.initWarpImpl(layer: ImageLayer): Boolean {
    clearWarpState()
    val loaded = TzPhotoEditRenderer.loadHighResBitmap(context, layer.uriString, 8192) ?: return false
    warpMode = WarpEngine.WarpMode.PUSH
    warpOverlayVisible = true
    warpCompareOriginal = false
    warpTargetLayerId = layer.id
    warpSession = try {
        WarpEngine.createSession(
            src = loaded,
            layerW = layer.width,
            layerH = layer.height
        )
    } catch (_: OutOfMemoryError) {
        TzPhotoEditRenderer.trimMemoryCritical()
        null
    } finally {
        if (!loaded.isRecycled) loaded.recycle()
    }
    if (warpSession == null) {
        warpTargetLayerId = null
        return false
    }
    warpHasChanges = false
    onWarpHistoryChanged?.invoke()
    invalidate()
    return true
}

internal fun CanvasStageView.initWarpAsyncImpl(layer: ImageLayer, onComplete: (Boolean) -> Unit) {
    clearWarpState()
    val gen = warpJobGen.incrementAndGet()
    val appCtx = context.applicationContext
    warpMode = WarpEngine.WarpMode.PUSH
    warpOverlayVisible = true
    warpCompareOriginal = false
    warpTargetLayerId = layer.id
    warpHasChanges = false
    RenderCacheManager.ioExecutor.execute {
        try {
            if (warpJobGen.get() != gen) return@execute
            var loaded: Bitmap? = null
            var sess: WarpEngine.WarpSession? = null
            try {
                // Keep original image resolution intact (never downscale before final GPU render)
                loaded = TzPhotoEditRenderer.loadHighResBitmap(appCtx, layer.uriString, 8192)
                if (loaded != null && warpJobGen.get() == gen) {
                    sess = try {
                        WarpEngine.createSession(
                            src = loaded,
                            layerW = layer.width,
                            layerH = layer.height
                        )
                    } catch (_: OutOfMemoryError) {
                        TzPhotoEditRenderer.trimMemoryCritical()
                        null
                    }
                }
            } finally {
                if (loaded != null && !loaded.isRecycled) loaded.recycle()
            }
            val created = sess
            RenderCacheManager.postMain {
                if (warpJobGen.get() != gen || !isAttachedToWindow || warpTargetLayerId != layer.id) {
                    created?.recycle()
                    return@postMain
                }
                if (created == null) {
                    warpTargetLayerId = null
                    onComplete(false)
                    return@postMain
                }
                warpSession = created
                warpHasChanges = false
                onWarpHistoryChanged?.invoke()
                invalidate()
                onComplete(true)
            }
        } catch (_: OutOfMemoryError) {
            TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in StageWarpSession.kt", t)
}
    }
}

internal fun CanvasStageView.switchWarpModeImpl(mode: WarpEngine.WarpMode) {
    if (warpMode == mode) return
    warpMode = mode
    brushIndicatorPt = null
    brushPinLabel = null
    invalidate()
}

internal fun CanvasStageView.switchWarpModeAsyncImpl(mode: WarpEngine.WarpMode, onComplete: (() -> Unit)? = null) {
    switchWarpModeImpl(mode)
    onComplete?.invoke()
}

internal fun CanvasStageView.showBrushCenterPreviewImpl(diameterPx: Float, label: String? = "${diameterPx.roundToInt()} px") {
    val vw = width.toFloat().coerceAtLeast(1f)
    val vh = height.toFloat().coerceAtLeast(1f)
    val (cx, cy) = viewToProject(vw * 0.5f, vh * 0.5f)
    brushIndicatorPt = DrawPoint(cx, cy)
    brushPinLabel = label
    invalidate()
}

internal fun CanvasStageView.hideBrushCenterPreviewImpl() {
    brushIndicatorPt = null
    brushPinLabel = null
    invalidate()
}

internal fun CanvasStageView.canUndoWarpImpl(): Boolean = warpSession?.canUndo() == true
internal fun CanvasStageView.canRedoWarpImpl(): Boolean = warpSession?.canRedo() == true

internal fun CanvasStageView.undoWarpImpl(): Boolean {
    val sess = warpSession ?: return false
    val ok = sess.undo()
    if (ok) {
        warpHasChanges = sess.hasChanges
        onWarpHistoryChanged?.invoke()
        invalidate()
    }
    return ok
}

internal fun CanvasStageView.redoWarpImpl(): Boolean {
    val sess = warpSession ?: return false
    val ok = sess.redo()
    if (ok) {
        warpHasChanges = sess.hasChanges
        onWarpHistoryChanged?.invoke()
        invalidate()
    }
    return ok
}

internal fun CanvasStageView.resetWarpImpl() {
    val sess = warpSession ?: return
    if (sess.reset()) {
        warpHasChanges = false
        warpCompareOriginal = false
        onWarpHistoryChanged?.invoke()
        invalidate()
    }
}

internal fun CanvasStageView.resetWarpAsyncImpl(onComplete: (() -> Unit)? = null) {
    resetWarpImpl()
    onComplete?.invoke()
}

internal fun CanvasStageView.commitWarpImpl(): WarpCommitResult? {
    val sess = warpSession
    val targetId = warpTargetLayerId
    val layer = project.layers.firstOrNull { it.id == targetId } as? ImageLayer
    val changed = sess?.hasChanges == true && warpHasChanges
    val result = if (changed && sess != null && layer != null && !sess.origFullBmp.isRecycled) {
        val rendered = WarpEngine.renderFinalAndMeasure(sess, layer.flipH, layer.flipV, layer.rotation)
        val path = WarpEngine.saveWarpedBitmap(context, rendered.trimmedBmp, layer.uriString)
        if (!rendered.trimmedBmp.isRecycled) rendered.trimmedBmp.recycle()
        if (path != null) {
            WarpCommitResult(
                uriString = path,
                newX = layer.x + rendered.centerOffsetCanvasX,
                newY = layer.y + rendered.centerOffsetCanvasY,
                newW = rendered.newCanvasW,
                newH = rendered.newCanvasH
            )
        } else null
    } else null
    clearWarpState()
    return result
}

internal fun CanvasStageView.commitWarpAsyncImpl(onComplete: (WarpCommitResult?) -> Unit) {
    val sess = warpSession
    val targetId = warpTargetLayerId
    val layer = project.layers.firstOrNull { it.id == targetId } as? ImageLayer
    val changed = sess?.hasChanges == true && warpHasChanges
    val appCtx = context.applicationContext

    val gen = warpJobGen.incrementAndGet()
    warpActiveVertex = -1
    warpLastBmpPt = null
    warpOverlayVisible = false
    warpCompareOriginal = false
    brushIndicatorPt = null
    brushPinLabel = null

    if (!changed || sess == null || layer == null || sess.isDisposed || sess.origFullBmp.isRecycled) {
        clearWarpStateImpl()
        onComplete(null)
        return
    }
    // Own session lifecycle for the duration of the background GPU render so closePanel()
    // calling clearWarpState() CANNOT recycle origFullBmp mid-render and crash the app.
    warpCommitInFlight = true
    invalidate()

    RenderCacheManager.ioExecutor.execute {
        var res: WarpCommitResult? = null
        try {
            if (sess.isDisposed || sess.origFullBmp.isRecycled) return@execute
            val rendered = WarpEngine.renderFinalAndMeasure(
                session = sess,
                flipH = layer.flipH,
                flipV = layer.flipV,
                rotationDeg = layer.rotation
            )
            val path = WarpEngine.saveWarpedBitmap(appCtx, rendered.trimmedBmp, layer.uriString)
            if (!rendered.trimmedBmp.isRecycled) rendered.trimmedBmp.recycle()
            if (path != null) {
                res = WarpCommitResult(
                    uriString = path,
                    newX = layer.x + rendered.centerOffsetCanvasX,
                    newY = layer.y + rendered.centerOffsetCanvasY,
                    newW = rendered.newCanvasW,
                    newH = rendered.newCanvasH
                )
            }
        } catch (_: OutOfMemoryError) {
            TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in StageWarpSession.kt", t)
}
        val finalRes = res
        RenderCacheManager.postMain {
            try {
                onComplete(finalRes)
            } finally {
                warpCommitInFlight = false
                if (warpSession === sess) {
                    warpSession = null
                }
                if (warpJobGen.get() == gen) {
                    warpTargetLayerId = null
                    warpHasChanges = false
                    warpCompareOriginal = false
                    warpOverlayVisible = true
                    onWarpHistoryChanged = null
                    if (toolMode == StageToolMode.WARP) {
                        toolMode = StageToolMode.NORMAL
                    }
                }
                sess.recycle()
                invalidate()
            }
        }
    }
}

internal fun CanvasStageView.clearWarpStateImpl() {
    warpJobGen.incrementAndGet()
    if (!warpCommitInFlight) {
        warpSession?.recycle()
        warpSession = null
    }
    warpTargetLayerId = null
    warpActiveVertex = -1
    warpLastBmpPt = null
    warpHasChanges = false
    warpCompareOriginal = false
    warpOverlayVisible = true
    onWarpHistoryChanged = null
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.WARP) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}
