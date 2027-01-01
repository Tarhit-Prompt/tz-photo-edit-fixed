package com.tzerone.tzphotoedit.engine

import android.graphics.Color
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlendToolEngineTest {

    @Test
    fun specifiedSteps_generatesExactEvenlySpacedStepsAndColors() {
        val a = ShapeLayer(id = "a", name = "A", x = 100f, y = 200f, width = 100f, height = 100f, colorEnabled = true, color = Color.rgb(160, 0, 255))
        val b = ShapeLayer(id = "b", name = "B", x = 500f, y = 200f, width = 100f, height = 100f, colorEnabled = true, color = Color.rgb(255, 0, 60))
        val proj = ProjectState(id = "p1", layers = listOf(a, b))

        val res = BlendToolEngine.generateBlend(proj, setOf("a", "b"), steps = 16, mode = BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS)
        assertNotNull(res)
        val (outProj, genIds) = res!!
        assertEquals(16, genIds.size)
        assertEquals(18, outProj.layers.size)
        val firstStep = outProj.layers.first { it.id == genIds.first() }
        assertTrue(firstStep.x > 100f && firstStep.x < 500f)
        assertEquals(1, outProj.layerGroups.size)
        val grp = outProj.layerGroups.first()
        assertEquals(LayerContainerKind.GROUP, grp.kind)
        assertTrue(outProj.layers.all { it.groupId == grp.id })
    }

    @Test
    fun specifiedDistance_computesStepCountFromCenterDistance() {
        val a = ShapeLayer(id = "a", name = "A", x = 0f, y = 0f)
        val b = ShapeLayer(id = "b", name = "B", x = 200f, y = 0f)
        val count = BlendToolEngine.computeStepCount(a, b, BlendToolEngine.BlendSpacingMode.SPECIFIED_DISTANCE, distancePx = 20f)
        assertEquals(9, count)
    }

    @Test
    fun alignToPath_rotatesIntermediateStepsAlongSpineAngle() {
        val a = ShapeLayer(id = "a", name = "A", x = 0f, y = 0f, rotation = 0f)
        val b = ShapeLayer(id = "b", name = "B", x = 0f, y = 200f, rotation = 0f)
        val proj = ProjectState(id = "p2", layers = listOf(a, b))

        val res = BlendToolEngine.generateBlend(
            proj,
            setOf("a", "b"),
            steps = 3,
            mode = BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS,
            orientation = BlendToolEngine.BlendOrientation.ALIGN_TO_PATH
        )!!
        val mid = res.first.layers.first { it.id in res.second }
        assertEquals(90f, mid.rotation, 0.5f)
    }
}
