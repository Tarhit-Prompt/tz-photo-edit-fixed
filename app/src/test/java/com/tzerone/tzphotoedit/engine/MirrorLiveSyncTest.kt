package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SerializedVectorPath
import com.tzerone.tzphotoedit.model.ShapeLayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MirrorLiveSyncTest {

    @Test
    fun mirrorPartnerIdFor_roundTripsDeterministicAndPaintIds() {
        assertEquals("shp_1__mir", MirrorAndVectorPaintEngine.mirrorPartnerIdFor("shp_1"))
        assertEquals("shp_1", MirrorAndVectorPaintEngine.mirrorPartnerIdFor("shp_1__mir"))
        assertEquals("shp_mp_123_1_b", MirrorAndVectorPaintEngine.mirrorPartnerIdFor("shp_mp_123_1_a"))
        assertEquals("shp_mp_123_1_a", MirrorAndVectorPaintEngine.mirrorPartnerIdFor("shp_mp_123_1_b"))
    }

    @Test
    fun syncMirrorTransform_mirrorsMoveResizeRotateBidirectionally() {
        val axisX = 500f
        val main = ShapeLayer(
            id = "shp_rect_1",
            name = "Rectangle",
            x = 300f,
            y = 400f,
            width = 120f,
            height = 80f,
            rotation = 15f
        )
        val twin = MirrorAndVectorPaintEngine.createMirroredCopy(
            layer = main,
            axisX = axisX,
            id = "shp_rect_1__mir",
            name = "Rectangle (Mirror)"
        )
        val project = ProjectState(id = "test_proj", layers = listOf(main, twin))

        // Move + resize + rotate the MAIN shape
        val movedMain = main.copy(x = 250f, y = 460f, width = 200f, height = 140f, rotation = 30f)
        val afterMainEdit = MirrorAndVectorPaintEngine.syncMirrorTransform(
            project = project.copy(layers = listOf(movedMain, twin)),
            updatedLayer = movedMain,
            mirrorAxisX = axisX
        )
        val updatedTwin = afterMainEdit.layers.first { it.id == "shp_rect_1__mir" } as ShapeLayer
        assertEquals(750f, updatedTwin.x, 0.01f)
        assertEquals(460f, updatedTwin.y, 0.01f)
        assertEquals(200f, updatedTwin.width, 0.01f)
        assertEquals(140f, updatedTwin.height, 0.01f)
        assertEquals(-30f, updatedTwin.rotation, 0.01f)

        // Move + resize + rotate the MIRROR shape -> main updates symmetrically
        val movedTwin = updatedTwin.copy(x = 800f, y = 350f, width = 160f, height = 90f, rotation = -45f)
        val afterTwinEdit = MirrorAndVectorPaintEngine.syncMirrorTransform(
            project = afterMainEdit.copy(layers = listOf(movedMain, movedTwin)),
            updatedLayer = movedTwin,
            mirrorAxisX = axisX
        )
        val updatedMain = afterTwinEdit.layers.first { it.id == "shp_rect_1" } as ShapeLayer
        assertEquals(200f, updatedMain.x, 0.01f)
        assertEquals(350f, updatedMain.y, 0.01f)
        assertEquals(160f, updatedMain.width, 0.01f)
        assertEquals(90f, updatedMain.height, 0.01f)
        assertEquals(45f, updatedMain.rotation, 0.01f)
    }

    @Test
    fun syncMirrorTransform_flipsCustomVectorPathAndCornerRadiiHorizontally() {
        val axisX = 500f
        val cvp = SerializedVectorPath(
            fillEvenOdd = false,
            commands = "M -0.5 -0.5 L 0.5 -0.25 L 0.25 0.5 Z"
        )
        val main = ShapeLayer(
            id = "shp_custom_1",
            name = "Shaper Shape",
            x = 350f,
            y = 300f,
            width = 100f,
            height = 100f,
            cornerRadii = listOf(10f, 20f, 30f, 40f),
            customVectorPath = cvp
        )
        val twin = MirrorAndVectorPaintEngine.createMirroredCopy(
            layer = main,
            axisX = axisX,
            id = "shp_custom_1__mir",
            name = "Shaper Shape (Mirror)"
        )
        val project = ProjectState(id = "test_proj", layers = listOf(main, twin))
        val synced = MirrorAndVectorPaintEngine.syncMirrorTransform(project, main, axisX)
        val updatedTwin = synced.layers.first { it.id == "shp_custom_1__mir" } as ShapeLayer

        assertEquals(listOf(20f, 10f, 40f, 30f), updatedTwin.cornerRadii)
        val mirroredTokens = MultiSelectAndArtboardMath.parsePathCommands(updatedTwin.customVectorPath!!.commands)
        val moveTok = mirroredTokens.first() as MultiSelectAndArtboardMath.PathToken.MoveTo
        assertEquals(0.5f, moveTok.x, 0.001f)
        assertEquals(-0.5f, moveTok.y, 0.001f)
    }

    @Test
    fun syncMirrorAxisChange_shiftsBothNewAndLegacyMirrorCopies() {
        val group = LayerGroup(id = "g1", name = "Mirror Group", kind = LayerContainerKind.GROUP)
        val main = ShapeLayer(id = "s1", name = "Rect", x = 300f, y = 300f, groupId = "g1")
        val mirNew = ShapeLayer(id = "s1__mir", name = "Rect (Mirror)", x = 700f, y = 300f, groupId = "g1")
        val mirLegacy = ShapeLayer(id = "legacy_99", name = "Star (Mirror)", x = 650f, y = 200f, groupId = "g1")
        val project = ProjectState(id = "test_proj", layers = listOf(main, mirNew, mirLegacy), layerGroups = listOf(group))

        val shifted = MirrorAndVectorPaintEngine.syncMirrorAxisChange(project, oldAxisX = 500f, newAxisX = 550f)
        assertEquals(300f, shifted.layers.first { it.id == "s1" }.x, 0.01f)
        assertEquals(800f, shifted.layers.first { it.id == "s1__mir" }.x, 0.01f)
        assertEquals(750f, shifted.layers.first { it.id == "legacy_99" }.x, 0.01f)
    }

    @Test
    fun findMirrorPartner_handlesLegacyMirrorGroupFallbackAndUnpairedShape() {
        val group = LayerGroup(id = "g1", name = "Mirror Group", kind = LayerContainerKind.GROUP)
        val a = ShapeLayer(id = "orig_x", name = "Circle", x = 200f, y = 200f, groupId = "g1")
        val b = ShapeLayer(id = "copy_y", name = "Circle (Mirror)", x = 800f, y = 200f, groupId = "g1")
        val solo = ShapeLayer(id = "solo_1", name = "Solo", x = 400f, y = 400f)
        val project = ProjectState(id = "test_proj", layers = listOf(a, b, solo), layerGroups = listOf(group))

        assertNotNull(MirrorAndVectorPaintEngine.findMirrorPartner(project, "orig_x"))
        assertEquals("copy_y", MirrorAndVectorPaintEngine.findMirrorPartner(project, "orig_x")?.id)
        assertNull(MirrorAndVectorPaintEngine.findMirrorPartner(project, "solo_1"))
    }

    @Test
    fun syncMirrorTransform_syncsAllEffectsAndMirrorsHorizontalOffsets() {
        val axisX = 500f
        val main = ShapeLayer(
            id = "shp_fx_1",
            name = "Star",
            x = 300f,
            y = 300f,
            color = 0xFFFF0000.toInt(),
            colorEnabled = true,
            textureFlipX = false,
            shadow = com.tzerone.tzphotoedit.model.ShadowConfig(enabled = true, blur = 12f, offsetX = 10f, offsetY = 6f),
            innerShadow = com.tzerone.tzphotoedit.model.ShadowConfig(enabled = true, blur = 8f, offsetX = -4f, offsetY = 3f),
            glow = com.tzerone.tzphotoedit.model.GlowConfig(enabled = true, radius = 14f),
            blendMode = com.tzerone.tzphotoedit.model.LayerBlendMode.MULTIPLY
        )
        val twin = MirrorAndVectorPaintEngine.createMirroredCopy(
            layer = main,
            axisX = axisX,
            id = "shp_fx_1__mir",
            name = "Star (Mirror)"
        )
        val project = ProjectState(id = "test_proj", layers = listOf(main, twin))
        val synced = MirrorAndVectorPaintEngine.syncMirrorTransform(project, main, axisX)
        val updatedTwin = synced.layers.first { it.id == "shp_fx_1__mir" } as ShapeLayer

        assertEquals(0xFFFF0000.toInt(), updatedTwin.color)
        assertEquals(true, updatedTwin.colorEnabled)
        assertEquals(true, updatedTwin.textureFlipX)
        assertEquals(-10f, updatedTwin.shadow.offsetX, 0.01f)
        assertEquals(6f, updatedTwin.shadow.offsetY, 0.01f)
        assertEquals(4f, updatedTwin.innerShadow.offsetX, 0.01f)
        assertEquals(true, updatedTwin.glow.enabled)
        assertEquals(14f, updatedTwin.glow.radius, 0.01f)
        assertEquals(com.tzerone.tzphotoedit.model.LayerBlendMode.MULTIPLY, updatedTwin.blendMode)
    }

    @Test
    fun duplicateWithMirrorPair_createsSeparateGroupAndMirroredTwin() {
        val axisX = 500f
        val origGroup = LayerGroup(id = "grp_1", name = "Mirror Group", kind = LayerContainerKind.GROUP)
        val main = ShapeLayer(id = "shp_1", name = "Circle", x = 300f, y = 250f, rotation = 20f, groupId = "grp_1")
        val twin = MirrorAndVectorPaintEngine.createMirroredCopy(main, axisX, id = "shp_1__mir", name = "Circle (Mirror)", groupId = "grp_1")
        val project = ProjectState(id = "test_proj", layers = listOf(main, twin), layerGroups = listOf(origGroup))

        val (afterDup, cloneId) = MirrorAndVectorPaintEngine.duplicateWithMirrorPair(
            project = project,
            source = main,
            newId = "copy_100",
            offsetX = 40f,
            offsetY = 30f,
            mirrorAxisX = axisX
        )

        assertEquals(4, afterDup.layers.size)
        assertEquals(2, afterDup.layerGroups.size)
        val clone = afterDup.layers.first { it.id == cloneId } as ShapeLayer
        val cloneTwin = afterDup.layers.first { it.id == "${cloneId}__mir" } as ShapeLayer
        assertEquals(340f, clone.x, 0.01f)
        assertEquals(660f, cloneTwin.x, 0.01f)
        assertEquals(280f, cloneTwin.y, 0.01f)
        assertEquals(-20f, cloneTwin.rotation, 0.01f)
        assertEquals(clone.groupId, cloneTwin.groupId)
        assertEquals(true, clone.groupId != "grp_1")
    }

    @Test
    fun syncMirrorDelete_removesBothSidesAndPrunesEmptyGroup() {
        val origGroup = LayerGroup(id = "grp_1", name = "Mirror Group", kind = LayerContainerKind.GROUP)
        val main = ShapeLayer(id = "shp_1", name = "Circle", x = 300f, y = 250f, groupId = "grp_1")
        val twin = MirrorAndVectorPaintEngine.createMirroredCopy(main, 500f, id = "shp_1__mir", name = "Circle (Mirror)", groupId = "grp_1")
        val project = ProjectState(id = "test_proj", layers = listOf(main, twin), layerGroups = listOf(origGroup))

        val afterDel = MirrorAndVectorPaintEngine.syncMirrorDelete(project, "shp_1__mir")
        assertEquals(0, afterDel.layers.size)
        assertEquals(0, afterDel.layerGroups.size)
    }
}
