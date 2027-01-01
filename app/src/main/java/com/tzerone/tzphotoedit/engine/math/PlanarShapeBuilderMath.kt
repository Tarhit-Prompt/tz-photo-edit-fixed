package com.tzerone.tzphotoedit.engine

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin planar arrangement & segment-splitting math for Adobe Illustrator-style
 * Shape Builder. Splits overlapping closed polygon contours AND open cut polylines at every
 * segment-segment intersection, prunes dangling dead-end branches, and extracts minimal
 * non-overlapping bounded faces (preserving nested holes cleanly).
 */
object PlanarShapeBuilderMath {

    data class Pt(val x: Double, val y: Double)

    data class ClosedInputPoly(
        val ownerIndex: Int,
        val color: Int,
        val rings: List<List<Pt>>,
        val useNonZeroWinding: Boolean = false,
        val isFillNone: Boolean = false
    )

    data class ExtractedFace(
        val outer: List<Pt>,
        val holes: List<List<Pt>>,
        val topOwnerIndex: Int,
        val color: Int,
        val allOwnerIndices: Set<Int>
    )

    internal data class RawSeg(
        val x1: Double,
        val y1: Double,
        val x2: Double,
        val y2: Double,
        val minX: Double,
        val minY: Double,
        val maxX: Double,
        val maxY: Double
    )

    internal data class HalfEdge(
        val from: Int,
        val to: Int,
        val twin: Int,
        val angle: Double
    )

    internal data class RawCycle(
        val points: List<Pt>,
        val absArea: Double,
        val minX: Double,
        val minY: Double,
        val maxX: Double,
        val maxY: Double
    )

    /**
     * Simplifies a dragged polyline with Ramer-Douglas-Peucker while preserving endpoints.
     */
    fun simplifyPolyline(points: List<Pt>, epsilon: Double): List<Pt> {
        if (points.size <= 2) return points
        var maxDist = 0.0
        var splitIdx = 0
        val a = points.first()
        val b = points.last()
        for (i in 1 until points.lastIndex) {
            val d = pointToSegmentDistance(points[i], a, b)
            if (d > maxDist) {
                maxDist = d
                splitIdx = i
            }
        }
        return if (maxDist > epsilon) {
            val left = simplifyPolyline(points.subList(0, splitIdx + 1), epsilon)
            val right = simplifyPolyline(points.subList(splitIdx, points.size), epsilon)
            val out = ArrayList<Pt>(left.size + right.size - 1)
            out.addAll(left)
            for (k in 1 until right.size) out.add(right[k])
            out
        } else {
            listOf(a, b)
        }
    }

    /**
     * Computes planar arrangement faces from [closedPolys] sliced by each other and by
     * optional [openPolylines] (e.g., open Bezier curves or Shape Builder cut lines).
     */
    fun extractFaces(
        closedPolys: List<ClosedInputPoly>,
        openPolylines: List<List<Pt>> = emptyList(),
        weldEps: Double = 0.08
    ): List<ExtractedFace> {
        val rawSegs = ArrayList<RawSeg>(256)

        for (poly in closedPolys) {
            for (ring in poly.rings) {
                if (ring.size < 3) continue
                for (i in ring.indices) {
                    val p0 = ring[i]
                    val p1 = ring[(i + 1) % ring.size]
                    if (hypot(p1.x - p0.x, p1.y - p0.y) >= 1e-3) {
                        rawSegs.add(makeSeg(p0.x, p0.y, p1.x, p1.y))
                    }
                }
            }
        }

        for (line in openPolylines) {
            if (line.size < 2) continue
            for (i in 0 until line.lastIndex) {
                val p0 = line[i]
                val p1 = line[i + 1]
                if (hypot(p1.x - p0.x, p1.y - p0.y) >= 1e-3) {
                    rawSegs.add(makeSeg(p0.x, p0.y, p1.x, p1.y))
                }
            }
        }

        if (rawSegs.isEmpty()) return emptyList()

        // 1. Find all segment-segment intersections & near T-junctions and record split parameters t in [0, 1]
        val splits = Array(rawSegs.size) { ArrayList<Double>(4).apply { add(0.0); add(1.0) } }
        val bboxPad = max(0.02, weldEps)
        val snapProjEps = max(0.015, weldEps * 0.25)

        // X-axis Sweep-and-Prune: drops segment intersection from O(N^2) to ~O(N log N)
        val sortedOrder = Array(rawSegs.size) { it }
        sortedOrder.sortWith { a, b -> rawSegs[a].minX.compareTo(rawSegs[b].minX) }
        for (ai in sortedOrder.indices) {
            val i = sortedOrder[ai]
            val s1 = rawSegs[i]
            val s1MaxXPad = s1.maxX + bboxPad
            val s1MinYPad = s1.minY - bboxPad
            val s1MaxYPad = s1.maxY + bboxPad
            for (bi in (ai + 1) until sortedOrder.size) {
                val j = sortedOrder[bi]
                val s2 = rawSegs[j]
                if (s2.minX > s1MaxXPad) break
                if (s2.maxY < s1MinYPad || s2.minY > s1MaxYPad) continue
                intersectAndCollectSplits(s1, s2, snapProjEps, splits[i], splits[j])
            }
        }

        // 2. Split segments and weld vertices using spatial hash + 3x3 metric search
        val cellSize = max(0.1, weldEps * 2.0)
        val spatialGrid = HashMap<Long, MutableList<Int>>()
        val weldedPts = ArrayList<Pt>(rawSegs.size * 2)

        fun weldVertex(x: Double, y: Double): Int {
            val gx = kotlin.math.floor(x / cellSize).toInt()
            val gy = kotlin.math.floor(y / cellSize).toInt()
            var bestIdx = -1
            var bestDist = weldEps
            for (dxCell in -1..1) {
                for (dyCell in -1..1) {
                    val key = ((gx + dxCell).toLong() shl 32) xor ((gy + dyCell).toLong() and 0xFFFFFFFFL)
                    val bucket = spatialGrid[key] ?: continue
                    for (idx in bucket) {
                        val pt = weldedPts[idx]
                        val d = hypot(pt.x - x, pt.y - y)
                        if (d <= bestDist) {
                            bestDist = d
                            bestIdx = idx
                        }
                    }
                }
            }
            if (bestIdx >= 0) return bestIdx
            val newIdx = weldedPts.size
            weldedPts.add(Pt(x, y))
            val key = (gx.toLong() shl 32) xor (gy.toLong() and 0xFFFFFFFFL)
            spatialGrid.getOrPut(key) { ArrayList(2) }.add(newIdx)
            return newIdx
        }

        val edgeSet = LinkedHashSet<Long>(rawSegs.size * 2)
        val adj = HashMap<Int, LinkedHashSet<Int>>()

        for (i in rawSegs.indices) {
            val s = rawSegs[i]
            val ts = splits[i]
            ts.sort()
            var prevT = 0.0
            var prevV = weldVertex(s.x1, s.y1)
            val endV = weldVertex(s.x2, s.y2)
            for (k in 1 until ts.size) {
                val rawT = ts[k]
                val t = if (k == ts.lastIndex || rawT >= 1.0 - 1e-5) 1.0 else rawT
                if (t - prevT <= 1e-5 && k != ts.lastIndex) continue
                val curV = if (t >= 1.0 - 1e-5) endV else {
                    val px = s.x1 + (s.x2 - s.x1) * t
                    val py = s.y1 + (s.y2 - s.y1) * t
                    weldVertex(px, py)
                }
                if (curV != prevV) {
                    val u = min(prevV, curV)
                    val v = max(prevV, curV)
                    val eKey = (u.toLong() shl 32) xor (v.toLong() and 0xFFFFFFFFL)
                    if (edgeSet.add(eKey)) {
                        adj.getOrPut(u) { LinkedHashSet() }.add(v)
                        adj.getOrPut(v) { LinkedHashSet() }.add(u)
                    }
                }
                prevT = t
                prevV = curV
            }
        }

        // 3. Iteratively prune degree-1 dangling vertices (open line tails / incomplete slits)
        val queue = ArrayDeque<Int>()
        for ((v, nbrs) in adj) {
            if (nbrs.size <= 1) queue.addLast(v)
        }
        while (queue.isNotEmpty()) {
            val u = queue.removeFirst()
            val nbrs = adj[u] ?: continue
            if (nbrs.size > 1) continue
            val iterator = nbrs.iterator()
            if (iterator.hasNext()) {
                val v = iterator.next()
                nbrs.clear()
                val vNbrs = adj[v]
                if (vNbrs != null) {
                    vNbrs.remove(u)
                    if (vNbrs.size <= 1) {
                        queue.addLast(v)
                    }
                }
            }
        }

        // Collect surviving edges
        val halfEdges = ArrayList<HalfEdge>(edgeSet.size * 2)
        val outgoing = HashMap<Int, MutableList<Int>>()
        for (eKey in edgeSet) {
            val u = (eKey ushr 32).toInt()
            val v = (eKey and 0xFFFFFFFFL).toInt()
            if (adj[u]?.contains(v) != true) continue
            val pU = weldedPts[u]
            val pV = weldedPts[v]
            val idx0 = halfEdges.size
            val idx1 = idx0 + 1
            halfEdges.add(HalfEdge(u, v, idx1, atan2(pV.y - pU.y, pV.x - pU.x)))
            halfEdges.add(HalfEdge(v, u, idx0, atan2(pU.y - pV.y, pU.x - pV.x)))
            outgoing.getOrPut(u) { ArrayList(4) }.add(idx0)
            outgoing.getOrPut(v) { ArrayList(4) }.add(idx1)
        }

        if (halfEdges.isEmpty()) return emptyList()

        // 4. Sort outgoing half-edges CCW at each vertex and precompute next half-edge map
        val posInOrigin = IntArray(halfEdges.size)
        for ((_, list) in outgoing) {
            list.sortBy { halfEdges[it].angle }
            for (pos in list.indices) {
                posInOrigin[list[pos]] = pos
            }
        }

        val nextEdge = IntArray(halfEdges.size) { -1 }
        for (e in halfEdges.indices) {
            val twin = halfEdges[e].twin
            val dest = halfEdges[e].to
            val outList = outgoing[dest] ?: continue
            val deg = outList.size
            if (deg == 0) continue
            val tPos = posInOrigin[twin]
            // Step clockwise from incoming twin to trace bounded minimal cycle with positive shoelace area
            val prevPos = (tPos - 1 + deg) % deg
            nextEdge[e] = outList[prevPos]
        }

        // 5. Extract all minimal bounded positive-area cycles
        val visited = BooleanArray(halfEdges.size)
        val positiveCycles = ArrayList<RawCycle>()
        for (startEdge in halfEdges.indices) {
            if (visited[startEdge]) continue
            val cyclePts = ArrayList<Pt>(16)
            var cur = startEdge
            var steps = 0
            var closed = false
            while (cur >= 0 && !visited[cur] && steps <= halfEdges.size) {
                visited[cur] = true
                cyclePts.add(weldedPts[halfEdges[cur].from])
                cur = nextEdge[cur]
                steps++
                if (cur == startEdge) {
                    closed = true
                    break
                }
            }
            if (!closed || cyclePts.size < 3) continue
            val signedArea = computeSignedArea(cyclePts)
            if (signedArea > 0.25) {
                var minX = Double.POSITIVE_INFINITY
                var minY = Double.POSITIVE_INFINITY
                var maxX = Double.NEGATIVE_INFINITY
                var maxY = Double.NEGATIVE_INFINITY
                for (p in cyclePts) {
                    if (p.x < minX) minX = p.x
                    if (p.y < minY) minY = p.y
                    if (p.x > maxX) maxX = p.x
                    if (p.y > maxY) maxY = p.y
                }
                if (maxX - minX >= 0.4 && maxY - minY >= 0.4) {
                    positiveCycles.add(RawCycle(cyclePts, signedArea, minX, minY, maxX, maxY))
                }
            }
        }

        if (positiveCycles.isEmpty()) return emptyList()

        // 6. Build containment hierarchy so disjoint nested cycles become clean non-overlapping holes
        positiveCycles.sortBy { it.absArea }
        val parentIdx = IntArray(positiveCycles.size) { -1 }
        val directHoles = Array(positiveCycles.size) { ArrayList<List<Pt>>() }
        val samplePts = Array<Pt?>(positiveCycles.size) { null }

        for (i in positiveCycles.indices) {
            val inner = positiveCycles[i]
            val innerPt = findInteriorPoint(inner.points, emptyList()) ?: continue
            samplePts[i] = innerPt
            for (j in (i + 1) until positiveCycles.size) {
                val outer = positiveCycles[j]
                if (inner.absArea >= outer.absArea - 0.5) continue
                if (innerPt.x <= outer.minX || innerPt.x >= outer.maxX ||
                    innerPt.y <= outer.minY || innerPt.y >= outer.maxY
                ) continue
                if (isPointInPolygon(innerPt, outer.points)) {
                    parentIdx[i] = j
                    directHoles[j].add(inner.points)
                    break
                }
            }
        }

        // 7. Filter faces against ClosedInputPolys and pick topmost visual owner
        val results = ArrayList<ExtractedFace>(positiveCycles.size)
        for (i in positiveCycles.indices) {
            val cycle = positiveCycles[i]
            val holes = directHoles[i]
            val pt = if (holes.isEmpty()) {
                samplePts[i] ?: findInteriorPoint(cycle.points, emptyList())
            } else {
                findInteriorPoint(cycle.points, holes)
            } ?: continue

            if (closedPolys.isNotEmpty()) {
                val owners = LinkedHashSet<Int>()
                var topAnyOwner = -1
                var topAnyColor = 0
                var topFilledOwner = -1
                var topFilledColor = 0
                for (poly in closedPolys) {
                    val inside = if (poly.useNonZeroWinding) {
                        isPointInNonZeroRings(pt, poly.rings)
                    } else {
                        isPointInEvenOddRings(pt, poly.rings)
                    }
                    if (inside) {
                        owners.add(poly.ownerIndex)
                        if (poly.ownerIndex >= topAnyOwner) {
                            topAnyOwner = poly.ownerIndex
                            topAnyColor = poly.color
                        }
                        if (!poly.isFillNone && poly.ownerIndex >= topFilledOwner) {
                            topFilledOwner = poly.ownerIndex
                            topFilledColor = poly.color
                        }
                    }
                }
                if (owners.isEmpty()) continue
                val topOwner = if (topFilledOwner >= 0) topFilledOwner else topAnyOwner
                val topColor = if (topFilledOwner >= 0) topFilledColor else topAnyColor
                results.add(
                    ExtractedFace(
                        outer = cycle.points,
                        holes = holes,
                        topOwnerIndex = topOwner,
                        color = topColor,
                        allOwnerIndices = owners
                    )
                )
            } else {
                results.add(
                    ExtractedFace(
                        outer = cycle.points,
                        holes = holes,
                        topOwnerIndex = 0,
                        color = 0,
                        allOwnerIndices = emptySet()
                    )
                )
            }
        }
        return results
    }

    internal fun makeSeg(x1: Double, y1: Double, x2: Double, y2: Double): RawSeg {
        return RawSeg(
            x1 = x1,
            y1 = y1,
            x2 = x2,
            y2 = y2,
            minX = min(x1, x2),
            minY = min(y1, y2),
            maxX = max(x1, x2),
            maxY = max(y1, y2)
        )
    }

    internal fun intersectAndCollectSplits(
        s1: RawSeg,
        s2: RawSeg,
        snapEps: Double,
        splits1: MutableList<Double>,
        splits2: MutableList<Double>
    ) {
        val dx1 = s1.x2 - s1.x1
        val dy1 = s1.y2 - s1.y1
        val dx2 = s2.x2 - s2.x1
        val dy2 = s2.y2 - s2.y1
        val denom = dx1 * dy2 - dy1 * dx2
        val len1 = hypot(dx1, dy1)
        val len2 = hypot(dx2, dy2)
        val sinTol = 1e-7 * max(1e-12, len1 * len2)

        if (abs(denom) > sinTol) {
            val rx = s2.x1 - s1.x1
            val ry = s2.y1 - s1.y1
            val t1 = (rx * dy2 - ry * dx2) / denom
            val t2 = (rx * dy1 - ry * dx1) / denom
            val pad1 = (snapEps / max(1e-6, len1)).coerceAtMost(0.05)
            val pad2 = (snapEps / max(1e-6, len2)).coerceAtMost(0.05)
            if (t1 >= -pad1 && t1 <= 1.0 + pad1 && t2 >= -pad2 && t2 <= 1.0 + pad2) {
                val ct1 = t1.coerceIn(0.0, 1.0)
                val ct2 = t2.coerceIn(0.0, 1.0)
                if (ct1 > 1e-5 && ct1 < 1.0 - 1e-5) splits1.add(ct1)
                if (ct2 > 1e-5 && ct2 < 1.0 - 1e-5) splits2.add(ct2)
                return
            }
        }

        // Collinear or near-touching endpoint T-junction checks
        maybeAddEndpointSplit(s2.x1, s2.y1, s1, snapEps, splits1)
        maybeAddEndpointSplit(s2.x2, s2.y2, s1, snapEps, splits1)
        maybeAddEndpointSplit(s1.x1, s1.y1, s2, snapEps, splits2)
        maybeAddEndpointSplit(s1.x2, s1.y2, s2, snapEps, splits2)
    }

    internal fun maybeAddEndpointSplit(
        px: Double,
        py: Double,
        seg: RawSeg,
        snapEps: Double,
        splits: MutableList<Double>
    ) {
        val dx = seg.x2 - seg.x1
        val dy = seg.y2 - seg.y1
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-9) return
        val t = ((px - seg.x1) * dx + (py - seg.y1) * dy) / lenSq
        if (t <= 1e-5 || t >= 1.0 - 1e-5) return
        val projX = seg.x1 + t * dx
        val projY = seg.y1 + t * dy
        if (hypot(px - projX, py - projY) <= snapEps) {
            splits.add(t)
        }
    }

    internal fun pointToSegmentDistance(p: Pt, a: Pt, b: Pt): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lenSq = dx * dx + dy * dy
        if (lenSq <= 1e-12) return hypot(p.x - a.x, p.y - a.y)
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / lenSq).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }

    fun computeSignedArea(ring: List<Pt>): Double {
        if (ring.size < 3) return 0.0
        var sum = 0.0
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            sum += a.x * b.y - b.x * a.y
        }
        return sum * 0.5
    }

    fun findInteriorPoint(outer: List<Pt>, holes: List<List<Pt>>): Pt? {
        if (outer.size < 3) return null
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (p in outer) {
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        val spanY = maxY - minY
        if (spanY <= 1e-4) return null

        val candidateYs = ArrayList<Double>(24)
        val fracs = doubleArrayOf(0.5, 0.31, 0.69, 0.17, 0.83, 0.42, 0.58, 0.08, 0.92)
        for (f in fracs) candidateYs.add(minY + spanY * f)

        val sortedYs = outer.map { it.y }.sorted()
        for (i in 0 until sortedYs.lastIndex) {
            val dy = sortedYs[i + 1] - sortedYs[i]
            if (dy > 1e-2) {
                candidateYs.add((sortedYs[i] + sortedYs[i + 1]) * 0.5)
                if (candidateYs.size >= 36) break
            }
        }

        var bestPt: Pt? = null
        var bestSpan = 0.0
        val xs = ArrayList<Double>(16)

        for (scanY in candidateYs) {
            xs.clear()
            collectScanlineIntersections(outer, scanY, xs)
            for (hole in holes) {
                collectScanlineIntersections(hole, scanY, xs)
            }
            if (xs.size < 2) continue
            xs.sort()
            var idx = 0
            while (idx + 1 < xs.size) {
                val x0 = xs[idx]
                val x1 = xs[idx + 1]
                val width = x1 - x0
                if (width > bestSpan) {
                    val mid = Pt((x0 + x1) * 0.5, scanY)
                    if (isPointInPolygon(mid, outer) && holes.none { isPointInPolygon(mid, it) }) {
                        bestSpan = width
                        bestPt = mid
                    }
                }
                idx += 2
            }
            if (bestPt != null && bestSpan > 2.0) break
        }
        return bestPt
    }

    internal fun collectScanlineIntersections(ring: List<Pt>, scanY: Double, outXs: MutableList<Double>) {
        if (ring.size < 3) return
        for (i in ring.indices) {
            val p1 = ring[i]
            val p2 = ring[(i + 1) % ring.size]
            val crosses = (p1.y <= scanY && p2.y > scanY) || (p2.y <= scanY && p1.y > scanY)
            if (crosses) {
                val x = p1.x + (scanY - p1.y) * (p2.x - p1.x) / (p2.y - p1.y)
                outXs.add(x)
            }
        }
    }

    fun isPointInPolygon(pt: Pt, ring: List<Pt>): Boolean {
        if (ring.size < 3) return false
        var inside = false
        for (i in ring.indices) {
            val a = ring[i]
            val b = ring[(i + 1) % ring.size]
            val crosses = (a.y > pt.y) != (b.y > pt.y)
            if (crosses) {
                val intersectX = (b.x - a.x) * (pt.y - a.y) / (b.y - a.y) + a.x
                if (pt.x < intersectX) inside = !inside
            }
        }
        return inside
    }

    fun isPointInEvenOddRings(pt: Pt, rings: List<List<Pt>>): Boolean {
        var inside = false
        for (ring in rings) {
            if (isPointInPolygon(pt, ring)) inside = !inside
        }
        return inside
    }

    /**
     * Non-zero winding rule test so self-overlapping glyph contours (script/bold/Bangla fonts)
     * remain solid while opposite-wound counter holes stay crisply punched out.
     */
    fun isPointInNonZeroRings(pt: Pt, rings: List<List<Pt>>): Boolean {
        var winding = 0
        for (ring in rings) {
            if (ring.size < 3) continue
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                if (a.y <= pt.y) {
                    if (b.y > pt.y) {
                        val isLeft = (b.x - a.x) * (pt.y - a.y) - (pt.x - a.x) * (b.y - a.y)
                        if (isLeft > 0.0) winding++
                    }
                } else {
                    if (b.y <= pt.y) {
                        val isLeft = (b.x - a.x) * (pt.y - a.y) - (pt.x - a.x) * (b.y - a.y)
                        if (isLeft < 0.0) winding--
                    }
                }
            }
        }
        return winding != 0
    }

    fun isPointInOrNearEvenOddRings(pt: Pt, rings: List<List<Pt>>, edgeTol: Double = 1.5): Boolean {
        if (isPointInEvenOddRings(pt, rings)) return true
        if (edgeTol <= 0.0) return false
        for (ring in rings) {
            if (ring.size < 2) continue
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                if (pointToSegmentDistance(pt, a, b) <= edgeTol) return true
            }
        }
        return false
    }

    /**
     * Merges a set of polygons into seamless union faces using planar half-edge boundary extraction.
     * Cancels all shared interior edges between adjacent/overlapping faces cleanly with zero hairline gaps.
     */
    fun mergeFaces(
        closedPolys: List<ClosedInputPoly>,
        weldEps: Double = 0.22
    ): List<ExtractedFace> = mergeFacesImpl(closedPolys, weldEps)
    fun computeRingPerimeter(ring: List<Pt>): Double = computeRingPerimeterImpl(ring)
    fun cleanupPolygonRing(
        ring: List<Pt>,
        dupEps: Double = 0.04,
        collinearEps: Double = 0.025,
        spurEps: Double = 0.14
    ): List<Pt> = cleanupPolygonRingImpl(ring, dupEps, collinearEps, spurEps)
    fun isSliverOrDegenerateRing(
        ring: List<Pt>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): Boolean = isSliverOrDegenerateRingImpl(ring, minArea, minThickness)
    fun cleanAndFilterRings(
        rings: List<List<Pt>>,
        minArea: Double = 1.5,
        minThickness: Double = 0.28
    ): List<List<Pt>> = cleanAndFilterRingsImpl(rings, minArea, minThickness)
    fun isAdjacentMicroSliver(
        candidateRings: List<List<Pt>>,
        targetRingsList: List<List<List<Pt>>>,
        maxSliverArea: Double = 24.0,
        maxSliverThickness: Double = 1.8,
        proximityTol: Double = 2.0
    ): Boolean = isAdjacentMicroSliverImpl(candidateRings, targetRingsList, maxSliverArea, maxSliverThickness, proximityTol)
    fun distanceToEvenOddRings(pt: Pt, rings: List<List<Pt>>): Double = distanceToEvenOddRingsImpl(pt, rings)
    fun findHitCellIndex(
        px: Double,
        py: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): Int = findHitCellIndexImpl(px, py, cellPolys, edgeTol)
    internal fun segmentsIntersectInclusive(a1: Pt, a2: Pt, b1: Pt, b2: Pt): Boolean = segmentsIntersectInclusiveImpl(a1, a2, b1, b2)
    fun findCellsAlongSegment(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        cellPolys: List<List<List<Pt>>>,
        edgeTol: Double = 2.5
    ): LinkedHashSet<Int> = findCellsAlongSegmentImpl(x0, y0, x1, y1, cellPolys, edgeTol)

    sealed class CurveSeg {
        data class Move(val x: Double, val y: Double) : CurveSeg()
        data class Line(val x: Double, val y: Double) : CurveSeg()
        data class Quad(val cx: Double, val cy: Double, val x: Double, val y: Double) : CurveSeg()
        object Close : CurveSeg()
    }

    /**
     * Reconstructs smooth closed paths from planar polygon rings by keeping sharp corners
     * (turning angle >= [cornerAngleDeg]) and straight edges as Line segments, while fitting
     * continuous midpoint quadratic Bezier curves across smooth curved runs (circles/arcs).
     */
    fun fitSmoothPathCommands(ring: List<Pt>, cornerAngleDeg: Double = 32.0): List<CurveSeg> {
        val n = ring.size
        if (n < 3) return emptyList()
        val cosThresh = kotlin.math.cos(cornerAngleDeg * kotlin.math.PI / 180.0)
        val isCorner = BooleanArray(n)
        for (i in 0 until n) {
            val prev = ring[(i - 1 + n) % n]
            val cur = ring[i]
            val next = ring[(i + 1) % n]
            val ax = cur.x - prev.x
            val ay = cur.y - prev.y
            val bx = next.x - cur.x
            val by = next.y - cur.y
            val la = hypot(ax, ay)
            val lb = hypot(bx, by)
            if (la < 1e-6 || lb < 1e-6) {
                isCorner[i] = true
                continue
            }
            val dot = ((ax * bx + ay * by) / (la * lb)).coerceIn(-1.0, 1.0)
            // If direction bends sharply OR segment is very long (likely a straight side), mark corner
            if (dot < cosThresh || max(la, lb) > 18.0) {
                isCorner[i] = true
            }
        }

        // If every vertex is a corner (e.g., rectangle/triangle), emit pure crisp lines
        val hasSmooth = isCorner.any { !it }
        if (!hasSmooth) {
            val out = ArrayList<CurveSeg>(n + 2)
            out.add(CurveSeg.Move(ring[0].x, ring[0].y))
            for (i in 1 until n) out.add(CurveSeg.Line(ring[i].x, ring[i].y))
            out.add(CurveSeg.Close)
            return out
        }

        // Start at first corner if one exists, else midpoint of (last, first)
        val firstCorner = isCorner.indexOfFirst { it }
        val cmds = ArrayList<CurveSeg>(n + 4)
        if (firstCorner >= 0) {
            val start = ring[firstCorner]
            cmds.add(CurveSeg.Move(start.x, start.y))
            for (step in 1..n) {
                val i = (firstCorner + step) % n
                val cur = ring[i]
                val next = ring[(i + 1) % n]
                if (isCorner[i]) {
                    cmds.add(CurveSeg.Line(cur.x, cur.y))
                } else {
                    val mx = (cur.x + next.x) * 0.5
                    val my = (cur.y + next.y) * 0.5
                    cmds.add(CurveSeg.Quad(cur.x, cur.y, mx, my))
                }
            }
            cmds.add(CurveSeg.Close)
        } else {
            // Pure smooth closed loop (e.g., circle / oval)
            val m0x = (ring[n - 1].x + ring[0].x) * 0.5
            val m0y = (ring[n - 1].y + ring[0].y) * 0.5
            cmds.add(CurveSeg.Move(m0x, m0y))
            for (i in 0 until n) {
                val cur = ring[i]
                val next = ring[(i + 1) % n]
                val mx = (cur.x + next.x) * 0.5
                val my = (cur.y + next.y) * 0.5
                cmds.add(CurveSeg.Quad(cur.x, cur.y, mx, my))
            }
            cmds.add(CurveSeg.Close)
        }
        return cmds
    }

    /**
     * Splits every open cutting stroke polyline at every intersection point with
     * closed shape rings and with other open polylines, returning independent
     * trimmable sub-segments (matching Illustrator Shape Builder line cutting).
     *
     * Each returned item is Pair(ownerIndex, subPolylinePoints).
     */
    fun splitOpenPolylinesAtIntersections(
        openLines: List<Pair<Int, List<Pt>>>,
        closedRings: List<List<Pt>>,
        weldEps: Double = 0.08,
        minSegLen: Double = 1.5
    ): List<Pair<Int, List<Pt>>> {
        if (openLines.isEmpty()) return emptyList()

        val allSegs = ArrayList<RawSeg>(256)
        // owner >= 0 for open-line segments, -1 for closed cutter reference segments
        val segOwners = ArrayList<Int>(256)
        val segLineIdx = ArrayList<Int>(256)

        openLines.forEachIndexed { lineIdx, (owner, pts) ->
            if (pts.size < 2) return@forEachIndexed
            for (i in 0 until pts.lastIndex) {
                val a = pts[i]
                val b = pts[i + 1]
                if (hypot(b.x - a.x, b.y - a.y) >= 1e-3) {
                    allSegs.add(makeSeg(a.x, a.y, b.x, b.y))
                    segOwners.add(owner)
                    segLineIdx.add(lineIdx)
                }
            }
        }
        val openSegCount = allSegs.size
        if (openSegCount == 0) return emptyList()

        for (ring in closedRings) {
            if (ring.size < 2) continue
            for (i in ring.indices) {
                val a = ring[i]
                val b = ring[(i + 1) % ring.size]
                if (hypot(b.x - a.x, b.y - a.y) >= 1e-3) {
                    allSegs.add(makeSeg(a.x, a.y, b.x, b.y))
                    segOwners.add(-1)
                    segLineIdx.add(-1)
                }
            }
        }

        val splits = Array(openSegCount) { ArrayList<Double>(4).apply { add(0.0); add(1.0) } }
        val dummySplits = ArrayList<Double>(2)
        val bboxPad = max(0.06, weldEps)
        val snapProjEps = max(0.04, weldEps * 0.5)

        val order = Array(allSegs.size) { it }
        order.sortWith { a, b -> allSegs[a].minX.compareTo(allSegs[b].minX) }
        for (ai in order.indices) {
            val i = order[ai]
            val s1 = allSegs[i]
            val s1MaxXPad = s1.maxX + bboxPad
            val s1MinYPad = s1.minY - bboxPad
            val s1MaxYPad = s1.maxY + bboxPad
            for (bi in (ai + 1) until order.size) {
                val j = order[bi]
                val s2 = allSegs[j]
                if (s2.minX > s1MaxXPad) break
                if (s2.maxY < s1MinYPad || s2.minY > s1MaxYPad) continue
                val iOpen = i < openSegCount
                val jOpen = j < openSegCount
                if (!iOpen && !jOpen) continue
                if (iOpen && jOpen && segLineIdx[i] == segLineIdx[j]) continue
                dummySplits.clear()
                intersectAndCollectSplits(
                    s1,
                    s2,
                    snapProjEps,
                    if (iOpen) splits[i] else dummySplits,
                    if (jOpen) splits[j] else dummySplits
                )
            }
        }

        // Reconstruct contiguous polylines broken ONLY at interior intersection points.
        val out = ArrayList<Pair<Int, List<Pt>>>(openSegCount)
        val byLine = HashMap<Int, MutableList<Int>>()
        for (i in 0 until openSegCount) {
            byLine.getOrPut(segLineIdx[i]) { ArrayList() }.add(i)
        }
        for ((lineIdx, segIndices) in byLine) {
            val owner = openLines[lineIdx].first
            var curChain = ArrayList<Pt>(8)
            for (si in segIndices) {
                val s = allSegs[si]
                val ts = splits[si]
                ts.sort()
                val uniqueTs = ArrayList<Double>(ts.size)
                for (t in ts) {
                    val ct = t.coerceIn(0.0, 1.0)
                    if (uniqueTs.isEmpty() || ct - uniqueTs.last() > 1e-4) {
                        uniqueTs.add(ct)
                    }
                }
                if (uniqueTs.size < 2) continue
                val hasInteriorSplit = uniqueTs.size > 2
                for (k in 0 until uniqueTs.lastIndex) {
                    val t0 = uniqueTs[k]
                    val t1 = uniqueTs[k + 1]
                    val p0 = Pt(s.x1 + (s.x2 - s.x1) * t0, s.y1 + (s.y2 - s.y1) * t0)
                    val p1 = Pt(s.x1 + (s.x2 - s.x1) * t1, s.y1 + (s.y2 - s.y1) * t1)
                    if (curChain.isEmpty()) {
                        curChain.add(p0)
                    } else if (hypot(curChain.last().x - p0.x, curChain.last().y - p0.y) > max(0.25, weldEps * 2.0)) {
                        if (polylineLength(curChain) >= minSegLen) out.add(owner to curChain)
                        curChain = ArrayList<Pt>(8)
                        curChain.add(p0)
                    }
                    curChain.add(p1)
                    // Break chain at every interior split so each piece can be trimmed independently
                    if (hasInteriorSplit && k < uniqueTs.lastIndex) {
                        if (polylineLength(curChain) >= minSegLen) out.add(owner to curChain)
                        curChain = ArrayList<Pt>(8)
                    }
                }
            }
            if (curChain.size >= 2 && polylineLength(curChain) >= minSegLen) {
                out.add(owner to curChain)
            }
        }
        return out
    }

    private fun polylineLength(pts: List<Pt>): Double {
        var total = 0.0
        for (i in 0 until pts.lastIndex) {
            total += hypot(pts[i + 1].x - pts[i].x, pts[i + 1].y - pts[i].y)
        }
        return total
    }

    /**
     * Finds the closest open stroke segment within [hitTol] of point `(px, py)`.
     */
    fun findHitStrokeSegmentIndex(
        px: Double,
        py: Double,
        segments: List<List<Pt>>,
        hitTol: Double = 10.0
    ): Int {
        val pt = Pt(px, py)
        var bestIdx = -1
        var bestDist = hitTol
        for (i in segments.indices.reversed()) {
            val pts = segments[i]
            if (pts.size < 2) continue
            for (k in 0 until pts.lastIndex) {
                val d = pointToSegmentDistance(pt, pts[k], pts[k + 1])
                if (d <= bestDist) {
                    bestDist = d
                    bestIdx = i
                }
            }
        }
        return bestIdx
    }

    /**
     * Collects all open stroke segments crossed by or within [hitTol] of drag segment `(x0,y0)->(x1,y1)`.
     */
    fun findStrokeSegmentsAlongSegment(
        x0: Double,
        y0: Double,
        x1: Double,
        y1: Double,
        segments: List<List<Pt>>,
        hitTol: Double = 10.0
    ): LinkedHashSet<Int> {
        val hit = LinkedHashSet<Int>()
        val p0 = Pt(x0, y0)
        val p1 = Pt(x1, y1)
        for (i in segments.indices) {
            val pts = segments[i]
            if (pts.size < 2) continue
            var found = false
            for (k in 0 until pts.lastIndex) {
                val a = pts[k]
                val b = pts[k + 1]
                if (segmentsIntersectInclusive(p0, p1, a, b) ||
                    pointToSegmentDistance(p0, a, b) <= hitTol ||
                    pointToSegmentDistance(p1, a, b) <= hitTol
                ) {
                    found = true
                    break
                }
            }
            if (found) hit.add(i)
        }
        return hit
    }
}
