package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sin

class VectorPaintSmoothingTest {

    private fun totalTurningAngle(xs: FloatArray, ys: FloatArray): Double {
        var total = 0.0
        for (i in 1 until xs.size - 1) {
            val a1 = atan2((ys[i] - ys[i - 1]).toDouble(), (xs[i] - xs[i - 1]).toDouble())
            val a2 = atan2((ys[i + 1] - ys[i]).toDouble(), (xs[i + 1] - xs[i]).toDouble())
            var diff = a2 - a1
            while (diff > PI) diff -= 2 * PI
            while (diff < -PI) diff += 2 * PI
            total += abs(diff)
        }
        return total
    }

    @Test
    fun zeroSmoothingPreservesRawPoints() {
        val xs = floatArrayOf(0f, 5f, 10f, 15f, 20f)
        val ys = floatArrayOf(0f, 3f, -2f, 4f, 0f)
        val (outX, outY) = MirrorAndVectorPaintEngine.smoothStrokeCoords(xs, ys, 0)
        assertEquals(xs.size, outX.size)
        for (i in xs.indices) {
            assertEquals(xs[i], outX[i], 0.0001f)
            assertEquals(ys[i], outY[i], 0.0001f)
        }
    }

    @Test
    fun smoothingPinsStartAndEndPoints() {
        val xs = FloatArray(40) { it * 5f }
        val ys = FloatArray(40) { i -> sin(i * 0.25f) * 30f + (if (i % 2 == 0) 4f else -4f) }
        for (level in listOf(25, 50, 75, 100)) {
            val (outX, outY) = MirrorAndVectorPaintEngine.smoothStrokeCoords(xs, ys, level)
            assertEquals(xs.first(), outX.first(), 0.001f)
            assertEquals(ys.first(), outY.first(), 0.001f)
            assertEquals(xs.last(), outX.last(), 0.001f)
            assertEquals(ys.last(), outY.last(), 0.001f)
        }
    }

    @Test
    fun highSmoothingReducesWobbleOnShakySCurve() {
        val n = 60
        val xs = FloatArray(n) { i -> i * 4f }
        val ys = FloatArray(n) { i ->
            val baseCurve = sin(i * 0.16f) * 60f
            val wobble = if (i % 2 == 0) 6.5f else -6.5f
            baseCurve + wobble
        }
        val rawTurn = totalTurningAngle(xs, ys)
        val (smoothX, smoothY) = MirrorAndVectorPaintEngine.smoothStrokeCoords(xs, ys, 100)
        val smoothTurn = totalTurningAngle(smoothX, smoothY)
        assertTrue(
            "Expected smooth turning angle ($smoothTurn) to be much lower than raw ($rawTurn)",
            smoothTurn < rawTurn * 0.35
        )
    }
}
