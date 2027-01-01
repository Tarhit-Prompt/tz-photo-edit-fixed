package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Matrix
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
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer

/**
 * Vector Mirror, Paint (freehand vector brush -> ShapeLayer), and Eraser (Path.Op.DIFFERENCE
 * against existing ShapeLayers) engine.
 *
 * All outputs are real, editable vector ShapeLayer objects compatible with Shape Builder,
 * Pathfinder, Edit Points, Color, Stroke, and SVG export.
 */
object MirrorAndVectorPaintEngine {

    private const val MAX_BRUSH_STAMPS = 160
    internal const val MAX_STROKE_POINTS = 400
    private const val MAX_PREVIEW_BRUSH_STAMPS = 120
    private const val MAX_PREVIEW_STROKE_POINTS = 360
    const val MIRROR_GROUP_NAME = "Mirror Group"
    const val MIRROR_ID_SUFFIX = "__mir"

    // Cached live preview paths reused across onDraw frames (prevents rebuild during zoom/pan)
    internal var cachedLiveKey: Long = 0L
    internal var cachedLivePath: Path? = null
    internal var cachedMirrorAxis: Float = Float.NaN
    internal var cachedMirrorPath: Path? = null

    fun clearLivePreviewCache() {
        cachedLiveKey = 0L
        cachedLivePath = null
        cachedMirrorAxis = Float.NaN
        cachedMirrorPath = null
    }

    /**
     * Simplifies freehand points by removing redundant close points and capping total count
     * so long strokes never stall the UI thread or inflate memory.
     */
    fun simplifyStrokePoints(points: List<PointF>, minDist: Float = 2.0f, maxPoints: Int = MAX_STROKE_POINTS): List<PointF> {
        if (points.size <= 2) return points
        val out = ArrayList<PointF>(minOf(points.size, maxPoints))
        out.add(points.first())
        val minSq = minDist * minDist
        for (i in 1 until points.lastIndex) {
            val prev = out.last()
            val cur = points[i]
            val dx = cur.x - prev.x
            val dy = cur.y - prev.y
            if (dx * dx + dy * dy >= minSq) {
                out.add(cur)
            }
        }
        out.add(points.last())
        if (out.size <= maxPoints) return out
        // Stable integer-stride thinning prevents every earlier point from shifting sideways on each frame
        val stride = ((out.size + maxPoints - 1) / maxPoints).coerceAtLeast(2)
        val capped = ArrayList<PointF>(maxPoints + 1)
        var idx = 0
        while (idx < out.lastIndex) {
            capped.add(out[idx])
            idx += stride
        }
        capped.add(out.last())
        return capped
    }

    /**
     * Returns a cached vector preview Path for the active stroke.
     * Reuses the cached Path on zoom/pan/redraw when inputs haven't changed.
     */
    /**
     * Pure-Kotlin (JVM-testable) Adobe Illustrator Fidelity / Smoothing pipeline.
     *
     * At 0% ("Accurate"), returns the raw coordinates unchanged.
     * Above 0% ("Smooth"), applies:
     * 1) Distance pre-filtering scaled to the smoothing level to strip micro-tremor jitter.
     * 2) Ramer-Douglas-Peucker (RDP) curve simplification to remove hand wobble.
     * 3) Chaikin corner-cutting subdivision passes while keeping start/end pinned.
     */
    fun smoothStrokeCoords(
        xs: FloatArray,
        ys: FloatArray,
        smoothingPercent: Int
    ): Pair<FloatArray, FloatArray> {
        val n = minOf(xs.size, ys.size)
        val s = smoothingPercent.coerceIn(0, 100)
        if (s == 0 || n <= 2) {
            return xs.copyOf(n) to ys.copyOf(n)
        }
        val t = s / 100f

        // Step 1: Distance pre-filter (drops tiny sub-pixel jitter)
        val minDist = 1.5f + t * 6.5f
        val minSq = minDist * minDist
        val fx = ArrayList<Float>(n)
        val fy = ArrayList<Float>(n)
        fx.add(xs[0])
        fy.add(ys[0])
        for (i in 1 until n - 1) {
            val dx = xs[i] - fx.last()
            val dy = ys[i] - fy.last()
            if (dx * dx + dy * dy >= minSq) {
                fx.add(xs[i])
                fy.add(ys[i])
            }
        }
        fx.add(xs[n - 1])
        fy.add(ys[n - 1])

        // Step 2: Ramer-Douglas-Peucker (RDP) simplification
        val epsilon = 0.4f + t * t * 12.1f
        val kept = rdpSimplifyIndices(fx, fy, epsilon)
        var curX = FloatArray(kept.size) { fx[kept[it]] }
        var curY = FloatArray(kept.size) { fy[kept[it]] }

        // Step 3: Chaikin corner-cutting subdivision passes with pinned endpoints
        if (curX.size >= 3) {
            val passes = when {
                s <= 25 -> 1
                s <= 50 -> 2
                s <= 75 -> 3
                else -> 4
            }
            val maxSubdivPoints = 320
            repeat(passes) {
                if (curX.size * 2 > maxSubdivPoints) return@repeat
                val m = curX.size
                val nextX = FloatArray((m - 1) * 2 + 2)
                val nextY = FloatArray((m - 1) * 2 + 2)
                var w = 0
                nextX[w] = curX[0]
                nextY[w] = curY[0]
                w++
                for (i in 0 until m - 1) {
                    val x0 = curX[i]
                    val y0 = curY[i]
                    val x1 = curX[i + 1]
                    val y1 = curY[i + 1]
                    nextX[w] = 0.75f * x0 + 0.25f * x1
                    nextY[w] = 0.75f * y0 + 0.25f * y1
                    w++
                    nextX[w] = 0.25f * x0 + 0.75f * x1
                    nextY[w] = 0.25f * y0 + 0.75f * y1
                    w++
                }
                nextX[w] = curX[m - 1]
                nextY[w] = curY[m - 1]
                curX = nextX
                curY = nextY
            }
        }
        return curX to curY
    }

    fun getCachedLivePreviewPath(
        points: List<PointF>,
        widthPx: Float,
        presetId: String,
        smoothing: Int = 0
    ): Path {
        if (points.isEmpty()) return Path()
        val last = points.last()
        val first = points.first()
        var key = points.size.toLong()
        key = key * 31L + last.x.toBits().toLong()
        key = key * 31L + last.y.toBits().toLong()
        key = key * 31L + first.x.toBits().toLong()
        key = key * 31L + first.y.toBits().toLong()
        key = key * 31L + widthPx.toBits().toLong()
        key = key * 31L + presetId.hashCode().toLong()
        key = key * 31L + smoothing.toLong()
        val existing = cachedLivePath
        if (existing != null && key == cachedLiveKey) {
            return existing
        }
        val simplified = simplifyStrokePoints(points, minDist = 2.5f, maxPoints = MAX_PREVIEW_STROKE_POINTS)
        val smoothed = stabilizeLiveStroke(simplified, smoothing)
        val built = buildVectorStrokePath(smoothed, widthPx, presetId, maxStamps = MAX_PREVIEW_BRUSH_STAMPS)
        cachedLiveKey = key
        cachedLivePath = built
        cachedMirrorAxis = Float.NaN
        cachedMirrorPath = null
        return built
    }

    /**
     * Returns a cached horizontally mirrored Path corresponding to the latest live preview Path.
     */
    fun getCachedMirroredPreviewPath(srcPath: Path, axisX: Float): Path {
        val existing = cachedMirrorPath
        if (existing != null && cachedLivePath === srcPath && cachedMirrorAxis == axisX) {
            return existing
        }
        val mirrored = mirrorPathHorizontally(srcPath, axisX)
        cachedMirrorAxis = axisX
        cachedMirrorPath = mirrored
        return mirrored
    }

    /**
     * Returns the deterministic mirror partner ID for [layerId].
     */
    fun mirrorPartnerIdFor(layerId: String): String {
        return when {
            layerId.endsWith(MIRROR_ID_SUFFIX) -> layerId.removeSuffix(MIRROR_ID_SUFFIX)
            layerId.startsWith("shp_mp_") && layerId.endsWith("_a") -> layerId.removeSuffix("_a") + "_b"
            layerId.startsWith("shp_mp_") && layerId.endsWith("_b") -> layerId.removeSuffix("_b") + "_a"
            else -> "$layerId$MIRROR_ID_SUFFIX"
        }
    }

    /**
     * Horizontally mirrors a centered, normalized [SerializedVectorPath] across x = 0.
     * Pure Kotlin math so custom/Shaper/boolean shapes flip symmetrically on every drag frame.
     */
    fun mirrorSerializedVectorPathHorizontally(cvp: SerializedVectorPath): SerializedVectorPath {
        if (cvp.commands.isBlank()) return cvp
        val tokens = MultiSelectAndArtboardMath.parsePathCommands(cvp.commands)
        if (tokens.isEmpty()) return cvp
        val mirrored = tokens.map { tok ->
            when (tok) {
                is MultiSelectAndArtboardMath.PathToken.MoveTo ->
                    MultiSelectAndArtboardMath.PathToken.MoveTo(-tok.x, tok.y)
                is MultiSelectAndArtboardMath.PathToken.LineTo ->
                    MultiSelectAndArtboardMath.PathToken.LineTo(-tok.x, tok.y)
                is MultiSelectAndArtboardMath.PathToken.QuadTo ->
                    MultiSelectAndArtboardMath.PathToken.QuadTo(-tok.cx, tok.cy, -tok.x, tok.y)
                is MultiSelectAndArtboardMath.PathToken.CubicTo ->
                    MultiSelectAndArtboardMath.PathToken.CubicTo(-tok.c1x, tok.c1y, -tok.c2x, tok.c2y, -tok.x, tok.y)
                MultiSelectAndArtboardMath.PathToken.Close ->
                    MultiSelectAndArtboardMath.PathToken.Close
            }
        }
        return SerializedVectorPath(
            fillEvenOdd = cvp.fillEvenOdd,
            commands = MultiSelectAndArtboardMath.formatPathCommands(mirrored)
        )
    }

    internal fun mirrorCornerRadiiHorizontally(radii: List<Float>?): List<Float>? {
        if (radii == null || radii.size != 4) return radii
        return listOf(radii[1], radii[0], radii[3], radii[2])
    }

    fun syncMirrorDeleteMultiple(project: ProjectState, layerIds: Set<String>): ProjectState {
        if (layerIds.isEmpty()) return project
        val removeIds = HashSet<String>(layerIds)
        for (id in layerIds) {
            findMirrorPartner(project, id)?.let { removeIds.add(it.id) }
        }
        return MultiSelectAndArtboardMath.pruneEmptyFolders(
            project.copy(layers = project.layers.filterNot { it.id in removeIds })
        )
    }

    /**
     * Duplicates a [ShapeLayer] together with its mirrored partner across [mirrorAxisX],
     * placing the newly created pair into its own dedicated Mirror Group.
     * Pure Kotlin so it works identically from canvas actions, layers drawer, and JVM unit tests.
     */
    fun duplicateWithMirrorPair(
        project: ProjectState,
        source: ShapeLayer,
        newId: String,
        offsetX: Float,
        offsetY: Float,
        mirrorAxisX: Float,
        maxCenterX: Float? = null,
        maxCenterY: Float? = null
    ): Pair<ProjectState, String> {
        val (projWithGroup, newGroupId) = ensureMirrorGroup(project, preferredGroupId = null)
        val cleanBaseId = newId.removeSuffix(MIRROR_ID_SUFFIX)
        val partnerId = "${cleanBaseId}$MIRROR_ID_SUFFIX"
        val cleanBaseName = source.name.removeSuffix(" (Mirror)").removeSuffix(" (R)").trim().ifBlank { "Shape" }
        val targetX = (source.x + offsetX).let { if (maxCenterX != null) it.coerceAtMost(maxCenterX) else it }
        val targetY = (source.y + offsetY).let { if (maxCenterY != null) it.coerceAtMost(maxCenterY) else it }
        val clone = source.copy(
            id = cleanBaseId,
            name = cleanBaseName,
            x = targetX,
            y = targetY,
            locked = false,
            groupId = newGroupId,
            linkGroupId = null
        )
        val mirroredTwin = clone.copy(
            id = partnerId,
            name = "$cleanBaseName (Mirror)",
            x = 2f * mirrorAxisX - clone.x,
            y = clone.y,
            rotation = -clone.rotation,
            rotY = -clone.rotY,
            cornerRadii = mirrorCornerRadiiHorizontally(clone.cornerRadii),
            cornerEnabled = mirrorCornerEnabledHorizontally(clone.cornerEnabled),
            textureFlipX = !clone.textureFlipX,
            shadow = clone.shadow.copy(offsetX = -clone.shadow.offsetX),
            innerShadow = clone.innerShadow.copy(offsetX = -clone.innerShadow.offsetX),
            customVectorPath = clone.customVectorPath?.let { mirrorSerializedVectorPathHorizontally(it) },
            locked = false,
            groupId = newGroupId,
            linkGroupId = null
        )
        return projWithGroup.copy(layers = projWithGroup.layers + clone + mirroredTwin) to clone.id
    }

    /**
     * Ensures a dedicated Mirror Group exists in [project] so all mirrored shapes stay
     * organized together in one collapsible LayerGroup.
     */
    fun ensureMirrorGroup(
        project: ProjectState,
        preferredGroupId: String? = null
    ): Pair<ProjectState, String> {
        if (!preferredGroupId.isNullOrBlank()) {
            val existing = project.layerGroups.firstOrNull { it.id == preferredGroupId }
            if (existing != null) return project to existing.id
        }
        val newId = "grp_mirror_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val group = LayerGroup(
            id = newId,
            name = "Mirror Group",
            expanded = true,
            kind = LayerContainerKind.GROUP
        )
        return project.copy(layerGroups = project.layerGroups + group) to newId
    }

    /**
     * Reflects a ShapeLayer horizontally across the vertical axis `x = axisX`.
     */
    fun createMirroredCopy(
        layer: ShapeLayer,
        axisX: Float,
        id: String = "shp_mir_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name: String = "${layer.name} (Mirror)",
        groupId: String? = layer.groupId
    ): ShapeLayer {
        val mirroredX = 2f * axisX - layer.x
        val mirroredRotation = -layer.rotation
        return layer.copy(
            id = id,
            name = name,
            x = mirroredX,
            rotation = mirroredRotation,
            groupId = groupId
        )
    }

    /**
     * Mirrors a world-space Path horizontally across the vertical line `x = axisX`.
     */
    fun mirrorPathHorizontally(src: Path, axisX: Float): Path {
        val out = Path(src)
        val m = Matrix()
        m.setScale(-1f, 1f, axisX, 0f)
        out.transform(m)
        return out
    }

    /**
     * Mirrors an existing ShapeLayer across `axisX`.
     * When [mergeCenter] is true and the original + mirror overlap across the axis,
     * they are united into a single seamless symmetrical ShapeLayer (like Illustrator Repeat -> Mirror).
     * Both original and mirrored copies are auto-grouped into a Mirror Group.
     */
    fun mirrorShapeAcrossAxis(
        context: Context,
        project: ProjectState,
        shape: ShapeLayer,
        axisX: Float,
        mergeCenter: Boolean = true,
        preferredGroupId: String? = null,
        autoGroup: Boolean = false
    ): Pair<ProjectState, String>? {
        val (projWithGroup, groupId) = if (autoGroup) {
            ensureMirrorGroup(project, preferredGroupId)
        } else {
            project to shape.groupId
        }
        val stamp = System.currentTimeMillis()
        val seq = MediaImportHelper.nextSequenceId()
        val preferredMirrorId = "${shape.id}$MIRROR_ID_SUFFIX"
        val mirrorId = if (!shape.id.endsWith(MIRROR_ID_SUFFIX) &&
            projWithGroup.layers.none { it.id == preferredMirrorId }
        ) {
            preferredMirrorId
        } else {
            "shp_mir_${stamp}_$seq"
        }
        if (mergeCenter) {
            val origWorld = VectorBooleanEngine.extractWorldVectorPath(context, shape)
            if (!origWorld.isEmpty) {
                val mirrorWorld = mirrorPathHorizontally(origWorld, axisX)
                val b1 = RectF()
                val b2 = RectF()
                origWorld.computeBounds(b1, true)
                mirrorWorld.computeBounds(b2, true)
                if (RectF.intersects(b1, b2)) {
                    val united = Path()
                    val ok = united.op(origWorld, mirrorWorld, Path.Op.UNION) && !united.isEmpty
                    val combinedPath = if (ok) united else Path(origWorld).apply { addPath(mirrorWorld) }
                    val mergedShape = VectorBooleanEngine.serializeWorldPathToShapeLayer(
                        worldPath = combinedPath,
                        templateLayer = shape.copy(groupId = groupId),
                        id = "shp_mir_${stamp}_$seq",
                        name = "${shape.name} (Mirrored)"
                    )?.copy(groupId = groupId)
                    if (mergedShape != null) {
                        val updatedLayers = projWithGroup.layers.map { if (it.id == shape.id) mergedShape else it }
                        return projWithGroup.copy(layers = updatedLayers) to mergedShape.id
                    }
                }
            }
        }
        val mirroredCustom = if (shape.customVectorPath != null) {
            val origWorld = VectorBooleanEngine.extractWorldVectorPath(context, shape)
            if (!origWorld.isEmpty) {
                val mirrorWorld = mirrorPathHorizontally(origWorld, axisX)
                VectorBooleanEngine.serializeWorldPathToShapeLayer(
                    worldPath = mirrorWorld,
                    templateLayer = shape.copy(groupId = groupId),
                    id = mirrorId,
                    name = "${shape.name} (Mirror)"
                )?.copy(groupId = groupId)
            } else null
        } else null
        val copyLayer = mirroredCustom ?: createMirroredCopy(
            layer = shape,
            axisX = axisX,
            id = mirrorId,
            name = "${shape.name} (Mirror)",
            groupId = groupId
        )
        val newLayers = projWithGroup.layers.map { layer ->
            if (autoGroup && layer.id == shape.id && layer is ShapeLayer) layer.copy(groupId = groupId) else layer
        }.toMutableList()
        val idx = newLayers.indexOfFirst { it.id == shape.id }
        if (idx >= 0) newLayers.add(idx + 1, copyLayer) else newLayers.add(copyLayer)
        return projWithGroup.copy(layers = newLayers) to copyLayer.id
    }

    /**
     * Converts freehand touch points into a scalable vector Path honoring the active
     * BrushEngine preset (Solid Hard, Soft, Airbrush, Square, Diamond, Star, Calligraphy,
     * Chalk, Charcoal, Film Grain, Canvas, Halftone, Splatter, Hatch, Bristle).
     */
    fun buildVectorStrokePath(
        points: List<PointF>,
        widthPx: Float,
        presetId: String = "hard",
        maxStamps: Int = MAX_BRUSH_STAMPS
    ): Path {
        val center = Path()
        if (points.isEmpty()) return center
        val w = widthPx.coerceIn(2f, 400f)
        val r = w * 0.5f
        val pid = presetId.lowercase()

        fun samplePathPoints(stepDist: Float): List<PointF> {
            if (points.size == 1) return listOf(points[0])
            val cap = maxStamps.coerceAtLeast(16)
            var totalLen = 0f
            for (i in 1 until points.size) {
                val a = points[i - 1]
                val b = points[i]
                val segLen = kotlin.math.hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()
                if (segLen >= 0.5f) totalLen += segLen
            }
            // Scale step smoothly across the stroke instead of abruptly jumping stride 1 -> 2
            val effectiveStep = maxOf(stepDist, totalLen / (cap - 1).coerceAtLeast(1))
            val out = ArrayList<PointF>(minOf(cap + 1, (totalLen / effectiveStep).toInt() + 2))
            out.add(points[0])
            var acc = 0f
            for (i in 1 until points.size) {
                val a = points[i - 1]
                val b = points[i]
                val dx = b.x - a.x
                val dy = b.y - a.y
                val segLen = kotlin.math.hypot(dx.toDouble(), dy.toDouble()).toFloat()
                if (segLen < 0.5f) continue
                var d = effectiveStep - acc
                while (d <= segLen && out.size < cap) {
                    val t = d / segLen
                    out.add(PointF(a.x + dx * t, a.y + dy * t))
                    d += effectiveStep
                }
                acc = (acc + segLen) % effectiveStep
            }
            val last = points.last()
            if (out.isEmpty() || kotlin.math.hypot((last.x - out.last().x).toDouble(), (last.y - out.last().y).toDouble()) > effectiveStep * 0.35) {
                if (out.size >= cap) {
                    out[out.lastIndex] = last
                } else {
                    out.add(last)
                }
            }
            return out
        }

        fun addStar(dst: Path, cx: Float, cy: Float, outerR: Float, rotRad: Float) {
            val innerR = outerR * 0.44f
            for (i in 0 until 10) {
                val rad = if (i % 2 == 0) outerR else innerR
                val ang = rotRad + (i * kotlin.math.PI / 5.0).toFloat()
                val px = cx + kotlin.math.cos(ang.toDouble()).toFloat() * rad
                val py = cy + kotlin.math.sin(ang.toDouble()).toFloat() * rad
                if (i == 0) dst.moveTo(px, py) else dst.lineTo(px, py)
            }
            dst.close()
        }

        fun addDiamond(dst: Path, cx: Float, cy: Float, rad: Float) {
            dst.moveTo(cx, cy - rad)
            dst.lineTo(cx + rad, cy)
            dst.lineTo(cx, cy + rad)
            dst.lineTo(cx - rad, cy)
            dst.close()
        }

        fun addCalligraphyNib(dst: Path, cx: Float, cy: Float, rad: Float) {
            val dx = rad * 0.85f
            val dy = -rad * 0.85f
            val nx = rad * 0.22f
            val ny = rad * 0.22f
            dst.moveTo(cx - dx - nx, cy - dy - ny)
            dst.lineTo(cx + dx - nx, cy + dy - ny)
            dst.lineTo(cx + dx + nx, cy + dy + ny)
            dst.lineTo(cx - dx + nx, cy - dy + ny)
            dst.close()
        }

        fun hashF(i: Int, seed: Int): Float {
            return BrushEngine.hash2(i * 13 + 7, i * 29 + 3, seed)
        }

        // Imported / custom brushes (ABR, SVG, AI, brush pack, PNG tip)
        val activePreset = BrushEngine.presetOf(presetId)
        if (activePreset.isCustom && !activePreset.customTipPath.isNullOrBlank()) {
            val unitTip = BrushEngine.getCustomTipVectorPath(activePreset)
            if (unitTip != null && !unitTip.isEmpty) {
                val out = Path()
                val step = (w * activePreset.spacing.coerceIn(0.10f, 1.5f)).coerceAtLeast(3f)
                val sampled = samplePathPoints(step)
                val customCap = minOf(maxStamps.coerceAtLeast(16), 140)
                val stride = ((sampled.size + customCap - 1) / customCap).coerceAtLeast(1)
                val m = Matrix()
                val stamp = Path()
                var idx = 0
                while (idx < sampled.size) {
                    val pt = sampled[idx]
                    val deg = if (activePreset.rot) (hashF(idx, 131) - 0.5f) * 360f else 0f
                    m.reset()
                    m.postScale(w, w)
                    if (deg != 0f) m.postRotate(deg)
                    m.postTranslate(pt.x, pt.y)
                    stamp.set(unitTip)
                    stamp.transform(m)
                    out.addPath(stamp)
                    idx += stride
                }
                if (!out.isEmpty) return out
            }
        }

        // Preset-specific scalable vector geometries
        when (pid) {
            "square" -> {
                if (points.size == 1) {
                    val p = points[0]
                    center.addRect(p.x - r, p.y - r, p.x + r, p.y + r, Path.Direction.CW)
                    return center
                }
                center.moveTo(points[0].x, points[0].y)
                for (i in 1 until points.size) center.lineTo(points[i].x, points[i].y)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = w
                    strokeCap = Paint.Cap.SQUARE
                    strokeJoin = Paint.Join.MITER
                }
                val outline = Path()
                paint.getFillPath(center, outline)
                return outline
            }
            "diamond" -> {
                val out = Path()
                val step = (w * 0.28f).coerceAtLeast(3f)
                for (pt in samplePathPoints(step)) {
                    addDiamond(out, pt.x, pt.y, r)
                }
                return out
            }
            "star" -> {
                val out = Path()
                val step = (w * 0.95f).coerceAtLeast(8f)
                val pts = samplePathPoints(step)
                for (i in pts.indices) {
                    val rot = -kotlin.math.PI.toFloat() * 0.5f + hashF(i, 41) * 0.9f
                    addStar(out, pts[i].x, pts[i].y, r, rot)
                }
                return out
            }
            "blade" -> {
                val out = Path()
                val step = (w * 0.14f).coerceAtLeast(2f)
                for (pt in samplePathPoints(step)) {
                    addCalligraphyNib(out, pt.x, pt.y, r)
                }
                return out
            }
            "chalk" -> {
                val out = Path()
                val step = (w * 0.36f).coerceAtLeast(4f)
                val pts = samplePathPoints(step)
                for (i in pts.indices) {
                    val p = pts[i]
                    for (k in 0 until 6) {
                        val a = hashF(i * 11 + k, 17) * 6.28318f
                        val dist = kotlin.math.sqrt(hashF(i * 11 + k, 23).toDouble()).toFloat() * r * 0.92f
                        val dotR = (w * (0.07f + 0.10f * hashF(i * 11 + k, 31))).coerceAtLeast(0.8f)
                        out.addCircle(p.x + kotlin.math.cos(a.toDouble()).toFloat() * dist, p.y + kotlin.math.sin(a.toDouble()).toFloat() * dist, dotR, Path.Direction.CW)
                    }
                }
                return out
            }
            "charcoal" -> {
                val out = Path()
                val step = (w * 0.30f).coerceAtLeast(3.5f)
                val pts = samplePathPoints(step)
                for (i in pts.indices) {
                    val p = pts[i]
                    for (k in 0 until 5) {
                        val ox = (hashF(i * 7 + k, 53) - 0.5f) * w * 0.85f
                        val oy = (hashF(i * 7 + k, 59) - 0.5f) * w * 0.85f
                        val dr = (w * (0.08f + 0.12f * hashF(i * 7 + k, 61))).coerceAtLeast(0.9f)
                        addDiamond(out, p.x + ox, p.y + oy, dr)
                    }
                }
                return out
            }
            "grain", "air" -> {
                val out = Path()
                val step = (w * 0.38f).coerceAtLeast(4f)
                val pts = samplePathPoints(step)
                val countPer = if (pid == "air") 9 else 7
                val spread = if (pid == "air") 1.05f else 0.90f
                for (i in pts.indices) {
                    val p = pts[i]
                    for (k in 0 until countPer) {
                        val a = hashF(i * 13 + k, 71) * 6.28318f
                        val dist = hashF(i * 13 + k, 73) * r * spread
                        val dr = (w * (0.045f + 0.055f * hashF(i * 13 + k, 79))).coerceAtLeast(0.7f)
                        out.addCircle(p.x + kotlin.math.cos(a.toDouble()).toFloat() * dist, p.y + kotlin.math.sin(a.toDouble()).toFloat() * dist, dr, Path.Direction.CW)
                    }
                }
                return out
            }
            "dots" -> {
                val out = Path()
                val step = (w * 0.52f).coerceAtLeast(6f)
                for (p in samplePathPoints(step)) {
                    val dr = (w * 0.16f).coerceAtLeast(1.2f)
                    out.addCircle(p.x, p.y, dr, Path.Direction.CW)
                    out.addCircle(p.x + r * 0.45f, p.y - r * 0.45f, dr * 0.7f, Path.Direction.CW)
                    out.addCircle(p.x - r * 0.45f, p.y + r * 0.45f, dr * 0.7f, Path.Direction.CW)
                }
                return out
            }
            "splatter" -> {
                val out = Path()
                val step = (w * 0.55f).coerceAtLeast(6f)
                val pts = samplePathPoints(step)
                for (i in pts.indices) {
                    val p = pts[i]
                    out.addCircle(p.x, p.y, r * (0.35f + 0.25f * hashF(i, 83)), Path.Direction.CW)
                    for (k in 0 until 5) {
                        val a = hashF(i * 9 + k, 89) * 6.28318f
                        val dist = r * (0.45f + 0.95f * hashF(i * 9 + k, 97))
                        val dr = (w * (0.06f + 0.11f * hashF(i * 9 + k, 101))).coerceAtLeast(0.8f)
                        out.addCircle(p.x + kotlin.math.cos(a.toDouble()).toFloat() * dist, p.y + kotlin.math.sin(a.toDouble()).toFloat() * dist, dr, Path.Direction.CW)
                    }
                }
                return out
            }
            "canvas", "hatch" -> {
                val out = Path()
                val step = (w * 0.34f).coerceAtLeast(4f)
                val half = r * 0.90f
                val strokeT = (w * 0.10f).coerceAtLeast(1.2f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strokeT
                    strokeCap = Paint.Cap.BUTT
                }
                val raw = Path()
                for (pt in samplePathPoints(step)) {
                    raw.moveTo(pt.x - half, pt.y + half)
                    raw.lineTo(pt.x + half, pt.y - half)
                    if (pid == "canvas") {
                        raw.moveTo(pt.x - half, pt.y - half)
                        raw.lineTo(pt.x + half, pt.y + half)
                    }
                }
                p.getFillPath(raw, out)
                return out
            }
            "bristle" -> {
                val out = Path()
                val offsets = floatArrayOf(-0.68f, -0.34f, 0f, 0.34f, 0.68f)
                val strandW = (w * 0.16f).coerceAtLeast(1.2f)
                val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = strandW
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val raw = Path()
                if (points.size == 1) {
                    for (of in offsets) {
                        out.addCircle(points[0].x + of * r, points[0].y, strandW * 0.5f, Path.Direction.CW)
                    }
                    return out
                }
                for (of in offsets) {
                    val shift = of * r
                    raw.moveTo(points[0].x + shift, points[0].y + shift * 0.35f)
                    for (i in 1 until points.size) {
                        raw.lineTo(points[i].x + shift, points[i].y + shift * 0.35f)
                    }
                }
                p.getFillPath(raw, out)
                return out
            }
            else -> {
                // "hard" / "soft" / default smooth round ribbon
                if (points.size == 1) {
                    val out = Path()
                    out.addCircle(points[0].x, points[0].y, r, Path.Direction.CW)
                    return out
                }
                center.moveTo(points[0].x, points[0].y)
                if (points.size == 2) {
                    center.lineTo(points[1].x, points[1].y)
                } else {
                    for (i in 1 until points.lastIndex) {
                        val pt = points[i]
                        val next = points[i + 1]
                        center.quadTo(pt.x, pt.y, (pt.x + next.x) * 0.5f, (pt.y + next.y) * 0.5f)
                    }
                    val last = points.last()
                    center.lineTo(last.x, last.y)
                }
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = w
                    strokeCap = Paint.Cap.ROUND
                    strokeJoin = Paint.Join.ROUND
                }
                val outline = Path()
                paint.getFillPath(center, outline)
                return outline
            }
        }
    }


    fun smoothStrokePoints(points: List<PointF>, smoothingPercent: Int): List<PointF> =
        smoothStrokePointsImpl(points, smoothingPercent)

    fun stabilizeLiveStroke(points: List<PointF>, smoothingPercent: Int): List<PointF> =
        stabilizeLiveStrokeImpl(points, smoothingPercent)

    fun findMirrorPartner(project: ProjectState, layerId: String): ShapeLayer? =
        findMirrorPartnerImpl(project, layerId)

    fun syncMirrorTransform(project: ProjectState, updatedLayer: CanvasLayer, mirrorAxisX: Float): ProjectState =
        syncMirrorTransformImpl(project, updatedLayer, mirrorAxisX)

    fun syncMirrorAxisChange(project: ProjectState, oldAxisX: Float, newAxisX: Float): ProjectState =
        syncMirrorAxisChangeImpl(project, oldAxisX, newAxisX)

    fun syncMirrorDelete(project: ProjectState, layerId: String): ProjectState =
        syncMirrorDeleteImpl(project, layerId)

    fun isMirrorPartnerId(layerId: String): Boolean =
        isMirrorPartnerIdImpl(layerId)

    fun expandWithMirrorPartners(project: ProjectState, layerIds: Set<String>): LinkedHashSet<String> =
        expandWithMirrorPartnersImpl(project, layerIds)

    fun syncMirrorBatchTransforms(project: ProjectState, updatedIds: Set<String>, mirrorAxisX: Float): ProjectState =
        syncMirrorBatchTransformsImpl(project, updatedIds, mirrorAxisX)

    fun paintStrokeToProject(
        context: Context,
        project: ProjectState,
        points: List<PointF>,
        brushWidth: Float,
        color: Int,
        mirrorAxisX: Float? = null,
        mergeOverlapping: Boolean = false,
        opacity: Int = 100,
        hardness: Int = 100,
        flow: Int = 100,
        presetId: String = "hard",
        preferredGroupId: String? = null,
        smoothing: Int = 0
    ): Pair<ProjectState, String?>? = paintStrokeToProjectImpl(
        context, project, points, brushWidth, color, mirrorAxisX, mergeOverlapping,
        opacity, hardness, flow, presetId, preferredGroupId, smoothing
    )

    fun eraseShapesWithStroke(
        context: Context,
        project: ProjectState,
        points: List<PointF>,
        eraserWidth: Float,
        targetLayerIds: Set<String>? = null,
        presetId: String = "hard",
        mirrorAxisX: Float? = null
    ): ProjectState? = eraseShapesWithStrokeImpl(
        context, project, points, eraserWidth, targetLayerIds, presetId, mirrorAxisX
    )
}
