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

internal fun CanvasStageView.handleBezierTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val rawSel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } ?: return
    if (rawSel is ShapeLayer) {
        handleShapeNodeTouchImpl(event, rawSel, px, py)
        return
    }
    val sel = rawSel as? BezierLayer ?: return
    val (spx, spy) = if (event.actionMasked == MotionEvent.ACTION_MOVE) maybeSnapProjectPoint(px, py) else (px to py)
    val np = projectToLayerNormalized(sel, spx, spy)
    val uiInvScaleBezier = 1f / (baseScale * zoom).coerceAtLeast(0.05f)
    val hitThresh = max(44f * uiInvScaleBezier, 36f)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            bezierSnapshotSent = false
            bezierClosingCandidate = false
            bezierTouchDownViewX = event.x
            bezierTouchDownViewY = event.y
            curvatureDragMoved = false
            if (bezierActionMode == 2) {
                activeVertexIndex = 0
                activeBezierPart = 3
                bezierMoveStartProjX = spx
                bezierMoveStartProjY = spy
                bezierMoveOrigX = sel.x
                bezierMoveOrigY = sel.y
                return
            }
            // 1) Hit-test anchor points first
            var bestIdx = -1
            var bestPart = 0
            var bestDist = hitThresh
            for (i in sel.anchors.indices) {
                val anc = sel.anchors[i]
                val dAnchor = hypot((anc.x - np.x) * sel.width, (anc.y - np.y) * sel.height)
                if (dAnchor < bestDist) {
                    bestDist = dAnchor
                    bestIdx = i
                    bestPart = 0
                }
            }
            // 2) Hit-test control handles (ctrlIn / ctrlOut)
            if (bestIdx < 0) {
                for (i in sel.anchors.indices) {
                    val anc = sel.anchors[i]
                    val dIn = hypot((anc.ctrlInX - np.x) * sel.width, (anc.ctrlInY - np.y) * sel.height)
                    if (dIn < bestDist) {
                        bestDist = dIn
                        bestIdx = i
                        bestPart = 1
                    }
                    val dOut = hypot((anc.ctrlOutX - np.x) * sel.width, (anc.ctrlOutY - np.y) * sel.height)
                    if (dOut < bestDist) {
                        bestDist = dOut
                        bestIdx = i
                        bestPart = 2
                    }
                }
            }

            if (bestIdx >= 0) {
                activeVertexIndex = bestIdx
                activeBezierPart = bestPart
                bezierClosingCandidate = (
                    bestIdx == 0 &&
                    bestPart == 0 &&
                    bezierActionMode == 0 &&
                    !sel.closed &&
                    sel.anchors.size >= 3
                )
                invalidate()
            } else if (bezierActionMode == 0 || bezierActionMode == 3) {
                onBeforeTransform?.invoke()
                bezierSnapshotSent = true
                val prev = sel.anchors.lastOrNull()
                val updatedAnchors = if (bezierStraightLineMode) {
                    val list = sel.anchors.toMutableList()
                    if (prev != null && list.isNotEmpty()) {
                        list[list.lastIndex] = prev.copy(ctrlOutX = prev.x, ctrlOutY = prev.y)
                    }
                    list.add(BezierAnchor(np.x, np.y, np.x, np.y, np.x, np.y))
                    list
                } else {
                    val minHandle = 0.06f
                    val newAnchor = if (prev != null) {
                        val rawDx = (np.x - prev.x) * 0.25f
                        val rawDy = (np.y - prev.y) * 0.25f
                        val mag = hypot(rawDx, rawDy)
                        val dx = if (mag < 0.015f) minHandle else rawDx
                        val dy = if (mag < 0.015f) 0f else rawDy
                        BezierAnchor(np.x, np.y, np.x - dx, np.y - dy, np.x + dx, np.y + dy)
                    } else {
                        BezierAnchor(np.x, np.y, np.x - 0.08f, np.y, np.x + 0.08f, np.y)
                    }
                    sel.anchors + newAnchor
                }
                onLayerTransform?.invoke(sel.copy(anchors = updatedAnchors))
                activeVertexIndex = sel.anchors.size
                activeBezierPart = 0
                penDragActive = (bezierActionMode == 0 && !bezierStraightLineMode)
            } else {
                activeVertexIndex = -1
                activeBezierPart = 0
            }
        }
        MotionEvent.ACTION_MOVE -> {
            if (bezierClosingCandidate && hypot(event.x - bezierTouchDownViewX, event.y - bezierTouchDownViewY) >= dpPx(4f)) {
                bezierClosingCandidate = false
            }
            if (activeBezierPart == 3 && bezierActionMode == 2) {
                if (!bezierSnapshotSent) {
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                }
                val nx = bezierMoveOrigX + (spx - bezierMoveStartProjX)
                val ny = bezierMoveOrigY + (spy - bezierMoveStartProjY)
                onLayerTransform?.invoke(sel.copy(x = nx, y = ny))
                return
            }
            if (activeVertexIndex in sel.anchors.indices) {
                if (!bezierSnapshotSent) {
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                }
                val moveDist = hypot(event.x - bezierTouchDownViewX, event.y - bezierTouchDownViewY)
                if (moveDist >= dpPx(4f)) curvatureDragMoved = true
                if (bezierActionMode == 3 && activeBezierPart == 0 && !penDragActive) {
                    val nodes = sel.anchors.map {
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableNode(
                            it.x, it.y, it.ctrlInX, it.ctrlInY, it.ctrlOutX, it.ctrlOutY
                        )
                    }
                    val spList = listOf(
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath(nodes, sel.closed)
                    )
                    val updatedSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.moveCurvatureNode(
                        spList, 0, activeVertexIndex, np.x, np.y, sel.width, sel.height
                    )
                    val updatedAnchors = updatedSps[0].nodes.map {
                        BezierAnchor(it.x, it.y, it.ctrlInX, it.ctrlInY, it.ctrlOutX, it.ctrlOutY)
                    }
                    onLayerTransform?.invoke(sel.copy(anchors = updatedAnchors))
                    return
                }
                val list = sel.anchors.toMutableList()
                val old = list[activeVertexIndex]
                list[activeVertexIndex] = when {
                    penDragActive -> {
                        // True Adobe Illustrator Pen Tool: drag right after placing anchor pulls symmetric handles
                        val dx = np.x - old.x
                        val dy = np.y - old.y
                        old.copy(
                            ctrlInX = old.x - dx,
                            ctrlInY = old.y - dy,
                            ctrlOutX = old.x + dx,
                            ctrlOutY = old.y + dy
                        )
                    }
                    activeBezierPart == 1 -> old.copy(ctrlInX = np.x, ctrlInY = np.y)
                    activeBezierPart == 2 -> old.copy(ctrlOutX = np.x, ctrlOutY = np.y)
                    else -> {
                        val dx = np.x - old.x
                        val dy = np.y - old.y
                        old.copy(
                            x = np.x,
                            y = np.y,
                            ctrlInX = old.ctrlInX + dx,
                            ctrlInY = old.ctrlInY + dy,
                            ctrlOutX = old.ctrlOutX + dx,
                            ctrlOutY = old.ctrlOutY + dy
                        )
                    }
                }
                onLayerTransform?.invoke(sel.copy(anchors = list))
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            penDragActive = false
            onActiveSnapGuidesChanged?.invoke(null, null)
            if (bezierActionMode == 3 && activeBezierPart == 0 && activeVertexIndex in sel.anchors.indices &&
                !curvatureDragMoved && event.actionMasked == MotionEvent.ACTION_UP
            ) {
                val nowMs = android.os.SystemClock.uptimeMillis()
                val sameNode = (curvatureLastTapSubpathIdx == -2 &&
                    activeVertexIndex == curvatureLastTapNodeIdx &&
                    (nowMs - curvatureLastTapTimeMs) < 360L)
                curvatureLastTapTimeMs = nowMs
                curvatureLastTapSubpathIdx = -2
                curvatureLastTapNodeIdx = activeVertexIndex
                if (sameNode) {
                    val nodes = sel.anchors.map {
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableNode(
                            it.x, it.y, it.ctrlInX, it.ctrlInY, it.ctrlOutX, it.ctrlOutY
                        )
                    }
                    val spList = listOf(
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath(nodes, sel.closed)
                    )
                    val toggled = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.toggleCurvatureNodeSmooth(
                        spList, 0, activeVertexIndex, sel.width, sel.height
                    )
                    val updatedAnchors = toggled[0].nodes.map {
                        BezierAnchor(it.x, it.y, it.ctrlInX, it.ctrlInY, it.ctrlOutX, it.ctrlOutY)
                    }
                    onBeforeTransform?.invoke()
                    onLayerTransform?.invoke(CanvasStageView.recomputeBezierBounds(sel.copy(anchors = updatedAnchors)))
                    onTransformEnd?.invoke()
                    curvatureLastTapTimeMs = 0L
                }
            }
            curvatureDragMoved = false
            if (bezierClosingCandidate && event.actionMasked == MotionEvent.ACTION_UP) {
                onBeforeTransform?.invoke()
                val closedLayer = sel.copy(closed = true)
                val bounded = if (closedLayer.anchors.size >= 2) CanvasStageView.recomputeBezierBounds(closedLayer) else closedLayer
                onLayerTransform?.invoke(bounded)
                onTransformEnd?.invoke()
            } else if (bezierSnapshotSent) {
                if (activeBezierPart != 3 && sel.anchors.size >= 2) {
                    onLayerTransform?.invoke(CanvasStageView.recomputeBezierBounds(sel))
                }
                onTransformEnd?.invoke()
            }
            bezierClosingCandidate = false
            activeVertexIndex = -1
            activeBezierPart = 0
            bezierSnapshotSent = false
            invalidate()
        }
    }
}

internal fun shape3DMatrixValues(layer: ShapeLayer): FloatArray? {
    if (!layer.rotX.isFinite() || !layer.rotY.isFinite()) return null
    if (layer.rotX == 0f && layer.rotY == 0f) return null
    val w = (if (layer.width.isFinite()) layer.width else 1f).coerceAtLeast(1f)
    val h = (if (layer.height.isFinite()) layer.height else 1f).coerceAtLeast(1f)
    val focal = ThreeDProjectionMath.effectiveFocalDistance(
        w, h, if (layer.threeD.enabled) layer.threeD.depth else 0
    )
    return ThreeDProjectionMath.computePerspectiveSliceMatrix(
        rotXDeg = layer.rotX,
        rotYDeg = layer.rotY,
        rotZDeg = 0f,
        offsetX = 0f,
        offsetY = 0f,
        offsetZ = 0f,
        focalDistance = focal,
        isPerspective = layer.threeD.viewMode != ThreeDViewMode.OBLIQUE
    )
}

internal fun hitTestShapeNodeProjected3D(
    layer: ShapeLayer,
    matVals: FloatArray,
    subpaths: List<com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath>,
    planeX: Float,
    planeY: Float,
    maxDistPx: Float
): com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.HitResult? {
    val w = (if (layer.width.isFinite()) layer.width else 1f).coerceAtLeast(1f)
    val h = (if (layer.height.isFinite()) layer.height else 1f).coerceAtLeast(1f)
    var best: com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.HitResult? = null
    var bestDist = maxDistPx
    // Prioritize anchor points first, then control handles
    for (spIdx in subpaths.indices) {
        val sp = subpaths[spIdx]
        for (nIdx in sp.nodes.indices) {
            val node = sp.nodes[nIdx]
            val p = ThreeDProjectionMath.projectLocalToPlane(matVals, node.x * w, node.y * h) ?: continue
            val d = kotlin.math.hypot(p.first - planeX, p.second - planeY)
            if (d < bestDist) {
                bestDist = d
                best = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.HitResult(spIdx, nIdx, 0)
            }
        }
    }
    if (best != null) return best
    for (spIdx in subpaths.indices) {
        val sp = subpaths[spIdx]
        for (nIdx in sp.nodes.indices) {
            val node = sp.nodes[nIdx]
            if (node.hasIn()) {
                val pIn = ThreeDProjectionMath.projectLocalToPlane(matVals, node.ctrlInX * w, node.ctrlInY * h)
                if (pIn != null) {
                    val d = kotlin.math.hypot(pIn.first - planeX, pIn.second - planeY)
                    if (d < bestDist) {
                        bestDist = d
                        best = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.HitResult(spIdx, nIdx, 1)
                    }
                }
            }
            if (node.hasOut()) {
                val pOut = ThreeDProjectionMath.projectLocalToPlane(matVals, node.ctrlOutX * w, node.ctrlOutY * h)
                if (pOut != null) {
                    val d = kotlin.math.hypot(pOut.first - planeX, pOut.second - planeY)
                    if (d < bestDist) {
                        bestDist = d
                        best = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.HitResult(spIdx, nIdx, 2)
                    }
                }
            }
        }
    }
    return best
}

internal fun hitTestShapeSegmentProjected3D(
    layer: ShapeLayer,
    matVals: FloatArray,
    subpaths: List<com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath>,
    planeX: Float,
    planeY: Float,
    maxDistPx: Float
): com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.SegmentHitResult? {
    val w = (if (layer.width.isFinite()) layer.width else 1f).coerceAtLeast(1f)
    val h = (if (layer.height.isFinite()) layer.height else 1f).coerceAtLeast(1f)
    var best: com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.SegmentHitResult? = null
    var bestDist = maxDistPx
    for (spIdx in subpaths.indices) {
        val sp = subpaths[spIdx]
        val n = sp.nodes.size
        if (n < 2) continue
        val segCount = if (sp.closed) n else n - 1
        for (sIdx in 0 until segCount) {
            val p0 = sp.nodes[sIdx]
            val p3 = sp.nodes[(sIdx + 1) % n]
            val isCurve = p0.hasOut() || p3.hasIn()
            val steps = if (isCurve) 24 else 12
            for (step in 1 until steps) {
                val t = step.toFloat() / steps.toFloat()
                val mt = 1f - t
                val lx: Float
                val ly: Float
                if (isCurve) {
                    lx = (mt * mt * mt * p0.x + 3f * mt * mt * t * p0.ctrlOutX + 3f * mt * t * t * p3.ctrlInX + t * t * t * p3.x) * w
                    ly = (mt * mt * mt * p0.y + 3f * mt * mt * t * p0.ctrlOutY + 3f * mt * t * t * p3.ctrlInY + t * t * t * p3.y) * h
                } else {
                    lx = (p0.x + (p3.x - p0.x) * t) * w
                    ly = (p0.y + (p3.y - p0.y) * t) * h
                }
                val spPt = ThreeDProjectionMath.projectLocalToPlane(matVals, lx, ly) ?: continue
                val d = kotlin.math.hypot(spPt.first - planeX, spPt.second - planeY)
                if (d < bestDist) {
                    bestDist = d
                    best = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.SegmentHitResult(spIdx, sIdx, t, d)
                }
            }
        }
    }
    return best
}

