package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.ClosedInputPoly
import com.tzerone.tzphotoedit.engine.PlanarShapeBuilderMath.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

class PlanarShapeBuilderMathTest {

    private fun rectRing(l: Double, t: Double, r: Double, b: Double): List<Pt> =
        listOf(Pt(l, t), Pt(r, t), Pt(r, b), Pt(l, b))

    private fun regularPolygon(cx: Double, cy: Double, radius: Double, sides: Int): List<Pt> =
        (0 until sides).map { i ->
            val a = 2.0 * PI * i / sides
            Pt(cx + radius * cos(a), cy + radius * sin(a))
        }

    @Test
    fun overlappingRectangles_splitsIntoThreeCleanFaces() {
        val leftRect = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(rectRing(0.0, 0.0, 100.0, 100.0)))
        val rightRect = ClosedInputPoly(1, 0xFF222222.toInt(), listOf(rectRing(50.0, 0.0, 150.0, 100.0)))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(leftRect, rightRect))
        assertEquals(3, faces.size)

        val totalArea = faces.sumOf { PlanarShapeBuilderMath.computeSignedArea(it.outer) }
        assertEquals(15000.0, totalArea, 2.0)

        // Left strip [0..50], center overlap [50..100], right strip [100..150]
        assertTrue(faces.any { it.allOwnerIndices == setOf(0) && it.color == 0xFF111111.toInt() })
        assertTrue(faces.any { it.allOwnerIndices == setOf(0, 1) && it.color == 0xFF222222.toInt() })
        assertTrue(faces.any { it.allOwnerIndices == setOf(1) && it.color == 0xFF222222.toInt() })
    }

    @Test
    fun singleSquareSlicedByOpenCutLine_splitsIntoTwoHalvesAndPrunesDanglingTails() {
        val sq = ClosedInputPoly(0, 0xFFABCDEF.toInt(), listOf(rectRing(0.0, 0.0, 100.0, 100.0)))
        // Diagonal cut line starting outside (-40,-40) and ending outside (140,140)
        val cutLine = listOf(Pt(-40.0, -40.0), Pt(140.0, 140.0))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(sq), listOf(cutLine))
        assertEquals(2, faces.size)
        for (f in faces) {
            assertEquals(5000.0, PlanarShapeBuilderMath.computeSignedArea(f.outer), 2.0)
        }
    }

    @Test
    fun nestedDonutPolygon_preservesOuterRingWithHoleAndExcludesVoid() {
        // Outer 100x100 square with centered 40x40 hole
        val outer = rectRing(0.0, 0.0, 100.0, 100.0)
        val hole = rectRing(30.0, 30.0, 70.0, 70.0)
        val donut = ClosedInputPoly(0, 0xFF334455.toInt(), listOf(outer, hole))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(donut))
        assertEquals(1, faces.size)
        assertEquals(1, faces[0].holes.size)
        assertEquals(10000.0, PlanarShapeBuilderMath.computeSignedArea(faces[0].outer), 1.0)
        assertEquals(1600.0, PlanarShapeBuilderMath.computeSignedArea(faces[0].holes[0]), 1.0)
    }

    @Test
    fun nestedSeparateShapes_createsInnerCircleAndOuterRingCells() {
        val big = ClosedInputPoly(0, 0xFF112233.toInt(), listOf(regularPolygon(100.0, 100.0, 80.0, 32)))
        val small = ClosedInputPoly(1, 0xFF445566.toInt(), listOf(regularPolygon(100.0, 100.0, 30.0, 24)))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(big, small))
        assertEquals(2, faces.size)
        val innerFace = faces.first { it.holes.isEmpty() }
        val ringFace = faces.first { it.holes.size == 1 }
        assertEquals(setOf(0, 1), innerFace.allOwnerIndices)
        assertEquals(setOf(0), ringFace.allOwnerIndices)
    }

    @Test
    fun partialDeadEndCutLineInsideShape_doesNotCorruptFace() {
        val sq = ClosedInputPoly(0, 0xFF000000.toInt(), listOf(rectRing(0.0, 0.0, 100.0, 100.0)))
        val incompleteCut = listOf(Pt(-20.0, 50.0), Pt(50.0, 50.0))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(sq), listOf(incompleteCut))
        assertEquals(1, faces.size)
        assertEquals(10000.0, PlanarShapeBuilderMath.computeSignedArea(faces[0].outer), 1.0)
    }

    @Test
    fun simplifyPolyline_reducesCollinearNoiseWhileKeepingEndpoints() {
        val raw = listOf(
            Pt(0.0, 0.0),
            Pt(20.0, 20.2),
            Pt(40.0, 39.8),
            Pt(60.0, 60.0),
            Pt(80.0, 40.3),
            Pt(100.0, 19.9),
            Pt(120.0, 0.0)
        )
        val simplified = PlanarShapeBuilderMath.simplifyPolyline(raw, 1.5)
        assertEquals(3, simplified.size)
        assertEquals(Pt(0.0, 0.0), simplified.first())
        assertEquals(Pt(60.0, 60.0), simplified[1])
        assertEquals(Pt(120.0, 0.0), simplified.last())
    }

    @Test
    fun mergeFaces_adjacentSplitCells_mergesSeamlesslyWithZeroInternalGaps() {
        val leftCell = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(rectRing(0.0, 0.0, 50.0, 100.0)))
        val rightCell = ClosedInputPoly(1, 0xFF222222.toInt(), listOf(rectRing(50.0, 0.0, 120.0, 100.0)))

        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(leftCell, rightCell))
        assertEquals(1, merged.size)
        assertTrue(merged[0].holes.isEmpty())
        assertEquals(12000.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 1.0)
    }

    @Test
    fun mergeFaces_outerRingOnly_preservesCenterHoleCleanly() {
        val outer = rectRing(0.0, 0.0, 100.0, 100.0)
        val inner = rectRing(30.0, 30.0, 70.0, 70.0)
        val donut = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(outer, inner))
        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(donut))
        assertEquals(1, merged.size)
        assertEquals(1, merged[0].holes.size)
        assertEquals(10000.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 1.0)
        assertEquals(1600.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].holes[0]), 1.0)
    }

    @Test
    fun mergeFaces_absorbsMicroGapBetweenRegionsWithNoStrayLines() {
        // Two regions separated by a tiny 0.4px seam pocket welded cleanly with weldEps = 0.55
        val leftCell = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(rectRing(0.0, 0.0, 50.0, 100.0)))
        val rightCell = ClosedInputPoly(1, 0xFF222222.toInt(), listOf(rectRing(50.4, 0.0, 120.4, 100.0)))

        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(leftCell, rightCell), weldEps = 0.55)
        assertEquals(1, merged.size)
        assertTrue(merged[0].holes.isEmpty())
        assertEquals(12000.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 120.0)
    }

    @Test
    fun cleanupPolygonRing_stripsBacktrackSpursAndCollinearNoise() {
        val noisy = listOf(
            Pt(0.0, 0.0),
            Pt(50.0, 0.01),   // collinear noise
            Pt(100.0, 0.0),
            Pt(125.0, 0.05),  // spike spur out
            Pt(100.0, 0.08),  // spike backtrack in
            Pt(100.0, 80.0),
            Pt(0.0, 80.0)
        )
        val cleaned = PlanarShapeBuilderMath.cleanupPolygonRing(noisy)
        assertEquals(4, cleaned.size)
        assertFalse(PlanarShapeBuilderMath.isSliverOrDegenerateRing(cleaned))

        val sliver = listOf(
            Pt(0.0, 0.0),
            Pt(80.0, 0.0),
            Pt(80.0, 0.2),
            Pt(0.0, 0.2)
        )
        assertTrue(PlanarShapeBuilderMath.isSliverOrDegenerateRing(sliver))
    }

    @Test
    fun isAdjacentMicroSliver_sweepsHairlineArtifactNextToSubtractedTarget() {
        val targetRect = listOf(rectRing(50.0, 0.0, 120.0, 100.0))
        // Tiny orphaned 0.8px x 20px border artifact hugging the subtracted target edge
        val hairlineSliver = listOf(rectRing(49.2, 10.0, 50.0, 30.0))
        // Genuine neighboring region that must NOT be auto-removed
        val realNeighbor = listOf(rectRing(0.0, 0.0, 49.2, 100.0))

        assertTrue(PlanarShapeBuilderMath.isAdjacentMicroSliver(hairlineSliver, listOf(targetRect)))
        assertFalse(PlanarShapeBuilderMath.isAdjacentMicroSliver(realNeighbor, listOf(targetRect)))
    }

    @Test
    fun findHitCellIndex_andFindCellsAlongSegment_prioritizeInteriorAndCatchFastSwipes() {
        val leftCell = listOf(rectRing(0.0, 0.0, 48.0, 100.0))
        val narrowStrip = listOf(rectRing(48.0, 0.0, 51.0, 100.0))
        val rightCell = listOf(rectRing(51.0, 0.0, 120.0, 100.0))
        val cells = listOf(leftCell, narrowStrip, rightCell)

        // Point inside leftCell even near edge to narrowStrip picks strict interior leftCell (0)
        assertEquals(0, PlanarShapeBuilderMath.findHitCellIndex(47.4, 50.0, cells, edgeTol = 2.5))
        // Point inside narrowStrip (1)
        assertEquals(1, PlanarShapeBuilderMath.findHitCellIndex(49.5, 50.0, cells, edgeTol = 2.5))

        // Fast horizontal swipe across all three cells must capture the 3px narrow strip too
        val crossed = PlanarShapeBuilderMath.findCellsAlongSegment(10.0, 50.0, 110.0, 50.0, cells, edgeTol = 2.5)
        assertEquals(setOf(0, 1, 2), crossed)
    }

    @Test
    fun overlappingCircles_splitsIntoThreeFacesAndPreservesSmoothCurves() {
        val c1 = ClosedInputPoly(0, 0xFFE91E63.toInt(), listOf(regularPolygon(100.0, 100.0, 60.0, 48)))
        val c2 = ClosedInputPoly(1, 0xFF2196F3.toInt(), listOf(regularPolygon(150.0, 100.0, 60.0, 48)))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(c1, c2), weldEps = 0.08)
        assertEquals(3, faces.size)

        // Verify left-only, overlap, and right-only regions all exist
        assertTrue(faces.any { it.allOwnerIndices == setOf(0) })
        assertTrue(faces.any { it.allOwnerIndices == setOf(0, 1) })
        assertTrue(faces.any { it.allOwnerIndices == setOf(1) })

        // Verify fitted path commands keep curved arcs as quadratic Beziers (not pure lineTo polygons)
        val cmds = PlanarShapeBuilderMath.fitSmoothPathCommands(faces.first().outer)
        assertTrue(cmds.any { it is PlanarShapeBuilderMath.CurveSeg.Quad })
    }

    @Test
    fun shapeWithHole_preservesHoleOnMergeWithNeighbor() {
        val outer = rectRing(0.0, 0.0, 100.0, 100.0)
        val hole = rectRing(30.0, 30.0, 70.0, 70.0)
        val donut = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(outer, hole))
        val neighbor = ClosedInputPoly(1, 0xFF222222.toInt(), listOf(rectRing(100.0, 0.0, 150.0, 100.0)))

        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(donut, neighbor))
        assertEquals(1, merged.size)
        assertEquals(1, merged[0].holes.size)
        assertEquals(15000.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 2.0)
        assertEquals(1600.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].holes[0]), 2.0)
    }

    @Test
    fun shapesSharingExactAndPartialEdge_extractAndMergeCleanly() {
        val left = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(rectRing(0.0, 0.0, 60.0, 100.0)))
        val rightTop = ClosedInputPoly(1, 0xFF222222.toInt(), listOf(rectRing(60.0, 0.0, 120.0, 50.0)))

        val extracted = PlanarShapeBuilderMath.extractFaces(listOf(left, rightTop))
        assertEquals(2, extracted.size)

        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(left, rightTop))
        assertEquals(1, merged.size)
        assertTrue(merged[0].holes.isEmpty())
        assertEquals(9000.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 2.0)
    }

    @Test
    fun thickStrokeBand_formsHollowClosedRegionAndMergesWithCore() {
        // Simulates a thick 20px stroke around a 100x100 square (outer 110x110, inner 90x90)
        val strokeOuter = rectRing(-10.0, -10.0, 110.0, 110.0)
        val strokeInner = rectRing(10.0, 10.0, 90.0, 90.0)
        val strokeBand = ClosedInputPoly(0, 0xFF000000.toInt(), listOf(strokeOuter, strokeInner), useNonZeroWinding = false)
        val coreFill = ClosedInputPoly(1, 0xFFFF9800.toInt(), listOf(rectRing(10.0, 10.0, 90.0, 90.0)))

        val faces = PlanarShapeBuilderMath.extractFaces(listOf(strokeBand, coreFill))
        assertEquals(2, faces.size)

        val merged = PlanarShapeBuilderMath.mergeFaces(listOf(strokeBand, coreFill))
        assertEquals(1, merged.size)
        assertTrue(merged[0].holes.isEmpty())
        assertEquals(14400.0, PlanarShapeBuilderMath.computeSignedArea(merged[0].outer), 2.0)
    }

    @Test
    fun selfIntersectingFigureEight_splitsIntoTwoCleanLobes() {
        // Bowtie / figure-8 crossing at (50, 50)
        val bowtie = listOf(
            Pt(0.0, 0.0),
            Pt(100.0, 100.0),
            Pt(100.0, 0.0),
            Pt(0.0, 100.0)
        )
        val poly = ClosedInputPoly(0, 0xFF9C27B0.toInt(), listOf(bowtie), useNonZeroWinding = true)
        val faces = PlanarShapeBuilderMath.extractFaces(listOf(poly), weldEps = 0.08)
        assertEquals(2, faces.size)
        val totalArea = faces.sumOf { PlanarShapeBuilderMath.computeSignedArea(it.outer) }
        assertEquals(5000.0, totalArea, 2.0)
    }

    @Test
    fun fitSmoothPathCommands_keepsRectangleCornersSharpWithoutCurves() {
        val rect = rectRing(0.0, 0.0, 100.0, 60.0)
        val cmds = PlanarShapeBuilderMath.fitSmoothPathCommands(rect)
        assertFalse(cmds.any { it is PlanarShapeBuilderMath.CurveSeg.Quad })
        assertTrue(cmds.any { it is PlanarShapeBuilderMath.CurveSeg.Line })
    }

    @Test
    fun openCuttingLineAcrossCircle_splitsClosedFaceAndProducesTrimmableLineSegments() {
        val circle = ClosedInputPoly(0, 0xFF111111.toInt(), listOf(regularPolygon(100.0, 100.0, 50.0, 48)))
        val verticalDivider = listOf(Pt(100.0, 10.0), Pt(100.0, 190.0))

        // Closed circle splits cleanly into left & right semicircles
        val faces = PlanarShapeBuilderMath.extractFaces(listOf(circle), listOf(verticalDivider), weldEps = 0.08)
        assertEquals(2, faces.size)

        // Open cutting line splits into 3 independently trimmable segments: top tail, middle, bottom tail
        val segs = PlanarShapeBuilderMath.splitOpenPolylinesAtIntersections(
            openLines = listOf(0 to verticalDivider),
            closedRings = circle.rings,
            weldEps = 0.08,
            minSegLen = 1.5
        )
        assertEquals(3, segs.size)

        // Hit-testing the top protruding tail finds ONLY the top tail segment
        val topHit = PlanarShapeBuilderMath.findHitStrokeSegmentIndex(100.0, 25.0, segs.map { it.second }, hitTol = 6.0)
        assertTrue(topHit in segs.indices)
        val botHit = PlanarShapeBuilderMath.findHitStrokeSegmentIndex(100.0, 175.0, segs.map { it.second }, hitTol = 6.0)
        assertTrue(botHit in segs.indices)
        assertTrue(topHit != botHit)
    }
}
