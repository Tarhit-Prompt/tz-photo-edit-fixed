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

internal fun CanvasStageView.handleShapeNodeTouchImpl(event: MotionEvent, sel: ShapeLayer, px: Float, py: Float) {
    val (spx, spy) = if (event.actionMasked == MotionEvent.ACTION_MOVE) maybeSnapProjectPoint(px, py) else (px to py)
    val safeW = (if (sel.width.isFinite()) sel.width else 1f).coerceAtLeast(1f)
    val safeH = (if (sel.height.isFinite()) sel.height else 1f).coerceAtLeast(1f)
    val safeX = if (sel.x.isFinite()) sel.x else 0f
    val safeY = if (sel.y.isFinite()) sel.y else 0f
    val safeRot = if (sel.rotation.isFinite()) sel.rotation else 0f

    // 2D-unrotated stage-plane local coordinates relative to layer center
    val dx0 = spx - safeX
    val dy0 = spy - safeY
    val rad = -safeRot * Math.PI / 180.0
    val cosR = kotlin.math.cos(rad).toFloat()
    val sinR = kotlin.math.sin(rad).toFloat()
    val planeX = dx0 * cosR - dy0 * sinR
    val planeY = dx0 * sinR + dy0 * cosR
    if (!planeX.isFinite() || !planeY.isFinite()) return

    val matVals3D = shape3DMatrixValues(sel)
    val sx: Float
    val sy: Float
    if (matVals3D != null) {
        val inv3D = ThreeDProjectionMath.invert3x3(matVals3D)
        val unproj = if (inv3D != null) ThreeDProjectionMath.unprojectPlaneToLocal(inv3D, planeX, planeY) else null
        if (unproj != null) {
            sx = (unproj.first / safeW).coerceIn(-4f, 4f)
            sy = (unproj.second / safeH).coerceIn(-4f, 4f)
        } else {
            // Near edge-on tilt: ignore move spikes rather than corrupting geometry
            if (event.actionMasked == MotionEvent.ACTION_MOVE) return
            sx = (planeX / safeW).coerceIn(-4f, 4f)
            sy = (planeY / safeH).coerceIn(-4f, 4f)
        }
    } else {
        sx = (planeX / safeW).coerceIn(-4f, 4f)
        sy = (planeY / safeH).coerceIn(-4f, 4f)
    }
    if (!sx.isFinite() || !sy.isFinite()) return

    val uiInvScale = 1f / (baseScale * zoom).coerceAtLeast(0.05f)
    val hitThresh = max(42f * uiInvScale, 34f)
    val lcTouchR = max(
        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.LIVE_CORNER_HIT_RADIUS_PX * uiInvScale,
        34f
    )
    val subpaths = try {
        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.extractSubpaths(sel)
    } catch (_: Throwable) {
        return
    }
    if (subpaths.isEmpty()) return
    val fillEvenOdd = sel.customVectorPath?.fillEvenOdd ?: false

    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            RenderCacheManager.setInteractiveDrag(true)
            bezierSnapshotSent = false
            bezierTouchDownViewX = event.x
            bezierTouchDownViewY = event.y
            if (bezierActionMode == 2) {
                activeBezierPart = 3
                bezierMoveStartProjX = spx
                bezierMoveStartProjY = spy
                bezierMoveOrigX = safeX
                bezierMoveOrigY = safeY
                return
            }
            curvatureDragMoved = false
            // Evaluate both main anchor/handle hit AND Live Corner widget hit, then pick whichever
            // target center is actually closer to the touch. Both have generous invisible padding
            // and are separated cleanly by LIVE_CORNER_MIN_OFFSET_PX so neither steals the other.
            val hit = try {
                if (matVals3D != null) {
                    hitTestShapeNodeProjected3D(sel, matVals3D, subpaths, planeX, planeY, hitThresh)
                } else {
                    com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.hitTestNodeOrHandle(
                        safeW, safeH, subpaths, sx, sy, hitThresh
                    )
                }
            } catch (_: Throwable) {
                null
            }
            val hitDist = if (hit != null) {
                val n = subpaths.getOrNull(hit.subpathIdx)?.nodes?.getOrNull(hit.nodeIdx)
                if (n != null) {
                    val tx = when (hit.part) {
                        1 -> n.ctrlInX * safeW
                        2 -> n.ctrlOutX * safeW
                        else -> n.x * safeW
                    }
                    val ty = when (hit.part) {
                        1 -> n.ctrlInY * safeH
                        2 -> n.ctrlOutY * safeH
                        else -> n.y * safeH
                    }
                    if (matVals3D != null) {
                        val p3 = ThreeDProjectionMath.projectLocalToPlane(matVals3D, tx, ty)
                        if (p3 != null) kotlin.math.hypot(p3.first - planeX, p3.second - planeY) else Float.MAX_VALUE
                    } else {
                        kotlin.math.hypot(tx - sx * safeW, ty - sy * safeH)
                    }
                } else Float.MAX_VALUE
            } else Float.MAX_VALUE

            val allLc = if (bezierActionMode == 3) emptyList() else com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.computeAllLiveCornerWidgets(
                shape = sel,
                minOffsetPx = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.LIVE_CORNER_MIN_OFFSET_PX * uiInvScale
            )
            var lcHit: com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.ParametricCornerWidget? = null
            var lcDist = Float.MAX_VALUE
            for (cw in allLc) {
                val d = if (matVals3D != null) {
                    val p3 = ThreeDProjectionMath.projectLocalToPlane(matVals3D, cw.handleX, cw.handleY)
                    if (p3 != null) kotlin.math.hypot(p3.first - planeX, p3.second - planeY) else Float.MAX_VALUE
                } else {
                    kotlin.math.hypot(sx * safeW - cw.handleX, sy * safeH - cw.handleY)
                }
                if (d <= lcTouchR && d < lcDist) {
                    lcDist = d
                    lcHit = cw
                }
            }

            if (lcHit != null && lcDist < hitDist) {
                val effRadii = com.tzerone.tzphotoedit.engine.ShapeCornerRadiusEngine.resolveEffectiveRadii(sel)
                val startProj = (sx * safeW - lcHit.anchorX) * lcHit.bisectorX + (sy * safeH - lcHit.anchorY) * lcHit.bisectorY
                activeBezierPart = 4
                liveCornerDragCornerIdx = lcHit.cornerIdx
                liveCornerDragStartRadii = effRadii.copyOf()
                liveCornerDragStartProj = startProj
                liveCornerDragStartRadius = lcHit.currentRadiusPx
                liveCornerBaseSps = subpaths
                liveCornerSpIdx = lcHit.subpathIdx
                liveCornerNodeIdx = lcHit.nodeIdx
                liveCornerBisectorX = lcHit.bisectorX
                liveCornerBisectorY = lcHit.bisectorY
                liveCornerAnchorX = lcHit.anchorX
                liveCornerAnchorY = lcHit.anchorY
                liveCornerMaxPull = lcHit.maxRadiusPx
                liveCornerDragMaxPx = lcHit.maxRadiusPx
                liveCornerDragRadiusPx = lcHit.currentRadiusPx
                liveCornerDragAtMax = lcHit.currentRadiusPx >= lcHit.maxRadiusPx - 0.5f
                liveCornerDragTipX = sx * safeW
                liveCornerDragTipY = sy * safeH
                liveCornerWidgetMoved = false
                liveCornerActiveDrag = false
                invalidate()
                return
            }
            if (hit != null) {
                activeShapeSubpathIdx = hit.subpathIdx
                activeVertexIndex = hit.nodeIdx
                activeBezierPart = hit.part
                onShapeNodeSelectionChanged?.invoke(hit.subpathIdx, hit.nodeIdx)
                invalidate()
                return
            }
            if (bezierActionMode == 0 || bezierActionMode == 3) {
                val segHit = try {
                    if (matVals3D != null) {
                        hitTestShapeSegmentProjected3D(sel, matVals3D, subpaths, planeX, planeY, hitThresh)
                    } else {
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.hitTestClosestSegment(
                            safeW, safeH, subpaths, sx, sy, hitThresh
                        )
                    }
                } catch (_: Throwable) {
                    null
                }
                if (segHit != null) {
                    try {
                        onBeforeTransform?.invoke()
                        bezierSnapshotSent = true
                        val (nextSps, insertedIdx) = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.insertNodeOnSegment(
                            subpaths, segHit.subpathIdx, segHit.segmentStartNodeIdx, segHit.t
                        )
                        if (insertedIdx >= 0) {
                            val finalSps = if (bezierActionMode == 3) {
                                // Curvature mode: newly added point defaults to smooth Catmull-Rom curve
                                com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.toggleCurvatureNodeSmooth(
                                    nextSps, segHit.subpathIdx, insertedIdx, safeW, safeH
                                )
                            } else nextSps
                            activeShapeSubpathIdx = segHit.subpathIdx
                            activeVertexIndex = insertedIdx
                            activeBezierPart = 0
                            val cvp = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.subpathsToSerializedPath(finalSps, fillEvenOdd)
                            onLayerTransform?.invoke(
                                sel.copy(
                                    shapeLabel = com.tzerone.tzphotoedit.model.BoundedShapeLabel.CUSTOM_PATH,
                                    customVectorPath = cvp
                                )
                            )
                            onShapeNodeSelectionChanged?.invoke(segHit.subpathIdx, insertedIdx)
                        }
                    } catch (_: Throwable) {
                        activeBezierPart = 0
                    }
                } else if (subpaths.isNotEmpty()) {
                    val targetSpIdx = activeShapeSubpathIdx.coerceIn(0, subpaths.lastIndex)
                    val targetSp = subpaths[targetSpIdx]
                    if (!targetSp.closed) {
                        try {
                            onBeforeTransform?.invoke()
                            bezierSnapshotSent = true
                            val (nextSps, addedIdx) = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.appendNodeToOpenSubpath(
                                subpaths, targetSpIdx, sx, sy, bezierStraightLineMode
                            )
                            if (addedIdx >= 0) {
                                activeShapeSubpathIdx = targetSpIdx
                                activeVertexIndex = addedIdx
                                activeBezierPart = 0
                                val cvp = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.subpathsToSerializedPath(nextSps, fillEvenOdd)
                                onLayerTransform?.invoke(
                                    sel.copy(
                                        shapeLabel = com.tzerone.tzphotoedit.model.BoundedShapeLabel.CUSTOM_PATH,
                                        customVectorPath = cvp
                                    )
                                )
                                onShapeNodeSelectionChanged?.invoke(targetSpIdx, addedIdx)
                            }
                        } catch (_: Throwable) {
                            activeBezierPart = 0
                        }
                    } else {
                        activeVertexIndex = -1
                        activeBezierPart = 0
                        liveCornerAllMode = true
                        liveCornerSelectedIdx = -1
                        onLiveCornerModeChanged?.invoke(true, -1, liveCornerDragRadiusPx)
                        onShapeNodeSelectionChanged?.invoke(activeShapeSubpathIdx, -1)
                        invalidate()
                    }
                }
            } else {
                activeVertexIndex = -1
                activeBezierPart = 0
                liveCornerAllMode = true
                liveCornerSelectedIdx = -1
                onLiveCornerModeChanged?.invoke(true, -1, liveCornerDragRadiusPx)
                onShapeNodeSelectionChanged?.invoke(activeShapeSubpathIdx, -1)
                invalidate()
            }
        }
        MotionEvent.ACTION_MOVE -> {
            val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            val moveDist = kotlin.math.hypot(event.x - bezierTouchDownViewX, event.y - bezierTouchDownViewY)
            if (!bezierSnapshotSent && moveDist < touchSlop) {
                return
            }
            if (activeBezierPart == 3 && bezierActionMode == 2) {
                if (!bezierSnapshotSent) {
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                }
                val nx = bezierMoveOrigX + (spx - bezierMoveStartProjX)
                val ny = bezierMoveOrigY + (spy - bezierMoveStartProjY)
                if (nx.isFinite() && ny.isFinite()) {
                    onLayerTransform?.invoke(sel.copy(x = nx, y = ny))
                }
                return
            }
            if (activeBezierPart == 4) {
                val firstDragFrame = !bezierSnapshotSent
                if (firstDragFrame) {
                    RenderCacheManager.setInteractiveDrag(true)
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                }
                liveCornerWidgetMoved = true
                liveCornerActiveDrag = true
                val maxR = liveCornerDragMaxPx.coerceAtLeast(1f)
                val dxPx = sx * safeW - liveCornerAnchorX
                val dyPx = sy * safeH - liveCornerAnchorY
                val proj = dxPx * liveCornerBisectorX + dyPx * liveCornerBisectorY
                val rawR = (liveCornerDragStartRadius + (proj - liveCornerDragStartProj)).coerceIn(0f, maxR)
                val snappedR = if (rawR < 1.5f) 0f else if (rawR > maxR - 1.5f) maxR else rawR
                val prevR = liveCornerDragRadiusPx
                val prevPct = ((prevR / maxR) * 100f).toInt().coerceIn(0, 100)
                val uniformPct = ((snappedR / maxR) * 100f).toInt().coerceIn(0, 100)
                liveCornerDragTipX = sx * safeW
                liveCornerDragTipY = sy * safeH

                if (!firstDragFrame && kotlin.math.abs(snappedR - prevR) < 0.15f) {
                    invalidate()
                    return
                }
                liveCornerDragRadiusPx = snappedR
                liveCornerDragAtMax = snappedR >= maxR - 0.5f
                liveCornerDragFraction = (snappedR / maxR).coerceIn(0f, 1f)

                // In single-corner mode, ALWAYS isolate edits to the dragged corner so other rounded corners stay intact.
                val roundSingle = !liveCornerAllMode
                if (roundSingle && liveCornerSelectedIdx != liveCornerDragCornerIdx) {
                    liveCornerSelectedIdx = liveCornerDragCornerIdx
                }
                val nextRadii = if (roundSingle) {
                    liveCornerDragStartRadii.copyOf().also { arr ->
                        arr[liveCornerDragCornerIdx.coerceIn(0, 3)] = snappedR
                    }
                } else {
                    floatArrayOf(snappedR, snappedR, snappedR, snappedR)
                }
                onLayerTransform?.invoke(
                    sel.copy(
                        cornerRadii = nextRadii.toList(),
                        cornerRadius = if (roundSingle) sel.cornerRadius else uniformPct,
                        cornerLocked = !roundSingle
                    )
                )
                // Only push slider updates when the integer percentage changes — never rebuild tool pills during drag!
                if (firstDragFrame || uniformPct != prevPct) {
                    onLiveCornerRadiusChanged?.invoke(uniformPct)
                }
                invalidate()
                return
            }
            if (activeShapeSubpathIdx in subpaths.indices && activeVertexIndex in subpaths[activeShapeSubpathIdx].nodes.indices) {
                if (!bezierSnapshotSent) {
                    onBeforeTransform?.invoke()
                    bezierSnapshotSent = true
                }
                try {
                    val safeSpIdx = activeShapeSubpathIdx.coerceIn(0, subpaths.lastIndex)
                    val safeNodes = subpaths[safeSpIdx].nodes
                    if (activeVertexIndex !in safeNodes.indices) return
                    curvatureDragMoved = true
                    val nextSps = if (bezierActionMode == 3 && activeBezierPart == 0) {
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.moveCurvatureNode(
                            subpaths = subpaths,
                            subpathIdx = safeSpIdx,
                            nodeIdx = activeVertexIndex,
                            newNormX = sx,
                            newNormY = sy,
                            aspectW = safeW,
                            aspectH = safeH
                        )
                    } else {
                        com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.moveNodeOrHandle(
                            subpaths = subpaths,
                            subpathIdx = safeSpIdx,
                            nodeIdx = activeVertexIndex,
                            part = activeBezierPart,
                            newNormX = sx,
                            newNormY = sy,
                            symmetricHandles = bezierSymmetricHandles
                        )
                    }
                    val cvp = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.subpathsToSerializedPath(nextSps, fillEvenOdd)
                    onLayerTransform?.invoke(
                        sel.copy(
                            shapeLabel = com.tzerone.tzphotoedit.model.BoundedShapeLabel.CUSTOM_PATH,
                            customVectorPath = cvp
                        )
                    )
                } catch (_: Throwable) {
                    activeBezierPart = 0
                }
            }
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            RenderCacheManager.setInteractiveDrag(false)
            onActiveSnapGuidesChanged?.invoke(null, null)
            if (activeBezierPart == 4 && !liveCornerWidgetMoved) {
                val tappedIdx = liveCornerDragCornerIdx.coerceIn(0, 3)
                // Single tap or double tap cleanly selects just this individual corner point
                // without jumping radius to 0/max or unexpectedly switching tools/modes.
                // Use the "All Corners" toolbar button (or tap empty space) to return to All Corners mode.
                liveCornerAllMode = false
                liveCornerSelectedIdx = tappedIdx
                val curLayer = project.layers.firstOrNull { it.id == sel.id } as? ShapeLayer ?: sel
                val curRadii = com.tzerone.tzphotoedit.engine.ShapeCornerRadiusEngine.resolveEffectiveRadii(curLayer)
                val showR = curRadii[tappedIdx]
                onLiveCornerModeChanged?.invoke(false, tappedIdx, showR)
            }
            liveCornerActiveDrag = false
            liveCornerWidgetMoved = false
            if (bezierActionMode == 3 && activeBezierPart == 0 && activeVertexIndex >= 0 &&
                !curvatureDragMoved && event.actionMasked == MotionEvent.ACTION_UP
            ) {
                val nowMs = android.os.SystemClock.uptimeMillis()
                val sameNode = (activeShapeSubpathIdx == curvatureLastTapSubpathIdx &&
                    activeVertexIndex == curvatureLastTapNodeIdx &&
                    (nowMs - curvatureLastTapTimeMs) < 360L)
                curvatureLastTapTimeMs = nowMs
                curvatureLastTapSubpathIdx = activeShapeSubpathIdx
                curvatureLastTapNodeIdx = activeVertexIndex
                if (sameNode) {
                    try {
                        val curLayer = project.layers.firstOrNull { it.id == sel.id } as? ShapeLayer ?: sel
                        val curSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.extractSubpaths(curLayer)
                        if (activeShapeSubpathIdx in curSps.indices &&
                            activeVertexIndex in curSps[activeShapeSubpathIdx].nodes.indices
                        ) {
                            onBeforeTransform?.invoke()
                            val toggled = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.toggleCurvatureNodeSmooth(
                                curSps, activeShapeSubpathIdx, activeVertexIndex, safeW, safeH
                            )
                            val bounded = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                                curLayer, toggled, curLayer.customVectorPath?.fillEvenOdd ?: fillEvenOdd
                            )
                            onLayerTransform?.invoke(bounded)
                            onTransformEnd?.invoke()
                            onShapeNodeSelectionChanged?.invoke(activeShapeSubpathIdx, activeVertexIndex)
                        }
                    } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in StageOverlayToolTouch.kt", t)
}
                    // Reset double-tap tracker so a 3rd tap doesn't re-toggle immediately
                    curvatureLastTapTimeMs = 0L
                }
            }
            curvatureDragMoved = false
            if (bezierSnapshotSent) {
                if (activeBezierPart != 3 && activeBezierPart != 4 && subpaths.isNotEmpty()) {
                    try {
                        val curLayer = project.layers.firstOrNull { it.id == sel.id } as? ShapeLayer ?: sel
                        val curSps = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.extractSubpaths(curLayer)
                        if (curSps.isNotEmpty()) {
                            val bounded = com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.applySubpathsAndRecomputeBounds(
                                curLayer, curSps, curLayer.customVectorPath?.fillEvenOdd ?: fillEvenOdd
                            )
                            onLayerTransform?.invoke(bounded)
                        }
                    } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in StageOverlayToolTouch.kt", t)
}
                }
                onTransformEnd?.invoke()
            }
            activeBezierPart = 0
            bezierSnapshotSent = false
            invalidate()
        }
    }
}

internal fun CanvasStageView.handleBitmapEraserTouchImpl(event: MotionEvent, px: Float, py: Float) {
    val sel = project.layers.firstOrNull {
        it.id == selectedLayerId && LayerTransformMath.isLayerSelectableOnArtboard(it.hidden, it.locked)
    } as? ImageLayer ?: return
    val np = projectToLayerNormalized(sel, px, py)
    when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            RenderCacheManager.setInteractiveDrag(true)
            onDrawingActiveChanged?.invoke(true)
            pushVectorHistorySnapshot(project)
            currentEraserSeed = (currentEraserSeed + 1).coerceAtLeast(1)
            activeEraserPoints.clear()
            activeEraserPoints.add(np)
            eraserLastLayerPt = np
            lastEraserUpdateMs = android.os.SystemClock.uptimeMillis()
            brushPinLabel = null
            brushIndicatorPt = null
            val previewStroke = DrawingStroke(
                points = activeEraserPoints.toList(),
                color = Color.TRANSPARENT,
                width = imageEraserConfig.width,
                eraser = true,
                presetId = imageEraserConfig.presetId,
                hardness = imageEraserConfig.hardness,
                opacity = imageEraserConfig.opacity,
                flow = imageEraserConfig.flow,
                seed = currentEraserSeed
            )
            eraserStrokeAdded = true
            onLayerTransform?.invoke(sel.copy(eraserStrokes = sel.eraserStrokes + previewStroke))
            invalidate()
        }
        MotionEvent.ACTION_MOVE -> {
            val last = eraserLastLayerPt
            val distLayerPx = if (last != null) {
                hypot((np.x - last.x) * sel.width, (np.y - last.y) * sel.height)
            } else {
                999f
            }
            if (distLayerPx >= 1.2f) {
                activeEraserPoints.add(np)
                eraserLastLayerPt = np
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastEraserUpdateMs >= 16L) {
                    lastEraserUpdateMs = now
                    val previewStroke = DrawingStroke(
                        points = activeEraserPoints.toList(),
                        color = Color.TRANSPARENT,
                        width = imageEraserConfig.width,
                        eraser = true,
                        presetId = imageEraserConfig.presetId,
                        hardness = imageEraserConfig.hardness,
                        opacity = imageEraserConfig.opacity,
                        flow = imageEraserConfig.flow,
                        seed = currentEraserSeed
                    )
                    val base = if (eraserStrokeAdded && sel.eraserStrokes.isNotEmpty()) sel.eraserStrokes.dropLast(1) else sel.eraserStrokes
                    eraserStrokeAdded = true
                    onLayerTransform?.invoke(sel.copy(eraserStrokes = base + previewStroke))
                }
            }
            brushPinLabel = null
            brushIndicatorPt = null
            invalidate()
        }
        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            RenderCacheManager.setInteractiveDrag(false)
            onDrawingActiveChanged?.invoke(false)
            val hadStroke = eraserStrokeAdded || activeEraserPoints.isNotEmpty()
            if (activeEraserPoints.isNotEmpty()) {
                val last = eraserLastLayerPt
                if (last == null || hypot((np.x - last.x) * sel.width, (np.y - last.y) * sel.height) >= 0.5f) {
                    activeEraserPoints.add(np)
                }
                val finalStroke = DrawingStroke(
                    points = activeEraserPoints.toList(),
                    color = Color.TRANSPARENT,
                    width = imageEraserConfig.width,
                    eraser = true,
                    presetId = imageEraserConfig.presetId,
                    hardness = imageEraserConfig.hardness,
                    opacity = imageEraserConfig.opacity,
                    flow = imageEraserConfig.flow,
                    seed = currentEraserSeed
                )
                val base = if (eraserStrokeAdded && sel.eraserStrokes.isNotEmpty()) sel.eraserStrokes.dropLast(1) else sel.eraserStrokes
                onLayerTransform?.invoke(sel.copy(eraserStrokes = base + finalStroke))
            }
            activeEraserPoints.clear()
            eraserLastLayerPt = null
            eraserStrokeAdded = false
            brushIndicatorPt = null
            brushPinLabel = null
            if (hadStroke) {
                onTransformEnd?.invoke()
            }
            invalidate()
        }
    }
}


