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


internal fun MirrorAndVectorPaintEngine.rdpSimplifyIndices(xs: List<Float>, ys: List<Float>, epsilon: Float): IntArray {
    val count = xs.size
    if (count <= 2) return IntArray(count) { it }
    val keep = BooleanArray(count)
    keep[0] = true
    keep[count - 1] = true
    val stack = ArrayDeque<Pair<Int, Int>>()
    stack.addLast(0 to (count - 1))
    val epsSq = epsilon * epsilon
    while (stack.isNotEmpty()) {
        val (start, end) = stack.removeLast()
        if (end - start <= 1) continue
        val ax = xs[start]
        val ay = ys[start]
        val bx = xs[end]
        val by = ys[end]
        val dx = bx - ax
        val dy = by - ay
        val lenSq = dx * dx + dy * dy
        var maxDistSq = -1f
        var splitIdx = -1
        for (i in start + 1 until end) {
            val px = xs[i]
            val py = ys[i]
            val distSq = if (lenSq <= 1e-6f) {
                (px - ax) * (px - ax) + (py - ay) * (py - ay)
            } else {
                val proj = (((px - ax) * dx + (py - ay) * dy) / lenSq).coerceIn(0f, 1f)
                val cx = ax + proj * dx
                val cy = ay + proj * dy
                (px - cx) * (px - cx) + (py - cy) * (py - cy)
            }
            if (distSq > maxDistSq) {
                maxDistSq = distSq
                splitIdx = i
            }
        }
        if (maxDistSq > epsSq && splitIdx != -1) {
            keep[splitIdx] = true
            stack.addLast(start to splitIdx)
            stack.addLast(splitIdx to end)
        }
    }
    val out = ArrayList<Int>(count)
    for (i in 0 until count) {
        if (keep[i]) out.add(i)
    }
    return out.toIntArray()
}

/**
 * Smooths a freehand [PointF] stroke using the Fidelity / Smoothing pipeline.
 */
internal fun MirrorAndVectorPaintEngine.smoothStrokePointsImpl(points: List<PointF>, smoothingPercent: Int): List<PointF> {
    val s = smoothingPercent.coerceIn(0, 100)
    if (s == 0 || points.size <= 2) return points
    val xs = FloatArray(points.size) { points[it].x }
    val ys = FloatArray(points.size) { points[it].y }
    val (sx, sy) = smoothStrokeCoords(xs, ys, s)
    return List(sx.size) { PointF(sx[it], sy[it]) }
}

/**
 * Causal (forward-only) live stroke stabilizer for jitter-free drawing.
 *
 * Unlike global RDP/Chaikin smoothing, each output point depends ONLY on earlier
 * points (0..i). Existing segments never re-index, snap, or wiggle when new touch
 * samples arrive. Even at 0%, applies light micro-tremor suppression so hardware
 * digitizer noise never causes shaking while preserving the user's exact path.
 * Note: [smoothStrokeCoords] at 0% remains strictly raw/unchanged for unit tests.
 */
internal fun MirrorAndVectorPaintEngine.stabilizeLiveStrokeImpl(points: List<PointF>, smoothingPercent: Int): List<PointF> {
    if (points.size <= 2) return points
    val s = smoothingPercent.coerceIn(0, 100)
    val t = s / 100f
    // Gentle tremor filter at 0% (alpha=0.80f), silky stabilizer at 100% (alpha=0.22f)
    val alpha = (0.80f - t * 0.58f).coerceIn(0.22f, 0.80f)
    val out = ArrayList<PointF>(points.size)
    var sx = points[0].x
    var sy = points[0].y
    out.add(PointF(sx, sy))
    for (i in 1 until points.lastIndex) {
        val p = points[i]
        sx += (p.x - sx) * alpha
        sy += (p.y - sy) * alpha
        out.add(PointF(sx, sy))
    }
    // Keep the stroke tip responsive while smoothing toward the latest sample
    val last = points.last()
    val tailAlpha = (alpha + 0.20f).coerceAtMost(0.92f)
    out.add(PointF(sx + (last.x - sx) * tailAlpha, sy + (last.y - sy) * tailAlpha))
    return out
}


internal fun MirrorAndVectorPaintEngine.mirrorCornerEnabledHorizontally(enabled: List<Boolean>): List<Boolean> {
    if (enabled.size != 4) return enabled
    return listOf(enabled[1], enabled[0], enabled[3], enabled[2])
}

/**
 * Finds the mirror partner of a ShapeLayer.
 * Matches deterministic `__mir` / Vector Paint `_a`/`_b` ID pairs first, then falls back
 * to matching base names inside a Mirror Group for legacy projects.
 */
internal fun MirrorAndVectorPaintEngine.findMirrorPartnerImpl(project: ProjectState, layerId: String): ShapeLayer? {
    val target = project.layers.firstOrNull { it.id == layerId } as? ShapeLayer ?: return null
    val partnerId = mirrorPartnerIdFor(layerId)
    if (partnerId != layerId) {
        val byId = project.layers.firstOrNull { it.id == partnerId } as? ShapeLayer
        if (byId != null) return byId
    }
    val gid = target.groupId ?: return null
    val group = project.layerGroups.firstOrNull { it.id == gid && it.name == MIRROR_GROUP_NAME } ?: return null
    val baseName = target.name.removeSuffix(" (Mirror)").removeSuffix(" (R)").trim()
    return project.layers.firstOrNull { cand ->
        cand is ShapeLayer &&
            cand.id != target.id &&
            cand.groupId == group.id &&
            cand.name.removeSuffix(" (Mirror)").removeSuffix(" (R)").trim() == baseName
    } as? ShapeLayer
}

/**
 * Live-syncs a mirrored partner ShapeLayer whenever either side of a mirror pair is
 * moved, resized, rotated, scaled, or edited across the vertical axis `x = mirrorAxisX`.
 * Works bidirectionally (moving main updates mirror, moving mirror updates main).
 */
internal fun MirrorAndVectorPaintEngine.syncMirrorTransformImpl(
    project: ProjectState,
    updatedLayer: CanvasLayer,
    mirrorAxisX: Float
): ProjectState {
    val shape = updatedLayer as? ShapeLayer ?: return project
    val partner = findMirrorPartner(project, shape.id) ?: return project
    if (partner.locked) return project
    val mirroredX = 2f * mirrorAxisX - shape.x
    val mirroredRot = -shape.rotation
    val mirroredRotY = -shape.rotY
    val mirroredCvp = shape.customVectorPath?.let { mirrorSerializedVectorPathHorizontally(it) }
    val updatedPartner = partner.copy(
        x = mirroredX,
        y = shape.y,
        width = shape.width,
        height = shape.height,
        rotation = mirroredRot,
        rotX = shape.rotX,
        rotY = mirroredRotY,
        opacity = shape.opacity,
        hidden = shape.hidden,
        blendMode = shape.blendMode,
        shapeLabel = shape.shapeLabel,
        cornerRadius = shape.cornerRadius,
        cornerRadii = mirrorCornerRadiiHorizontally(shape.cornerRadii),
        cornerEnabled = mirrorCornerEnabledHorizontally(shape.cornerEnabled),
        cornerLocked = shape.cornerLocked,
        fillType = shape.fillType,
        colorEnabled = shape.colorEnabled,
        color = shape.color,
        fillOpacity = shape.fillOpacity,
        gradient = shape.gradient,
        textureUri = shape.textureUri,
        textureScale = shape.textureScale,
        textureOffsetX = shape.textureOffsetX,
        textureOffsetY = shape.textureOffsetY,
        textureRotation = shape.textureRotation,
        textureOpacity = shape.textureOpacity,
        textureTileMode = shape.textureTileMode,
        textureFitMode = shape.textureFitMode,
        textureFlipX = !shape.textureFlipX,
        textureFlipY = shape.textureFlipY,
        textureBrightness = shape.textureBrightness,
        textureContrast = shape.textureContrast,
        textureSaturation = shape.textureSaturation,
        textureBlendMode = shape.textureBlendMode,
        materialEnabled = shape.materialEnabled,
        stroke = shape.stroke,
        shadow = shape.shadow.copy(offsetX = -shape.shadow.offsetX),
        innerShadow = shape.innerShadow.copy(offsetX = -shape.innerShadow.offsetX),
        emboss = shape.emboss,
        threeD = shape.threeD,
        threeDShadow = shape.threeDShadow,
        shining = shape.shining,
        glow = shape.glow,
        relight = shape.relight,
        rimLight = shape.rimLight,
        colorGrading = shape.colorGrading,
        maskEnabled = shape.maskEnabled,
        maskInvert = shape.maskInvert,
        maskPoints = shape.maskPoints,
        shapeMask = shape.shapeMask,
        boxPadding = shape.boxPadding,
        perspectiveEnabled = shape.perspectiveEnabled,
        perspectivePoints = shape.perspectivePoints,
        customVectorPath = mirroredCvp,
        gradientCrop = shape.gradientCrop,
        reflection = shape.reflection,
        realisticShadow = shape.realisticShadow,
        radialRepeat = shape.radialRepeat
    )
    if (updatedPartner == partner) return project
    return project.copy(
        layers = project.layers.map { if (it.id == partner.id) updatedPartner else it }
    )
}

/**
 * Updates mirrored ShapeLayer copies when the vertical mirror axis moves from [oldAxisX] to [newAxisX].
 * Never modifies TextLayer or ImageLayer.
 */
internal fun MirrorAndVectorPaintEngine.syncMirrorAxisChangeImpl(
    project: ProjectState,
    oldAxisX: Float,
    newAxisX: Float
): ProjectState {
    val dx = 2f * (newAxisX - oldAxisX)
    if (kotlin.math.abs(dx) < 0.05f) return project
    val mirrorGroupIds = project.layerGroups
        .filter { it.kind == LayerContainerKind.GROUP && it.name == MIRROR_GROUP_NAME }
        .mapTo(HashSet()) { it.id }
    var changed = false
    val updated = project.layers.map { layer ->
        val isMirrorCopy = layer is ShapeLayer && (
            layer.id.endsWith(MIRROR_ID_SUFFIX) ||
                (layer.id.startsWith("shp_mp_") && layer.id.endsWith("_b")) ||
                (layer.groupId in mirrorGroupIds &&
                    (layer.name.endsWith("(Mirror)") || layer.name.endsWith("(R)")))
            )
        if (isMirrorCopy && layer is ShapeLayer && !layer.locked) {
            changed = true
            layer.copy(x = layer.x + dx)
        } else {
            layer
        }
    }
    return if (changed) project.copy(layers = updated) else project
}

/**
 * Removes both a mirrored shape and its paired reflection in a single atomic project update.
 */
internal fun MirrorAndVectorPaintEngine.syncMirrorDeleteImpl(project: ProjectState, layerId: String): ProjectState {
    val partner = findMirrorPartner(project, layerId)
    val removeIds = if (partner != null) setOf(layerId, partner.id) else setOf(layerId)
    return MultiSelectAndArtboardMath.pruneEmptyFolders(
        project.copy(layers = project.layers.filterNot { it.id in removeIds })
    )
}

/**
 * Removes every layer in [layerIds] together with any paired mirror partners in a single
 * atomic update and prunes any Mirror Groups that become empty.
 */
internal fun MirrorAndVectorPaintEngine.isMirrorPartnerIdImpl(layerId: String): Boolean {
    return layerId.endsWith(MIRROR_ID_SUFFIX) ||
        (layerId.startsWith("shp_mp_") && layerId.endsWith("_b"))
}

/**
 * Expands [layerIds] to include each layer's mirror partner (when present in [project])
 * so grouping, moving between folders, and batch actions keep both mirror halves together
 * in the same container.
 */
internal fun MirrorAndVectorPaintEngine.expandWithMirrorPartnersImpl(project: ProjectState, layerIds: Set<String>): LinkedHashSet<String> {
    val out = LinkedHashSet<String>(layerIds.size * 2)
    out.addAll(layerIds)
    for (id in layerIds) {
        findMirrorPartner(project, id)?.let { out.add(it.id) }
    }
    return out
}

/**
 * Live-syncs mirror partners for a batch of transformed/moved/edited layers (e.g., when
 * moving, resizing, rotating, or applying effects to a group or multi-selection).
 * When both sides of a mirror pair are inside [updatedIds], canonical (non-mirror) IDs
 * lead so the counterpart always mirrors symmetrically across [mirrorAxisX] without
 * overwriting back and forth.
 */
internal fun MirrorAndVectorPaintEngine.syncMirrorBatchTransformsImpl(
    project: ProjectState,
    updatedIds: Set<String>,
    mirrorAxisX: Float
): ProjectState {
    if (updatedIds.isEmpty()) return project
    val orderedIds = updatedIds.sortedBy { if (isMirrorPartnerId(it)) 1 else 0 }
    val handledIds = HashSet<String>(orderedIds.size * 2)
    var cur = project
    for (id in orderedIds) {
        if (id in handledIds) continue
        val layer = cur.layers.firstOrNull { it.id == id } as? ShapeLayer ?: continue
        val partner = findMirrorPartner(cur, id)
        cur = syncMirrorTransform(cur, layer, mirrorAxisX)
        handledIds.add(id)
        if (partner != null) handledIds.add(partner.id)
    }
    return cur
}


internal fun MirrorAndVectorPaintEngine.makeTemplateShape(
    color: Int,
    strokeWidth: Float,
    opacity: Int = 100,
    groupId: String? = null
): ShapeLayer {
    val ab = ShapeLayer(
        id = "tmpl",
        name = "Vector Shape",
        x = 0f,
        y = 0f,
        width = 100f,
        height = 100f,
        opacity = opacity.coerceIn(1, 100),
        groupId = groupId,
        shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
        fillType = FillType.COLOR,
        colorEnabled = true,
        color = color,
        fillOpacity = 100
    )
    return ab.copy(stroke = ab.stroke.copy(enabled = false, width = strokeWidth))
}

/**
 * Converts a freehand painted stroke into an editable vector ShapeLayer.
 * If [mirrorAxisX] is non-null, automatically reflects the painted stroke across
 * the vertical axis, optionally merges overlapping center strokes, and auto-groups
 * all mirrored shapes into a single Mirror Group.
 */
internal fun MirrorAndVectorPaintEngine.paintStrokeToProjectImpl(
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
): Pair<ProjectState, String?>? {
    if (points.isEmpty()) return null
    val basePoints = simplifyStrokePoints(points, minDist = 2.0f, maxPoints = MAX_STROKE_POINTS)
    val processedPoints = if (smoothing > 0) smoothStrokePoints(basePoints, smoothing) else stabilizeLiveStroke(basePoints, 0)
    val worldStroke = buildVectorStrokePath(processedPoints, brushWidth, presetId)
    if (worldStroke.isEmpty) return null

    val effectiveOpacity = opacity.coerceIn(1, 100)
    var targetProject = project
    var targetGroupId: String? = null
    if (mirrorAxisX != null) {
        val ensured = ensureMirrorGroup(project, preferredGroupId)
        targetProject = ensured.first
        targetGroupId = ensured.second
    }

    val finalWorld = if (mirrorAxisX != null) {
        val mirrored = mirrorPathHorizontally(worldStroke, mirrorAxisX)
        val b1 = RectF()
        val b2 = RectF()
        worldStroke.computeBounds(b1, true)
        mirrored.computeBounds(b2, true)
        if (mergeOverlapping && RectF.intersects(b1, b2)) {
            val united = Path()
            if (united.op(worldStroke, mirrored, Path.Op.UNION) && !united.isEmpty) {
                united
            } else {
                Path(worldStroke).apply { addPath(mirrored) }
            }
        } else {
            val template = makeTemplateShape(color, brushWidth, effectiveOpacity, targetGroupId)
            val stamp = System.currentTimeMillis()
            val seq = MediaImportHelper.nextSequenceId()
            val leftShape = VectorBooleanEngine.serializeWorldPathToShapeLayer(
                worldPath = worldStroke,
                templateLayer = template,
                id = "shp_mp_${stamp}_${seq}_a",
                name = "Mirror Stroke"
            )?.copy(groupId = targetGroupId, opacity = effectiveOpacity)
            val rightShape = VectorBooleanEngine.serializeWorldPathToShapeLayer(
                worldPath = mirrored,
                templateLayer = template,
                id = "shp_mp_${stamp}_${seq}_b",
                name = "Mirror Stroke (R)"
            )?.copy(groupId = targetGroupId, opacity = effectiveOpacity)
            val newLayers = targetProject.layers.toMutableList()
            if (leftShape != null) newLayers.add(leftShape)
            if (rightShape != null) newLayers.add(rightShape)
            if (leftShape == null && rightShape == null) return null
            return targetProject.copy(layers = newLayers) to (leftShape?.id ?: rightShape?.id)
        }
    } else {
        worldStroke
    }

    // Auto-unite with the topmost same-color overlapping vector shape when enabled (Vector Paint mode)
    if (mirrorAxisX == null && mergeOverlapping) {
        val strokeBounds = RectF()
        finalWorld.computeBounds(strokeBounds, true)
        for (i in targetProject.layers.indices.reversed()) {
            val candidate = targetProject.layers[i] as? ShapeLayer ?: continue
            if (candidate.locked || candidate.hidden) continue
            if (candidate.shapeLabel != BoundedShapeLabel.CUSTOM_PATH) continue
            if (candidate.color != color || !candidate.colorEnabled) continue
            val halfDiag = kotlin.math.hypot((candidate.width * 0.5f).toDouble(), (candidate.height * 0.5f).toDouble()).toFloat() +
                candidate.stroke.width * 0.5f + 4f
            if (candidate.x + halfDiag < strokeBounds.left || candidate.x - halfDiag > strokeBounds.right ||
                candidate.y + halfDiag < strokeBounds.top || candidate.y - halfDiag > strokeBounds.bottom
            ) continue
            val cPath = VectorBooleanEngine.extractWorldVectorPath(context, candidate)
            if (cPath.isEmpty) continue
            val cBounds = RectF()
            cPath.computeBounds(cBounds, true)
            if (!RectF.intersects(strokeBounds, cBounds)) continue
            val united = Path()
            if (united.op(cPath, finalWorld, Path.Op.UNION) && !united.isEmpty) {
                val updated = VectorBooleanEngine.serializeWorldPathToShapeLayer(
                    worldPath = united,
                    templateLayer = candidate,
                    id = candidate.id,
                    name = candidate.name
                )
                if (updated != null) {
                    val layers = targetProject.layers.toMutableList()
                    layers[i] = updated
                    return targetProject.copy(layers = layers) to updated.id
                }
            }
        }
    }

    val template = makeTemplateShape(color, brushWidth, effectiveOpacity, targetGroupId)
    val stamp = System.currentTimeMillis()
    val seq = MediaImportHelper.nextSequenceId()
    val created = VectorBooleanEngine.serializeWorldPathToShapeLayer(
        worldPath = finalWorld,
        templateLayer = template,
        id = "shp_vp_${stamp}_$seq",
        name = if (mirrorAxisX != null) "Mirrored Shape" else "Painted Shape"
    )?.copy(groupId = targetGroupId, opacity = effectiveOpacity) ?: return null

    val newLayers = targetProject.layers.toMutableList()
    newLayers.add(created)
    return targetProject.copy(layers = newLayers) to created.id
}

/**
 * Erases vector geometry along the freehand stroke using exact `Path.Op.DIFFERENCE`.
 * Removes shapes that are completely erased and updates partially erased shapes in place.
 */
internal fun MirrorAndVectorPaintEngine.eraseShapesWithStrokeImpl(
    context: Context,
    project: ProjectState,
    points: List<PointF>,
    eraserWidth: Float,
    targetLayerIds: Set<String>? = null,
    presetId: String = "hard",
    mirrorAxisX: Float? = null
): ProjectState? {
    if (points.isEmpty()) return null
    val simplified = simplifyStrokePoints(points, minDist = 2.0f, maxPoints = MAX_STROKE_POINTS)
    val baseEraserPath = buildVectorStrokePath(simplified, eraserWidth, presetId)
    if (baseEraserPath.isEmpty) return null
    val eraserPath = if (mirrorAxisX != null) {
        Path(baseEraserPath).apply { addPath(mirrorPathHorizontally(baseEraserPath, mirrorAxisX)) }
    } else {
        baseEraserPath
    }
    val eraserBounds = RectF()
    eraserPath.computeBounds(eraserBounds, true)

    var anyChanged = false
    val newLayers = ArrayList<CanvasLayer>(project.layers.size)
    for (layer in project.layers) {
        val shape = layer as? ShapeLayer
        val eligible = shape != null &&
            !shape.locked &&
            !shape.hidden &&
            (targetLayerIds == null || shape.id in targetLayerIds)
        if (!eligible || shape == null) {
            newLayers.add(layer)
            continue
        }
        val halfDiag = kotlin.math.hypot((shape.width * 0.5f).toDouble(), (shape.height * 0.5f).toDouble()).toFloat() +
            shape.stroke.width * 0.5f + 4f
        if (shape.x + halfDiag < eraserBounds.left || shape.x - halfDiag > eraserBounds.right ||
            shape.y + halfDiag < eraserBounds.top || shape.y - halfDiag > eraserBounds.bottom
        ) {
            newLayers.add(layer)
            continue
        }
        val worldPath = VectorBooleanEngine.extractWorldVectorPath(context, shape)
        if (worldPath.isEmpty) {
            newLayers.add(layer)
            continue
        }
        val sBounds = RectF()
        worldPath.computeBounds(sBounds, true)
        if (!RectF.intersects(sBounds, eraserBounds)) {
            newLayers.add(layer)
            continue
        }
        val diff = Path()
        val ok = diff.op(worldPath, eraserPath, Path.Op.DIFFERENCE)
        if (!ok) {
            newLayers.add(layer)
            continue
        }
        anyChanged = true
        if (diff.isEmpty) {
            continue
        }
        val diffB = RectF()
        diff.computeBounds(diffB, true)
        if (diffB.width() < 0.8f || diffB.height() < 0.8f) {
            continue
        }
        val updated = VectorBooleanEngine.serializeWorldPathToShapeLayer(
            worldPath = diff,
            templateLayer = shape,
            id = shape.id,
            name = shape.name
        )
        if (updated != null) {
            newLayers.add(updated)
        }
    }
    return if (anyChanged) project.copy(layers = newLayers) else null
}
