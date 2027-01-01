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


internal fun ShaperEngine.pickRectOrRounded(aspect: Float, cornerRoundness: Float): RecognizedShaperKind {
    val isSquare = aspect >= 0.82f
    val isRounded = cornerRoundness >= 0.52f
    return when {
        isSquare && isRounded -> RecognizedShaperKind.ROUNDED_SQUARE
        isSquare -> RecognizedShaperKind.SQUARE
        isRounded -> RecognizedShaperKind.ROUNDED_RECTANGLE
        else -> RecognizedShaperKind.RECTANGLE
    }
}

/**
 * Estimates how rounded the 4 bounding-box corners of a closed contour are.
 * 0f = sharp corners reach all the way into the bounding-box corners;
 * 1f = corners pull significantly inward along rounded arcs.
 */
internal fun estimateCornerRoundness(
    pts: List<ShaperPoint>,
    minX: Float,
    minY: Float,
    maxX: Float,
    maxY: Float,
    w: Float,
    h: Float
): Float {
    if (pts.size < 4) return 0f
    val ring = if (pts.size > 4 && hypot(pts.first().x - pts.last().x, pts.first().y - pts.last().y) < 4f) {
        pts.subList(0, pts.size - 1)
    } else {
        pts
    }
    val n = ring.size
    if (n < 4) return 0f
    val safeW = w.coerceAtLeast(1f)
    val safeH = h.coerceAtLeast(1f)
    val normDiag = hypot(1f, 1f)
    val corners = arrayOf(
        ShaperPoint(minX, minY),
        ShaperPoint(maxX, minY),
        ShaperPoint(maxX, maxY),
        ShaperPoint(minX, maxY)
    )
    var roundedCorners = 0
    var sharpCorners = 0
    var sumInset = 0f
    for (corner in corners) {
        var minDist = Float.MAX_VALUE
        var bestIdx = 0
        for (i in 0 until n) {
            val p = ring[i]
            val d = hypot((p.x - corner.x) / safeW, (p.y - corner.y) / safeH)
            if (d < minDist) {
                minDist = d
                bestIdx = i
            }
        }
        var maxTurnDeg = 0f
        for (off in -2..2) {
            val idx = (bestIdx + off + n) % n
            val prev = ring[(idx - 1 + n) % n]
            val curr = ring[idx]
            val next = ring[(idx + 1) % n]
            val v1x = curr.x - prev.x
            val v1y = curr.y - prev.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val m1 = hypot(v1x, v1y)
            val m2 = hypot(v2x, v2y)
            if (m1 > 1e-4f && m2 > 1e-4f) {
                val dot = ((v1x * v2x + v1y * v2y) / (m1 * m2)).coerceIn(-1f, 1f)
                val deg = (acos(dot.toDouble()) * 180.0 / PI).toFloat()
                if (deg > maxTurnDeg) maxTurnDeg = deg
            }
        }
        val frac = (minDist / normDiag).coerceIn(0f, 1f)
        if (maxTurnDeg >= 55f) {
            sharpCorners++
        } else if (frac >= 0.040f) {
            roundedCorners++
        }
        sumInset += frac
    }
    val avgInset = sumInset / 4f
    // Bowed/sharp/crooked rects have sharp corner kinks (~69-94 deg), whereas rounded rects curve smoothly (~15-30 deg/step).
    if (sharpCorners >= 2 || roundedCorners < 3) return 0f
    return ((avgInset - 0.032f) / 0.040f).coerceIn(0f, 1f)
}


internal fun ShaperEngine.findLayersTouchedByStroke(
    project: ProjectState,
    strokePoints: List<PointF>,
    strokeRect: RectF
): List<CanvasLayer> {
    val candidates = project.layers.filter { !it.hidden && !it.locked && VectorBooleanEngine.isBooleanSupported(it) }
    val touched = ArrayList<CanvasLayer>()
    for (layer in candidates) {
        val aabb = MultiSelectAndArtboardMath.computeLayerAabb(layer)
        val overlaps = strokeRect.left <= aabb.right && strokeRect.right >= aabb.left &&
            strokeRect.top <= aabb.bottom && strokeRect.bottom >= aabb.top
        if (!overlaps) continue
        val hitAny = strokePoints.any { pt -> pt.x in aabb.left..aabb.right && pt.y in aabb.top..aabb.bottom }
        if (hitAny) touched.add(layer)
    }
    return touched
}


internal fun ShaperEngine.resampleUniform(points: List<ShaperPoint>, targetCount: Int = CLOUD_SAMPLE_COUNT): List<ShaperPoint> {
    if (points.size < 2 || targetCount < 2) return points
    var total = 0f
    for (i in 1 until points.size) {
        total += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
    }
    if (total < 1e-4f) return List(targetCount) { points.first() }
    val step = total / (targetCount - 1)
    val out = ArrayList<ShaperPoint>(targetCount)
    out.add(points.first())
    var acc = 0f
    var i = 1
    val work = points.toMutableList()
    while (i < work.size) {
        val prev = work[i - 1]
        val cur = work[i]
        val d = hypot(cur.x - prev.x, cur.y - prev.y)
        if (acc + d >= step && d > 1e-5f) {
            val t = ((step - acc) / d).coerceIn(0f, 1f)
            val q = ShaperPoint(prev.x + t * (cur.x - prev.x), prev.y + t * (cur.y - prev.y))
            out.add(q)
            work.add(i, q)
            acc = 0f
            i++
            if (out.size >= targetCount) break
        } else {
            acc += d
            i++
        }
    }
    while (out.size < targetCount) out.add(points.last())
    return out
}


internal fun ShaperEngine.smoothStroke(points: List<ShaperPoint>, passes: Int): List<ShaperPoint> {
    if (points.size < 5 || passes <= 0) return points
    var cur = points
    repeat(passes) {
        val next = ArrayList<ShaperPoint>(cur.size)
        next.add(cur.first())
        for (i in 1 until cur.size - 1) {
            val p0 = cur[i - 1]
            val p1 = cur[i]
            val p2 = cur[i + 1]
            next.add(
                ShaperPoint(
                    x = 0.22f * p0.x + 0.56f * p1.x + 0.22f * p2.x,
                    y = 0.22f * p0.y + 0.56f * p1.y + 0.22f * p2.y
                )
            )
        }
        next.add(cur.last())
        cur = next
    }
    return cur
}


internal fun ShaperEngine.countDirectionReversals(pts: List<ShaperPoint>, stepDist: Float): Int {
    val sparse = resampleAndFilter(pts, stepDist)
    if (sparse.size < 3) return 0
    var reversals = 0
    var prevDx = sparse[1].x - sparse[0].x
    var prevDy = sparse[1].y - sparse[0].y
    var prevLen = hypot(prevDx, prevDy).coerceAtLeast(0.001f)
    for (i in 2 until sparse.size) {
        val dx = sparse[i].x - sparse[i - 1].x
        val dy = sparse[i].y - sparse[i - 1].y
        val len = hypot(dx, dy).coerceAtLeast(0.001f)
        val dot = (prevDx * dx + prevDy * dy) / (prevLen * len)
        if (dot < -0.25f) {
            reversals++
        }
        prevDx = dx
        prevDy = dy
        prevLen = len
    }
    return reversals
}


internal fun ShaperEngine.simplifyClosedPolygon(pts: List<ShaperPoint>, epsilon: Float, diag: Float): List<ShaperPoint> {
    if (pts.size <= 4) return pts
    var sumX = 0f
    var sumY = 0f
    for (p in pts) {
        sumX += p.x
        sumY += p.y
    }
    val cx = sumX / pts.size
    val cy = sumY / pts.size
    var farIdx = 0
    var farDist = -1f
    for (i in pts.indices) {
        val d = hypot(pts[i].x - cx, pts[i].y - cy)
        if (d > farDist) {
            farDist = d
            farIdx = i
        }
    }
    val reordered = ArrayList<ShaperPoint>(pts.size + 1)
    for (i in pts.indices) {
        reordered.add(pts[(farIdx + i) % pts.size])
    }
    reordered.add(pts[farIdx])

    val simplified = rdp(reordered, epsilon)
    val cleaned = if (simplified.size > 3 && hypot(
            simplified.last().x - simplified.first().x,
            simplified.last().y - simplified.first().y
        ) < epsilon * 1.5f
    ) {
        simplified.dropLast(1)
    } else {
        simplified
    }

    val minVertexDist = diag * 0.11f
    val merged = ArrayList<ShaperPoint>(cleaned.size)
    for (p in cleaned) {
        if (merged.isEmpty() || hypot(p.x - merged.last().x, p.y - merged.last().y) >= minVertexDist) {
            merged.add(p)
        }
    }
    if (merged.size > 3 && hypot(merged.last().x - merged.first().x, merged.last().y - merged.first().y) < minVertexDist) {
        merged.removeAt(merged.lastIndex)
    }

    val cur = merged.toMutableList()
    while (cur.size > 3) {
        val n = cur.size
        var bestDot = -2f
        var bestIdx = -1
        for (i in 0 until n) {
            val prev = cur[(i - 1 + n) % n]
            val curr = cur[i]
            val next = cur[(i + 1) % n]
            val v1x = curr.x - prev.x
            val v1y = curr.y - prev.y
            val v2x = next.x - curr.x
            val v2y = next.y - curr.y
            val l1 = hypot(v1x, v1y).coerceAtLeast(0.001f)
            val l2 = hypot(v2x, v2y).coerceAtLeast(0.001f)
            val dot = (v1x * v2x + v1y * v2y) / (l1 * l2)
            if (dot > 0.88f && dot > bestDot) {
                bestDot = dot
                bestIdx = i
            }
        }
        if (bestIdx >= 0) {
            cur.removeAt(bestIdx)
        } else {
            break
        }
    }
    return if (cur.size >= 3) cur else cleaned
}


internal fun ShaperEngine.rdp(pts: List<ShaperPoint>, epsilon: Float): List<ShaperPoint> {
    if (pts.size < 3) return pts
    val start = pts.first()
    val end = pts.last()
    var maxDist = 0f
    var maxIdx = 0
    for (i in 1 until pts.size - 1) {
        val d = pointToSegmentDist(pts[i], start, end)
        if (d > maxDist) {
            maxDist = d
            maxIdx = i
        }
    }
    return if (maxDist > epsilon) {
        val left = rdp(pts.subList(0, maxIdx + 1), epsilon)
        val right = rdp(pts.subList(maxIdx, pts.size), epsilon)
        left.dropLast(1) + right
    } else {
        listOf(start, end)
    }
}


internal fun ShaperEngine.isDiamondOrientation(
    corners: List<ShaperPoint>,
    cx: Float,
    cy: Float,
    w: Float,
    h: Float
): Boolean {
    if (corners.size != 4) return false
    var axisAlignedMidpoints = 0
    val tolX = w * 0.18f
    val tolY = h * 0.18f
    for (c in corners) {
        if (abs(c.x - cx) <= tolX || abs(c.y - cy) <= tolY) {
            axisAlignedMidpoints++
        }
    }
    return axisAlignedMidpoints >= 3
}


internal fun ShaperEngine.isRightTriangle(corners: List<ShaperPoint>): Boolean {
    if (corners.size != 3) return false
    for (i in 0 until 3) {
        val prev = corners[(i + 2) % 3]
        val curr = corners[i]
        val next = corners[(i + 1) % 3]
        val v1x = prev.x - curr.x
        val v1y = prev.y - curr.y
        val v2x = next.x - curr.x
        val v2y = next.y - curr.y
        val l1 = hypot(v1x, v1y).coerceAtLeast(0.001f)
        val l2 = hypot(v2x, v2y).coerceAtLeast(0.001f)
        val cosAngle = abs((v1x * v2x + v1y * v2y) / (l1 * l2))
        if (cosAngle <= 0.22f) {
            val leg1Aligned = abs(v1x) / l1 < 0.28f || abs(v1y) / l1 < 0.28f
            val leg2Aligned = abs(v2x) / l2 < 0.28f || abs(v2y) / l2 < 0.28f
            if (leg1Aligned && leg2Aligned) return true
        }
    }
    return false
}


internal fun ShaperEngine.isHalfArcGesture(
    pts: List<ShaperPoint>,
    minX: Float,
    minY: Float,
    maxX: Float,
    maxY: Float,
    w: Float,
    h: Float,
    endDist: Float,
    diag: Float
): Boolean {
    if (pts.size < 6) return false
    val start = pts.first()
    val end = pts.last()
    val maxPerp = maxPerpendicularDistance(pts, start, end)
    val curved = maxPerp >= diag * 0.17f && endDist >= diag * 0.42f
    if (!curved) return false
    val mid = pts[pts.size / 2]
    val hAligned = abs(start.y - end.y) <= h * 0.38f && w >= h * 0.72f
    val verticalArc = hAligned &&
        mid.x in (minX + w * 0.16f)..(maxX - w * 0.16f) &&
        (mid.y <= minY + h * 0.36f || mid.y >= maxY - h * 0.36f)
    val vAligned = abs(start.x - end.x) <= w * 0.38f && h >= w * 0.72f
    val crescentArc = vAligned &&
        mid.y in (minY + h * 0.16f)..(maxY - h * 0.16f) &&
        (mid.x <= minX + w * 0.36f || mid.x >= maxX - w * 0.36f)
    return verticalArc || crescentArc
}


internal fun ShaperEngine.isOpenLightningGesture(
    pts: List<ShaperPoint>,
    w: Float,
    h: Float,
    diag: Float,
    reversals: Int
): Boolean {
    if (pts.size < 5) return false
    if (h < w * 0.72f) return false
    val simp = rdp(pts, diag * 0.065f)
    if (simp.size !in 4..8) return false
    if (reversals !in 1..5) return false
    var dirFlips = 0
    var lastSign = 0
    for (i in 0 until simp.lastIndex) {
        val dx = simp[i + 1].x - simp[i].x
        if (abs(dx) < w * 0.12f) continue
        val sign = if (dx > 0f) 1 else -1
        if (lastSign != 0 && sign != lastSign) dirFlips++
        lastSign = sign
    }
    val verticalSpan = abs(pts.last().y - pts.first().y)
    return dirFlips >= 2 && verticalSpan >= h * 0.55f
}


internal fun ShaperEngine.detectSpecialClosedShape(
    pts: List<ShaperPoint>,
    simplified: List<ShaperPoint>,
    minX: Float,
    minY: Float,
    maxX: Float,
    maxY: Float,
    cx: Float,
    cy: Float,
    w: Float,
    h: Float,
    diag: Float,
    aspect: Float,
    areaRatio: Float,
    normCv: Float,
    rectErr: Float,
    ellErr: Float
): RecognizedShaperKind? {
    if (pts.size < 10) return null
    val cornerCount = simplified.size

    // 1. Heart: top-center cleft between two upper lobes + narrower tapered bottom tip
    if (aspect >= 0.48f && areaRatio in 0.28f..0.86f) {
        val topCenterPts = pts.filter { abs(it.x - cx) <= w * 0.08f && it.y <= cy + h * 0.16f }.ifEmpty { pts.filter { abs(it.x - cx) <= w * 0.14f && it.y <= cy + h * 0.16f } }
        val upperLeftPts = pts.filter { it.x < cx - w * 0.06f && it.y < cy + h * 0.08f }
        val upperRightPts = pts.filter { it.x > cx + w * 0.06f && it.y < cy + h * 0.08f }
        val bottomPts = pts.filter { it.y >= maxY - h * 0.20f }
        if (topCenterPts.isNotEmpty() && upperLeftPts.isNotEmpty() && upperRightPts.isNotEmpty() && bottomPts.isNotEmpty()) {
            val topCenterDipY = topCenterPts.minOf { it.y }
            val leftPeakY = upperLeftPts.minOf { it.y }
            val rightPeakY = upperRightPts.minOf { it.y }
            val cleftDepth = topCenterDipY - max(leftPeakY, rightPeakY)
            val upperMidBand = pts.filter { it.y in (minY + h * 0.15f)..(minY + h * 0.52f) }
            val upperSpan = if (upperMidBand.isEmpty()) 0f else (upperMidBand.maxOf { it.x } - upperMidBand.minOf { it.x }) / w
            val bottomSpan = (bottomPts.maxOf { it.x } - bottomPts.minOf { it.x }) / w
            val bottomCenterDist = abs(bottomPts.map { it.x }.average().toFloat() - cx) / w
            if (cleftDepth >= h * 0.032f && bottomSpan <= 0.56f && upperSpan >= 0.62f && bottomCenterDist <= 0.30f) {
                return RecognizedShaperKind.HEART
            }
        }
    }

    // 2. Droplet (teardrop): narrow pointed top + wide rounded bottom
    if (cornerCount >= 5 && h >= w * 0.90f && areaRatio in 0.56f..0.82f) {
        val topBand = pts.filter { it.y <= minY + h * 0.28f }
        val bottomBand = pts.filter { it.y >= minY + h * 0.52f && it.y <= maxY - h * 0.06f }
        val lowestBand = pts.filter { it.y >= maxY - h * 0.12f }
        if (topBand.isNotEmpty() && bottomBand.isNotEmpty() && lowestBand.isNotEmpty()) {
            val topSpan = (topBand.maxOf { it.x } - topBand.minOf { it.x }) / w
            val botSpan = (bottomBand.maxOf { it.x } - bottomBand.minOf { it.x }) / w
            val lowestSpan = (lowestBand.maxOf { it.x } - lowestBand.minOf { it.x }) / w
            val topCenterDist = abs(topBand.map { it.x }.average().toFloat() - cx) / w
            val roundedBottom = lowestSpan < botSpan * 0.90f
            if (roundedBottom && topSpan <= 0.48f && botSpan >= 0.65f && topSpan < botSpan * 0.72f && topCenterDist <= 0.24f) {
                return RecognizedShaperKind.DROPLET
            }
        }
    }

    // 3. Thought Bubble: cloudy scalloped outline
    if (cornerCount >= 11 && w >= h * 0.80f && areaRatio in 0.55f..0.85f && normCv in 0.09f..0.28f) {
        var bumps = 0
        val radii = pts.map { hypot((it.x - cx) / (w * 0.5f), (it.y - cy) / (h * 0.5f)) }
        for (i in 2 until radii.size - 2) {
            val r = radii[i]
            if (r > radii[i - 2] * 1.06f && r > radii[i + 2] * 1.06f) bumps++
        }
        if (bumps >= 5) {
            return RecognizedShaperKind.THOUGHT_BUBBLE
        }
    }

    // 4. Speech Bubble / Round Bubble
    if (cornerCount in 5..10 && w >= h * 0.75f) {
        val bottomTailPts = pts.filter { it.y >= maxY - h * 0.20f }
        val bodyPts = pts.filter { it.y < maxY - h * 0.22f }
        if (bottomTailPts.isNotEmpty() && bodyPts.size >= 6) {
            val tailSpan = (bottomTailPts.maxOf { it.x } - bottomTailPts.minOf { it.x }) / w
            val bodyBottom = bodyPts.maxOf { it.y }
            val bodyH = (bodyBottom - minY).coerceAtLeast(1f)
            val bodySpan = (bodyPts.maxOf { it.x } - bodyPts.minOf { it.x }) / w
            if (tailSpan <= 0.28f && bodySpan >= 0.82f && (maxY - bodyBottom) >= h * 0.14f && bodyH >= h * 0.55f) {
                return if (ellErr < rectErr * 1.05f) {
                    RecognizedShaperKind.ROUND_BUBBLE
                } else {
                    RecognizedShaperKind.SPEECH_BUBBLE
                }
            }
        }
    }

    // 5. Ribbon Banner
    if (w >= h * 1.45f && areaRatio in 0.58f..0.88f && cornerCount in 6..10) {
        val leftMid = pts.filter { it.x <= minX + w * 0.18f && abs(it.y - cy) <= h * 0.20f }
        val rightMid = pts.filter { it.x >= maxX - w * 0.18f && abs(it.y - cy) <= h * 0.20f }
        if (leftMid.isNotEmpty() && rightMid.isNotEmpty()) {
            val leftNotch = leftMid.maxOf { it.x } - minX
            val rightNotch = maxX - rightMid.minOf { it.x }
            if (leftNotch >= w * 0.08f && rightNotch >= w * 0.08f) {
                return RecognizedShaperKind.RIBBON_BANNER
            }
        }
    }

    // 6. Signpost
    if (w >= h * 1.35f && cornerCount == 5 && areaRatio in 0.65f..0.90f) {
        val rightBand = pts.filter { it.x >= maxX - w * 0.18f }
        val leftBand = pts.filter { it.x <= minX + w * 0.12f }
        if (rightBand.isNotEmpty() && leftBand.isNotEmpty()) {
            val rightSpan = (rightBand.maxOf { it.y } - rightBand.minOf { it.y }) / h
            val leftSpan = (leftBand.maxOf { it.y } - leftBand.minOf { it.y }) / h
            if (rightSpan <= 0.42f && leftSpan >= 0.72f) {
                return RecognizedShaperKind.SIGNPOST
            }
        }
    }

    // 7. Curved Sign
    if (w >= h * 1.55f && areaRatio in 0.42f..0.72f && rectErr > 0.16f && cornerCount in 5..12) {
        val leftAvgY = pts.filter { it.x <= minX + w * 0.20f }.map { it.y }.average().toFloat()
        val midAvgY = pts.filter { abs(it.x - cx) <= w * 0.20f }.map { it.y }.average().toFloat()
        val rightAvgY = pts.filter { it.x >= maxX - w * 0.20f }.map { it.y }.average().toFloat()
        if (abs(leftAvgY - rightAvgY) <= h * 0.22f && abs(midAvgY - (leftAvgY + rightAvgY) * 0.5f) >= h * 0.20f) {
            return RecognizedShaperKind.CURVED_SIGN
        }
    }

    // 8. Arrow / Double Arrow / Vertical Arrow
    if (w >= h * 1.35f && cornerCount in 6..12) {
        val leftBand = pts.filter { it.x <= minX + w * 0.22f }
        val rightBand = pts.filter { it.x >= maxX - w * 0.22f }
        val midBand = pts.filter { abs(it.x - cx) <= w * 0.22f }
        if (leftBand.isNotEmpty() && rightBand.isNotEmpty() && midBand.isNotEmpty()) {
            val leftSpan = (leftBand.maxOf { it.y } - leftBand.minOf { it.y }) / h
            val rightSpan = (rightBand.maxOf { it.y } - rightBand.minOf { it.y }) / h
            val midSpan = (midBand.maxOf { it.y } - midBand.minOf { it.y }) / h
            if (leftSpan <= 0.48f && rightSpan <= 0.48f && midSpan <= 0.72f && areaRatio < 0.68f) {
                return RecognizedShaperKind.DOUBLE_ARROW
            }
            if ((rightSpan <= 0.40f && leftSpan <= 0.68f && areaRatio < 0.72f) ||
                (leftSpan <= 0.40f && rightSpan <= 0.68f && areaRatio < 0.72f)
            ) {
                return RecognizedShaperKind.ARROW
            }
        }
    }
    if (h >= w * 1.35f && cornerCount in 6..10) {
        val topBand = pts.filter { it.y <= minY + h * 0.22f }
        val botBand = pts.filter { it.y >= maxY - h * 0.22f }
        if (topBand.isNotEmpty() && botBand.isNotEmpty()) {
            val topSpan = (topBand.maxOf { it.x } - topBand.minOf { it.x }) / w
            val botSpan = (botBand.maxOf { it.x } - botBand.minOf { it.x }) / w
            if ((topSpan <= 0.40f && botSpan <= 0.68f && areaRatio < 0.72f) ||
                (botSpan <= 0.40f && topSpan <= 0.68f && areaRatio < 0.72f)
            ) {
                return RecognizedShaperKind.VERTICAL_ARROW
            }
        }
    }

    // 9. Closed Lightning Bolt
    if (h >= w * 0.72f && cornerCount in 5..16 && areaRatio in 0.14f..0.72f) {
        val topSpan = pts.filter { it.y <= minY + h * 0.20f }.let {
            if (it.isEmpty()) 1f else (it.maxOf { p -> p.x } - it.minOf { p -> p.x }) / w
        }
        val botSpan = pts.filter { it.y >= maxY - h * 0.20f }.let {
            if (it.isEmpty()) 1f else (it.maxOf { p -> p.x } - it.minOf { p -> p.x }) / w
        }
        val midLeftPts = pts.filter { it.y in (minY + h * 0.26f)..(minY + h * 0.68f) && it.x < cx }
        val midRightPts = pts.filter { it.y in (minY + h * 0.26f)..(minY + h * 0.68f) && it.x > cx }
        if (topSpan <= 0.72f && botSpan <= 0.56f && normCv >= 0.12f && midLeftPts.isNotEmpty() && midRightPts.isNotEmpty()) {
            return RecognizedShaperKind.LIGHTNING
        }
    }

    return null
}


internal fun ShaperEngine.detectOpenArrowGesture(
    pts: List<ShaperPoint>,
    w: Float,
    h: Float,
    diag: Float
): RecognizedShaperKind? {
    if (pts.size < 6) return null
    val simp = rdp(pts, diag * 0.055f)
    if (simp.size !in 3..7) return null
    val last = simp.last()
    val prev = simp[simp.lastIndex - 1]
    val prev2 = simp[simp.lastIndex - 2]
    val v1x = prev.x - prev2.x
    val v1y = prev.y - prev2.y
    val v2x = last.x - prev.x
    val v2y = last.y - prev.y
    val l1 = hypot(v1x, v1y).coerceAtLeast(0.001f)
    val l2 = hypot(v2x, v2y).coerceAtLeast(0.001f)
    val cosA = (v1x * v2x + v1y * v2y) / (l1 * l2)
    if (cosA < -0.15f && l2 in (diag * 0.10f)..(diag * 0.52f) && l1 >= diag * 0.28f) {
        return if (h > w * 1.25f) RecognizedShaperKind.VERTICAL_ARROW else RecognizedShaperKind.ARROW
    }
    return null
}


internal fun ShaperEngine.detectStarRadialProfile(
    pts: List<ShaperPoint>,
    cx: Float,
    cy: Float,
    normCv: Float,
    cornerCount: Int,
    simplified: List<ShaperPoint>
): Boolean {
    if (normCv < 0.16f) return false
    if (cornerCount in 8..14) {
        var alternations = 0
        for (i in simplified.indices) {
            val prev = simplified[(i - 1 + cornerCount) % cornerCount]
            val curr = simplified[i]
            val next = simplified[(i + 1) % cornerCount]
            val rPrev = hypot(prev.x - cx, prev.y - cy)
            val rCurr = hypot(curr.x - cx, curr.y - cy)
            val rNext = hypot(next.x - cx, next.y - cy)
            if ((rCurr > rPrev * 1.14f && rCurr > rNext * 1.14f) ||
                (rCurr < rPrev * 0.86f && rCurr < rNext * 0.86f)
            ) {
                alternations++
            }
        }
        if (alternations >= 6) return true
    }
    if (pts.size < 20) return false
    val radii = FloatArray(pts.size) { hypot(pts[it].x - cx, pts[it].y - cy) }
    val step = max(2, pts.size / 28)
    var peaks = 0
    var valleys = 0
    var i = 0
    while (i < radii.size) {
        val prev = radii[(i - step + radii.size) % radii.size]
        val curr = radii[i]
        val next = radii[(i + step) % radii.size]
        if (curr > prev * 1.15f && curr > next * 1.15f) peaks++
        else if (curr < prev * 0.85f && curr < next * 0.85f) valleys++
        i += max(1, step / 2)
    }
    return peaks in 4..8 && valleys in 4..8
}
