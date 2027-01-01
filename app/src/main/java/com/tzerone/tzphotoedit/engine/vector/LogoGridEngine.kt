package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Adobe Illustrator "Scripts -> Logo Grid Lines" geometric construction grid generator.
 * Analyzes selected vector shapes / bezier layers and generates:
 * - Deduplicated horizontal & vertical construction lines through key anchor/edge coordinates
 * - Extended diagonal / angled construction lines aligned to straight logo edges
 * - Crisp anchor point ring markers
 * - Fitted circumcircle construction circles along curved logo segments
 * - Optional center symmetry axes
 *
 * Outputs either a fast live preview Bitmap or a grouped editable vector `LayerGroup` ("Logo Grid").
 */
object LogoGridEngine {

    data class GridOptions(
        val showOrthogonal: Boolean = true,
        val showDiagonals: Boolean = true,
        val showAnchors: Boolean = true,
        val showCurves: Boolean = true,
        val showCenterAxes: Boolean = false,
        val strokeColor: Int = Color.parseColor("#64748B"),
        val strokeWidth: Float = 1.6f,
        val extendMargin: Float = 90f,
        val angleTolDeg: Float = 4f
    )

    data class LineSeg(val x1: Float, val y1: Float, val x2: Float, val y2: Float)
    data class CircleSpec(val cx: Float, val cy: Float, val r: Float)

    data class ConstructionGrid(
        val bounds: RectF,
        val orthoLines: List<LineSeg>,
        val diagonalLines: List<LineSeg>,
        val axisLines: List<LineSeg>,
        val anchors: List<PointF>,
        val curveCircles: List<CircleSpec>,
        val sourcePaths: List<Path>
    )

    fun extractWorldPath(context: Context, layer: CanvasLayer): Path? {
        return if (VectorBooleanEngine.isBooleanSupported(layer)) {
            runCatching { VectorBooleanEngine.extractWorldVectorPath(context, layer) }.getOrNull()
        } else {
            null
        }
    }

    fun generateGrid(
        context: Context,
        layers: List<CanvasLayer>,
        options: GridOptions
    ): ConstructionGrid? {
        val paths = ArrayList<Path>()
        val totalBounds = RectF()
        var hasBounds = false

        for (layer in layers) {
            val p = extractWorldPath(context, layer) ?: continue
            val b = RectF()
            p.computeBounds(b, true)
            if (b.width() < 2f && b.height() < 2f) continue
            paths.add(p)
            if (!hasBounds) {
                totalBounds.set(b)
                hasBounds = true
            } else {
                totalBounds.union(b)
            }
        }
        if (!hasBounds || paths.isEmpty()) return null

        val margin = options.extendMargin.coerceIn(10f, 320f)
        val extLeft = totalBounds.left - margin
        val extRight = totalBounds.right + margin
        val extTop = totalBounds.top - margin
        val extBottom = totalBounds.bottom + margin
        val diagLen = hypot(totalBounds.width() + margin * 2f, totalBounds.height() + margin * 2f) * 0.65f

        val hCoords = ArrayList<Float>()
        val vCoords = ArrayList<Float>()
        val rawAnchors = ArrayList<PointF>()
        val diagCandidates = ArrayList<LineSeg>()
        val circleCandidates = ArrayList<CircleSpec>()

        val dedupeTol = max(3.5f, min(totalBounds.width(), totalBounds.height()) * 0.014f)

        fun addUnique(list: MutableList<Float>, v: Float, tol: Float = dedupeTol) {
            for (ex in list) {
                if (abs(ex - v) <= tol) return
            }
            list.add(v)
        }

        fun addAnchorUnique(x: Float, y: Float) {
            for (ex in rawAnchors) {
                if (hypot(ex.x - x, ex.y - y) <= dedupeTol) return
            }
            rawAnchors.add(PointF(x, y))
        }

        val contours = ArrayList<List<PointF>>()
        for (p in paths) {
            val flat = VectorBooleanEngine.flattenPathContours(p, flatStepPx = 10f)
            for (c in flat) {
                if (c.size >= 3) {
                    val pts = ArrayList<PointF>(c.size)
                    for (pt in c) pts.add(PointF(pt.x.toFloat(), pt.y.toFloat()))
                    contours.add(pts)
                }
            }
        }

        // Always include outer bounds tangents
        addUnique(vCoords, totalBounds.left)
        addUnique(vCoords, totalBounds.right)
        addUnique(hCoords, totalBounds.top)
        addUnique(hCoords, totalBounds.bottom)

        val minSegLen = max(14f, min(totalBounds.width(), totalBounds.height()) * 0.06f)
        val angleTol = options.angleTolDeg.coerceIn(1f, 20f)
        val maxCircleR = max(totalBounds.width(), totalBounds.height()) * 1.15f
        val minCircleR = max(10f, min(totalBounds.width(), totalBounds.height()) * 0.045f)

        for (contour in contours) {
            val n = contour.size
            for (i in 0 until n) {
                val pPrev = contour[(i - 1 + n) % n]
                val pCur = contour[i]
                val pNext = contour[(i + 1) % n]

                val dx1 = pCur.x - pPrev.x
                val dy1 = pCur.y - pPrev.y
                val dx2 = pNext.x - pCur.x
                val dy2 = pNext.y - pCur.y
                val l1 = hypot(dx1, dy1)
                val l2 = hypot(dx2, dy2)

                // Detect corners/anchors where direction changes significantly
                if (l1 > 1f && l2 > 1f) {
                    val a1 = Math.toDegrees(atan2(dy1.toDouble(), dx1.toDouble())).toFloat()
                    val a2 = Math.toDegrees(atan2(dy2.toDouble(), dx2.toDouble())).toFloat()
                    var diff = abs(a2 - a1)
                    if (diff > 180f) diff = 360f - diff
                    if (diff >= 18f) {
                        addAnchorUnique(pCur.x, pCur.y)
                        addUnique(vCoords, pCur.x)
                        addUnique(hCoords, pCur.y)
                    } else if (diff in 3.5f..17.9f && options.showCurves && i % 2 == 0) {
                        // Fit a circumcircle through 3 evenly spaced curve points
                        val pA = contour[(i - 3 + n) % n]
                        val pC = contour[(i + 3) % n]
                        val circle = fitCircumcircle(pA, pCur, pC)
                        if (circle != null && circle.r in minCircleR..maxCircleR) {
                            val dup = circleCandidates.any {
                                hypot(it.cx - circle.cx, it.cy - circle.cy) < dedupeTol * 2.5f &&
                                    abs(it.r - circle.r) < dedupeTol * 2.5f
                            }
                            if (!dup && circleCandidates.size < 16) {
                                circleCandidates.add(circle)
                            }
                        }
                    }
                }

                // Detect straight horizontal/vertical/diagonal edge segments
                val segLen = l2
                if (segLen >= minSegLen) {
                    val deg = ((Math.toDegrees(atan2(dy2.toDouble(), dx2.toDouble())).toFloat()) % 180f + 180f) % 180f
                    val isHoriz = deg < angleTol || deg > 180f - angleTol
                    val isVert = abs(deg - 90f) < angleTol
                    if (isHoriz) {
                        addUnique(hCoords, (pCur.y + pNext.y) * 0.5f)
                    } else if (isVert) {
                        addUnique(vCoords, (pCur.x + pNext.x) * 0.5f)
                    } else if (options.showDiagonals && diagCandidates.size < 20) {
                        val ux = dx2 / segLen
                        val uy = dy2 / segLen
                        val mx = (pCur.x + pNext.x) * 0.5f
                        val my = (pCur.y + pNext.y) * 0.5f
                        val candidate = LineSeg(
                            mx - ux * diagLen,
                            my - uy * diagLen,
                            mx + ux * diagLen,
                            my + uy * diagLen
                        )
                        val similar = diagCandidates.any { existing ->
                            val exDx = existing.x2 - existing.x1
                            val exDy = existing.y2 - existing.y1
                            val exLen = hypot(exDx, exDy).coerceAtLeast(1f)
                            val dot = abs((exDx / exLen) * ux + (exDy / exLen) * uy)
                            if (dot < 0.996f) return@any false
                            val dist = abs(uy * (existing.x1 - mx) - ux * (existing.y1 - my))
                            dist < dedupeTol * 1.6f
                        }
                        if (!similar) diagCandidates.add(candidate)
                    }
                }
            }
        }

        val orthoLines = ArrayList<LineSeg>()
        if (options.showOrthogonal) {
            // Limit clutter while preserving key geometry
            for (y in hCoords.sorted().take(28)) {
                orthoLines.add(LineSeg(extLeft, y, extRight, y))
            }
            for (x in vCoords.sorted().take(28)) {
                orthoLines.add(LineSeg(x, extTop, x, extBottom))
            }
        }

        val axisLines = if (options.showCenterAxes) {
            listOf(
                LineSeg(extLeft, totalBounds.centerY(), extRight, totalBounds.centerY()),
                LineSeg(totalBounds.centerX(), extTop, totalBounds.centerX(), extBottom)
            )
        } else {
            emptyList()
        }

        return ConstructionGrid(
            bounds = totalBounds,
            orthoLines = orthoLines,
            diagonalLines = if (options.showDiagonals) diagCandidates else emptyList(),
            axisLines = axisLines,
            anchors = if (options.showAnchors) rawAnchors.take(48) else emptyList(),
            curveCircles = if (options.showCurves) circleCandidates else emptyList(),
            sourcePaths = paths
        )
    }

    private fun fitCircumcircle(a: PointF, b: PointF, c: PointF): CircleSpec? {
        val d = 2f * (a.x * (b.y - c.y) + b.x * (c.y - a.y) + c.x * (a.y - b.y))
        if (abs(d) < 1e-2f) return null
        val a2 = a.x * a.x + a.y * a.y
        val b2 = b.x * b.x + b.y * b.y
        val c2 = c.x * c.x + c.y * c.y
        val ux = (a2 * (b.y - c.y) + b2 * (c.y - a.y) + c2 * (a.y - b.y)) / d
        val uy = (a2 * (c.x - b.x) + b2 * (a.x - c.x) + c2 * (b.x - a.x)) / d
        val r = hypot(ux - a.x, uy - a.y)
        if (!r.isFinite() || r <= 0f) return null
        return CircleSpec(ux, uy, r)
    }

    fun renderPreviewBitmap(
        grid: ConstructionGrid,
        widthPx: Int,
        heightPx: Int,
        options: GridOptions,
        isDark: Boolean
    ): Bitmap {
        val w = max(96, widthPx)
        val h = max(64, heightPx)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val margin = options.extendMargin.coerceIn(10f, 320f)
        val worldW = (grid.bounds.width() + margin * 2f).coerceAtLeast(10f)
        val worldH = (grid.bounds.height() + margin * 2f).coerceAtLeast(10f)
        val scale = min((w - 18f) / worldW, (h - 18f) / worldH)

        canvas.save()
        canvas.translate(w * 0.5f, h * 0.5f)
        canvas.scale(scale, scale)
        canvas.translate(-grid.bounds.centerX(), -grid.bounds.centerY())

        // Draw faint logo silhouette underneath
        val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) Color.argb(120, 226, 232, 240) else Color.argb(115, 100, 116, 139)
        }
        for (p in grid.sourcePaths) {
            canvas.drawPath(p, logoPaint)
        }

        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = options.strokeColor
            strokeWidth = max(1f / scale, options.strokeWidth * 0.85f)
        }
        for (seg in grid.orthoLines) canvas.drawLine(seg.x1, seg.y1, seg.x2, seg.y2, linePaint)
        for (seg in grid.diagonalLines) canvas.drawLine(seg.x1, seg.y1, seg.x2, seg.y2, linePaint)

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = Color.parseColor("#06B6D4")
            strokeWidth = max(1.2f / scale, options.strokeWidth * 1.1f)
        }
        for (seg in grid.axisLines) canvas.drawLine(seg.x1, seg.y1, seg.x2, seg.y2, axisPaint)

        for (c in grid.curveCircles) {
            canvas.drawCircle(c.cx, c.cy, c.r, linePaint)
        }

        val anchorFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) Color.parseColor("#0F172A") else Color.WHITE
        }
        val anchorRadius = max(3f / scale, options.strokeWidth * 2.1f)
        for (pt in grid.anchors) {
            canvas.drawCircle(pt.x, pt.y, anchorRadius, anchorFill)
            canvas.drawCircle(pt.x, pt.y, anchorRadius, linePaint)
        }

        canvas.restore()
        return bmp
    }

    /**
     * Adds the generated construction grid to the project as an editable grouped `LayerGroup` ("Logo Grid")
     * using crisp vector `ShapeLayer` lines, curve circles, and anchor rings.
     */
    fun applyGridToProject(
        project: ProjectState,
        grid: ConstructionGrid,
        options: GridOptions
    ): Pair<ProjectState, String> {
        val stamp = System.currentTimeMillis()
        val seq = MediaImportHelper.nextSequenceId()
        val groupId = "fld_logogrid_${stamp}_$seq"
        val layers = ArrayList<ShapeLayer>()
        val strokeW = options.strokeWidth.coerceIn(0.6f, 12f)
        val lineStroke = StrokeConfig(
            enabled = true,
            color = options.strokeColor,
            width = strokeW,
            fillType = FillType.COLOR
        )
        val axisStroke = StrokeConfig(
            enabled = true,
            color = Color.parseColor("#06B6D4"),
            width = strokeW * 1.15f,
            fillType = FillType.COLOR
        )

        var idx = 0
        fun addLine(seg: LineSeg, prefix: String, stroke: StrokeConfig) {
            val len = hypot(seg.x2 - seg.x1, seg.y2 - seg.y1)
            if (len < 2f) return
            val deg = Math.toDegrees(atan2((seg.y2 - seg.y1).toDouble(), (seg.x2 - seg.x1).toDouble())).toFloat()
            layers.add(
                ShapeLayer(
                    id = "lg_${prefix}_${stamp}_${seq}_${idx++}",
                    name = "Grid Line ${idx}",
                    groupId = groupId,
                    x = (seg.x1 + seg.x2) * 0.5f,
                    y = (seg.y1 + seg.y2) * 0.5f,
                    width = len,
                    height = max(1f, strokeW),
                    rotation = deg,
                    shapeLabel = BoundedShapeLabel.LINE,
                    fillType = FillType.COLOR,
                    colorEnabled = false,
                    fillOpacity = 0,
                    stroke = stroke
                )
            )
        }

        for (seg in grid.orthoLines) addLine(seg, "o", lineStroke)
        for (seg in grid.diagonalLines) addLine(seg, "d", lineStroke)
        for (seg in grid.axisLines) addLine(seg, "a", axisStroke)

        for (c in grid.curveCircles) {
            val d = c.r * 2f
            if (d < 4f) continue
            layers.add(
                ShapeLayer(
                    id = "lg_cir_${stamp}_${seq}_${idx++}",
                    name = "Curve Circle ${idx}",
                    groupId = groupId,
                    x = c.cx,
                    y = c.cy,
                    width = d,
                    height = d,
                    shapeLabel = BoundedShapeLabel.OVAL,
                    fillType = FillType.COLOR,
                    colorEnabled = false,
                    fillOpacity = 0,
                    stroke = lineStroke
                )
            )
        }

        val anchorD = max(8f, strokeW * 5.2f)
        for (pt in grid.anchors) {
            layers.add(
                ShapeLayer(
                    id = "lg_anc_${stamp}_${seq}_${idx++}",
                    name = "Anchor ${idx}",
                    groupId = groupId,
                    x = pt.x,
                    y = pt.y,
                    width = anchorD,
                    height = anchorD,
                    shapeLabel = BoundedShapeLabel.OVAL,
                    fillType = FillType.COLOR,
                    colorEnabled = true,
                    color = Color.WHITE,
                    fillOpacity = 100,
                    stroke = lineStroke
                )
            )
        }

        val nextGroups = project.layerGroups + LayerGroup(
            id = groupId,
            name = "Logo Grid",
            expanded = false,
            hidden = false,
            locked = false,
            kind = LayerContainerKind.GROUP
        )
        return project.copy(
            layers = project.layers + layers,
            layerGroups = nextGroups
        ) to groupId
    }
}
