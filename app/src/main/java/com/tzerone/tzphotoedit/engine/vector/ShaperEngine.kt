package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.PointF
import android.graphics.RectF
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.RememberedShapeStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class ShaperPoint(val x: Float, val y: Float)

/**
 * Ordered per UX spec:
 * 1. Line, 2. Square, 3. Circle, 4. Rounded Square, 5. Rectangle, 6. Rounded Rectangle,
 * 7. All remaining shapes.
 */
enum class RecognizedShaperKind(
    val displayName: String,
    val shapeLabel: BoundedShapeLabel,
    val forceSquare: Boolean = false,
    val defaultCornerRadius: Int = 0
) {
    LINE("Line", BoundedShapeLabel.LINE, forceSquare = false),
    SQUARE("Square", BoundedShapeLabel.RECT, forceSquare = true),
    CIRCLE("Circle", BoundedShapeLabel.OVAL, forceSquare = true),
    ROUNDED_SQUARE("Rounded Square", BoundedShapeLabel.RECT, forceSquare = true, defaultCornerRadius = 22),
    RECTANGLE("Rectangle", BoundedShapeLabel.RECT, forceSquare = false),
    ROUNDED_RECTANGLE("Rounded Rectangle", BoundedShapeLabel.RECT, forceSquare = false, defaultCornerRadius = 22),
    ELLIPSE("Ellipse", BoundedShapeLabel.OVAL, forceSquare = false),
    TRIANGLE("Triangle", BoundedShapeLabel.TRI1, forceSquare = false),
    RIGHT_TRIANGLE("Right Triangle", BoundedShapeLabel.TRI2, forceSquare = false),
    DIAMOND("Diamond", BoundedShapeLabel.DIAMOND, forceSquare = false),
    PENTAGON("Pentagon", BoundedShapeLabel.PENT, forceSquare = false),
    HEXAGON("Hexagon", BoundedShapeLabel.HEX, forceSquare = false),
    OCTAGON("Octagon", BoundedShapeLabel.OCT, forceSquare = false),
    STAR("Star", BoundedShapeLabel.STAR, forceSquare = false),
    HEART("Heart", BoundedShapeLabel.HEART, forceSquare = false),
    LIGHTNING("Lightning", BoundedShapeLabel.LIGHTNING, forceSquare = false),
    DROPLET("Droplet", BoundedShapeLabel.DROP, forceSquare = false),
    HALF_ARC("Half Arc", BoundedShapeLabel.ARC, forceSquare = false),
    ARROW("Arrow", BoundedShapeLabel.ARROW, forceSquare = false),
    DOUBLE_ARROW("Double Arrow", BoundedShapeLabel.DARROW, forceSquare = false),
    VERTICAL_ARROW("Vert Arrow", BoundedShapeLabel.VARROW, forceSquare = false),
    SPEECH_BUBBLE("Speech Bubble", BoundedShapeLabel.BUBBLE1, forceSquare = false),
    ROUND_BUBBLE("Round Bubble", BoundedShapeLabel.BUBBLE2, forceSquare = false),
    THOUGHT_BUBBLE("Thought", BoundedShapeLabel.BUBBLE3, forceSquare = false),
    RIBBON_BANNER("Banner", BoundedShapeLabel.EXIT, forceSquare = false),
    SIGNPOST("Signpost", BoundedShapeLabel.POST, forceSquare = false),
    CURVED_SIGN("Curved Sign", BoundedShapeLabel.CPOST, forceSquare = false)
}

sealed class ShaperGesture {
    data class Scribble(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float
    ) : ShaperGesture()

    data class Recognized(
        val kind: RecognizedShaperKind,
        val cx: Float,
        val cy: Float,
        val width: Float,
        val height: Float,
        val isOpenStroke: Boolean,
        val rotationDeg: Float = 0f,
        val cornerRadius: Int = kind.defaultCornerRadius,
        val confidence: Float = 1f
    ) : ShaperGesture()

    data class OpenStroke(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float
    ) : ShaperGesture()
}

data class ShaperExecutionResult(
    val project: ProjectState,
    val selectedLayerIds: Set<String>,
    val statusMessage: String,
    val isShapeCreation: Boolean = false
)

/**
 * Adobe Illustrator-style Shaper Engine:
 * - Smooths, resamples, and normalizes freehand strokes (invariant to size, position,
 *   start point, and CW/CCW direction).
 * - Combines geometric feature discriminators (closure, corners, right angles, curvature,
 *   corner roundness, radial peak/valley alternation, symmetry) with a pure-Kotlin $P-style
 *   point-cloud template matcher for accurate heart, star, lightning, triangle, polygon,
 *   rounded vs. sharp square/rectangle, circle/ellipse, arc, arrow, and bubble recognition.
 * - Snaps near-horizontal / near-vertical lines and preserves diagonal line angles.
 * - Falls back to OpenStroke when confidence is low instead of forcing a wrong shape.
 * - Detects scribble gestures to remove/punch overlapping shapes.
 * - Applies RememberedShapeStyle / AppDefaults (white fill, black 3px stroke by default).
 */
object ShaperEngine {

    internal const val CLOUD_SAMPLE_COUNT = 48
    private const val MAX_INPUT_POINTS = 600
    private const val MIN_TEMPLATE_CONFIDENCE = 0.48f
    private const val ANGLE_SNAP_TOLERANCE_DEG = 8f

    /**
     * Multi-stroke convenience wrapper: joins quick consecutive strokes (e.g. two-stroke heart,
     * arrow shaft + head, or triangle edges) when their endpoints lie close together.
     */
    fun analyzeMultiStroke(strokes: List<List<ShaperPoint>>): ShaperGesture? {
        val valid = strokes.filter { it.size >= 2 }
        if (valid.isEmpty()) return null
        if (valid.size == 1) return analyzeStroke(valid.first())
        val combined = ArrayList<ShaperPoint>()
        for (s in valid) {
            combined.addAll(s)
        }
        return analyzeStroke(combined)
    }

    fun analyzeStroke(rawPoints: List<ShaperPoint>): ShaperGesture? {
        if (rawPoints.size < 2) return null
        val sanitized = rawPoints.filter { it.x.isFinite() && it.y.isFinite() }
        if (sanitized.size < 2) return null

        val capped = if (sanitized.size > MAX_INPUT_POINTS) {
            val step = sanitized.size.toFloat() / MAX_INPUT_POINTS
            List(MAX_INPUT_POINTS) { idx -> sanitized[(idx * step).toInt().coerceAtMost(sanitized.lastIndex)] }
        } else sanitized

        val filtered = resampleAndFilter(capped, minStep = 3.5f)
        if (filtered.size < 2) return null
        val pts = smoothStroke(filtered, passes = 2)

        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        var totalLen = 0f

        for (i in filtered.indices) {
            val p = filtered[i]
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
            if (i > 0) {
                totalLen += hypot(p.x - filtered[i - 1].x, p.y - filtered[i - 1].y)
            }
        }

        val w = (maxX - minX).coerceAtLeast(1f)
        val h = (maxY - minY).coerceAtLeast(1f)
        val diag = hypot(w, h).coerceAtLeast(1f)
        if (diag < 18f || totalLen < 18f) return null

        val start = pts.first()
        val end = pts.last()
        val endDist = hypot(end.x - start.x, end.y - start.y)

        // 1. Scribble detection: chaotic dense back-and-forth (never swallow lightning/stars)
        val reversals = countDirectionReversals(filtered, stepDist = max(8f, diag * 0.06f))
        if (reversals >= 6 && totalLen > diag * 2.65f) {
            return ShaperGesture.Scribble(minX, minY, maxX, maxY)
        }

        val isClosed = endDist <= diag * 0.50f && totalLen >= diag * 1.48f
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f

        // 2. Open stroke handling: lightning, straight line (with angle snapping), half arc, arrow
        if (!isClosed) {
            // Open zigzag lightning bolt (check on unsmoothed filtered points before line check)
            if (isOpenLightningGesture(filtered, w, h, diag, reversals)) {
                return ShaperGesture.Recognized(
                    kind = RecognizedShaperKind.LIGHTNING,
                    cx = cx,
                    cy = cy,
                    width = max(w, h * 0.55f).coerceAtLeast(36f),
                    height = h.coerceAtLeast(48f),
                    isOpenStroke = true,
                    confidence = 0.82f
                )
            }
            val maxPerpDist = maxPerpendicularDistance(filtered, start, end)
            if (endDist > diag * 0.65f && maxPerpDist <= diag * 0.14f) {
                val rawAngle = (atan2((end.y - start.y).toDouble(), (end.x - start.x).toDouble()) * 180.0 / PI).toFloat()
                val snappedAngle = snapLineAngle(rawAngle)
                val lineLen = hypot(end.x - start.x, end.y - start.y).coerceAtLeast(24f)
                val isAxisSnappedH = abs(snappedAngle) < 0.1f || abs(abs(snappedAngle) - 180f) < 0.1f
                val isAxisSnappedV = abs(abs(snappedAngle) - 90f) < 0.1f
                val finalRot = if (isAxisSnappedH) 0f else snappedAngle
                return ShaperGesture.Recognized(
                    kind = RecognizedShaperKind.LINE,
                    cx = cx,
                    cy = cy,
                    width = if (isAxisSnappedV) lineLen else lineLen,
                    height = 4f,
                    isOpenStroke = true,
                    rotationDeg = finalRot,
                    confidence = (1f - (maxPerpDist / (diag * 0.18f))).coerceIn(0.6f, 1f)
                )
            }
            // Half arc: smooth open arch with endpoints near same vertical/horizontal baseline
            if (isHalfArcGesture(pts, minX, minY, maxX, maxY, w, h, endDist, diag)) {
                return ShaperGesture.Recognized(
                    kind = RecognizedShaperKind.HALF_ARC,
                    cx = cx,
                    cy = cy,
                    width = w.coerceAtLeast(48f),
                    height = h.coerceAtLeast(32f),
                    isOpenStroke = true,
                    confidence = 0.85f
                )
            }
            // Single-stroke open arrow (shaft + arrowhead tip drawn in one motion)
            val openArrow = detectOpenArrowGesture(pts, w, h, diag)
            if (openArrow != null) {
                return ShaperGesture.Recognized(
                    kind = openArrow,
                    cx = cx,
                    cy = cy,
                    width = w.coerceAtLeast(42f),
                    height = h.coerceAtLeast(28f),
                    isOpenStroke = true,
                    confidence = 0.78f
                )
            }
            return ShaperGesture.OpenStroke(minX, minY, maxX, maxY)
        }

        // 3. Closed shape recognition: geometric metrics + $P-style template matching
        val rx = (w * 0.5f).coerceAtLeast(1f)
        val ry = (h * 0.5f).coerceAtLeast(1f)
        val aspect = min(w, h) / max(w, h)

        val normRadii = FloatArray(pts.size)
        var normSum = 0f
        var rectSqSum = 0f
        var ellSqSum = 0f
        for (i in pts.indices) {
            val p = pts[i]
            val nx = (p.x - cx) / rx
            val ny = (p.y - cy) / ry
            val nr = hypot(nx, ny)
            normRadii[i] = nr
            normSum += nr

            val dxEdge = min(abs(p.x - minX) / rx, abs(p.x - maxX) / rx)
            val dyEdge = min(abs(p.y - minY) / ry, abs(p.y - maxY) / ry)
            val dRect = min(dxEdge, dyEdge)
            rectSqSum += dRect * dRect

            val dEll = abs(nr - 1f)
            ellSqSum += dEll * dEll
        }
        val normMean = (normSum / pts.size).coerceAtLeast(0.001f)
        var normVar = 0f
        for (r in normRadii) {
            val d = r - normMean
            normVar += d * d
        }
        val normCv = sqrt(normVar / pts.size) / normMean
        val rectErr = sqrt(rectSqSum / pts.size)
        val ellErr = sqrt(ellSqSum / pts.size)

        val polyArea = polygonArea(pts)
        val areaRatio = polyArea / max(1f, w * h)

        val simplified = simplifyClosedPolygon(pts, epsilon = diag * 0.062f, diag = diag)
        val cornerCount = simplified.size
        val simpArea = polygonArea(simplified).coerceAtLeast(1f)
        val triRatio = if (cornerCount >= 3) maxTriangleArea(simplified) / simpArea else 0f

        // Detect rounded corners on square/rectangle-like contours
        val cornerRoundness = estimateCornerRoundness(filtered, minX, minY, maxX, maxY, w, h)

        // Special closed shape geometric checks (Heart, Droplet, Thought/Speech Bubbles, Banner, Signpost, Arrows, Lightning)
        val specialKind = detectSpecialClosedShape(
            pts, simplified, minX, minY, maxX, maxY, cx, cy, w, h, diag, aspect, areaRatio, normCv, rectErr, ellErr
        )
        if (specialKind != null) {
            val finalW = if (specialKind.forceSquare) (w + h) * 0.5f else w
            val finalH = if (specialKind.forceSquare) finalW else h
            return ShaperGesture.Recognized(
                kind = specialKind,
                cx = cx,
                cy = cy,
                width = finalW,
                height = finalH,
                isOpenStroke = false,
                confidence = 0.88f
            )
        }

        // Upgraded Star check: detect 4-6 periodic radial peaks & valleys directly on smoothed contour
        if (detectStarRadialProfile(pts, cx, cy, normCv, cornerCount, simplified)) {
            val size = max(w, h)
            return ShaperGesture.Recognized(
                kind = RecognizedShaperKind.STAR,
                cx = cx,
                cy = cy,
                width = size,
                height = size,
                isOpenStroke = false,
                confidence = 0.90f
            )
        }

        // Geometric classification with rounded vs. sharp square/rectangle awareness
        val geomCandidate: Pair<RecognizedShaperKind, Float> = when {
            cornerCount == 3 -> {
                if (isRightTriangle(simplified)) RecognizedShaperKind.RIGHT_TRIANGLE to 0.90f
                else RecognizedShaperKind.TRIANGLE to 0.90f
            }
            cornerCount == 4 -> {
                if (isDiamondOrientation(simplified, cx, cy, w, h) && areaRatio < 0.65f) {
                    RecognizedShaperKind.DIAMOND to 0.90f
                } else if (areaRatio < 0.62f && triRatio >= 0.87f && rectErr > 0.14f) {
                    RecognizedShaperKind.TRIANGLE to 0.84f
                } else {
                    pickRectOrRounded(aspect, cornerRoundness) to 0.88f
                }
            }
            cornerCount in 5..6 && areaRatio < 0.62f && triRatio >= 0.86f && rectErr > 0.14f -> {
                RecognizedShaperKind.TRIANGLE to 0.82f
            }
            rectErr < ellErr * 0.92f && areaRatio >= 0.76f -> {
                pickRectOrRounded(aspect, cornerRoundness) to 0.86f
            }
            normCv < 0.14f && ellErr <= rectErr * 1.15f -> {
                (if (aspect >= 0.80f) RecognizedShaperKind.CIRCLE else RecognizedShaperKind.ELLIPSE) to 0.88f
            }
            cornerCount == 5 -> RecognizedShaperKind.PENTAGON to 0.80f
            cornerCount == 6 -> RecognizedShaperKind.HEXAGON to 0.80f
            cornerCount in 7..8 -> {
                if (normCv < 0.15f && ellErr < rectErr) {
                    (if (aspect >= 0.80f) RecognizedShaperKind.CIRCLE else RecognizedShaperKind.ELLIPSE) to 0.84f
                } else {
                    RecognizedShaperKind.OCTAGON to 0.78f
                }
            }
            else -> {
                if (normCv < 0.18f && ellErr <= rectErr) {
                    (if (aspect >= 0.80f) RecognizedShaperKind.CIRCLE else RecognizedShaperKind.ELLIPSE) to 0.74f
                } else if (areaRatio >= 0.68f) {
                    pickRectOrRounded(aspect, cornerRoundness) to 0.68f
                } else {
                    // Use $P point-cloud template matcher for ambiguous/imperfect shapes (e.g. rough heart, star, lightning)
                    val matched = ShaperTemplateMatcher.matchClosed(pts)
                    if (matched != null && matched.second >= MIN_TEMPLATE_CONFIDENCE) {
                        matched
                    } else {
                        return ShaperGesture.OpenStroke(minX, minY, maxX, maxY)
                    }
                }
            }
        }

        val (kind, confidence) = geomCandidate
        if (confidence < MIN_TEMPLATE_CONFIDENCE) {
            return ShaperGesture.OpenStroke(minX, minY, maxX, maxY)
        }
        val finalW = if (kind.forceSquare) (w + h) * 0.5f else w
        val finalH = if (kind.forceSquare) finalW else h
        return ShaperGesture.Recognized(
            kind = kind,
            cx = cx,
            cy = cy,
            width = finalW,
            height = finalH,
            isOpenStroke = false,
            cornerRadius = kind.defaultCornerRadius,
            confidence = confidence
        )
    }

    internal fun snapLineAngle(angleDeg: Float): Float {
        val targets = floatArrayOf(0f, 90f, 180f, -90f, -180f)
        for (t in targets) {
            if (abs(angleDeg - t) <= ANGLE_SNAP_TOLERANCE_DEG) {
                return if (t == -180f) 180f else t
            }
        }
        return angleDeg
    }

    fun executeShaperStroke(
        context: Context,
        project: ProjectState,
        rawPoints: List<PointF>,
        defaultFillColor: Int = AppDefaults.DEFAULT_SHAPE_FILL_COLOR,
        fillEnabledOverride: Boolean? = null,
        strokeEnabledOverride: Boolean? = null,
        strokeColorOverride: Int? = null,
        strokeWidthOverride: Float? = null
    ): ShaperExecutionResult? {
        if (rawPoints.size < 2) return null
        val shaperPts = rawPoints.map { ShaperPoint(it.x, it.y) }
        val gesture = analyzeStroke(shaperPts) ?: return null

        val strokeRect = RectF(Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (p in rawPoints) {
            if (p.x < strokeRect.left) strokeRect.left = p.x
            if (p.y < strokeRect.top) strokeRect.top = p.y
            if (p.x > strokeRect.right) strokeRect.right = p.x
            if (p.y > strokeRect.bottom) strokeRect.bottom = p.y
        }
        strokeRect.inset(-10f, -10f)

        val touchedLayers = findLayersTouchedByStroke(project, rawPoints, strokeRect)

        // Case 1: Scribble -> punch/remove overlapping areas or scribbled shapes
        if (gesture is ShaperGesture.Scribble) {
            if (touchedLayers.isEmpty()) return null
            if (touchedLayers.size >= 2) {
                val ids = touchedLayers.mapTo(LinkedHashSet()) { it.id }
                val intersectRes = VectorBooleanEngine.executeBooleanOp(context, project, ids, VectorBooleanOp.INTERSECT)
                if (intersectRes != null) {
                    val exclRes = VectorBooleanEngine.executeBooleanOp(context, project, ids, VectorBooleanOp.EXCLUDE)
                    val exclId = exclRes?.second
                    if (exclRes != null && exclId != null) {
                        return ShaperExecutionResult(
                            project = exclRes.first,
                            selectedLayerIds = setOf(exclId),
                            statusMessage = "Removed overlapping area",
                            isShapeCreation = false
                        )
                    }
                }
            }
            val removeIds = touchedLayers.mapTo(HashSet()) { it.id }
            val remaining = project.layers.filterNot { it.id in removeIds }
            return ShaperExecutionResult(
                project = project.copy(layers = remaining),
                selectedLayerIds = emptySet(),
                statusMessage = if (removeIds.size == 1) "Removed shape" else "Removed ${removeIds.size} shapes",
                isShapeCreation = false
            )
        }

        // Case 2: Open stroke (or line) drawn across 2+ overlapping shapes -> Merge (Unite)
        val isOpen = gesture is ShaperGesture.OpenStroke || (gesture is ShaperGesture.Recognized && gesture.isOpenStroke)
        if (isOpen && touchedLayers.size >= 2) {
            val ids = touchedLayers.mapTo(LinkedHashSet()) { it.id }
            val uniteRes = VectorBooleanEngine.executeBooleanOp(context, project, ids, VectorBooleanOp.UNITE)
            val uniteId = uniteRes?.second
            if (uniteRes != null && uniteId != null) {
                return ShaperExecutionResult(
                    project = uniteRes.first,
                    selectedLayerIds = setOf(uniteId),
                    statusMessage = "Merged ${touchedLayers.size} shapes",
                    isShapeCreation = false
                )
            }
        }

        // Case 3: Recognized geometric shape -> insert editable ShapeLayer with remembered style
        if (gesture is ShaperGesture.Recognized) {
            val remembered = runCatching { AppSettingsStore.getRememberedShapeStyle(context) }
                .getOrDefault(RememberedShapeStyle(fillColor = defaultFillColor))
            val newId = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
            val isLine = gesture.kind == RecognizedShaperKind.LINE
            val effFillOn = !isLine && (fillEnabledOverride ?: (remembered.fillType != FillType.NONE))
            val effStrokeOn = if (isLine) true else (strokeEnabledOverride ?: remembered.strokeEnabled)
            val effStrokeColor = strokeColorOverride ?: (if (remembered.strokeEnabled) remembered.strokeColor else AppDefaults.DEFAULT_STROKE_COLOR)
            val effStrokeWidth = (strokeWidthOverride ?: remembered.strokeWidth).coerceAtLeast(1f)
            val strokeCfg = StrokeConfig(
                enabled = effStrokeOn,
                color = effStrokeColor,
                width = effStrokeWidth,
                fillType = FillType.COLOR,
                joinStyle = 2,
                capStyle = 0
            )
            val cr = gesture.cornerRadius.coerceIn(0, 100)
            val newLayer = ShapeLayer(
                id = newId,
                name = gesture.kind.displayName,
                x = gesture.cx,
                y = gesture.cy,
                width = gesture.width.coerceAtLeast(36f),
                height = if (isLine) 4f else gesture.height.coerceAtLeast(36f),
                rotation = gesture.rotationDeg,
                shapeLabel = gesture.kind.shapeLabel,
                cornerRadius = cr,
                cornerRadii = if (cr > 0) listOf(cr.toFloat(), cr.toFloat(), cr.toFloat(), cr.toFloat()) else null,
                fillType = if (!effFillOn) FillType.NONE else if (fillEnabledOverride == true) FillType.COLOR else remembered.fillType,
                colorEnabled = effFillOn,
                color = if (fillEnabledOverride == true || remembered.fillType == FillType.NONE) defaultFillColor else remembered.fillColor,
                gradient = remembered.fillGradient ?: GradientFill(),
                fillOpacity = if (!effFillOn) 0 else 100,
                stroke = strokeCfg
            )
            return ShaperExecutionResult(
                project = project.copy(layers = project.layers + newLayer),
                selectedLayerIds = setOf(newId),
                statusMessage = "Created ${gesture.kind.displayName}",
                isShapeCreation = true
            )
        }

        return null
    }

    fun insertTemplateShape(
        project: ProjectState,
        kind: RecognizedShaperKind,
        defaultFillColor: Int = AppDefaults.DEFAULT_SHAPE_FILL_COLOR,
        context: Context? = null,
        fillEnabledOverride: Boolean? = null,
        strokeEnabledOverride: Boolean? = null,
        strokeColorOverride: Int? = null,
        strokeWidthOverride: Float? = null
    ): ShaperExecutionResult {
        val ab = project.activeArtboard()
        val baseDim = min(ab.width, ab.height).toFloat().coerceAtLeast(180f)
        val size = (baseDim * 0.34f).coerceIn(110f, 420f)
        val w = when (kind) {
            RecognizedShaperKind.RECTANGLE,
            RecognizedShaperKind.ROUNDED_RECTANGLE,
            RecognizedShaperKind.ARROW,
            RecognizedShaperKind.DOUBLE_ARROW,
            RecognizedShaperKind.RIBBON_BANNER,
            RecognizedShaperKind.SIGNPOST,
            RecognizedShaperKind.CURVED_SIGN,
            RecognizedShaperKind.LINE -> size * 1.35f
            RecognizedShaperKind.VERTICAL_ARROW -> size * 0.65f
            else -> size
        }
        val h = when (kind) {
            RecognizedShaperKind.LINE -> 4f
            RecognizedShaperKind.RIBBON_BANNER,
            RecognizedShaperKind.SIGNPOST,
            RecognizedShaperKind.CURVED_SIGN,
            RecognizedShaperKind.ARROW,
            RecognizedShaperKind.DOUBLE_ARROW -> size * 0.62f
            RecognizedShaperKind.VERTICAL_ARROW -> size * 1.25f
            else -> size
        }
        val remembered = context?.let {
            runCatching { AppSettingsStore.getRememberedShapeStyle(it) }.getOrNull()
        } ?: RememberedShapeStyle(fillColor = defaultFillColor)
        val newId = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val isLine = kind == RecognizedShaperKind.LINE
        val effFillOn = !isLine && (fillEnabledOverride ?: (remembered.fillType != FillType.NONE))
        val effStrokeOn = if (isLine) true else (strokeEnabledOverride ?: remembered.strokeEnabled)
        val effStrokeColor = strokeColorOverride ?: (if (remembered.strokeEnabled) remembered.strokeColor else AppDefaults.DEFAULT_STROKE_COLOR)
        val effStrokeWidth = (strokeWidthOverride ?: remembered.strokeWidth).coerceAtLeast(1f)
        val cr = kind.defaultCornerRadius.coerceIn(0, 100)
        val strokeCfg = StrokeConfig(
            enabled = effStrokeOn,
            color = effStrokeColor,
            width = effStrokeWidth,
            fillType = FillType.COLOR,
            joinStyle = 2,
            capStyle = 0
        )
        val newLayer = ShapeLayer(
            id = newId,
            name = kind.displayName,
            x = ab.x + ab.width * 0.5f,
            y = ab.y + ab.height * 0.5f,
            width = w,
            height = h,
            shapeLabel = kind.shapeLabel,
            cornerRadius = cr,
            cornerRadii = if (cr > 0) listOf(cr.toFloat(), cr.toFloat(), cr.toFloat(), cr.toFloat()) else null,
            fillType = if (!effFillOn) FillType.NONE else if (fillEnabledOverride == true) FillType.COLOR else remembered.fillType,
            colorEnabled = effFillOn,
            color = if (fillEnabledOverride == true || remembered.fillType == FillType.NONE) defaultFillColor else remembered.fillColor,
            gradient = remembered.fillGradient ?: GradientFill(),
            fillOpacity = if (!effFillOn) 0 else 100,
            stroke = strokeCfg
        )
        return ShaperExecutionResult(
            project = project.copy(layers = project.layers + newLayer),
            selectedLayerIds = setOf(newId),
            statusMessage = "Added ${kind.displayName}",
            isShapeCreation = true
        )
    }

    internal fun resampleAndFilter(points: List<ShaperPoint>, minStep: Float): List<ShaperPoint> {
        if (points.size <= 2) return points
        val out = ArrayList<ShaperPoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.size - 1) {
            val prev = out.last()
            val cur = points[i]
            if (hypot(cur.x - prev.x, cur.y - prev.y) >= minStep) {
                out.add(cur)
            }
        }
        out.add(points.last())
        return out
    }

    internal fun maxPerpendicularDistance(pts: List<ShaperPoint>, a: ShaperPoint, b: ShaperPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val len = hypot(dx, dy).coerceAtLeast(0.001f)
        var maxD = 0f
        for (p in pts) {
            val d = abs(dy * p.x - dx * p.y + b.x * a.y - b.y * a.x) / len
            if (d > maxD) maxD = d
        }
        return maxD
    }

    internal fun polygonArea(pts: List<ShaperPoint>): Float {
        if (pts.size < 3) return 0f
        var sum = 0f
        val n = pts.size
        for (i in 0 until n) {
            val p1 = pts[i]
            val p2 = pts[(i + 1) % n]
            sum += p1.x * p2.y - p2.x * p1.y
        }
        return abs(sum) * 0.5f
    }

    internal fun maxTriangleArea(pts: List<ShaperPoint>): Float {
        val n = pts.size
        if (n < 3) return 0f
        var best = 0f
        for (i in 0 until n) {
            for (j in i + 1 until n) {
                for (k in j + 1 until n) {
                    val a = polygonArea(listOf(pts[i], pts[j], pts[k]))
                    if (a > best) best = a
                }
            }
        }
        return best
    }

    internal fun pointToSegmentDist(p: ShaperPoint, a: ShaperPoint, b: ShaperPoint): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-6f) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0f, 1f)
        val px = a.x + t * dx
        val py = a.y + t * dy
        return hypot(p.x - px, p.y - py)
    }

}

/**
 * Pure-Kotlin $P-style bidirectional point-cloud template matcher for closed shapes.
 * Used as a fallback scorer for ambiguous/imperfect hand-drawn shapes.
 * Invariant to position, scale, start point, and CW/CCW drawing direction.
 */
private object ShaperTemplateMatcher {

    private const val SAMPLES = 48

    private val templates: List<Pair<RecognizedShaperKind, List<ShaperPoint>>> by lazy {
        listOf(
            RecognizedShaperKind.HEART to normalize(heartTemplate()),
            RecognizedShaperKind.STAR to normalize(starTemplate(5, 0.42f)),
            RecognizedShaperKind.TRIANGLE to normalize(polyTemplate(3)),
            RecognizedShaperKind.DIAMOND to normalize(polyTemplate(4, offsetDeg = 0.0)),
            RecognizedShaperKind.PENTAGON to normalize(polyTemplate(5)),
            RecognizedShaperKind.HEXAGON to normalize(polyTemplate(6)),
            RecognizedShaperKind.OCTAGON to normalize(polyTemplate(8)),
            RecognizedShaperKind.CIRCLE to normalize(circleTemplate()),
            RecognizedShaperKind.SQUARE to normalize(rectTemplate()),
            RecognizedShaperKind.DROPLET to normalize(dropletTemplate()),
            RecognizedShaperKind.LIGHTNING to normalize(closedLightningTemplate())
        )
    }

    fun matchClosed(pts: List<ShaperPoint>): Pair<RecognizedShaperKind, Float>? {
        if (pts.size < 8) return null
        val norm = normalize(pts)
        var bestKind: RecognizedShaperKind? = null
        var bestDist = Float.MAX_VALUE
        for ((kind, tpl) in templates) {
            val d = cloudDistance(norm, tpl)
            if (d < bestDist) {
                bestDist = d
                bestKind = kind
            }
        }
        val kind = bestKind ?: return null
        // Map normalized cloud distance (~0.05 exact, ~0.22 rough) to [0..1] confidence
        val conf = (1f - (bestDist / 0.36f)).coerceIn(0f, 1f)
        return kind to conf
    }

    private fun normalize(raw: List<ShaperPoint>): List<ShaperPoint> {
        val uniform = ShaperEngine.resampleUniform(raw, SAMPLES)
        var minX = Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (p in uniform) {
            if (p.x < minX) minX = p.x
            if (p.y < minY) minY = p.y
            if (p.x > maxX) maxX = p.x
            if (p.y > maxY) maxY = p.y
        }
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val scale = max(maxX - minX, maxY - minY).coerceAtLeast(1e-4f)
        return uniform.map { ShaperPoint((it.x - cx) / scale, (it.y - cy) / scale) }
    }

    private fun cloudDistance(a: List<ShaperPoint>, b: List<ShaperPoint>): Float {
        return (nearestAvg(a, b) + nearestAvg(b, a)) * 0.5f
    }

    private fun nearestAvg(src: List<ShaperPoint>, dst: List<ShaperPoint>): Float {
        var sum = 0f
        for (p in src) {
            var best = Float.MAX_VALUE
            for (q in dst) {
                val d = hypot(p.x - q.x, p.y - q.y)
                if (d < best) best = d
            }
            sum += best
        }
        return sum / src.size.coerceAtLeast(1)
    }

    private fun circleTemplate(): List<ShaperPoint> =
        (0..SAMPLES).map { i ->
            val a = 2.0 * PI * i / SAMPLES
            ShaperPoint(cos(a).toFloat(), sin(a).toFloat())
        }

    private fun polyTemplate(sides: Int, offsetDeg: Double = -90.0): List<ShaperPoint> {
        val out = ArrayList<ShaperPoint>(sides + 1)
        val off = offsetDeg * PI / 180.0
        for (i in 0..sides) {
            val a = off + 2.0 * PI * i / sides
            out.add(ShaperPoint(cos(a).toFloat(), sin(a).toFloat()))
        }
        return out
    }

    private fun rectTemplate(): List<ShaperPoint> = listOf(
        ShaperPoint(-1f, -1f),
        ShaperPoint(1f, -1f),
        ShaperPoint(1f, 1f),
        ShaperPoint(-1f, 1f),
        ShaperPoint(-1f, -1f)
    )

    private fun starTemplate(points: Int, inner: Float): List<ShaperPoint> {
        val out = ArrayList<ShaperPoint>(points * 2 + 1)
        val total = points * 2
        for (i in 0..total) {
            val a = -PI / 2.0 + 2.0 * PI * i / total
            val r = if (i % 2 == 0) 1f else inner
            out.add(ShaperPoint((cos(a) * r).toFloat(), (sin(a) * r).toFloat()))
        }
        return out
    }

    private fun heartTemplate(): List<ShaperPoint> =
        (0..SAMPLES).map { i ->
            val t = 2.0 * PI * i / SAMPLES
            val x = 16.0 * sin(t) * sin(t) * sin(t)
            val y = -(13.0 * cos(t) - 5.0 * cos(2 * t) - 2.0 * cos(3 * t) - cos(4 * t))
            ShaperPoint(x.toFloat(), y.toFloat())
        }

    private fun dropletTemplate(): List<ShaperPoint> =
        listOf(
            ShaperPoint(0f, -1f),
            ShaperPoint(0.55f, -0.1f),
            ShaperPoint(0.75f, 0.45f),
            ShaperPoint(0.45f, 0.9f),
            ShaperPoint(0f, 1f),
            ShaperPoint(-0.45f, 0.9f),
            ShaperPoint(-0.75f, 0.45f),
            ShaperPoint(-0.55f, -0.1f),
            ShaperPoint(0f, -1f)
        )

    private fun closedLightningTemplate(): List<ShaperPoint> =
        listOf(
            ShaperPoint(0.15f, -1f),
            ShaperPoint(-0.55f, 0.05f),
            ShaperPoint(-0.05f, 0.05f),
            ShaperPoint(-0.2f, 1f),
            ShaperPoint(0.6f, -0.15f),
            ShaperPoint(0.05f, -0.15f),
            ShaperPoint(0.15f, -1f)
        )
}
