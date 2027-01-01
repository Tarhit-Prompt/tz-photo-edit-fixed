package com.tzerone.tzphotoedit.engine

import android.graphics.Color
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Kotlin Adobe Illustrator-style Blend Tool (W) engine.
 * Supports all 3 Illustrator Spacing modes (Smooth Color, Specified Steps, Specified Distance),
 * Orientation (Align to Page / Align to Path), Reverse Spine stacking order,
 * and full true Gradient <-> Gradient, Gradient <-> Color, and Color <-> Color interpolation.
 */
object BlendToolEngine {

    enum class BlendSpacingMode(val label: String) {
        SMOOTH_COLOR("Smooth Color"),
        SPECIFIED_STEPS("Steps"),
        SPECIFIED_DISTANCE("Distance")
    }

    enum class BlendOrientation(val label: String) {
        ALIGN_TO_PAGE("Align to Page"),
        ALIGN_TO_PATH("Align to Path")
    }

    fun isBlendSupported(layer: CanvasLayer?): Boolean {
        return layer is ShapeLayer ||
            layer is BezierLayer ||
            layer is ArrowLayer ||
            layer is TextLayer
    }

    fun computeStepCount(
        a: CanvasLayer,
        b: CanvasLayer,
        mode: BlendSpacingMode,
        steps: Int = 16,
        distancePx: Float = 24f
    ): Int {
        return when (mode) {
            BlendSpacingMode.SPECIFIED_STEPS -> steps.coerceIn(1, 200)
            BlendSpacingMode.SMOOTH_COLOR -> computeSmoothColorSteps(a, b)
            BlendSpacingMode.SPECIFIED_DISTANCE -> {
                val dist = hypot(b.x - a.x, b.y - a.y)
                val safeStep = distancePx.coerceIn(2f, 500f)
                (floor(dist / safeStep).toInt() - 1).coerceIn(1, 200)
            }
        }
    }

    fun generateBlend(
        project: ProjectState,
        selectedIds: Set<String>,
        steps: Int = 16,
        mode: BlendSpacingMode = BlendSpacingMode.SPECIFIED_STEPS,
        distancePx: Float = 24f,
        orientation: BlendOrientation = BlendOrientation.ALIGN_TO_PAGE,
        reverseSpine: Boolean = false
    ): Pair<ProjectState, Set<String>>? {
        val rawSources = project.layers.filter { it.id in selectedIds && isBlendSupported(it) }
        if (rawSources.size < 2) return null
        val sources = if (reverseSpine) rawSources.reversed() else rawSources

        val generated = ArrayList<CanvasLayer>()
        val generatedIds = LinkedHashSet<String>()
        val stamp = System.currentTimeMillis()
        val seq = MediaImportHelper.nextSequenceId()

        var outCounter = 0
        for (pairIdx in 0 until sources.lastIndex) {
            val a = sources[pairIdx]
            val b = sources[pairIdx + 1]
            val stepCount = computeStepCount(a, b, mode, steps, distancePx)
            val spineAngleDeg = (atan2((b.y - a.y).toDouble(), (b.x - a.x).toDouble()) * 180.0 / PI).toFloat()
            for (s in 1..stepCount) {
                val t = s.toFloat() / (stepCount + 1).toFloat()
                val blended = interpolateLayer(
                    a = a,
                    b = b,
                    t = t,
                    newId = "blend_${stamp}_${seq}_${outCounter}",
                    newName = "Blend Step ${outCounter + 1}",
                    orientation = orientation,
                    spineAngleDeg = spineAngleDeg
                )
                generated.add(blended)
                generatedIds.add(blended.id)
                outCounter++
            }
        }

        if (generated.isEmpty()) return null

        val orderedGenerated = if (reverseSpine) generated.reversed() else generated
        // Auto-group the source layers and all generated blend steps into a single Group layer
        val blendGroupId = "grp_blend_${stamp}_${seq}"
        val parentGroupId = rawSources.first().groupId
        val blendGroup = LayerGroup(
            id = blendGroupId,
            name = "Blend Group",
            parentGroupId = parentGroupId,
            expanded = false,
            kind = LayerContainerKind.GROUP
        )
        val sourceIds = rawSources.mapTo(HashSet()) { it.id }
        val groupedGenerated = orderedGenerated.map { it.copyBase(groupId = blendGroupId) }

        // Insert blended steps neatly between the source layers in stack order
        val insertIdx = project.layers.indexOfLast { it.id in selectedIds }.coerceAtLeast(0)
        val newLayers = ArrayList<CanvasLayer>(project.layers.size + groupedGenerated.size)
        for (i in project.layers.indices) {
            val layer = project.layers[i]
            if (i == insertIdx) {
                newLayers.addAll(groupedGenerated)
            }
            newLayers.add(if (layer.id in sourceIds) layer.copyBase(groupId = blendGroupId) else layer)
        }
        val updatedGroups = project.layerGroups + blendGroup
        return project.copy(layers = newLayers, layerGroups = updatedGroups) to generatedIds
    }

    private fun colorDistance(cA: Int, cB: Int): Float {
        val dr = abs(Color.red(cA) - Color.red(cB)).toFloat()
        val dg = abs(Color.green(cA) - Color.green(cB)).toFloat()
        val db = abs(Color.blue(cA) - Color.blue(cB)).toFloat()
        return hypot(dr, hypot(dg, db))
    }

    private fun computeSmoothColorSteps(a: CanvasLayer, b: CanvasLayer): Int {
        val fillA = extractEffectiveFillType(a)
        val fillB = extractEffectiveFillType(b)
        val dist = if (fillA == FillType.GRADIENT || fillB == FillType.GRADIENT) {
            val gA = if (fillA == FillType.GRADIENT) extractGradient(a) else solidToGradient(extractPrimaryColor(a), extractGradient(b))
            val gB = if (fillB == FillType.GRADIENT) extractGradient(b) else solidToGradient(extractPrimaryColor(b), extractGradient(a))
            val offsets = mergedStopOffsets(gA, gB)
            var maxD = 0f
            for (off in offsets) {
                val c1 = sampleGradientColor(gA, off)
                val c2 = sampleGradientColor(gB, off)
                maxD = max(maxD, colorDistance(c1, c2))
            }
            maxD
        } else {
            colorDistance(extractPrimaryColor(a), extractPrimaryColor(b))
        }
        return (dist / 6.5f).roundToInt().coerceIn(8, 96)
    }

    private fun extractEffectiveFillType(layer: CanvasLayer): FillType = when (layer) {
        is ShapeLayer -> layer.effectiveFillType()
        is TextLayer -> layer.effectiveFillType()
        else -> FillType.COLOR
    }

    private fun extractGradient(layer: CanvasLayer): GradientFill = when (layer) {
        is ShapeLayer -> layer.gradient
        is TextLayer -> layer.gradient
        else -> GradientFill()
    }

    private fun extractPrimaryColor(layer: CanvasLayer): Int {
        return when (layer) {
            is ShapeLayer -> layer.effectiveFillColor()
            is BezierLayer -> if (layer.fillEnabled) layer.color else layer.stroke.color
            is ArrowLayer -> layer.color
            is TextLayer -> layer.effectiveFillColor()
            else -> Color.WHITE
        }
    }

    private fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val a = lerp(Color.alpha(c1).toFloat(), Color.alpha(c2).toFloat(), t).roundToInt().coerceIn(0, 255)
        val r = lerp(Color.red(c1).toFloat(), Color.red(c2).toFloat(), t).roundToInt().coerceIn(0, 255)
        val g = lerp(Color.green(c1).toFloat(), Color.green(c2).toFloat(), t).roundToInt().coerceIn(0, 255)
        val b = lerp(Color.blue(c1).toFloat(), Color.blue(c2).toFloat(), t).roundToInt().coerceIn(0, 255)
        return Color.argb(a, r, g, b)
    }

    private fun lerpAngleDeg(a: Float, b: Float, t: Float): Float {
        var delta = ((b - a + 540f) % 360f) - 180f
        if (delta < -180f) delta += 360f
        return a + delta * t
    }

    private fun normalizedStops(g: GradientFill): List<GradientStop> {
        val raw = g.stops
            .map { GradientStop(it.offset.coerceIn(0f, 1f), it.color) }
            .sortedBy { it.offset }
        return when {
            raw.isEmpty() -> listOf(GradientStop(0f, Color.WHITE), GradientStop(1f, Color.BLACK))
            raw.size == 1 -> listOf(GradientStop(0f, raw[0].color), GradientStop(1f, raw[0].color))
            else -> raw
        }
    }

    private fun sampleGradientColor(g: GradientFill, offset: Float): Int {
        val stops = normalizedStops(g)
        val x = offset.coerceIn(0f, 1f)
        if (x <= stops.first().offset) return stops.first().color
        if (x >= stops.last().offset) return stops.last().color
        for (i in 0 until stops.lastIndex) {
            val s0 = stops[i]
            val s1 = stops[i + 1]
            if (x <= s1.offset) {
                val span = (s1.offset - s0.offset).coerceAtLeast(0.0001f)
                val localT = ((x - s0.offset) / span).coerceIn(0f, 1f)
                return lerpColor(s0.color, s1.color, localT)
            }
        }
        return stops.last().color
    }

    private fun mergedStopOffsets(a: GradientFill, b: GradientFill): List<Float> {
        val all = ArrayList<Float>()
        all.add(0f)
        all.add(1f)
        normalizedStops(a).forEach { all.add(it.offset) }
        normalizedStops(b).forEach { all.add(it.offset) }
        all.sort()
        val deduped = ArrayList<Float>(all.size)
        for (v in all) {
            if (deduped.isEmpty() || abs(v - deduped.last()) > 0.002f) {
                deduped.add(v.coerceIn(0f, 1f))
            }
        }
        if (deduped.first() > 0f) deduped.add(0, 0f)
        if (deduped.last() < 1f) deduped.add(1f)
        return deduped
    }

    private fun solidToGradient(solidColor: Int, reference: GradientFill): GradientFill {
        val stops = normalizedStops(reference).map { GradientStop(it.offset, solidColor) }
        return reference.copy(stops = stops)
    }

    private fun lerpNullableFloat(a: Float?, b: Float?, t: Float): Float? {
        return when {
            a != null && b != null -> lerp(a, b, t)
            a != null -> a
            else -> b
        }
    }

    private fun lerpGradient(a: GradientFill, b: GradientFill, t: Float): GradientFill {
        val offsets = mergedStopOffsets(a, b)
        val mergedStops = offsets.map { off ->
            GradientStop(
                offset = off,
                color = lerpColor(sampleGradientColor(a, off), sampleGradientColor(b, off), t)
            )
        }
        return GradientFill(
            type = if (t < 0.5f) a.type else b.type,
            angle = lerpAngleDeg(a.angle, b.angle, t),
            stops = mergedStops,
            startX = lerpNullableFloat(a.startX, b.startX, t),
            startY = lerpNullableFloat(a.startY, b.startY, t),
            endX = lerpNullableFloat(a.endX, b.endX, t),
            endY = lerpNullableFloat(a.endY, b.endY, t)
        )
    }

    private data class BlendedFill(
        val fillType: FillType,
        val colorEnabled: Boolean,
        val color: Int,
        val gradient: GradientFill
    )

    private fun interpolateFill(
        typeA: FillType,
        colorA: Int,
        gradA: GradientFill,
        typeB: FillType,
        colorB: Int,
        gradB: GradientFill,
        t: Float
    ): BlendedFill {
        val hasA = typeA != FillType.NONE
        val hasB = typeB != FillType.NONE
        if (!hasA && !hasB) {
            return BlendedFill(FillType.NONE, false, colorA, gradA)
        }
        val aIsGrad = typeA == FillType.GRADIENT
        val bIsGrad = typeB == FillType.GRADIENT
        return when {
            aIsGrad && bIsGrad -> {
                val nGrad = lerpGradient(gradA, gradB, t)
                val midColor = sampleGradientColor(nGrad, 0.5f)
                BlendedFill(FillType.GRADIENT, true, midColor, nGrad)
            }
            aIsGrad && !bIsGrad -> {
                val targetGrad = if (hasB) solidToGradient(colorB, gradA) else gradA
                val nGrad = lerpGradient(gradA, targetGrad, t)
                val midColor = sampleGradientColor(nGrad, 0.5f)
                BlendedFill(FillType.GRADIENT, true, midColor, nGrad)
            }
            !aIsGrad && bIsGrad -> {
                val startGrad = if (hasA) solidToGradient(colorA, gradB) else gradB
                val nGrad = lerpGradient(startGrad, gradB, t)
                val midColor = sampleGradientColor(nGrad, 0.5f)
                BlendedFill(FillType.GRADIENT, true, midColor, nGrad)
            }
            else -> {
                val cA = if (hasA) colorA else colorB
                val cB = if (hasB) colorB else colorA
                val nColor = lerpColor(cA, cB, t)
                BlendedFill(FillType.COLOR, true, nColor, gradA)
            }
        }
    }

    private fun resolveStrokeColor(
        enabledA: Boolean,
        colorA: Int,
        enabledB: Boolean,
        colorB: Int,
        t: Float
    ): Int = when {
        enabledA && enabledB -> lerpColor(colorA, colorB, t)
        enabledA -> colorA
        enabledB -> colorB
        else -> colorA
    }

    private fun interpolateCornerRadii(a: ShapeLayer, b: ShapeLayer, t: Float): Pair<Int, List<Float>?> {
        val rA = a.cornerRadii?.takeIf { it.size == 4 }
            ?: List(4) { a.cornerRadius.toFloat() }
        val rB = b.cornerRadii?.takeIf { it.size == 4 }
            ?: List(4) { b.cornerRadius.toFloat() }
        val blended = List(4) { idx -> lerp(rA[idx], rB[idx], t).coerceIn(0f, 100f) }
        val avg = (blended.sum() / 4f).roundToInt().coerceIn(0, 100)
        return avg to if (blended.any { it > 0.01f }) blended else null
    }

    private fun interpolateLayer(
        a: CanvasLayer,
        b: CanvasLayer,
        t: Float,
        newId: String,
        newName: String,
        orientation: BlendOrientation,
        spineAngleDeg: Float
    ): CanvasLayer {
        val nx = lerp(a.x, b.x, t)
        val ny = lerp(a.y, b.y, t)
        val nw = lerp(a.width, b.width, t).coerceAtLeast(1f)
        val nh = lerp(a.height, b.height, t).coerceAtLeast(1f)
        val nRot = when (orientation) {
            BlendOrientation.ALIGN_TO_PAGE -> lerpAngleDeg(a.rotation, b.rotation, t)
            BlendOrientation.ALIGN_TO_PATH -> lerpAngleDeg(a.rotation, b.rotation, t) + spineAngleDeg
        }
        val nOp = lerp(a.opacity.toFloat(), b.opacity.toFloat(), t).roundToInt().coerceIn(0, 100)

        return when {
            a is ShapeLayer && b is ShapeLayer -> {
                val fill = interpolateFill(
                    typeA = a.effectiveFillType(),
                    colorA = a.effectiveFillColor(),
                    gradA = a.gradient,
                    typeB = b.effectiveFillType(),
                    colorB = b.effectiveFillColor(),
                    gradB = b.gradient,
                    t = t
                )
                val nFillOp = lerp(a.fillOpacity.toFloat(), b.fillOpacity.toFloat(), t).roundToInt().coerceIn(0, 100)
                val (nCr, nRadii) = interpolateCornerRadii(a, b, t)
                val wA = if (a.stroke.enabled) a.stroke.width else 0f
                val wB = if (b.stroke.enabled) b.stroke.width else 0f
                val nStrokeW = lerp(wA, wB, t).coerceAtLeast(0f)
                val nStrokeC = resolveStrokeColor(a.stroke.enabled, a.stroke.color, b.stroke.enabled, b.stroke.color, t)
                val nStrokeOn = (a.stroke.enabled || b.stroke.enabled) && nStrokeW > 0f
                a.copy(
                    id = newId,
                    name = newName,
                    x = nx,
                    y = ny,
                    width = nw,
                    height = nh,
                    rotation = nRot,
                    opacity = nOp,
                    cornerRadius = nCr,
                    cornerRadii = nRadii,
                    cornerEnabled = if (t < 0.5f) a.cornerEnabled else b.cornerEnabled,
                    fillType = fill.fillType,
                    colorEnabled = fill.colorEnabled,
                    color = fill.color,
                    gradient = fill.gradient,
                    fillOpacity = nFillOp,
                    stroke = a.stroke.copy(
                        enabled = nStrokeOn,
                        color = nStrokeC,
                        width = nStrokeW
                    ),
                    groupId = null
                )
            }
            a is BezierLayer && b is BezierLayer -> {
                val nColor = lerpColor(a.color, b.color, t)
                val wA = if (a.stroke.enabled) a.stroke.width else 0f
                val wB = if (b.stroke.enabled) b.stroke.width else 0f
                val nStrokeW = lerp(wA, wB, t).coerceAtLeast(0f)
                val nStrokeC = resolveStrokeColor(a.stroke.enabled, a.stroke.color, b.stroke.enabled, b.stroke.color, t)
                val sameCount = a.anchors.size == b.anchors.size && a.anchors.isNotEmpty()
                val nAnchors = if (sameCount) {
                    a.anchors.indices.map { idx ->
                        val p1 = a.anchors[idx]
                        val p2 = b.anchors[idx]
                        p1.copy(
                            x = lerp(p1.x, p2.x, t),
                            y = lerp(p1.y, p2.y, t),
                            ctrlInX = lerp(p1.ctrlInX, p2.ctrlInX, t),
                            ctrlInY = lerp(p1.ctrlInY, p2.ctrlInY, t),
                            ctrlOutX = lerp(p1.ctrlOutX, p2.ctrlOutX, t),
                            ctrlOutY = lerp(p1.ctrlOutY, p2.ctrlOutY, t)
                        )
                    }
                } else {
                    a.anchors
                }
                a.copy(
                    id = newId,
                    name = newName,
                    x = nx,
                    y = ny,
                    width = nw,
                    height = nh,
                    rotation = nRot,
                    opacity = nOp,
                    anchors = nAnchors,
                    color = nColor,
                    stroke = a.stroke.copy(
                        enabled = (a.stroke.enabled || b.stroke.enabled) && nStrokeW > 0f,
                        color = nStrokeC,
                        width = nStrokeW
                    ),
                    groupId = null
                )
            }
            a is ArrowLayer && b is ArrowLayer -> {
                val nColor = lerpColor(a.color, b.color, t)
                val wA = if (a.stroke.enabled) a.stroke.width else 0f
                val wB = if (b.stroke.enabled) b.stroke.width else 0f
                val nStrokeW = lerp(wA, wB, t).coerceAtLeast(0f)
                val nStrokeC = resolveStrokeColor(a.stroke.enabled, a.stroke.color, b.stroke.enabled, b.stroke.color, t)
                a.copy(
                    id = newId,
                    name = newName,
                    x = nx,
                    y = ny,
                    width = nw,
                    height = nh,
                    rotation = nRot,
                    opacity = nOp,
                    stemWidth = lerp(a.stemWidth, b.stemWidth, t).coerceAtLeast(1f),
                    headSize = lerp(a.headSize, b.headSize, t).coerceAtLeast(2f),
                    color = nColor,
                    stroke = a.stroke.copy(
                        enabled = (a.stroke.enabled || b.stroke.enabled) && nStrokeW > 0f,
                        color = nStrokeC,
                        width = nStrokeW
                    ),
                    groupId = null
                )
            }
            a is TextLayer && b is TextLayer -> {
                val fill = interpolateFill(
                    typeA = a.effectiveFillType(),
                    colorA = a.effectiveFillColor(),
                    gradA = a.gradient,
                    typeB = b.effectiveFillType(),
                    colorB = b.effectiveFillColor(),
                    gradB = b.gradient,
                    t = t
                )
                val wA = if (a.stroke.enabled) a.stroke.width else 0f
                val wB = if (b.stroke.enabled) b.stroke.width else 0f
                val nStrokeW = lerp(wA, wB, t).coerceAtLeast(0f)
                val nStrokeC = resolveStrokeColor(a.stroke.enabled, a.stroke.color, b.stroke.enabled, b.stroke.color, t)
                a.copy(
                    id = newId,
                    name = newName,
                    x = nx,
                    y = ny,
                    rotation = nRot,
                    opacity = nOp,
                    fontSize = lerp(a.fontSize, b.fontSize, t).coerceAtLeast(6f),
                    fillType = fill.fillType,
                    colorEnabled = fill.colorEnabled,
                    color = fill.color,
                    gradient = fill.gradient,
                    stroke = a.stroke.copy(
                        enabled = (a.stroke.enabled || b.stroke.enabled) && nStrokeW > 0f,
                        color = nStrokeC,
                        width = nStrokeW
                    ),
                    groupId = null
                )
            }
            else -> {
                val nColor = lerpColor(extractPrimaryColor(a), extractPrimaryColor(b), t)
                when (a) {
                    is ShapeLayer -> a.copy(id = newId, name = newName, x = nx, y = ny, width = nw, height = nh, rotation = nRot, opacity = nOp, color = nColor, gradient = a.gradient, groupId = null)
                    is BezierLayer -> a.copy(id = newId, name = newName, x = nx, y = ny, width = nw, height = nh, rotation = nRot, opacity = nOp, color = nColor, groupId = null)
                    is ArrowLayer -> a.copy(id = newId, name = newName, x = nx, y = ny, width = nw, height = nh, rotation = nRot, opacity = nOp, color = nColor, groupId = null)
                    is TextLayer -> a.copy(id = newId, name = newName, x = nx, y = ny, rotation = nRot, opacity = nOp, color = nColor, groupId = null)
                    else -> a
                }
            }
        }
    }
}
