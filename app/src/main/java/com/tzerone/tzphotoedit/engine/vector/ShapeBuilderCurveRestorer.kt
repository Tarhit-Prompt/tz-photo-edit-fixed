package com.tzerone.tzphotoedit.engine

import android.graphics.Path
import android.graphics.PathIterator
import android.os.Build
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * The planar map works on flattened polygons. This puts the ORIGINAL Bezier curves back:
 * every run of polygon edges that lies on a source curve is emitted as the exact sub-curve.
 * Edges that lie on no source curve (cut lines) stay straight lines.
 * Exact curves need API 34+ (Path.pathIterator); older versions get an empty list.
 */
internal object ShapeBuilderCurveRestorer {

    private const val TOL = 0.5
    private const val SAMPLES = 48

    /** One source segment as a cubic. [isLine] segments are emitted with lineTo. */
    class Curve(private val p: DoubleArray, val isLine: Boolean) {
        private val sx = DoubleArray(SAMPLES + 1) { x(it.toDouble() / SAMPLES) }
        private val sy = DoubleArray(SAMPLES + 1) { y(it.toDouble() / SAMPLES) }
        private val minX = minOf(p[0], p[2], p[4], p[6])
        private val maxX = maxOf(p[0], p[2], p[4], p[6])
        private val minY = minOf(p[1], p[3], p[5], p[7])
        private val maxY = maxOf(p[1], p[3], p[5], p[7])

        fun x(t: Double) = bez(p[0], p[2], p[4], p[6], t)
        fun y(t: Double) = bez(p[1], p[3], p[5], p[7], t)

        private fun bez(a: Double, b: Double, c: Double, d: Double, t: Double): Double {
            val u = 1.0 - t
            return u * u * u * a + 3 * u * u * t * b + 3 * u * t * t * c + t * t * t * d
        }

        /** Parameter of the closest point, or -1 when farther than [TOL]. */
        fun project(px: Double, py: Double): Double {
            if (px < minX - TOL || px > maxX + TOL || py < minY - TOL || py > maxY + TOL) return -1.0
            var best = Double.MAX_VALUE
            var bestT = 0.0
            for (i in 0 until SAMPLES) {
                val dx = sx[i + 1] - sx[i]
                val dy = sy[i + 1] - sy[i]
                val len = dx * dx + dy * dy
                val f = if (len <= 1e-12) 0.0 else (((px - sx[i]) * dx + (py - sy[i]) * dy) / len).coerceIn(0.0, 1.0)
                val d = hypot(px - sx[i] - dx * f, py - sy[i] - dy * f)
                if (d < best) {
                    best = d
                    bestT = (i + f) / SAMPLES
                }
            }
            return if (best <= TOL) bestT else -1.0
        }

        /** Control points of the part between t0 and t1 (t0 > t1 gives the reversed part). */
        fun sub(t0: Double, t1: Double): DoubleArray {
            fun blossom(a: Double, b: Double, c: Double, o: Int): Double {
                val q0 = p[o] + (p[o + 2] - p[o]) * a
                val q1 = p[o + 2] + (p[o + 4] - p[o + 2]) * a
                val q2 = p[o + 4] + (p[o + 6] - p[o + 4]) * a
                val r0 = q0 + (q1 - q0) * b
                val r1 = q1 + (q2 - q1) * b
                return r0 + (r1 - r0) * c
            }
            return doubleArrayOf(
                blossom(t0, t0, t0, 0), blossom(t0, t0, t0, 1),
                blossom(t0, t0, t1, 0), blossom(t0, t0, t1, 1),
                blossom(t0, t1, t1, 0), blossom(t0, t1, t1, 1),
                blossom(t1, t1, t1, 0), blossom(t1, t1, t1, 1)
            )
        }
    }

    private fun line(x0: Double, y0: Double, x1: Double, y1: Double) = Curve(
        doubleArrayOf(
            x0, y0, x0 + (x1 - x0) / 3, y0 + (y1 - y0) / 3,
            x0 + (x1 - x0) * 2 / 3, y0 + (y1 - y0) * 2 / 3, x1, y1
        ), true
    )

    private fun quad(x0: Double, y0: Double, cx: Double, cy: Double, x1: Double, y1: Double) = Curve(
        doubleArrayOf(
            x0, y0, x0 + (cx - x0) * 2 / 3, y0 + (cy - y0) * 2 / 3,
            x1 + (cx - x1) * 2 / 3, y1 + (cy - y1) * 2 / 3, x1, y1
        ), false
    )

    private fun conic(
        out: MutableList<Curve>, x0: Double, y0: Double, cx: Double, cy: Double,
        x1: Double, y1: Double, w: Double, depth: Int
    ) {
        if (depth >= 2 || abs(w - 1.0) < 0.002) {
            out.add(quad(x0, y0, cx, cy, x1, y1))
            return
        }
        val k = 1.0 + w
        val ax = (x0 + w * cx) / k
        val ay = (y0 + w * cy) / k
        val bx = (w * cx + x1) / k
        val by = (w * cy + y1) / k
        val mx = (ax + bx) / 2
        val my = (ay + by) / 2
        val nw = sqrt(k / 2)
        conic(out, x0, y0, ax, ay, mx, my, nw, depth + 1)
        conic(out, mx, my, bx, by, x1, y1, nw, depth + 1)
    }

    fun collect(path: Path): List<Curve> {
        if (Build.VERSION.SDK_INT < 34) return emptyList()
        val out = ArrayList<Curve>()
        val it = path.pathIterator
        val p = FloatArray(8)
        var x = 0.0
        var y = 0.0
        var startX = 0.0
        var startY = 0.0
        fun closeGap() {
            if (hypot(startX - x, startY - y) > 0.01) out.add(line(x, y, startX, startY))
        }
        while (it.hasNext()) {
            when (it.next(p, 0)) {
                PathIterator.VERB_MOVE -> {
                    closeGap()
                    x = p[0].toDouble(); y = p[1].toDouble()
                    startX = x; startY = y
                }
                PathIterator.VERB_LINE -> {
                    out.add(line(x, y, p[2].toDouble(), p[3].toDouble()))
                    x = p[2].toDouble(); y = p[3].toDouble()
                }
                PathIterator.VERB_QUAD -> {
                    out.add(quad(x, y, p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble()))
                    x = p[4].toDouble(); y = p[5].toDouble()
                }
                PathIterator.VERB_CONIC -> {
                    conic(out, x, y, p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), 0)
                    x = p[4].toDouble(); y = p[5].toDouble()
                }
                PathIterator.VERB_CUBIC -> {
                    out.add(Curve(doubleArrayOf(x, y, p[2].toDouble(), p[3].toDouble(), p[4].toDouble(), p[5].toDouble(), p[6].toDouble(), p[7].toDouble()), false))
                    x = p[6].toDouble(); y = p[7].toDouble()
                }
                PathIterator.VERB_CLOSE -> {
                    closeGap()
                    x = startX; y = startY
                }
                else -> Unit
            }
        }
        closeGap()
        return out
    }

    private class Edge(val curve: Curve?, val t0: Double, val t1: Double)

    private fun match(
        a: PlanarShapeBuilderMath.Pt, b: PlanarShapeBuilderMath.Pt,
        curves: List<Curve>, previous: Edge?
    ): Edge {
        fun on(c: Curve): Edge? {
            val t0 = c.project(a.x, a.y)
            if (t0 < 0) return null
            val t1 = c.project(b.x, b.y)
            if (t1 < 0 || c.project((a.x + b.x) / 2, (a.y + b.y) / 2) < 0) return null
            return Edge(c, t0, t1)
        }
        previous?.curve?.let { c -> on(c)?.let { return it } }
        var best: Edge? = null
        var bestError = Double.MAX_VALUE
        val mx = (a.x + b.x) / 2
        val my = (a.y + b.y) / 2
        for (c in curves) {
            val e = on(c) ?: continue
            val t = c.project(mx, my)
            val error = hypot(c.x(t) - mx, c.y(t) - my)
            if (error < bestError) {
                bestError = error
                best = e
            }
        }
        return best ?: Edge(null, 0.0, 0.0)
    }

    private fun addRing(path: Path, ring: List<PlanarShapeBuilderMath.Pt>, curves: List<Curve>) {
        val n = ring.size
        if (n < 3) return
        val edges = arrayOfNulls<Edge>(n)
        for (i in 0 until n) edges[i] = match(ring[i], ring[(i + 1) % n], curves, if (i > 0) edges[i - 1] else null)

        fun joins(prev: Edge, next: Edge, direction: Double) =
            prev.curve != null && prev.curve === next.curve &&
                (next.t1 - next.t0) * direction >= 0 && abs(next.t0 - prev.t1) < 0.05

        // Start where a run begins, so no run is split at index 0.
        val start = (0 until n).firstOrNull { i ->
            val e = edges[i]!!
            !joins(edges[(i - 1 + n) % n]!!, e, e.t1 - e.t0)
        } ?: 0

        path.moveTo(ring[start].x.toFloat(), ring[start].y.toFloat())
        var k = 0
        while (k < n) {
            val first = edges[(start + k) % n]!!
            var last = first
            var len = 1
            while (k + len < n) {
                val next = edges[(start + k + len) % n]!!
                if (!joins(last, next, first.t1 - first.t0)) break
                last = next
                len++
            }
            val a = ring[(start + k) % n]
            val b = ring[(start + k + len) % n]
            val curve = first.curve
            if (curve == null || curve.isLine) {
                path.lineTo(b.x.toFloat(), b.y.toFloat())
            } else {
                // Pin the ends to the shared ring vertices so neighbouring cells leave no gap.
                val c = curve.sub(first.t0, last.t1)
                path.cubicTo(
                    (c[2] + a.x - c[0]).toFloat(), (c[3] + a.y - c[1]).toFloat(),
                    (c[4] + b.x - c[6]).toFloat(), (c[5] + b.y - c[7]).toFloat(),
                    b.x.toFloat(), b.y.toFloat()
                )
            }
            k += len
        }
        path.close()
    }

    fun buildPath(face: PlanarShapeBuilderMath.ExtractedFace, curves: List<Curve>): Path {
        if (curves.isEmpty()) return VectorBooleanEngine.buildPathFromExtractedFace(face)
        val path = Path()
        path.fillType = Path.FillType.EVEN_ODD
        addRing(path, face.outer, curves)
        for (hole in face.holes) addRing(path, hole, curves)
        return path
    }
}
