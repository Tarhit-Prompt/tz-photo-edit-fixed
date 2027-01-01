package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath

import com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableNode

import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt


internal fun VectorPathNodeEditor.roundNodeCornerImpl(
    subpaths: List<EditableSubpath>,
    subpathIdx: Int,
    nodeIdx: Int,
    radiusFraction: Float
): Pair<List<EditableSubpath>, Int> {
    if (subpathIdx !in subpaths.indices) return subpaths to nodeIdx
    val sp = subpaths[subpathIdx]
    val nodes = sp.nodes
    if (nodeIdx !in nodes.indices || nodes.size < 3) return subpaths to nodeIdx
    val frac = radiusFraction.coerceIn(0f, 1f)
    if (frac <= 0.005f) return subpaths to nodeIdx

    val prevIdx = if (nodeIdx > 0) nodeIdx - 1 else if (sp.closed) nodes.lastIndex else -1
    val nextIdx = if (nodeIdx < nodes.lastIndex) nodeIdx + 1 else if (sp.closed) 0 else -1
    if (prevIdx < 0 || nextIdx < 0) return subpaths to nodeIdx

    val prev = nodes[prevIdx]
    val cur = nodes[nodeIdx]
    val next = nodes[nextIdx]

    val v1x = prev.x - cur.x
    val v1y = prev.y - cur.y
    val v2x = next.x - cur.x
    val v2y = next.y - cur.y
    val len1 = hypot(v1x, v1y)
    val len2 = hypot(v2x, v2y)
    if (len1 < 1e-4f || len2 < 1e-4f) return subpaths to nodeIdx

    val maxDist = min(len1, len2) * 0.45f
    val d = maxDist * frac
    if (d < 1e-4f) return subpaths to nodeIdx

    val u1x = v1x / len1
    val u1y = v1y / len1
    val u2x = v2x / len2
    val u2y = v2y / len2

    val p1x = cur.x + u1x * d
    val p1y = cur.y + u1y * d
    val p2x = cur.x + u2x * d
    val p2y = cur.y + u2y * d

    // Kappa factor for smooth circular arc approximation
    val k = 0.5522848f
    val c1x = p1x + (cur.x - p1x) * k
    val c1y = p1y + (cur.y - p1y) * k
    val c2x = p2x + (cur.x - p2x) * k
    val c2y = p2y + (cur.y - p2y) * k

    if (!p1x.isFinite() || !p1y.isFinite() || !p2x.isFinite() || !p2y.isFinite()) {
        return subpaths to nodeIdx
    }

    val entryNode = EditableNode(
        x = p1x, y = p1y,
        ctrlInX = p1x, ctrlInY = p1y,
        ctrlOutX = c1x, ctrlOutY = c1y
    )
    val exitNode = EditableNode(
        x = p2x, y = p2y,
        ctrlInX = c2x, ctrlInY = c2y,
        ctrlOutX = p2x, ctrlOutY = p2y
    )

    val nextList = nodes.toMutableList()
    nextList[nodeIdx] = entryNode
    nextList.add(nodeIdx + 1, exitNode)
    val updated = subpaths.toMutableList().apply { this[subpathIdx] = sp.copy(nodes = nextList) }
    return updated to nodeIdx
}

data class LiveCornerWidget(
    val subpathIdx: Int,
    val nodeIdx: Int,
    val anchorX: Float,
    val anchorY: Float,
    val handleX: Float,
    val handleY: Float,
    val bisectorX: Float,
    val bisectorY: Float,
    val maxPullDist: Float
)

/** Shared inward distance separating Live Corner rounding widgets from corner anchor nodes. */
const val LIVE_CORNER_MIN_OFFSET_PX = 48f

/** Generous invisible touch hit radius (in screen-scaled px) for Live Corner rounding widgets. */
const val LIVE_CORNER_HIT_RADIUS_PX = 38f

/**
 * Computes Adobe Illustrator-style Live Corner rounding widget geometry in local layer pixels
 * for the selected corner anchor node. Returns null for collinear, smooth, or degenerate corners.
 */
internal fun VectorPathNodeEditor.computeLiveCornerWidgetImpl(
    width: Float,
    height: Float,
    subpaths: List<EditableSubpath>,
    subpathIdx: Int,
    nodeIdx: Int,
    currentFraction: Float = 0f,
    minOffsetPx: Float = LIVE_CORNER_MIN_OFFSET_PX
): LiveCornerWidget? {
    val sp = subpaths.getOrNull(subpathIdx) ?: return null
    val nodes = sp.nodes
    if (nodes.size < 3 || nodeIdx !in nodes.indices) return null
    if (!sp.closed && (nodeIdx == 0 || nodeIdx == nodes.lastIndex)) return null

    val prev = nodes[(nodeIdx - 1 + nodes.size) % nodes.size]
    val cur = nodes[nodeIdx]
    val next = nodes[(nodeIdx + 1) % nodes.size]
    if (!cur.x.isFinite() || !cur.y.isFinite()) return null

    val ax = cur.x * width
    val ay = cur.y * height
    val v1x = prev.x * width - ax
    val v1y = prev.y * height - ay
    val v2x = next.x * width - ax
    val v2y = next.y * height - ay
    val len1 = hypot(v1x, v1y)
    val len2 = hypot(v2x, v2y)
    if (len1 < 4f || len2 < 4f) return null

    val u1x = v1x / len1
    val u1y = v1y / len1
    val u2x = v2x / len2
    val u2y = v2y / len2
    val bxRaw = u1x + u2x
    val byRaw = u1y + u2y
    val bLen = hypot(bxRaw, byRaw)
    if (bLen < 0.08f) return null // nearly straight / 180-deg collinear

    val bx = bxRaw / bLen
    val by = byRaw / bLen
    val maxPull = (minOf(len1, len2) * 0.48f).coerceAtLeast(minOffsetPx)
    val offset = (minOffsetPx + maxPull * 0.65f * currentFraction.coerceIn(0f, 1f)).coerceAtMost(maxPull)
    return LiveCornerWidget(
        subpathIdx = subpathIdx,
        nodeIdx = nodeIdx,
        anchorX = ax,
        anchorY = ay,
        handleX = ax + bx * offset,
        handleY = ay + by * offset,
        bisectorX = bx,
        bisectorY = by,
        maxPullDist = maxPull
    )
}

/**
 * Parametric Adobe Illustrator-style Live Corner handle descriptor.
 * Supports both All-Corners symmetric rounding and Single-Corner independent rounding.
 */
data class ParametricCornerWidget(
    val cornerIdx: Int,        // 0=TL, 1=TR, 2=BR, 3=BL (or mapped corner slot % 4)
    val anchorX: Float,        // sharp corner vertex X in local layer px
    val anchorY: Float,        // sharp corner vertex Y in local layer px
    val handleX: Float,        // widget center X in local layer px (rides inward with radius)
    val handleY: Float,        // widget center Y in local layer px
    val bisectorX: Float,      // unit inward bisector X
    val bisectorY: Float,      // unit inward bisector Y
    val currentRadiusPx: Float,
    val maxRadiusPx: Float,
    val subpathIdx: Int = 0,
    val nodeIdx: Int = -1
)

/**
 * Computes ALL Adobe Illustrator-style Live Corner widgets for a ShapeLayer so all sharp
 * corners show concentric white/blue drag dots simultaneously (matching Direct Selection).
 */
internal fun VectorPathNodeEditor.computeAllLiveCornerWidgetsImpl(
    shape: com.tzerone.tzphotoedit.model.ShapeLayer,
    minOffsetPx: Float = LIVE_CORNER_MIN_OFFSET_PX
): List<ParametricCornerWidget> {
    val w = (if (shape.width.isFinite()) shape.width else 1f).coerceAtLeast(1f)
    val h = (if (shape.height.isFinite()) shape.height else 1f).coerceAtLeast(1f)
    val hw = w * 0.5f
    val hh = h * 0.5f
    val maxR = (minOf(w, h) * 0.5f).coerceAtLeast(1f)
    val effRadii = ShapeCornerRadiusEngine.resolveEffectiveRadii(shape)

    if (shape.customVectorPath == null &&
        shape.shapeLabel == com.tzerone.tzphotoedit.model.BoundedShapeLabel.RECT
    ) {
        val invSqrt2 = 0.70710677f
        val corners = arrayOf(
            floatArrayOf(-hw, -hh, invSqrt2, invSqrt2),   // 0: TL
            floatArrayOf(hw, -hh, -invSqrt2, invSqrt2),   // 1: TR
            floatArrayOf(hw, hh, -invSqrt2, -invSqrt2),   // 2: BR
            floatArrayOf(-hw, hh, invSqrt2, -invSqrt2)    // 3: BL
        )
        return corners.mapIndexed { idx, c ->
            val r = effRadii[idx].coerceIn(0f, maxR)
            val safeMin = minOffsetPx.coerceAtMost(maxR * 0.78f)
            // Ride smoothly inward along the 45-degree bisector toward the arc center as R grows
            val dist = (safeMin + r * 0.85f).coerceAtMost(maxR * 1.25f)
            ParametricCornerWidget(
                cornerIdx = idx,
                anchorX = c[0],
                anchorY = c[1],
                handleX = c[0] + c[2] * dist,
                handleY = c[1] + c[3] * dist,
                bisectorX = c[2],
                bisectorY = c[3],
                currentRadiusPx = r,
                maxRadiusPx = maxR,
                subpathIdx = 0,
                nodeIdx = idx
            )
        }
    }

    val subpaths = try {
        extractSubpaths(shape)
    } catch (_: Throwable) {
        emptyList()
    }
    val out = ArrayList<ParametricCornerWidget>(8)
    var slot = 0
    for (spIdx in subpaths.indices) {
        val sp = subpaths[spIdx]
        if (sp.nodes.size < 3) continue
        for (nIdx in sp.nodes.indices) {
            val cIdx = slot % 4
            val curR = effRadii[cIdx].coerceIn(0f, maxR)
            val lc = computeLiveCornerWidget(
                width = w,
                height = h,
                subpaths = subpaths,
                subpathIdx = spIdx,
                nodeIdx = nIdx,
                currentFraction = (curR / maxR).coerceIn(0f, 1f),
                minOffsetPx = minOffsetPx
            ) ?: continue
            out.add(
                ParametricCornerWidget(
                    cornerIdx = cIdx,
                    anchorX = lc.anchorX,
                    anchorY = lc.anchorY,
                    handleX = lc.handleX,
                    handleY = lc.handleY,
                    bisectorX = lc.bisectorX,
                    bisectorY = lc.bisectorY,
                    currentRadiusPx = curR,
                    maxRadiusPx = maxR,
                    subpathIdx = spIdx,
                    nodeIdx = nIdx
                )
            )
            slot++
            if (out.size >= 16) return out
        }
    }
    return out
}
