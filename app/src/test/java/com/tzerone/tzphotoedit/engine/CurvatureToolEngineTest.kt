package com.tzerone.tzphotoedit.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CurvatureToolEngineTest {

    private fun makeDiamondSubpath(): List<VectorPathNodeEditor.EditableSubpath> {
        val nodes = listOf(
            VectorPathNodeEditor.EditableNode(0f, -0.5f),   // top
            VectorPathNodeEditor.EditableNode(0.5f, 0f),    // right
            VectorPathNodeEditor.EditableNode(0f, 0.5f),    // bottom
            VectorPathNodeEditor.EditableNode(-0.5f, 0f)    // left
        )
        return listOf(VectorPathNodeEditor.EditableSubpath(nodes, closed = true))
    }

    @Test
    fun doubleTapToggleConvertsDiamondCornerToSmoothAndBack() {
        val diamond = makeDiamondSubpath()
        val topSharp = diamond[0].nodes[0]
        assertFalse(VectorPathNodeEditor.isSmoothNode(topSharp))

        // First double-tap: sharp -> smooth arch curve
        val smooth = VectorPathNodeEditor.toggleCurvatureNodeSmooth(diamond, 0, 0, 200f, 200f)
        val topSmooth = smooth[0].nodes[0]
        assertTrue(VectorPathNodeEditor.isSmoothNode(topSmooth))
        // Tangent at top of symmetric diamond should be horizontal (ctrlInX < 0, ctrlOutX > 0, y unchanged)
        assertTrue(topSmooth.ctrlInX < topSmooth.x)
        assertTrue(topSmooth.ctrlOutX > topSmooth.x)
        assertEquals(topSmooth.y, topSmooth.ctrlInY, 0.001f)
        assertEquals(topSmooth.y, topSmooth.ctrlOutY, 0.001f)

        // Neighbor corners remain razor sharp
        assertFalse(VectorPathNodeEditor.isSmoothNode(smooth[0].nodes[1]))
        assertFalse(VectorPathNodeEditor.isSmoothNode(smooth[0].nodes[3]))

        // Second double-tap: smooth -> back to sharp corner
        val backToSharp = VectorPathNodeEditor.toggleCurvatureNodeSmooth(smooth, 0, 0, 200f, 200f)
        val topReset = backToSharp[0].nodes[0]
        assertFalse(VectorPathNodeEditor.isSmoothNode(topReset))
        assertEquals(topReset.x, topReset.ctrlInX, 0.0001f)
        assertEquals(topReset.y, topReset.ctrlInY, 0.0001f)
        assertEquals(topReset.x, topReset.ctrlOutX, 0.0001f)
        assertEquals(topReset.y, topReset.ctrlOutY, 0.0001f)
    }

    @Test
    fun moveCurvatureNodeKeepsSmoothHandlesAndSharpNeighbors() {
        val diamond = makeDiamondSubpath()
        val leaf = VectorPathNodeEditor.toggleCurvatureNodeSmooth(
            VectorPathNodeEditor.toggleCurvatureNodeSmooth(diamond, 0, 0, 200f, 200f),
            0, 2, 200f, 200f
        )
        val moved = VectorPathNodeEditor.moveCurvatureNode(leaf, 0, 0, 0.1f, -0.7f, 200f, 200f)
        val top = moved[0].nodes[0]
        assertEquals(0.1f, top.x, 0.0001f)
        assertEquals(-0.7f, top.y, 0.0001f)
        assertTrue(VectorPathNodeEditor.isSmoothNode(top))
        assertFalse(VectorPathNodeEditor.isSmoothNode(moved[0].nodes[1]))
        assertFalse(VectorPathNodeEditor.isSmoothNode(moved[0].nodes[3]))
    }
}
