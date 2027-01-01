package com.tzerone.tzphotoedit.engine

import android.graphics.Path
import android.util.LruCache
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.ShapeLayer
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

/**
 * Pure 2D vector Live Corners engine (Adobe Illustrator-style non-destructive corner rounding).
 *
 * Works on every ShapeLayer type:
 * - Basic bounded shapes (RECT, TRI1, TRI2, DIAMOND, PENT, HEX, OCT, STAR, LIGHTNING, ARROW,
 *   DARROW, VARROW, EXIT, POST, HEART, DROP, ARC, CPOST, BUBBLE1, BUBBLE2)
 * - CUSTOM_PATH shapes from Shaper, Shape Builder (Merge/Subtract/Cut), and SVG imports
 * - Multi-contour shapes with holes and disconnected parts
 *
 * Smooth curves and straight edges are preserved; only true sharp corners (turn angle > 12°)
 * are rounded, and each corner's trim distance is mathematically clamped so adjacent corners
 * never overlap or invert.
 */
object ShapeCornerRadiusEngine {

    /** Dot-product threshold for corner detection: cos(12°) ≈ 0.97815. */
    private const val CORNER_DOT_THRESHOLD = 0.97815f
    private const val MIN_SEG_LEN = 0.6f
    private const val MIN_TRIM_SUM_FRAC = 0.96f
    private const val KAPPA_4_3 = 4f / 3f

    data class CornerCapability(
        val supported: Boolean,
        val cornerCount: Int,
        val maxRadius: Int,
        val disabledReason: String? = null
    )

    private sealed class Seg {
        abstract val x0: Float
        abstract val y0: Float
        abstract val x1: Float
        abstract val y1: Float
        abstract val approxLen: Float

        /** Unit vector pointing FROM start INTO the segment. */
        abstract fun startTangent(): Pair<Float, Float>

        /** Unit vector pointing FROM end BACK INTO the segment (towards start). */
        abstract fun endBackTangent(): Pair<Float, Float>

        data class Line(
            override val x0: Float,
            override val y0: Float,
            override val x1: Float,
            override val y1: Float
        ) : Seg() {
            override val approxLen: Float = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
            override fun startTangent(): Pair<Float, Float> = norm(x1 - x0, y1 - y0)
            override fun endBackTangent(): Pair<Float, Float> = norm(x0 - x1, y0 - y1)
        }

        data class Quad(
            override val x0: Float,
            override val y0: Float,
            val cx: Float,
            val cy: Float,
            override val x1: Float,
            override val y1: Float
        ) : Seg() {
            override val approxLen: Float = run {
                val chord = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                val net = hypot((cx - x0).toDouble(), (cy - y0).toDouble()).toFloat() +
                    hypot((x1 - cx).toDouble(), (y1 - cy).toDouble()).toFloat()
                (chord + net) * 0.5f
            }

            override fun startTangent(): Pair<Float, Float> {
                val dx = cx - x0
                val dy = cy - y0
                return if (dx * dx + dy * dy > 1e-4f) norm(dx, dy) else norm(x1 - x0, y1 - y0)
            }

            override fun endBackTangent(): Pair<Float, Float> {
                val dx = cx - x1
                val dy = cy - y1
                return if (dx * dx + dy * dy > 1e-4f) norm(dx, dy) else norm(x0 - x1, y0 - y1)
            }
        }

        data class Cubic(
            override val x0: Float,
            override val y0: Float,
            val c1x: Float,
            val c1y: Float,
            val c2x: Float,
            val c2y: Float,
            override val x1: Float,
            override val y1: Float
        ) : Seg() {
            override val approxLen: Float = run {
                val chord = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
                val net = hypot((c1x - x0).toDouble(), (c1y - y0).toDouble()).toFloat() +
                    hypot((c2x - c1x).toDouble(), (c2y - c1y).toDouble()).toFloat() +
                    hypot((x1 - c2x).toDouble(), (y1 - c2y).toDouble()).toFloat()
                (chord + net) * 0.5f
            }

            override fun startTangent(): Pair<Float, Float> {
                val d1 = (c1x - x0) * (c1x - x0) + (c1y - y0) * (c1y - y0)
                if (d1 > 1e-4f) return norm(c1x - x0, c1y - y0)
                val d2 = (c2x - x0) * (c2x - x0) + (c2y - y0) * (c2y - y0)
                if (d2 > 1e-4f) return norm(c2x - x0, c2y - y0)
                return norm(x1 - x0, y1 - y0)
            }

            override fun endBackTangent(): Pair<Float, Float> {
                val d1 = (c2x - x1) * (c2x - x1) + (c2y - y1) * (c2y - y1)
                if (d1 > 1e-4f) return norm(c2x - x1, c2y - y1)
                val d2 = (c1x - x1) * (c1x - x1) + (c1y - y1) * (c1y - y1)
                if (d2 > 1e-4f) return norm(c1x - x1, c1y - y1)
                return norm(x0 - x1, y0 - y1)
            }
        }
    }

    private class Contour(val segs: List<Seg>, val closed: Boolean) {
        /** For vertex i (start of segs[i]), true if it joins segs[prev] and segs[i] at a sharp angle. */
        val isSharpCorner: BooleanArray = BooleanArray(segs.size)
        val interiorAngle: FloatArray = FloatArray(segs.size)
        val cornerQuadrant: IntArray = IntArray(segs.size)
        val sharpCount: Int

        init {
            var count = 0
            val n = segs.size
            for (i in 0 until n) {
                val segNext = segs[i]
                cornerQuadrant[i] = quadrantIndex(segNext.x0, segNext.y0)
                if (i == 0 && !closed) continue
                val prevIdx = if (i == 0) n - 1 else i - 1
                val segPrev = segs[prevIdx]
                if (segPrev.approxLen < MIN_SEG_LEN || segNext.approxLen < MIN_SEG_LEN) continue
                val (ux, uy) = segPrev.endBackTangent()
                val (vx, vy) = segNext.startTangent()
                // incoming direction points TOWARD vertex: (-ux, -uy)
                // outgoing direction points AWAY from vertex: (vx, vy)
                val turnDot = (-ux * vx + -uy * vy).coerceIn(-1f, 1f)
                if (turnDot < CORNER_DOT_THRESHOLD) {
                    val alphaDot = (ux * vx + uy * vy).coerceIn(-1f, 1f)
                    val alpha = acos(alphaDot.toDouble()).toFloat().coerceIn(0.05f, (PI - 0.05).toFloat())
                    isSharpCorner[i] = true
                    interiorAngle[i] = alpha
                    count++
                }
            }
            sharpCount = count
        }
    }

    private class CompiledContourSet(val contours: List<Contour>, val totalSharpCorners: Int)

    private val customContourCache = object : LruCache<String, CompiledContourSet>(256) {}

    private fun norm(dx: Float, dy: Float): Pair<Float, Float> {
        val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
        return if (len < 1e-5f) Pair(0f, 0f) else Pair(dx / len, dy / len)
    }

    private fun quadrantIndex(x: Float, y: Float): Int = when {
        x < 0f && y < 0f -> 0 // TL
        x >= 0f && y < 0f -> 1 // TR
        x >= 0f && y >= 0f -> 2 // BR
        else -> 3 // BL
    }

    /**
     * Checks whether [layer] has any sharp corners that can be rounded.
     * Always safe to call on empty, tiny, or malformed shapes.
     */
    fun analyzeShapeCorners(layer: ShapeLayer): CornerCapability {
        val minDim = min(layer.width, layer.height)
        val defaultMax = (minDim / 2f).roundToInt().coerceAtLeast(1)
        if (layer.width < 2f || layer.height < 2f) {
            return CornerCapability(
                supported = false,
                cornerCount = 0,
                maxRadius = 1,
                disabledReason = "Shape is too small to round"
            )
        }
        return when (layer.shapeLabel) {
            BoundedShapeLabel.LINE -> CornerCapability(
                supported = false,
                cornerCount = 0,
                maxRadius = 1,
                disabledReason = "Line has no corners to round"
            )
            BoundedShapeLabel.OVAL, BoundedShapeLabel.BUBBLE3 -> CornerCapability(
                supported = false,
                cornerCount = 0,
                maxRadius = 1,
                disabledReason = "No sharp corners on this shape"
            )
            BoundedShapeLabel.RECT -> CornerCapability(
                supported = true,
                cornerCount = 4,
                maxRadius = defaultMax
            )
            BoundedShapeLabel.CUSTOM_PATH -> {
                val cvp = layer.customVectorPath
                if (cvp == null || cvp.commands.isBlank()) {
                    return CornerCapability(
                        supported = false,
                        cornerCount = 0,
                        maxRadius = 1,
                        disabledReason = "Empty vector path"
                    )
                }
                val set = getOrCompileContours(cvp.commands, layer.width, layer.height)
                if (set.totalSharpCorners <= 0) {
                    CornerCapability(
                        supported = false,
                        cornerCount = 0,
                        maxRadius = 1,
                        disabledReason = "No sharp corners on this shape"
                    )
                } else {
                    CornerCapability(
                        supported = true,
                        cornerCount = set.totalSharpCorners,
                        maxRadius = defaultMax
                    )
                }
            }
            else -> {
                val tokens = buildBoundedShapeTokens(layer.shapeLabel, layer.width, layer.height)
                val set = compileContours(tokens, 1f, 1f)
                if (set.totalSharpCorners <= 0) {
                    CornerCapability(
                        supported = false,
                        cornerCount = 0,
                        maxRadius = 1,
                        disabledReason = "No sharp corners on this shape"
                    )
                } else {
                    CornerCapability(
                        supported = true,
                        cornerCount = set.totalSharpCorners,
                        maxRadius = defaultMax
                    )
                }
            }
        }
    }

    /**
     * Resolves the 4 effective corner radii (TL, TR, BR, BL) in px for [layer].
     * Supports both legacy uniform percentage (`cornerRadius`) and explicit per-corner (`cornerRadii`).
     */
    fun resolveEffectiveRadii(layer: ShapeLayer): FloatArray {
        val maxR = (min(layer.width, layer.height) / 2f).coerceAtLeast(1f)
        val out = FloatArray(4)
        val raw = layer.cornerRadii
        if (raw != null && raw.size == 4) {
            for (i in 0..3) {
                val on = layer.cornerEnabled.getOrElse(i) { true }
                out[i] = if (on) raw[i].coerceIn(0f, maxR) else 0f
            }
        } else if (layer.cornerRadius > 0) {
            val uniform = ((layer.cornerRadius.coerceIn(0, 100) / 100f) * maxR).coerceIn(0f, maxR)
            for (i in 0..3) {
                val on = layer.cornerEnabled.getOrElse(i) { true }
                out[i] = if (on) uniform else 0f
            }
        }
        return out
    }

    fun hasAnyRounding(radii: FloatArray): Boolean {
        return radii[0] > 0.25f || radii[1] > 0.25f || radii[2] > 0.25f || radii[3] > 0.25f
    }

    /**
     * Non-destructively rounds the corners of a CUSTOM_PATH command string into [outPath].
     * Returns true if at least one corner was rounded and written to [outPath].
     */
    fun buildRoundedCustomPathInto(
        outPath: Path,
        commands: String,
        fillEvenOdd: Boolean,
        w: Float,
        h: Float,
        radii: FloatArray
    ): Boolean {
        if (!hasAnyRounding(radii) || commands.isBlank()) return false
        val set = getOrCompileContours(commands, w, h)
        if (set.totalSharpCorners <= 0) return false
        outPath.reset()
        outPath.fillType = if (fillEvenOdd) Path.FillType.EVEN_ODD else Path.FillType.WINDING
        emitRoundedContoursToPath(outPath, set.contours, radii)
        return true
    }

    /**
     * Non-destructively rounds the corners of a non-RECT bounded shape into [outPath].
     * Returns true if the shape has sharp corners and was written to [outPath].
     */
    fun buildRoundedBoundedShapePathInto(
        outPath: Path,
        label: BoundedShapeLabel,
        w: Float,
        h: Float,
        radii: FloatArray
    ): Boolean {
        if (!hasAnyRounding(radii)) return false
        if (label == BoundedShapeLabel.RECT ||
            label == BoundedShapeLabel.OVAL ||
            label == BoundedShapeLabel.BUBBLE3 ||
            label == BoundedShapeLabel.LINE
        ) {
            return false
        }
        val tokens = buildBoundedShapeTokens(label, w, h)
        if (tokens.isEmpty()) return false
        val set = compileContours(tokens, 1f, 1f)
        if (set.totalSharpCorners <= 0) return false
        outPath.reset()
        emitRoundedContoursToPath(outPath, set.contours, radii)
        return true
    }

    /**
     * Builds rounded SVG path tokens for a [ShapeLayer] so SVG export matches the canvas exactly.
     * Returns null if no rounding is active or if the shape has no sharp corners.
     */
    fun buildRoundedPathTokens(layer: ShapeLayer): List<PathToken>? {
        val radii = resolveEffectiveRadii(layer)
        if (!hasAnyRounding(radii)) return null
        val set = when (layer.shapeLabel) {
            BoundedShapeLabel.CUSTOM_PATH -> {
                val cvp = layer.customVectorPath ?: return null
                if (cvp.commands.isBlank()) return null
                getOrCompileContours(cvp.commands, layer.width, layer.height)
            }
            BoundedShapeLabel.RECT,
            BoundedShapeLabel.OVAL,
            BoundedShapeLabel.BUBBLE3,
            BoundedShapeLabel.LINE -> return null
            else -> {
                val tokens = buildBoundedShapeTokens(layer.shapeLabel, layer.width, layer.height)
                compileContours(tokens, 1f, 1f)
            }
        }
        if (set.totalSharpCorners <= 0) return null
        return emitRoundedContoursToTokens(set.contours, radii)
    }

    private fun getOrCompileContours(commands: String, w: Float, h: Float): CompiledContourSet {
        val safeW = w.coerceAtLeast(0.1f)
        val safeH = h.coerceAtLeast(0.1f)
        val qW = (safeW * 10f).roundToInt()
        val qH = (safeH * 10f).roundToInt()
        val cacheable = commands.length <= 24576
        val key = if (cacheable) "${commands.hashCode()}:${commands.length}:${qW}x${qH}" else ""
        if (cacheable) {
            customContourCache.get(key)?.let { return it }
        }
        val tokens = MultiSelectAndArtboardMath.parsePathCommands(commands)
        val set = compileContours(tokens, safeW, safeH)
        if (cacheable) {
            customContourCache.put(key, set)
        }
        return set
    }

    private fun compileContours(tokens: List<PathToken>, scaleX: Float, scaleY: Float): CompiledContourSet {
        val contours = ArrayList<Contour>()
        var currentSegs = ArrayList<Seg>()
        var startX = 0f
        var startY = 0f
        var curX = 0f
        var curY = 0f
        var hasMove = false

        fun flush(closed: Boolean) {
            if (closed && hasMove) {
                val dist = hypot((curX - startX).toDouble(), (curY - startY).toDouble()).toFloat()
                if (dist >= MIN_SEG_LEN) {
                    currentSegs.add(Seg.Line(curX, curY, startX, startY))
                }
            }
            if (currentSegs.isNotEmpty()) {
                contours.add(Contour(currentSegs, closed))
                currentSegs = ArrayList()
            }
            hasMove = false
        }

        for (tok in tokens) {
            when (tok) {
                is PathToken.MoveTo -> {
                    if (hasMove) flush(closed = false)
                    startX = tok.x * scaleX
                    startY = tok.y * scaleY
                    curX = startX
                    curY = startY
                    hasMove = true
                }
                is PathToken.LineTo -> {
                    val nx = tok.x * scaleX
                    val ny = tok.y * scaleY
                    val seg = Seg.Line(curX, curY, nx, ny)
                    if (seg.approxLen >= MIN_SEG_LEN) {
                        currentSegs.add(seg)
                        curX = nx
                        curY = ny
                    }
                }
                is PathToken.QuadTo -> {
                    val cx = tok.cx * scaleX
                    val cy = tok.cy * scaleY
                    val nx = tok.x * scaleX
                    val ny = tok.y * scaleY
                    val seg = Seg.Quad(curX, curY, cx, cy, nx, ny)
                    if (seg.approxLen >= MIN_SEG_LEN) {
                        currentSegs.add(seg)
                        curX = nx
                        curY = ny
                    }
                }
                is PathToken.CubicTo -> {
                    val c1x = tok.c1x * scaleX
                    val c1y = tok.c1y * scaleY
                    val c2x = tok.c2x * scaleX
                    val c2y = tok.c2y * scaleY
                    val nx = tok.x * scaleX
                    val ny = tok.y * scaleY
                    val seg = Seg.Cubic(curX, curY, c1x, c1y, c2x, c2y, nx, ny)
                    if (seg.approxLen >= MIN_SEG_LEN) {
                        currentSegs.add(seg)
                        curX = nx
                        curY = ny
                    }
                }
                PathToken.Close -> {
                    flush(closed = true)
                }
            }
        }
        if (hasMove) flush(closed = false)
        var total = 0
        for (c in contours) total += c.sharpCount
        return CompiledContourSet(contours, total)
    }

    private fun computeClampedTrimDistances(contour: Contour, radii: FloatArray): FloatArray {
        val n = contour.segs.size
        val trim = FloatArray(n)
        for (i in 0 until n) {
            if (!contour.isSharpCorner[i]) continue
            val rReq = radii[contour.cornerQuadrant[i]]
            if (rReq <= 0.25f) continue
            val alpha = contour.interiorAngle[i]
            val tanHalf = tan((alpha * 0.5f).toDouble()).toFloat()
            if (tanHalf <= 1e-4f) continue
            trim[i] = (rReq / tanHalf).coerceAtLeast(0f)
        }
        // Clamp along every segment so dStart + dEnd <= 0.96 * segLen
        for (i in 0 until n) {
            val segLen = contour.segs[i].approxLen
            val endIdx = if (i == n - 1) {
                if (contour.closed) 0 else -1
            } else {
                i + 1
            }
            val dStart = trim[i]
            val dEnd = if (endIdx >= 0) trim[endIdx] else 0f
            val sum = dStart + dEnd
            val maxSum = segLen * MIN_TRIM_SUM_FRAC
            if (sum > maxSum && sum > 1e-4f) {
                val scale = maxSum / sum
                trim[i] = dStart * scale
                if (endIdx >= 0) trim[endIdx] = dEnd * scale
            }
        }
        return trim
    }

    private inline fun emitContour(
        contour: Contour,
        radii: FloatArray,
        moveTo: (Float, Float) -> Unit,
        lineTo: (Float, Float) -> Unit,
        quadTo: (Float, Float, Float, Float) -> Unit,
        cubicTo: (Float, Float, Float, Float, Float, Float) -> Unit,
        close: () -> Unit
    ) {
        val segs = contour.segs
        val n = segs.size
        if (n == 0) return
        val trim = computeClampedTrimDistances(contour, radii)
        var started = false

        for (i in 0 until n) {
            val seg = segs[i]
            val len = seg.approxLen.coerceAtLeast(1e-4f)
            val dStart = trim[i]
            val endIdx = if (i == n - 1) {
                if (contour.closed) 0 else -1
            } else {
                i + 1
            }
            val dEnd = if (endIdx >= 0) trim[endIdx] else 0f
            val t0 = (dStart / len).coerceIn(0f, 0.49f)
            val t1 = (1f - dEnd / len).coerceIn(t0, 1f)

            val trimmed = sliceSegment(seg, t0, t1)

            if (!started) {
                moveTo(trimmed.x0, trimmed.y0)
                started = true
            } else if (dStart > 0.2f && contour.isSharpCorner[i]) {
                val prevIdx = if (i == 0) n - 1 else i - 1
                val prevSeg = segs[prevIdx]
                if (prevSeg is Seg.Line && seg is Seg.Line) {
                    val alpha = contour.interiorAngle[i]
                    val theta = (PI - alpha).toFloat()
                    val rEff = dStart * tan((alpha * 0.5f).toDouble()).toFloat()
                    val k = KAPPA_4_3 * tan((theta * 0.25f).toDouble()).toFloat() * rEff
                    val (ux, uy) = prevSeg.endBackTangent()
                    val (vx, vy) = seg.startTangent()
                    val pInX = seg.x0 + ux * dStart
                    val pInY = seg.y0 + uy * dStart
                    val c1x = pInX - ux * k
                    val c1y = pInY - uy * k
                    val pOutX = seg.x0 + vx * dStart
                    val pOutY = seg.y0 + vy * dStart
                    val c2x = pOutX - vx * k
                    val c2y = pOutY - vy * k
                    cubicTo(c1x, c1y, c2x, c2y, pOutX, pOutY)
                } else {
                    quadTo(seg.x0, seg.y0, trimmed.x0, trimmed.y0)
                }
            }

            // Emit the trimmed body of the segment (skip degenerate zero-length stubs)
            if (trimmed.approxLen >= 0.05f) {
                when (trimmed) {
                    is Seg.Line -> lineTo(trimmed.x1, trimmed.y1)
                    is Seg.Quad -> quadTo(trimmed.cx, trimmed.cy, trimmed.x1, trimmed.y1)
                    is Seg.Cubic -> cubicTo(
                        trimmed.c1x, trimmed.c1y,
                        trimmed.c2x, trimmed.c2y,
                        trimmed.x1, trimmed.y1
                    )
                }
            }
        }

        // Closing corner fillet between last segment end and first segment start
        if (contour.closed && trim[0] > 0.2f && contour.isSharpCorner[0]) {
            val prevSeg = segs[n - 1]
            val nextSeg = segs[0]
            val dStart = trim[0]
            val startPt = sliceSegment(nextSeg, (dStart / nextSeg.approxLen.coerceAtLeast(1e-4f)).coerceIn(0f, 0.49f), 1f)
            if (prevSeg is Seg.Line && nextSeg is Seg.Line) {
                val alpha = contour.interiorAngle[0]
                val theta = (PI - alpha).toFloat()
                val rEff = dStart * tan((alpha * 0.5f).toDouble()).toFloat()
                val k = KAPPA_4_3 * tan((theta * 0.25f).toDouble()).toFloat() * rEff
                val (ux, uy) = prevSeg.endBackTangent()
                val (vx, vy) = nextSeg.startTangent()
                val pInX = nextSeg.x0 + ux * dStart
                val pInY = nextSeg.y0 + uy * dStart
                val c1x = pInX - ux * k
                val c1y = pInY - uy * k
                val pOutX = nextSeg.x0 + vx * dStart
                val pOutY = nextSeg.y0 + vy * dStart
                val c2x = pOutX - vx * k
                val c2y = pOutY - vy * k
                cubicTo(c1x, c1y, c2x, c2y, pOutX, pOutY)
            } else {
                quadTo(nextSeg.x0, nextSeg.y0, startPt.x0, startPt.y0)
            }
        }

        if (contour.closed) close()
    }

    private fun emitRoundedContoursToPath(outPath: Path, contours: List<Contour>, radii: FloatArray) {
        for (c in contours) {
            emitContour(
                contour = c,
                radii = radii,
                moveTo = { x, y -> outPath.moveTo(x, y) },
                lineTo = { x, y -> outPath.lineTo(x, y) },
                quadTo = { cx, cy, x, y -> outPath.quadTo(cx, cy, x, y) },
                cubicTo = { c1x, c1y, c2x, c2y, x, y -> outPath.cubicTo(c1x, c1y, c2x, c2y, x, y) },
                close = { outPath.close() }
            )
        }
    }

    private fun emitRoundedContoursToTokens(contours: List<Contour>, radii: FloatArray): List<PathToken> {
        val out = ArrayList<PathToken>()
        for (c in contours) {
            emitContour(
                contour = c,
                radii = radii,
                moveTo = { x, y -> out.add(PathToken.MoveTo(x, y)) },
                lineTo = { x, y -> out.add(PathToken.LineTo(x, y)) },
                quadTo = { cx, cy, x, y -> out.add(PathToken.QuadTo(cx, cy, x, y)) },
                cubicTo = { c1x, c1y, c2x, c2y, x, y -> out.add(PathToken.CubicTo(c1x, c1y, c2x, c2y, x, y)) },
                close = { out.add(PathToken.Close) }
            )
        }
        return out
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    /** Exact De Casteljau sub-segment slicing for t in [t0, t1] ⊆ [0, 1]. */
    private fun sliceSegment(seg: Seg, t0: Float, t1: Float): Seg {
        if (t0 <= 1e-4f && t1 >= 0.9999f) return seg
        return when (seg) {
            is Seg.Line -> Seg.Line(
                lerp(seg.x0, seg.x1, t0),
                lerp(seg.y0, seg.y1, t0),
                lerp(seg.x0, seg.x1, t1),
                lerp(seg.y0, seg.y1, t1)
            )
            is Seg.Quad -> {
                val after = splitQuadRight(seg, t0)
                val u = if (1f - t0 > 1e-4f) ((t1 - t0) / (1f - t0)).coerceIn(0f, 1f) else 0f
                splitQuadLeft(after, u)
            }
            is Seg.Cubic -> {
                val after = splitCubicRight(seg, t0)
                val u = if (1f - t0 > 1e-4f) ((t1 - t0) / (1f - t0)).coerceIn(0f, 1f) else 0f
                splitCubicLeft(after, u)
            }
        }
    }

    private fun splitQuadRight(s: Seg.Quad, t: Float): Seg.Quad {
        val x01 = lerp(s.x0, s.cx, t)
        val y01 = lerp(s.y0, s.cy, t)
        val x12 = lerp(s.cx, s.x1, t)
        val y12 = lerp(s.cy, s.y1, t)
        val x012 = lerp(x01, x12, t)
        val y012 = lerp(y01, y12, t)
        return Seg.Quad(x012, y012, x12, y12, s.x1, s.y1)
    }

    private fun splitQuadLeft(s: Seg.Quad, t: Float): Seg.Quad {
        val x01 = lerp(s.x0, s.cx, t)
        val y01 = lerp(s.y0, s.cy, t)
        val x12 = lerp(s.cx, s.x1, t)
        val y12 = lerp(s.cy, s.y1, t)
        val x012 = lerp(x01, x12, t)
        val y012 = lerp(y01, y12, t)
        return Seg.Quad(s.x0, s.y0, x01, y01, x012, y012)
    }

    private fun splitCubicRight(s: Seg.Cubic, t: Float): Seg.Cubic {
        val x01 = lerp(s.x0, s.c1x, t); val y01 = lerp(s.y0, s.c1y, t)
        val x12 = lerp(s.c1x, s.c2x, t); val y12 = lerp(s.c1y, s.c2y, t)
        val x23 = lerp(s.c2x, s.x1, t); val y23 = lerp(s.c2y, s.y1, t)
        val x012 = lerp(x01, x12, t); val y012 = lerp(y01, y12, t)
        val x123 = lerp(x12, x23, t); val y123 = lerp(y12, y23, t)
        val x0123 = lerp(x012, x123, t); val y0123 = lerp(y012, y123, t)
        return Seg.Cubic(x0123, y0123, x123, y123, x23, y23, s.x1, s.y1)
    }

    private fun splitCubicLeft(s: Seg.Cubic, t: Float): Seg.Cubic {
        val x01 = lerp(s.x0, s.c1x, t); val y01 = lerp(s.y0, s.c1y, t)
        val x12 = lerp(s.c1x, s.c2x, t); val y12 = lerp(s.c1y, s.c2y, t)
        val x23 = lerp(s.c2x, s.x1, t); val y23 = lerp(s.c2y, s.y1, t)
        val x012 = lerp(x01, x12, t); val y012 = lerp(y01, y12, t)
        val x123 = lerp(x12, x23, t); val y123 = lerp(y12, y23, t)
        val x0123 = lerp(x012, x123, t); val y0123 = lerp(y012, y123, t)
        return Seg.Cubic(s.x0, s.y0, x01, y01, x012, y012, x0123, y0123)
    }

    /**
     * Exact token representation of bounded shapes matching [ShapePathBuilder.buildBoundedShapePathInto].
     */
    private fun buildBoundedShapeTokens(label: BoundedShapeLabel, w: Float, h: Float): List<PathToken> {
        val hw = w / 2f
        val hh = h / 2f
        val out = ArrayList<PathToken>(16)

        fun poly(sides: Int, startAngleDeg: Double) {
            for (i in 0 until sides) {
                val a = (startAngleDeg + i * (360.0 / sides)) * PI / 180.0
                val px = (cos(a) * hw).toFloat()
                val py = (sin(a) * hh).toFloat()
                if (i == 0) out.add(PathToken.MoveTo(px, py)) else out.add(PathToken.LineTo(px, py))
            }
            out.add(PathToken.Close)
        }

        when (label) {
            BoundedShapeLabel.TRI1 -> {
                out.add(PathToken.MoveTo(0f, -hh))
                out.add(PathToken.LineTo(hw, hh))
                out.add(PathToken.LineTo(-hw, hh))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.TRI2 -> {
                out.add(PathToken.MoveTo(-hw, -hh))
                out.add(PathToken.LineTo(hw, hh))
                out.add(PathToken.LineTo(-hw, hh))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.DIAMOND -> {
                out.add(PathToken.MoveTo(0f, -hh))
                out.add(PathToken.LineTo(hw, 0f))
                out.add(PathToken.LineTo(0f, hh))
                out.add(PathToken.LineTo(-hw, 0f))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.PENT -> poly(5, -90.0)
            BoundedShapeLabel.HEX -> poly(6, -90.0)
            BoundedShapeLabel.OCT -> poly(8, -67.5)
            BoundedShapeLabel.STAR -> {
                val points = 5
                val innerRx = hw * 0.42f
                val innerRy = hh * 0.42f
                for (i in 0 until points * 2) {
                    val angle = (-90.0 + i * 36.0) * PI / 180.0
                    val rx = if (i % 2 == 0) hw else innerRx
                    val ry = if (i % 2 == 0) hh else innerRy
                    val px = (cos(angle) * rx).toFloat()
                    val py = (sin(angle) * ry).toFloat()
                    if (i == 0) out.add(PathToken.MoveTo(px, py)) else out.add(PathToken.LineTo(px, py))
                }
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.HEART -> {
                out.add(PathToken.MoveTo(0f, hh * 0.85f))
                out.add(PathToken.CubicTo(-hw * 1.1f, hh * 0.15f, -hw * 0.95f, -hh * 0.85f, 0f, -hh * 0.3f))
                out.add(PathToken.CubicTo(hw * 0.95f, -hh * 0.85f, hw * 1.1f, hh * 0.15f, 0f, hh * 0.85f))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.LIGHTNING -> {
                out.add(PathToken.MoveTo(hw * 0.15f, -hh))
                out.add(PathToken.LineTo(-hw * 0.55f, hh * 0.08f))
                out.add(PathToken.LineTo(0f, hh * 0.08f))
                out.add(PathToken.LineTo(-hw * 0.2f, hh))
                out.add(PathToken.LineTo(hw * 0.55f, -hh * 0.08f))
                out.add(PathToken.LineTo(0f, -hh * 0.08f))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.DROP -> {
                out.add(PathToken.MoveTo(0f, -hh))
                out.add(PathToken.CubicTo(hw * 0.95f, hh * 0.1f, hw * 0.85f, hh, 0f, hh))
                out.add(PathToken.CubicTo(-hw * 0.85f, hh, -hw * 0.95f, hh * 0.1f, 0f, -hh))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.ARC -> {
                // Upper semicircle of rect(-hw, -hh, hw, hh * 3)
                val rx = hw
                val ry = hh * 2f
                val cy = hh
                val kx = rx * 0.5522848f
                val ky = ry * 0.5522848f
                out.add(PathToken.MoveTo(-hw, cy))
                out.add(PathToken.CubicTo(-hw, cy - ky, -kx, -hh, 0f, -hh))
                out.add(PathToken.CubicTo(kx, -hh, hw, cy - ky, hw, cy))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.ARROW -> {
                val shaftH = hh * 0.42f
                val headX = hw * 0.25f
                out.add(PathToken.MoveTo(-hw, -shaftH))
                out.add(PathToken.LineTo(headX, -shaftH))
                out.add(PathToken.LineTo(headX, -hh))
                out.add(PathToken.LineTo(hw, 0f))
                out.add(PathToken.LineTo(headX, hh))
                out.add(PathToken.LineTo(headX, shaftH))
                out.add(PathToken.LineTo(-hw, shaftH))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.DARROW -> {
                val shaftH = hh * 0.4f
                val lx = -hw * 0.35f
                val rx = hw * 0.35f
                out.add(PathToken.MoveTo(-hw, 0f))
                out.add(PathToken.LineTo(lx, -hh))
                out.add(PathToken.LineTo(lx, -shaftH))
                out.add(PathToken.LineTo(rx, -shaftH))
                out.add(PathToken.LineTo(rx, -hh))
                out.add(PathToken.LineTo(hw, 0f))
                out.add(PathToken.LineTo(rx, hh))
                out.add(PathToken.LineTo(rx, shaftH))
                out.add(PathToken.LineTo(lx, shaftH))
                out.add(PathToken.LineTo(lx, hh))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.VARROW -> {
                val shaftW = hw * 0.42f
                val headY = -hh * 0.2f
                out.add(PathToken.MoveTo(0f, -hh))
                out.add(PathToken.LineTo(hw, headY))
                out.add(PathToken.LineTo(shaftW, headY))
                out.add(PathToken.LineTo(shaftW, hh))
                out.add(PathToken.LineTo(-shaftW, hh))
                out.add(PathToken.LineTo(-shaftW, headY))
                out.add(PathToken.LineTo(-hw, headY))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.BUBBLE1 -> {
                val boxBottom = hh * 0.55f
                out.add(PathToken.MoveTo(-hw, -hh))
                out.add(PathToken.LineTo(hw, -hh))
                out.add(PathToken.LineTo(hw, boxBottom))
                out.add(PathToken.LineTo(-hw * 0.05f, boxBottom))
                out.add(PathToken.LineTo(-hw * 0.5f, hh))
                out.add(PathToken.LineTo(-hw * 0.35f, boxBottom))
                out.add(PathToken.LineTo(-hw, boxBottom))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.BUBBLE2 -> {
                // Oval body with triangular speech tail
                val ovalBottom = hh * 0.6f
                val cy = (-hh + ovalBottom) * 0.5f
                val ry = (ovalBottom - (-hh)) * 0.5f
                val kx = hw * 0.5522848f
                val ky = ry * 0.5522848f
                out.add(PathToken.MoveTo(-hw, cy))
                out.add(PathToken.CubicTo(-hw, cy - ky, -kx, -hh, 0f, -hh))
                out.add(PathToken.CubicTo(kx, -hh, hw, cy - ky, hw, cy))
                out.add(PathToken.CubicTo(hw, cy + ky, kx, ovalBottom, 0f, ovalBottom))
                out.add(PathToken.LineTo(-hw * 0.5f, hh))
                out.add(PathToken.LineTo(-hw * 0.35f, ovalBottom))
                out.add(PathToken.CubicTo(-kx, ovalBottom, -hw, cy + ky, -hw, cy))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.EXIT -> {
                out.add(PathToken.MoveTo(-hw, -hh))
                out.add(PathToken.LineTo(hw * 0.65f, -hh))
                out.add(PathToken.LineTo(hw, 0f))
                out.add(PathToken.LineTo(hw * 0.65f, hh))
                out.add(PathToken.LineTo(-hw, hh))
                out.add(PathToken.LineTo(-hw * 0.72f, 0f))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.POST -> {
                out.add(PathToken.MoveTo(-hw, -hh))
                out.add(PathToken.LineTo(hw * 0.7f, -hh))
                out.add(PathToken.LineTo(hw, 0f))
                out.add(PathToken.LineTo(hw * 0.7f, hh))
                out.add(PathToken.LineTo(-hw, hh))
                out.add(PathToken.Close)
            }
            BoundedShapeLabel.CPOST -> {
                out.add(PathToken.MoveTo(-hw, -hh * 0.7f))
                out.add(PathToken.QuadTo(0f, -hh * 1.15f, hw, -hh * 0.7f))
                out.add(PathToken.LineTo(hw, hh * 0.7f))
                out.add(PathToken.QuadTo(0f, hh * 1.15f, -hw, hh * 0.7f))
                out.add(PathToken.Close)
            }
            else -> return emptyList()
        }
        return out
    }
}
