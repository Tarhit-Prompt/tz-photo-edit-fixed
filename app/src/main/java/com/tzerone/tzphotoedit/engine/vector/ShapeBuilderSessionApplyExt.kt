package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.ShapeBuilderCell
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.ShapeBuilderSession
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.ShapeBuilderStrokeSegment
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.extractWorldVectorPath
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.flattenPathContours
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isBooleanSupported
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.isOpenVectorLayer
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine.serializeWorldPathToShapeLayer

import android.content.Context
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Region
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.render.ShapeAndVectorRenderer
import com.tzerone.tzphotoedit.engine.render.TextLayerRenderer
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt


internal fun VectorBooleanEngine.ShapeBuilderSession.cutWithPolylineImpl(
    rawPoints: List<Pair<Float, Float>>,
    straightLine: Boolean = cutStraightMode,
    invScale: Float = 1f
): Boolean {
    if (rawPoints.size < 2) return false
    val rawPts = rawPoints.map { PlanarShapeBuilderMath.Pt(it.first.toDouble(), it.second.toDouble()) }
    val linePts = if (straightLine || rawPts.size == 2) {
        listOf(rawPts.first(), rawPts.last())
    } else {
        smoothOpenLine(PlanarShapeBuilderMath.simplifyPolyline(rawPts, 1.1 * invScale))
    }
    if (linePts.size < 2) return false

    var lineLen = 0.0
    for (i in 0 until linePts.lastIndex) {
        lineLen += hypot(linePts[i + 1].x - linePts[i].x, linePts[i + 1].y - linePts[i].y)
    }
    if (lineLen < 4.0 * invScale) return false

    val next = ArrayList<ShapeBuilderCell>(cells.size + 4)
    var changed = false
    for (cell in cells) {
        val pieces = if (cell.deleted) emptyList() else splitCell(cell, linePts, 10.0 * invScale)
        if (pieces.size < 2) {
            next.add(cell)
        } else {
            next.addAll(pieces)
            changed = true
        }
    }
    if (!changed) return false

    pushUndo()
    cells = next
    hasEdited = true
    rebuildRegions()
    return true
}

internal fun VectorBooleanEngine.ShapeBuilderSession.splitCell(
    cell: ShapeBuilderCell,
    line: List<PlanarShapeBuilderMath.Pt>,
    snapTol: Double
): List<ShapeBuilderCell> {
    val rawRings = if (cell.rings.isNotEmpty()) cell.rings else flattenPathContours(cell.path, flatStepPx = 0.22f)
    val rings = PlanarShapeBuilderMath.cleanAndFilterRings(rawRings, minArea = 1.0, minThickness = 0.2)
    if (rings.isEmpty()) return emptyList()
    val input = listOf(
        PlanarShapeBuilderMath.ClosedInputPoly(ownerIndex = 0, color = cell.previewColor, rings = rings)
    )
    fun facesWith(lines: List<List<PlanarShapeBuilderMath.Pt>>) =
        PlanarShapeBuilderMath.extractFaces(closedPolys = input, openPolylines = lines, weldEps = 0.08)
            .filter { f ->
                val outer = PlanarShapeBuilderMath.cleanupPolygonRing(f.outer)
                !PlanarShapeBuilderMath.isSliverOrDegenerateRing(outer, minArea = 1.2, minThickness = 0.2)
            }
    val faces = facesWith(listOf(extendNearBoundaryEndpoints(line, input, snapTol)))
    if (faces.size < 2 || faces.size <= facesWith(emptyList()).size) return emptyList()

    return faces.mapNotNull { f ->
        val outer = PlanarShapeBuilderMath.cleanupPolygonRing(f.outer)
        val holes = PlanarShapeBuilderMath.cleanAndFilterRings(f.holes, minArea = 1.2, minThickness = 0.2)
        val path = ShapeBuilderCurveRestorer.buildPath(f.copy(outer = outer, holes = holes), sourceCurves)
        val b = RectF()
        path.computeBounds(b, true)
        if (b.width() < 0.8f || b.height() < 0.8f) null
        else cell.copy(id = nextCellId++, path = path, bounds = b, rings = listOf(outer) + holes)
    }
}

/** Chaikin smoothing for freehand cuts; both sides of the cut share the same points. */
internal fun VectorBooleanEngine.ShapeBuilderSession.smoothOpenLine(
    pts: List<PlanarShapeBuilderMath.Pt>
): List<PlanarShapeBuilderMath.Pt> {
    var cur = pts
    repeat(3) {
        if (cur.size < 3) return cur
        val out = ArrayList<PlanarShapeBuilderMath.Pt>(cur.size * 2)
        out.add(cur.first())
        for (i in 0 until cur.lastIndex) {
            val a = cur[i]
            val b = cur[i + 1]
            out.add(PlanarShapeBuilderMath.Pt(a.x * 0.75 + b.x * 0.25, a.y * 0.75 + b.y * 0.25))
            out.add(PlanarShapeBuilderMath.Pt(a.x * 0.25 + b.x * 0.75, a.y * 0.25 + b.y * 0.75))
        }
        out.add(cur.last())
        cur = out
    }
    return cur
}

internal fun VectorBooleanEngine.ShapeBuilderSession.extendNearBoundaryEndpoints(
    pts: List<PlanarShapeBuilderMath.Pt>,
    polys: List<PlanarShapeBuilderMath.ClosedInputPoly>,
    snapTol: Double
): List<PlanarShapeBuilderMath.Pt> {
    if (pts.size < 2) return pts
    val mutable = pts.toMutableList()
    val p0 = mutable[0]
    val p1 = mutable[1]
    val dx0 = p0.x - p1.x
    val dy0 = p0.y - p1.y
    val len0 = hypot(dx0, dy0)
    if (len0 > 1e-3 && isNearAnyEdge(p0, polys, snapTol)) {
        mutable[0] = PlanarShapeBuilderMath.Pt(p0.x + (dx0 / len0) * (snapTol + 0.5), p0.y + (dy0 / len0) * (snapTol + 0.5))
    }
    val pn = mutable[mutable.lastIndex]
    val prev = mutable[mutable.lastIndex - 1]
    val dxn = pn.x - prev.x
    val dyn = pn.y - prev.y
    val lenn = hypot(dxn, dyn)
    if (lenn > 1e-3 && isNearAnyEdge(pn, polys, snapTol)) {
        mutable[mutable.lastIndex] = PlanarShapeBuilderMath.Pt(pn.x + (dxn / lenn) * (snapTol + 0.5), pn.y + (dyn / lenn) * (snapTol + 0.5))
    }
    return mutable
}

internal fun VectorBooleanEngine.ShapeBuilderSession.isNearAnyEdge(
    pt: PlanarShapeBuilderMath.Pt,
    polys: List<PlanarShapeBuilderMath.ClosedInputPoly>,
    tol: Double
): Boolean {
    for (poly in polys) {
        for (ring in poly.rings) {
            if (ring.size < 2) continue
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val lenSq = dx * dx + dy * dy
                val d = if (lenSq <= 1e-9) hypot(pt.x - a.x, pt.y - a.y) else {
                    val t = (((pt.x - a.x) * dx + (pt.y - a.y) * dy) / lenSq).coerceIn(0.0, 1.0)
                    hypot(pt.x - (a.x + t * dx), pt.y - (a.y + t * dy))
                }
                if (d <= tol) return true
            }
        }
    }
    return false
}

internal fun VectorBooleanEngine.ShapeBuilderSession.applyToProjectImpl(project: ProjectState): Pair<ProjectState, Set<String>> {
    val activeCells = cells.filter { !it.deleted }
    val resultShapes = ArrayList<ShapeLayer>(activeCells.size)
    val stamp = System.currentTimeMillis()
    val seq = MediaImportHelper.nextSequenceId()
    activeCells.forEachIndexed { idx, cell ->
        val created = serializeWorldPathToShapeLayer(
            worldPath = cell.path,
            templateLayer = cell.templateLayer,
            id = "shp_sb_${stamp}_${seq}_$idx",
            name = if (activeCells.size == 1) "Built Shape" else "Shape Part ${idx + 1}"
        )
        if (created != null) {
            var finalShape = when {
                cell.fillNone -> created.copy(
                    fillType = FillType.NONE,
                    colorEnabled = false,
                    color = Color.TRANSPARENT,
                    fillOpacity = 100,
                    textureUri = null
                )
                cell.overrideColor != null -> created.copy(
                    fillType = FillType.COLOR,
                    colorEnabled = true,
                    color = cell.overrideColor,
                    fillOpacity = if (created.fillOpacity <= 0) 100 else created.fillOpacity,
                    textureUri = null
                )
                else -> created
            }
            if (cell.overrideStrokeEnabled != null) {
                val stEn = cell.overrideStrokeEnabled
                finalShape = finalShape.copy(
                    stroke = finalShape.stroke.copy(
                        enabled = stEn,
                        color = if (stEn) (cell.overrideStrokeColor ?: finalShape.stroke.color) else finalShape.stroke.color,
                        width = if (stEn) (cell.overrideStrokeWidth ?: if (finalShape.stroke.width > 0f) finalShape.stroke.width else AppDefaults.DEFAULT_STROKE_WIDTH_PX) else finalShape.stroke.width
                    )
                )
            }
            resultShapes.add(finalShape)
        }
    }
    val resultOutputs = ArrayList<CanvasLayer>(resultShapes.size + strokeSegments.size)
    resultOutputs.addAll(resultShapes)
    val activeStrokes = strokeSegments.filter { !it.deleted && it.points.size >= 2 }
    activeStrokes.filter { seg ->
        if (Color.alpha(seg.color) <= 0 || seg.strokeWidth <= 0f) return@filter false
        var segLen = 0.0
        for (pi in 1 until seg.points.size) {
            segLen += kotlin.math.hypot(
                seg.points[pi].x - seg.points[pi - 1].x,
                seg.points[pi].y - seg.points[pi - 1].y
            )
        }
        segLen >= 2.0
    }.forEachIndexed { sIdx, seg ->
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        for (pt in seg.points) {
            val fx = pt.x.toFloat()
            val fy = pt.y.toFloat()
            if (fx < minX) minX = fx
            if (fy < minY) minY = fy
            if (fx > maxX) maxX = fx
            if (fy > maxY) maxY = fy
        }
        val w = max(1f, maxX - minX)
        val h = max(1f, maxY - minY)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val anchors = seg.points.map { pt ->
            BezierAnchor(
                x = ((pt.x.toFloat() - cx) / w) + 0.5f,
                y = ((pt.y.toFloat() - cy) / h) + 0.5f
            )
        }
        val tmpl = seg.templateLayer
        resultOutputs.add(
            BezierLayer(
                id = "bez_sb_${stamp}_${seq}_$sIdx",
                name = if (activeStrokes.size == 1) "Trimmed Line" else "Line Part ${sIdx + 1}",
                x = cx,
                y = cy,
                width = w,
                height = h,
                opacity = tmpl.opacity,
                anchors = anchors,
                closed = false,
                fillEnabled = false,
                color = seg.color,
                stroke = StrokeConfig(
                    enabled = Color.alpha(seg.color) > 0 && seg.strokeWidth > 0f,
                    color = seg.color,
                    width = seg.strokeWidth.coerceAtLeast(0f),
                    joinStyle = when (val tl = seg.templateLayer) {
                        is ShapeLayer -> tl.stroke.joinStyle
                        is BezierLayer -> tl.stroke.joinStyle
                        is ArrowLayer -> tl.stroke.joinStyle
                        else -> 2
                    },
                    capStyle = when (val tl = seg.templateLayer) {
                        is ShapeLayer -> tl.stroke.capStyle
                        is BezierLayer -> tl.stroke.capStyle
                        is ArrowLayer -> tl.stroke.capStyle
                        else -> 0
                    }
                )
            )
        )
    }
    val newLayers = ArrayList<CanvasLayer>(project.layers.size + resultOutputs.size)
    var inserted = false
    for (i in project.layers.indices) {
        val l = project.layers[i]
        if (l.id in participatingLayerIds) {
            if (i == insertIndex && !inserted) {
                newLayers.addAll(resultOutputs)
                inserted = true
            }
        } else {
            newLayers.add(l)
        }
    }
    if (!inserted) {
        newLayers.addAll(resultOutputs)
    }
    return project.copy(layers = newLayers) to resultOutputs.map { it.id }.toCollection(LinkedHashSet())
}

internal fun createShapeBuilderSessionImpl(
        context: Context,
        project: ProjectState,
        targetLayers: List<CanvasLayer>
    ): ShapeBuilderSession? {
        val valid = targetLayers.filter { isBooleanSupported(it) }
        if (valid.isEmpty()) return null

        val closedInputs = ArrayList<PlanarShapeBuilderMath.ClosedInputPoly>(valid.size)
        val closedLayerRefs = ArrayList<Pair<CanvasLayer, Int>>(valid.size)
        val openPolylines = ArrayList<List<PlanarShapeBuilderMath.Pt>>()
        val curves = ArrayList<ShapeBuilderCurveRestorer.Curve>()
        val openMeta = ArrayList<Triple<CanvasLayer, Int, Float>>()
        val totalBounds = RectF()
        val tmpB = RectF()
        var hasAnyBounds = false

        for (layer in valid) {
            val p = extractWorldVectorPath(context, layer)
            if (p.isEmpty) continue
            curves.addAll(ShapeBuilderCurveRestorer.collect(p))
            p.computeBounds(tmpB, true)
            if (!hasAnyBounds) {
                totalBounds.set(tmpB)
                hasAnyBounds = true
            } else {
                totalBounds.union(tmpB)
            }
            val isFillNone = when (layer) {
                is ShapeLayer -> layer.effectiveFillType() == FillType.NONE || layer.fillOpacity <= 0
                is TextLayer -> layer.effectiveFillType() == FillType.NONE || layer.fillOpacity <= 0
                is BezierLayer -> !layer.fillEnabled || layer.fillType == FillType.NONE
                is ArrowLayer -> layer.fillType == FillType.NONE
                else -> false
            }
            val col = if (isFillNone) {
                Color.TRANSPARENT
            } else when (layer) {
                is ShapeLayer -> layer.effectiveFillColor()
                is TextLayer -> layer.effectiveFillColor()
                is BezierLayer -> layer.color
                is ArrowLayer -> layer.color
                else -> AppDefaults.DEFAULT_SHAPE_FILL_COLOR
            }
            val isOpenPath = isOpenVectorLayer(layer, p)
            // Keep closed shapes strictly as zero-width vector centerline contours in the planar graph.
            // Open lines (from Shaper, Shapes LINE, or open Bezier) act as slicing paths and remain
            // selectable/trimmable stroke segments without vanishing (Adobe Illustrator parity).
            if (isOpenPath) {
                val lines = flattenPathContours(p, flatStepPx = 0.25f, allowOpenTwoPoint = true)
                val stColor = when (layer) {
                    is BezierLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.color else Color.TRANSPARENT
                    is ShapeLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.color else Color.TRANSPARENT
                    is ArrowLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.color else Color.TRANSPARENT
                    else -> Color.TRANSPARENT
                }
                val stWidth = when (layer) {
                    is BezierLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.width.coerceAtLeast(0.5f) else 0f
                    is ShapeLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.width.coerceAtLeast(0.5f) else 0f
                    is ArrowLayer -> if (layer.stroke.enabled && Color.alpha(layer.stroke.color) > 0) layer.stroke.width.coerceAtLeast(0.5f) else 0f
                    else -> 0f
                }
                for (ln in lines) {
                    if (ln.size >= 2) {
                        openPolylines.add(ln)
                        openMeta.add(Triple(layer, stColor, stWidth))
                    }
                }
            } else {
                val rawRings = flattenPathContours(p, flatStepPx = 0.25f)
                val rings = PlanarShapeBuilderMath.cleanAndFilterRings(rawRings, minArea = 0.25, minThickness = 0.12)
                if (rings.isNotEmpty()) {
                    val ownerIdx = closedLayerRefs.size
                    closedLayerRefs.add(layer to col)
                    closedInputs.add(
                        PlanarShapeBuilderMath.ClosedInputPoly(
                            ownerIndex = ownerIdx,
                            color = col,
                            rings = rings,
                            useNonZeroWinding = (layer is BezierLayer) || (p.fillType == Path.FillType.WINDING),
                            isFillNone = isFillNone
                        )
                    )
                }
            }
        }

        if ((closedInputs.isEmpty() && openPolylines.isEmpty()) || !hasAnyBounds) return null

        val faces = if (closedInputs.isNotEmpty()) {
            PlanarShapeBuilderMath.extractFaces(
                closedPolys = closedInputs,
                openPolylines = openPolylines,
                weldEps = 0.06
            )
        } else emptyList()

        val allClosedRings = closedInputs.flatMap { it.rings }
        val splitOpenSegs = if (openPolylines.isNotEmpty()) {
            PlanarShapeBuilderMath.splitOpenPolylinesAtIntersections(
                openLines = openPolylines.mapIndexed { idx, pts -> idx to pts },
                closedRings = allClosedRings,
                weldEps = 0.08,
                minSegLen = 1.5
            )
        } else emptyList()

        if (faces.isEmpty() && splitOpenSegs.isEmpty()) return null

        val clip = Region(
            floor(totalBounds.left - 32f).toInt(),
            floor(totalBounds.top - 32f).toInt(),
            ceil(totalBounds.right + 32f).toInt(),
            ceil(totalBounds.bottom + 32f).toInt()
        )

        val participatingIds = valid.map { it.id }.toSet()
        val insertIdx = project.layers.indexOfLast { it.id in participatingIds }.coerceAtLeast(0)
        val session = ShapeBuilderSession(
            participatingLayerIds = participatingIds,
            insertIndex = insertIdx,
            clipRegion = clip
        )

        session.sourceCurves.addAll(curves)

        for (face in faces) {
            val outerClean = PlanarShapeBuilderMath.cleanupPolygonRing(face.outer)
            if (PlanarShapeBuilderMath.isSliverOrDegenerateRing(outerClean, minArea = 0.25, minThickness = 0.12)) {
                continue
            }
            val cleanHoles = PlanarShapeBuilderMath.cleanAndFilterRings(face.holes, minArea = 0.25, minThickness = 0.12)
            val cleanFace = face.copy(outer = outerClean, holes = cleanHoles)
            val ref = closedLayerRefs.getOrNull(face.topOwnerIndex) ?: closedLayerRefs.first()
            val cellPath = ShapeBuilderCurveRestorer.buildPath(cleanFace, session.sourceCurves)
            val cb = RectF()
            cellPath.computeBounds(cb, true)
            if (cb.width() < 1f || cb.height() < 1f) continue
            val faceRings = ArrayList<List<PlanarShapeBuilderMath.Pt>>(1 + cleanHoles.size).apply {
                add(outerClean)
                addAll(cleanHoles)
            }
            val origIsFillNone = when (val tl = ref.first) {
                is ShapeLayer -> tl.effectiveFillType() == FillType.NONE || tl.fillOpacity <= 0
                is TextLayer -> tl.effectiveFillType() == FillType.NONE || tl.fillOpacity <= 0
                is BezierLayer -> !tl.fillEnabled || tl.fillType == FillType.NONE
                is ArrowLayer -> tl.fillType == FillType.NONE
                else -> false
            }
            session.cells.add(
                ShapeBuilderCell(
                    id = session.nextCellId++,
                    path = cellPath,
                    bounds = cb,
                    previewColor = if (origIsFillNone) Color.TRANSPARENT else ref.second,
                    templateLayer = ref.first,
                    rings = faceRings,
                    fillNone = origIsFillNone
                )
            )
        }

        if (session.cells.isEmpty() && splitOpenSegs.isEmpty()) return null
        for ((ownerIdx, pts) in splitOpenSegs) {
            val meta = openMeta.getOrNull(ownerIdx) ?: continue
            session.strokeSegments.add(
                ShapeBuilderStrokeSegment(
                    id = session.nextStrokeId++,
                    points = pts,
                    color = meta.second,
                    strokeWidth = meta.third,
                    templateLayer = meta.first,
                    deleted = false
                )
            )
        }
        session.rebuildRegions()
        return session
    }
