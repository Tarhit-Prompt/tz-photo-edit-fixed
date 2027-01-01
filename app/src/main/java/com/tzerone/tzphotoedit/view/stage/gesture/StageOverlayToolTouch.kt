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

internal fun CanvasStageView.handlePerspectiveTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val pts = when (sel) {
        is TextLayer -> sel.perspectivePoints
        is ShapeLayer -> sel.perspectivePoints
        is ImageLayer -> sel.perspectivePoints
        else -> return
    }
    if (pts.size != 4) return
    val np = projectToLayerNormalized(sel, px, py)

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            activePerspectiveIndex = pts.indices.minByOrNull { idx ->
                hypot(pts[idx].x - np.x, pts[idx].y - np.y)
            } ?: -1
            if (activePerspectiveIndex >= 0) {
                val dist = hypot((pts[activePerspectiveIndex].x - np.x) * sel.width, (pts[activePerspectiveIndex].y - np.y) * sel.height)
                if (dist > max(72f / baseScale, 56f)) activePerspectiveIndex = -1
            }
        }
        MotionEvent.ACTION_MOVE -> {
            if (activePerspectiveIndex in 0..3 && np.x.isFinite() && np.y.isFinite()) {
                val clampedX = np.x.coerceIn(
                    LayerTransformMath.MAX_PERSPECTIVE_NORM_MIN,
                    LayerTransformMath.MAX_PERSPECTIVE_NORM_MAX
                )
                val clampedY = np.y.coerceIn(
                    LayerTransformMath.MAX_PERSPECTIVE_NORM_MIN,
                    LayerTransformMath.MAX_PERSPECTIVE_NORM_MAX
                )
                val lw = sel.width.coerceAtLeast(1f)
                val lh = sel.height.coerceAtLeast(1f)
                val hw = lw * 0.5f
                val hh = lh * 0.5f
                val srcPts = floatArrayOf(-hw, -hh, hw, -hh, hw, hh, -hw, hh)
                val dstPts = FloatArray(8)
                val testMat = android.graphics.Matrix()
                val matVals = FloatArray(9)

                val curPt = pts[activePerspectiveIndex]
                fun tryQuad(tx: Float, ty: Float): List<DrawPoint>? {
                    val q = pts.toMutableList()
                    q[activePerspectiveIndex] = DrawPoint(tx, ty)
                    if (!LayerTransformMath.isValidPerspectiveQuad(q, lw, lh)) return null
                    for (i in 0..3) {
                        dstPts[i * 2] = (q[i].x - 0.5f) * lw
                        dstPts[i * 2 + 1] = (q[i].y - 0.5f) * lh
                    }
                    testMat.reset()
                    if (!testMat.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) return null
                    testMat.getValues(matVals)
                    return if (LayerTransformMath.isSafePerspectiveMatrix(matVals, hw, hh)) q else null
                }

                // 1) Direct target if both geometrically convex AND projectively safe for HWUI/Skia
                var validPts: List<DrawPoint>? = tryQuad(clampedX, clampedY)
                // 2) Smooth axis slide (lets corner glide cleanly along boundary when pushing past safe edge)
                if (validPts == null) {
                    validPts = tryQuad(clampedX, curPt.y) ?: tryQuad(curPt.x, clampedY)
                }
                // 3) 12-step binary search to exact safe boundary along drag ray (never freezes or snaps flat)
                if (validPts == null) {
                    var lo = 0f
                    var hi = 1f
                    var best: List<DrawPoint>? = null
                    repeat(12) {
                        val mid = (lo + hi) * 0.5f
                        val mx = curPt.x + (clampedX - curPt.x) * mid
                        val my = curPt.y + (clampedY - curPt.y) * mid
                        val q = tryQuad(mx, my)
                        if (q != null) {
                            best = q
                            lo = mid
                        } else {
                            hi = mid
                        }
                    }
                    validPts = best
                }
                if (validPts != null) {
                    val updated = when (sel) {
                        is TextLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = validPts)
                        is ShapeLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = validPts)
                        is ImageLayer -> sel.copy(perspectiveEnabled = true, perspectivePoints = validPts)
                        else -> sel
                    }
                    onLayerTransform?.invoke(updated)
                }
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> activePerspectiveIndex = -1
    }
}

internal fun CanvasStageView.handleMaskTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val pts = when (sel) {
        is TextLayer -> sel.maskPoints
        is ShapeLayer -> sel.maskPoints
        is ImageLayer -> sel.maskPoints
        else -> return
    }
    val (spx, spy) = maybeSnapProjectPoint(px, py)
    val np = projectToLayerNormalized(sel, spx, spy)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            val hitIdx = pts.indexOfFirst {
                hypot((it.x - np.x) * sel.width, (it.y - np.y) * sel.height) < max(42f / baseScale, 32f)
            }
            if (hitIdx >= 0) {
                activeVertexIndex = hitIdx
            } else {
                val nextPts = pts + np
                val updated = when (sel) {
                    is TextLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                    is ShapeLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                    is ImageLayer -> sel.copy(maskEnabled = nextPts.size >= 3, maskPoints = nextPts)
                    else -> sel
                }
                onLayerTransform?.invoke(updated)
                activeVertexIndex = nextPts.lastIndex
            }
        }
        MotionEvent.ACTION_MOVE -> {
            if (activeVertexIndex in pts.indices) {
                val nextPts = pts.toMutableList()
                nextPts[activeVertexIndex] = np
                val updated = when (sel) {
                    is TextLayer -> sel.copy(maskPoints = nextPts)
                    is ShapeLayer -> sel.copy(maskPoints = nextPts)
                    is ImageLayer -> sel.copy(maskPoints = nextPts)
                    else -> sel
                }
                onLayerTransform?.invoke(updated)
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            activeVertexIndex = -1
            onActiveSnapGuidesChanged?.invoke(null, null)
        }
    }
}

internal fun CanvasStageView.handleShapeMaskTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val cfg = when (sel) {
        is TextLayer -> sel.shapeMask
        is ShapeLayer -> sel.shapeMask
        is ImageLayer -> sel.shapeMask
        else -> return
    }
    val safeW = sel.width.coerceAtLeast(1f)
    val safeH = sel.height.coerceAtLeast(1f)
    val np = projectToLayerNormalized(sel, px, py)

    fun applyMask(next: com.tzerone.tzphotoedit.model.ShapeMaskConfig) {
        val updated = when (sel) {
            is TextLayer -> sel.copy(shapeMask = next)
            is ShapeLayer -> sel.copy(shapeMask = next)
            is ImageLayer -> sel.copy(shapeMask = next)
            else -> sel
        }
        onLayerTransform?.invoke(updated)
        onShapeMaskChanged?.invoke(next)
    }

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            shapeMaskSnapshotSent = false
            shapeMaskStartNormX = np.x
            shapeMaskStartNormY = np.y
            val effectiveCfg = if (!cfg.enabled) {
                onBeforeTransform?.invoke()
                shapeMaskSnapshotSent = true
                val initCfg = cfg.copy(
                    enabled = true,
                    centerX = np.x.coerceIn(0.05f, 0.95f),
                    centerY = np.y.coerceIn(0.05f, 0.95f)
                )
                previewingShapeMaskLayerId = sel.id
                applyMask(initCfg)
                invalidate()
                initCfg
            } else cfg
            shapeMaskOrigCfg = effectiveCfg
            var mw = (effectiveCfg.widthRatio.coerceIn(0.05f, 2f) * safeW).coerceAtLeast(8f)
            var mh = (effectiveCfg.heightRatio.coerceIn(0.05f, 2f) * safeH).coerceAtLeast(8f)
            val isUniform = effectiveCfg.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.SQUARE ||
                effectiveCfg.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.CIRCLE
            if (isUniform) {
                val side = min(mw, mh)
                mw = side
                mh = side
            }
            val halfWN = (mw * 0.5f) / safeW
            val halfHN = (mh * 0.5f) / safeH
            val leftN = effectiveCfg.centerX - halfWN
            val rightN = effectiveCfg.centerX + halfWN
            val topN = effectiveCfg.centerY - halfHN
            val bottomN = effectiveCfg.centerY + halfHN
            val hitTol = max(40f / baseScale, 28f)
            // 1..4 = corners (TL, TR, BR, BL), 6..9 = edge midpoints (Top, Right, Bottom, Left), 5 = move
            val handles = arrayOf(
                1 to (leftN to topN),
                2 to (rightN to topN),
                3 to (rightN to bottomN),
                4 to (leftN to bottomN),
                6 to (effectiveCfg.centerX to topN),
                7 to (rightN to effectiveCfg.centerY),
                8 to (effectiveCfg.centerX to bottomN),
                9 to (leftN to effectiveCfg.centerY)
            )
            var bestPart = 0
            var bestDist = hitTol
            for ((part, pt) in handles) {
                val d = hypot((pt.first - np.x) * safeW, (pt.second - np.y) * safeH)
                if (d < bestDist) {
                    bestDist = d
                    bestPart = part
                }
            }
            shapeMaskDragPart = if (bestPart > 0) bestPart else 5
        }
        MotionEvent.ACTION_MOVE -> {
            val orig = shapeMaskOrigCfg ?: return
            if (shapeMaskDragPart == 0) return
            if (!shapeMaskSnapshotSent) {
                onBeforeTransform?.invoke()
                shapeMaskSnapshotSent = true
            }
            val isUniform = orig.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.SQUARE ||
                orig.shape == com.tzerone.tzphotoedit.model.MaskOverlayShape.CIRCLE
            val origW = orig.widthRatio.coerceIn(0.05f, 2f)
            val origH = orig.heightRatio.coerceIn(0.05f, 2f)
            val origHalfW = origW * 0.5f
            val origHalfH = origH * 0.5f
            val origLeft = orig.centerX - origHalfW
            val origRight = orig.centerX + origHalfW
            val origTop = orig.centerY - origHalfH
            val origBottom = orig.centerY + origHalfH
            val minSpan = 0.08f

            val next = when (shapeMaskDragPart) {
                5 -> {
                    val dx = np.x - shapeMaskStartNormX
                    val dy = np.y - shapeMaskStartNormY
                    orig.copy(
                        enabled = true,
                        centerX = (orig.centerX + dx).coerceIn(-0.5f, 1.5f),
                        centerY = (orig.centerY + dy).coerceIn(-0.5f, 1.5f)
                    )
                }
                6 -> { // Top edge drag (bottom anchored)
                    val newTop = np.y.coerceIn(-0.5f, origBottom - minSpan)
                    val newH = (origBottom - newTop).coerceIn(minSpan, 2f)
                    val newCY = origBottom - newH * 0.5f
                    if (isUniform) {
                        val sidePx = newH * safeH
                        val newW = (sidePx / safeW).coerceIn(minSpan, 2f)
                        orig.copy(enabled = true, widthRatio = newW, heightRatio = newH, centerY = newCY)
                    } else {
                        orig.copy(enabled = true, heightRatio = newH, centerY = newCY)
                    }
                }
                8 -> { // Bottom edge drag (top anchored)
                    val newBottom = np.y.coerceIn(origTop + minSpan, 1.5f)
                    val newH = (newBottom - origTop).coerceIn(minSpan, 2f)
                    val newCY = origTop + newH * 0.5f
                    if (isUniform) {
                        val sidePx = newH * safeH
                        val newW = (sidePx / safeW).coerceIn(minSpan, 2f)
                        orig.copy(enabled = true, widthRatio = newW, heightRatio = newH, centerY = newCY)
                    } else {
                        orig.copy(enabled = true, heightRatio = newH, centerY = newCY)
                    }
                }
                9 -> { // Left edge drag (right anchored)
                    val newLeft = np.x.coerceIn(-0.5f, origRight - minSpan)
                    val newW = (origRight - newLeft).coerceIn(minSpan, 2f)
                    val newCX = origRight - newW * 0.5f
                    if (isUniform) {
                        val sidePx = newW * safeW
                        val newH = (sidePx / safeH).coerceIn(minSpan, 2f)
                        orig.copy(enabled = true, widthRatio = newW, heightRatio = newH, centerX = newCX)
                    } else {
                        orig.copy(enabled = true, widthRatio = newW, centerX = newCX)
                    }
                }
                7 -> { // Right edge drag (left anchored)
                    val newRight = np.x.coerceIn(origLeft + minSpan, 1.5f)
                    val newW = (newRight - origLeft).coerceIn(minSpan, 2f)
                    val newCX = origLeft + newW * 0.5f
                    if (isUniform) {
                        val sidePx = newW * safeW
                        val newH = (sidePx / safeH).coerceIn(minSpan, 2f)
                        orig.copy(enabled = true, widthRatio = newW, heightRatio = newH, centerX = newCX)
                    } else {
                        orig.copy(enabled = true, widthRatio = newW, centerX = newCX)
                    }
                }
                else -> { // Corner drag (1=TL, 2=TR, 3=BR, 4=BL)
                    val anchorRight = shapeMaskDragPart == 1 || shapeMaskDragPart == 4
                    val anchorBottom = shapeMaskDragPart == 1 || shapeMaskDragPart == 2
                    val newLeft = if (anchorRight) np.x.coerceIn(-0.5f, origRight - minSpan) else origLeft
                    val newRight = if (!anchorRight) np.x.coerceIn(origLeft + minSpan, 1.5f) else origRight
                    val newTop = if (anchorBottom) np.y.coerceIn(-0.5f, origBottom - minSpan) else origTop
                    val newBottom = if (!anchorBottom) np.y.coerceIn(origTop + minSpan, 1.5f) else origBottom
                    val rawW = (newRight - newLeft).coerceIn(minSpan, 2f)
                    val rawH = (newBottom - newTop).coerceIn(minSpan, 2f)
                    if (isUniform) {
                        val sidePx = max(rawW * safeW, rawH * safeH)
                        val uW = (sidePx / safeW).coerceIn(minSpan, 2f)
                        val uH = (sidePx / safeH).coerceIn(minSpan, 2f)
                        val newCX = if (anchorRight) origRight - uW * 0.5f else origLeft + uW * 0.5f
                        val newCY = if (anchorBottom) origBottom - uH * 0.5f else origTop + uH * 0.5f
                        orig.copy(enabled = true, widthRatio = uW, heightRatio = uH, centerX = newCX, centerY = newCY)
                    } else {
                        val newCX = if (anchorRight) origRight - rawW * 0.5f else origLeft + rawW * 0.5f
                        val newCY = if (anchorBottom) origBottom - rawH * 0.5f else origTop + rawH * 0.5f
                        orig.copy(enabled = true, widthRatio = rawW, heightRatio = rawH, centerX = newCX, centerY = newCY)
                    }
                }
            }
            applyMask(next)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            shapeMaskDragPart = 0
            shapeMaskOrigCfg = null
            shapeMaskSnapshotSent = false
        }
    }
}

internal var gradCropGrabOffsetU = 0f
internal var gradCropGrabOffsetV = 0f

internal fun CanvasStageView.handleGradCropTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val cfg = when (sel) {
        is TextLayer -> sel.gradientCrop
        is ShapeLayer -> sel.gradientCrop
        is ImageLayer -> sel.gradientCrop
        else -> return
    }
    val np = projectToLayerNormalized(sel, px, py)
    val safeW = sel.width.coerceAtLeast(1f)
    val safeH = sel.height.coerceAtLeast(1f)

    fun applyConfig(next: com.tzerone.tzphotoedit.model.GradientCropConfig) {
        val updated = when (sel) {
            is TextLayer -> sel.copy(gradientCrop = next)
            is ShapeLayer -> sel.copy(gradientCrop = next)
            is ImageLayer -> sel.copy(gradientCrop = next)
            else -> sel
        }
        onLayerTransform?.invoke(updated)
        onGradCropChanged?.invoke(next)
    }

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            parent?.requestDisallowInterceptTouchEvent(true)
            gradCropSnapshotSent = false
            gradCropLastSnappedDeg = null
            val handles = com.tzerone.tzphotoedit.engine.GradientCropMath.computeHandlesNormalized(cfg)
            gradCropOrigHandles = handles
            val sxPx = handles.startX * safeW
            val syPx = handles.startY * safeH
            val exPx = handles.endX * safeW
            val eyPx = handles.endY * safeH
            val txPx = np.x * safeW
            val tyPx = np.y * safeH
            val d0 = hypot(txPx - sxPx, tyPx - syPx)
            val d1 = hypot(txPx - exPx, tyPx - eyPx)
            val effScale = (baseScale * zoom).coerceAtLeast(0.15f)
            val hitTol = max(72f / effScale, 36f)
            gradCropActiveHandle = when {
                d0 <= d1 && d0 <= hitTol -> 1
                d1 <= hitTol -> 2
                d0 <= d1 -> 1
                else -> 2
            }
            if (gradCropActiveHandle == 1) {
                gradCropGrabOffsetU = (handles.startX - np.x).coerceIn(-0.25f, 0.25f)
                gradCropGrabOffsetV = (handles.startY - np.y).coerceIn(-0.25f, 0.25f)
            } else {
                gradCropGrabOffsetU = (handles.endX - np.x).coerceIn(-0.25f, 0.25f)
                gradCropGrabOffsetV = (handles.endY - np.y).coerceIn(-0.25f, 0.25f)
            }
            RenderCacheManager.setInteractiveDrag(true)
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            val handles = gradCropOrigHandles ?: com.tzerone.tzphotoedit.engine.GradientCropMath.computeHandlesNormalized(cfg)
            if (gradCropActiveHandle == 0) return
            if (!gradCropSnapshotSent) {
                onBeforeTransform?.invoke()
                gradCropSnapshotSent = true
            }
            val isStart = gradCropActiveHandle == 1
            val targetU = (np.x + gradCropGrabOffsetU).coerceIn(-0.15f, 1.15f)
            val targetV = (np.y + gradCropGrabOffsetV).coerceIn(-0.15f, 1.15f)
            val (nextCfg, snapped) = com.tzerone.tzphotoedit.engine.GradientCropMath.applyHandleDragNormalized(
                cfg = cfg,
                handles = handles,
                isStart = isStart,
                nu = targetU,
                nv = targetV,
                enableAngleSnap = true
            )
            if (snapped) {
                if (gradCropLastSnappedDeg != nextCfg.angleDeg) {
                    gradCropLastSnappedDeg = nextCfg.angleDeg
                    performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            } else {
                gradCropLastSnappedDeg = null
            }
            applyConfig(nextCfg)
            invalidate()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            parent?.requestDisallowInterceptTouchEvent(false)
            gradCropActiveHandle = 0
            gradCropOrigHandles = null
            gradCropGrabOffsetU = 0f
            gradCropGrabOffsetV = 0f
            gradCropLastSnappedDeg = null
            gradCropSnapshotSent = false
            RenderCacheManager.setInteractiveDrag(false)
            onTransformEnd?.invoke()
            invalidate()
        }
    }
}

internal fun CanvasStageView.handleRealisticShadowTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    val rs = when (sel) {
        is TextLayer -> sel.realisticShadow
        is ShapeLayer -> sel.realisticShadow
        is ImageLayer -> sel.realisticShadow
        else -> return
    }
    if (!rs.enabled) return

    // Transform world touch into layer-local space centered at (0, 0)
    val dx = px - sel.x
    val dy = py - sel.y
    val rad = -sel.rotation * PI / 180.0
    val lx = (dx * cos(rad) - dy * sin(rad)).toFloat()
    val ly = (dx * sin(rad) + dy * cos(rad)).toFloat()

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            realisticLightSnapshotSent = false
            realisticLightDragging = true
            RenderCacheManager.setInteractiveDrag(true)
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            if (!realisticLightDragging) return
            if (!realisticLightSnapshotSent) {
                onBeforeTransform?.invoke()
                realisticLightSnapshotSent = true
            }
            val lightDeg = Math.toDegrees(atan2(ly.toDouble(), lx.toDouble())).toFloat()
            // Shadow cast direction is opposite to the light source
            val castDeg = ((((lightDeg + 180f) % 360f) + 360f) % 360f).roundToInt() % 360
            val dist = hypot(lx, ly)
            val baseDist = max(sel.width, sel.height) * 0.42f + 42f
            val elev = (100f - ((dist - baseDist) / 1.1f)).roundToInt().coerceIn(0, 100)
            val nextRs = rs.copy(
                enabled = true,
                mode = com.tzerone.tzphotoedit.model.RealisticShadowMode.MANUAL,
                preset = com.tzerone.tzphotoedit.model.RealisticShadowPreset.CUSTOM,
                angleDeg = castDeg,
                elevation = elev
            )
            val updated = when (sel) {
                is TextLayer -> sel.copy(realisticShadow = nextRs)
                is ShapeLayer -> sel.copy(realisticShadow = nextRs)
                is ImageLayer -> sel.copy(realisticShadow = nextRs)
                else -> sel
            }
            onLayerTransform?.invoke(updated)
            onRealisticShadowLightChanged?.invoke(castDeg, elev)
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            realisticLightDragging = false
            realisticLightSnapshotSent = false
            RenderCacheManager.setInteractiveDrag(false)
            onTransformEnd?.invoke()
            invalidate()
        }
    }
}

