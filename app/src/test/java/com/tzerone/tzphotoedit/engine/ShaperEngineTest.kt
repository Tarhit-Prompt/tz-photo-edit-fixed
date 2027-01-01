package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class ShaperEngineTest {

    @Test
    fun enumOrder_matchesRequestedPrimaryOrder() {
        val vals = RecognizedShaperKind.values()
        assertEquals(RecognizedShaperKind.LINE, vals[0])
        assertEquals(RecognizedShaperKind.SQUARE, vals[1])
        assertEquals(RecognizedShaperKind.CIRCLE, vals[2])
        assertEquals(RecognizedShaperKind.ROUNDED_SQUARE, vals[3])
        assertEquals(RecognizedShaperKind.RECTANGLE, vals[4])
        assertEquals(RecognizedShaperKind.ROUNDED_RECTANGLE, vals[5])
    }

    @Test
    fun analyzeStroke_recognizesCircle() {
        val pts = (0..48).map { i ->
            val a = (2.0 * PI * i) / 48
            ShaperPoint((300 + 100 * cos(a)).toFloat(), (300 + 100 * sin(a)).toFloat())
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.CIRCLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesImperfectCircleWithWobble() {
        val pts = (0..48).map { i ->
            val a = (2.0 * PI * i) / 48
            val wobble = 4f * sin(a * 5.0).toFloat()
            ShaperPoint((300 + (95 + wobble) * cos(a)).toFloat(), (300 + (95 + wobble) * sin(a)).toFloat())
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.CIRCLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesTriangle() {
        val pts = interpolatePoly(
            listOf(ShaperPoint(200f, 100f), ShaperPoint(340f, 320f), ShaperPoint(60f, 320f), ShaperPoint(200f, 100f)),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesImperfectHandDrawnTriangle() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(200f, 100f),
                ShaperPoint(340f, 315f),
                ShaperPoint(210f, 335f),
                ShaperPoint(65f, 320f),
                ShaperPoint(200f, 105f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesRightTriangle() {
        val pts = interpolatePoly(
            listOf(ShaperPoint(100f, 100f), ShaperPoint(100f, 300f), ShaperPoint(300f, 300f), ShaperPoint(100f, 100f)),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.RIGHT_TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesRectangle() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(100f, 100f),
                ShaperPoint(360f, 100f),
                ShaperPoint(360f, 220f),
                ShaperPoint(100f, 220f),
                ShaperPoint(100f, 100f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.RECTANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesRoundedSquare() {
        val pts = roundedRectPoints(100f, 100f, 200f, 200f, r = 44f)
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.ROUNDED_SQUARE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesRoundedRectangle() {
        val pts = roundedRectPoints(80f, 120f, 280f, 160f, r = 40f)
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.ROUNDED_RECTANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_doesNotMisclassifyBowedSquareAsCircle() {
        val pts = ArrayList<ShaperPoint>()
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(100f + 200f * t, 100f - 12f * sin(PI * t).toFloat()))
        }
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(300f + 12f * sin(PI * t).toFloat(), 100f + 200f * t))
        }
        for (i in 0 until 12) {
            val t = i / 12f
            pts.add(ShaperPoint(300f - 200f * t, 300f + 12f * sin(PI * t).toFloat()))
        }
        for (i in 0..12) {
            val t = i / 12f
            pts.add(ShaperPoint(100f - 12f * sin(PI * t).toFloat(), 300f - 200f * t))
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.SQUARE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesCrookedRectangle() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(100f, 100f),
                ShaperPoint(365f, 108f),
                ShaperPoint(355f, 225f),
                ShaperPoint(105f, 218f),
                ShaperPoint(100f, 100f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.RECTANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesDiamond() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(200f, 80f),
                ShaperPoint(320f, 200f),
                ShaperPoint(200f, 320f),
                ShaperPoint(80f, 200f),
                ShaperPoint(200f, 80f)
            ),
            stepsPerEdge = 10
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.DIAMOND, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesHeart() {
        val pts = (0..64).map { i ->
            val t = 2.0 * PI * i / 64
            val x = 250.0 + 7.5 * (16.0 * sin(t) * sin(t) * sin(t))
            val y = 250.0 - 7.5 * (13.0 * cos(t) - 5.0 * cos(2 * t) - 2.0 * cos(3 * t) - cos(4 * t))
            ShaperPoint(x.toFloat(), y.toFloat())
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.HEART, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesStar() {
        val verts = ArrayList<ShaperPoint>()
        for (i in 0..10) {
            val a = -PI / 2.0 + 2.0 * PI * i / 10
            val r = if (i % 2 == 0) 130.0 else 52.0
            verts.add(ShaperPoint((250 + cos(a) * r).toFloat(), (250 + sin(a) * r).toFloat()))
        }
        val pts = interpolatePoly(verts, stepsPerEdge = 6)
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.STAR, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesOpenLightning() {
        val pts = interpolatePoly(
            listOf(
                ShaperPoint(220f, 80f),
                ShaperPoint(160f, 200f),
                ShaperPoint(240f, 200f),
                ShaperPoint(180f, 340f)
            ),
            stepsPerEdge = 8
        )
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.LIGHTNING, (gesture as ShaperGesture.Recognized).kind)
    }

    @Test
    fun analyzeStroke_recognizesStraightLineAndSnapsAngle() {
        val pts = (0..20).map { i -> ShaperPoint(100f + i * 12f, 200f + i * 1f) }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Recognized)
        val rec = gesture as ShaperGesture.Recognized
        assertEquals(RecognizedShaperKind.LINE, rec.kind)
        assertEquals(0f, rec.rotationDeg, 0.01f)
    }

    @Test
    fun analyzeStroke_detectsScribble() {
        val pts = (0..8).map { i ->
            ShaperPoint(if (i % 2 == 0) 150f else 260f, 150f + i * 18f)
        }
        val gesture = ShaperEngine.analyzeStroke(pts)
        assertTrue(gesture is ShaperGesture.Scribble)
    }

    @Test
    fun analyzeMultiStroke_recognizesCombinedTriangle() {
        val s1 = interpolatePoly(listOf(ShaperPoint(200f, 100f), ShaperPoint(340f, 320f)), 8)
        val s2 = interpolatePoly(listOf(ShaperPoint(340f, 320f), ShaperPoint(60f, 320f)), 8)
        val s3 = interpolatePoly(listOf(ShaperPoint(60f, 320f), ShaperPoint(200f, 100f)), 8)
        val gesture = ShaperEngine.analyzeMultiStroke(listOf(s1, s2, s3))
        assertTrue(gesture is ShaperGesture.Recognized)
        assertEquals(RecognizedShaperKind.TRIANGLE, (gesture as ShaperGesture.Recognized).kind)
    }

    private fun interpolatePoly(vertices: List<ShaperPoint>, stepsPerEdge: Int): List<ShaperPoint> {
        val out = ArrayList<ShaperPoint>()
        for (i in 0 until vertices.size - 1) {
            val p0 = vertices[i]
            val p1 = vertices[i + 1]
            for (s in 0 until stepsPerEdge) {
                val t = s.toFloat() / stepsPerEdge
                out.add(ShaperPoint(p0.x + (p1.x - p0.x) * t, p0.y + (p1.y - p0.y) * t))
            }
        }
        out.add(vertices.last())
        return out
    }

    private fun roundedRectPoints(x: Float, y: Float, w: Float, h: Float, r: Float): List<ShaperPoint> {
        val out = ArrayList<ShaperPoint>()
        val rad = r.coerceAtMost(minOf(w, h) * 0.45f)
        val segs = 6
        fun arc(cx: Float, cy: Float, startDeg: Double, endDeg: Double) {
            for (i in 0..segs) {
                val a = (startDeg + (endDeg - startDeg) * i / segs) * PI / 180.0
                out.add(ShaperPoint((cx + cos(a) * rad).toFloat(), (cy + sin(a) * rad).toFloat()))
            }
        }
        arc(x + w - rad, y + rad, -90.0, 0.0)
        arc(x + w - rad, y + h - rad, 0.0, 90.0)
        arc(x + rad, y + h - rad, 90.0, 180.0)
        arc(x + rad, y + rad, 180.0, 270.0)
        out.add(out.first())
        return out
    }
}
