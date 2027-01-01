package com.tzerone.tzphotoedit.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Refactored Split Into Grid engine designed for Adobe Illustrator-style Shape Builder workflows.
 *
 * Keeps the original target shape 100% intact (e.g., Circle stays Circle, Rect stays Rect,
 * Custom Path stays Custom Path — NEVER replaced with tiny square cell boxes) and overlays
 * clean straight horizontal & vertical `LINE` cutter ShapeLayers strictly aligned to the
 * shape's bounds and rotation. All layers are grouped cleanly into a single `LayerGroup` so
 * the user can immediately enter Shape Builder to slice, merge, or remove individual segments.
 */
object SplitGridEngine {

    data class SplitOptions(
        val rows: Int = 4,
        val cols: Int = 7,
        val gutterX: Float = 0f,
        val gutterY: Float = 0f,
        val addGuides: Boolean = false,
        val fillEnabled: Boolean = true,
        val fillColor: Int = Color.WHITE,
        val strokeEnabled: Boolean = true,
        val strokeColor: Int = Color.BLACK,
        val strokeWidth: Float = 1f
    )

    fun computeTargetBounds(project: ProjectState, source: ShapeLayer?): RectF {
        return if (source != null) {
            RectF(
                source.x - source.width * 0.5f,
                source.y - source.height * 0.5f,
                source.x + source.width * 0.5f,
                source.y + source.height * 0.5f
            )
        } else {
            val ab = project.activeArtboard()
            val w = ab.width * 0.68f
            val h = ab.height * 0.42f
            val cx = ab.x + ab.width * 0.5f
            val cy = ab.y + ab.height * 0.5f
            RectF(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f)
        }
    }

    fun renderPreviewBitmap(
        widthPx: Int,
        heightPx: Int,
        options: SplitOptions,
        isDark: Boolean
    ): Bitmap {
        val w = max(64, widthPx)
        val h = max(48, heightPx)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val pad = min(w, h) * 0.14f
        val innerW = max(10f, w - pad * 2f)
        val innerH = max(10f, h - pad * 2f)
        val rows = options.rows.coerceIn(1, 16)
        val cols = options.cols.coerceIn(1, 16)
        val maxGx = if (cols > 1) innerW / (cols * 2.5f) else 0f
        val maxGy = if (rows > 1) innerH / (rows * 2.5f) else 0f
        val gx = (options.gutterX * 0.25f).coerceIn(0f, maxGx)
        val gy = (options.gutterY * 0.25f).coerceIn(0f, maxGy)

        val cellW = (innerW - gx * (cols - 1)) / cols.toFloat()
        val cellH = (innerH - gy * (rows - 1)) / rows.toFloat()

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (options.fillEnabled) options.fillColor else Color.TRANSPARENT
        }
        val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (options.strokeEnabled) options.strokeColor else if (isDark) Color.parseColor("#64748B") else Color.parseColor("#94A3B8")
            strokeWidth = max(1f, options.strokeWidth * 0.65f)
        }

        if (options.fillEnabled) {
            canvas.drawRect(pad, pad, pad + innerW, pad + innerH, fillPaint)
        }
        canvas.drawRect(pad, pad, pad + innerW, pad + innerH, linePaint)

        for (c in 1 until cols) {
            val x = pad + c * cellW + (c - 1) * gx
            canvas.drawLine(x, pad, x, pad + innerH, linePaint)
            if (gx > 0.5f) {
                canvas.drawLine(x + gx, pad, x + gx, pad + innerH, linePaint)
            }
        }
        for (r in 1 until rows) {
            val y = pad + r * cellH + (r - 1) * gy
            canvas.drawLine(pad, y, pad + innerW, y, linePaint)
            if (gy > 0.5f) {
                canvas.drawLine(pad, y + gy, pad + innerW, y + gy, linePaint)
            }
        }
        return bmp
    }

    private fun rotateAround(
        px: Float,
        py: Float,
        cx: Float,
        cy: Float,
        rotDeg: Float
    ): Pair<Float, Float> {
        if (rotDeg == 0f) return px to py
        val rad = rotDeg * PI / 180.0
        val dx = px - cx
        val dy = py - cy
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        return (cx + dx * c - dy * s) to (cy + dx * s + dy * c)
    }

    /**
     * Preserves `source` intact in its original shape geometry (Circle, Rect, Star, Custom Path, etc.)
     * and generates straight horizontal & vertical `LINE` ShapeLayers spanning the shape's bounds
     * (rotated to match `source.rotation`). Groups the source shape and all grid lines into one
     * `LayerGroup` and returns `(updatedProject, groupedLayerIds)` ready for Shape Builder.
     */
    fun applySplit(
        project: ProjectState,
        source: ShapeLayer?,
        options: SplitOptions
    ): Pair<ProjectState, Set<String>> {
        val rows = options.rows.coerceIn(1, 16)
        val cols = options.cols.coerceIn(1, 16)
        val bounds = computeTargetBounds(project, source)
        val bw = bounds.width().coerceAtLeast(4f)
        val bh = bounds.height().coerceAtLeast(4f)
        val bcx = bounds.centerX()
        val bcy = bounds.centerY()
        val srcRot = source?.rotation ?: 0f

        val maxTotalGx = max(0f, bw * 0.7f)
        val maxTotalGy = max(0f, bh * 0.7f)
        val gx = if (cols > 1) min(options.gutterX.coerceAtLeast(0f), maxTotalGx / (cols - 1)) else 0f
        val gy = if (rows > 1) min(options.gutterY.coerceAtLeast(0f), maxTotalGy / (rows - 1)) else 0f

        val cellW = ((bw - gx * (cols - 1)) / cols.toFloat()).coerceAtLeast(2f)
        val cellH = ((bh - gy * (rows - 1)) / rows.toFloat()).coerceAtLeast(2f)

        val stamp = System.currentTimeMillis()
        val seq = MediaImportHelper.nextSequenceId()
        val gridGroupId = "grp_grid_${stamp}_$seq"
        val gridGroupName = if (source != null && source.name.isNotBlank()) "${source.name} Grid" else "Grid ${rows}x$cols"

        val gridGroup = LayerGroup(
            id = gridGroupId,
            name = gridGroupName,
            parentGroupId = source?.groupId,
            expanded = false,
            hidden = false,
            locked = false,
            kind = LayerContainerKind.GROUP
        )

        val lineStrokeColor = when {
            options.strokeEnabled -> options.strokeColor
            source != null && source.stroke.enabled -> source.stroke.color
            else -> Color.BLACK
        }
        val lineStroke = StrokeConfig(
            enabled = true,
            color = lineStrokeColor,
            width = options.strokeWidth.coerceIn(0.5f, 40f),
            fillType = FillType.COLOR,
            joinStyle = 2,
            capStyle = 0
        )

        // Generate ONLY clean straight horizontal & vertical cutter lines across the shape bounds.
        // Slight overshoot ensures crisp planar graph intersections with curved edges (e.g. Circle).
        val ext = if (options.addGuides) max(bw, bh) * 0.16f else 2f
        val lineLayers = ArrayList<ShapeLayer>()
        val createdIds = LinkedHashSet<String>()

        var lineCounter = 0
        fun addVerticalLine(localX: Float, label: String) {
            val (rx, ry) = rotateAround(localX, bcy, bcx, bcy, srcRot)
            val id = "line_grid_v_${stamp}_${seq}_${lineCounter++}"
            lineLayers.add(
                ShapeLayer(
                    id = id,
                    name = label,
                    groupId = gridGroupId,
                    x = rx,
                    y = ry,
                    width = bh + ext * 2f,
                    height = 2f,
                    rotation = srcRot + 90f,
                    shapeLabel = BoundedShapeLabel.LINE,
                    fillType = FillType.NONE,
                    colorEnabled = false,
                    fillOpacity = 0,
                    stroke = lineStroke,
                    locked = false
                )
            )
            createdIds.add(id)
        }

        fun addHorizontalLine(localY: Float, label: String) {
            val (rx, ry) = rotateAround(bcx, localY, bcx, bcy, srcRot)
            val id = "line_grid_h_${stamp}_${seq}_${lineCounter++}"
            lineLayers.add(
                ShapeLayer(
                    id = id,
                    name = label,
                    groupId = gridGroupId,
                    x = rx,
                    y = ry,
                    width = bw + ext * 2f,
                    height = 2f,
                    rotation = srcRot,
                    shapeLabel = BoundedShapeLabel.LINE,
                    fillType = FillType.NONE,
                    colorEnabled = false,
                    fillOpacity = 0,
                    stroke = lineStroke,
                    locked = false
                )
            )
            createdIds.add(id)
        }

        // Internal vertical grid lines (plus paired gutter edge when gutterX > 0)
        for (c in 1 until cols) {
            val xLeft = bounds.left + c * cellW + (c - 1) * gx
            addVerticalLine(xLeft, "Grid Line V${c}")
            if (gx > 0.5f) {
                addVerticalLine(xLeft + gx, "Grid Line V${c}B")
            }
        }
        // Internal horizontal grid lines (plus paired gutter edge when gutterY > 0)
        for (r in 1 until rows) {
            val yTop = bounds.top + r * cellH + (r - 1) * gy
            addHorizontalLine(yTop, "Grid Line H${r}")
            if (gy > 0.5f) {
                addHorizontalLine(yTop + gy, "Grid Line H${r}B")
            }
        }

        // When no source shape was passed, create a clean base rectangle so the lines have a host
        val updatedSource: ShapeLayer = if (source != null) {
            val keepFill = options.fillEnabled
            val keepStroke = options.strokeEnabled
            source.copy(
                groupId = gridGroupId,
                colorEnabled = keepFill,
                fillType = if (keepFill) source.fillType.takeIf { it != FillType.NONE } ?: FillType.COLOR else FillType.NONE,
                fillOpacity = if (keepFill) (if (source.fillOpacity > 0) source.fillOpacity else 100) else 0,
                stroke = source.stroke.copy(
                    enabled = keepStroke,
                    width = if (keepStroke && source.stroke.width <= 0f) options.strokeWidth.coerceIn(0.5f, 40f) else source.stroke.width
                )
            )
        } else {
            val hostId = "shp_grid_host_${stamp}_$seq"
            ShapeLayer(
                id = hostId,
                name = "Grid Base",
                groupId = gridGroupId,
                x = bcx,
                y = bcy,
                width = bw,
                height = bh,
                shapeLabel = BoundedShapeLabel.RECT,
                fillType = if (options.fillEnabled) FillType.COLOR else FillType.NONE,
                colorEnabled = options.fillEnabled,
                color = options.fillColor,
                fillOpacity = if (options.fillEnabled) 100 else 0,
                stroke = lineStroke
            )
        }

        val allIds = LinkedHashSet<String>(1 + createdIds.size)
        allIds.add(updatedSource.id)
        allIds.addAll(createdIds)

        val nextLayers = ArrayList<CanvasLayer>(project.layers.size + lineLayers.size + 1)
        if (source != null) {
            val idx = project.layers.indexOfFirst { it.id == source.id }
            if (idx >= 0) {
                for (i in project.layers.indices) {
                    if (i == idx) {
                        nextLayers.add(updatedSource)
                        nextLayers.addAll(lineLayers)
                    } else {
                        nextLayers.add(project.layers[i])
                    }
                }
            } else {
                nextLayers.addAll(project.layers)
                nextLayers.add(updatedSource)
                nextLayers.addAll(lineLayers)
            }
        } else {
            nextLayers.addAll(project.layers)
            nextLayers.add(updatedSource)
            nextLayers.addAll(lineLayers)
        }

        return project.copy(
            layers = nextLayers,
            layerGroups = project.layerGroups + gridGroup
        ) to allIds
    }
}
