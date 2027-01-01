package com.tzerone.tzphotoedit.engine.render

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlin.math.abs

/**
 * Lag-free Adobe Illustrator-style Shape Builder highlight & drag trail renderer.
 * - Merge: neutral dark-slate micro-dot stipple + neutral slate outline (no red).
 * - Subtract: red micro-dot stipple + crisp red outline.
 * - Zero per-frame string/DashPathEffect allocations so pinch-zoom stays silky smooth.
 */
object ShapeBuilderOverlayRenderer {

    enum class Pattern { DOTS, NET }

    private const val MERGE_OUTLINE = 0xFF475569.toInt()
    private const val SUBTRACT_RED = 0xFFEF4444.toInt()
    private const val MERGE_DOT_COLOR = 0xB8334155.toInt()
    private const val SUBTRACT_DOT_COLOR = 0xCCDC2626.toInt()
    private const val TRAIL_DARK = 0xE61E293B.toInt()
    private const val MERGE_FILL = 0x1A64748B.toInt()
    private const val SUBTRACT_FILL = 0x26EF4444.toInt()
    private const val TRAIL_BACKING = 0xAAFFFFFF.toInt()

    // Cached by integer key (avoid per-frame String allocation)
    private var cachedDensityTenths = -1
    private var cachedMergeDotShader: BitmapShader? = null
    private var cachedSubDotShader: BitmapShader? = null
    private var cachedMergeNetShader: BitmapShader? = null
    private var cachedSubNetShader: BitmapShader? = null

    private var cachedDashKey = -1f
    private var cachedTrailDash: DashPathEffect? = null

    private val matrix = Matrix()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    // Disable FILTER_BITMAP_FLAG for sharper micro-dots & much faster GPU zoom rendering
    private val mesh = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val trail = Path()

    private fun buildShader(color: Int, pattern: Pattern, d: Float): BitmapShader {
        if (pattern == Pattern.DOTS) {
            val step = (3.0f * d).toInt().coerceIn(4, 9)
            val size = step * 2
            val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val c = Canvas(bitmap)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.FILL
            }
            val r = (0.55f * d).coerceIn(0.8f, 1.8f)
            c.drawCircle(step * 0.5f, step * 0.5f, r, p)
            c.drawCircle(step * 1.5f, step * 1.5f, r, p)
            return BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
        val size = (6f * d).toInt().coerceAtLeast(8)
        val s = size.toFloat()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            strokeWidth = 0.65f * d
        }
        c.drawLine(0f, 0f, s, s, p)
        c.drawLine(0f, s, s, 0f, p)
        return BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
    }

    private fun ensureShaders(density: Float): Int {
        val d = density.coerceIn(1f, 3.5f)
        val key = (d * 10f).toInt()
        if (key != cachedDensityTenths) {
            cachedDensityTenths = key
            cachedMergeDotShader = buildShader(MERGE_DOT_COLOR, Pattern.DOTS, d)
            cachedSubDotShader = buildShader(SUBTRACT_DOT_COLOR, Pattern.DOTS, d)
            cachedMergeNetShader = buildShader(MERGE_DOT_COLOR, Pattern.NET, d)
            cachedSubNetShader = buildShader(SUBTRACT_DOT_COLOR, Pattern.NET, d)
        }
        return key
    }

    private fun getShader(subtract: Boolean, pattern: Pattern, density: Float): BitmapShader {
        ensureShaders(density)
        return when {
            pattern == Pattern.DOTS && subtract -> cachedSubDotShader!!
            pattern == Pattern.DOTS -> cachedMergeDotShader!!
            subtract -> cachedSubNetShader!!
            else -> cachedMergeNetShader!!
        }
    }

    private fun getTrailDash(dashLen: Float, gapLen: Float): DashPathEffect {
        val cur = cachedTrailDash
        if (cur != null && abs(dashLen - cachedDashKey) <= cachedDashKey * 0.06f) {
            return cur
        }
        val created = DashPathEffect(floatArrayOf(dashLen, gapLen), 0f)
        cachedDashKey = dashLen
        cachedTrailDash = created
        return created
    }

    fun drawSelection(
        canvas: Canvas,
        path: Path,
        viewScale: Float,
        density: Float,
        subtract: Boolean,
        pattern: Pattern = Pattern.DOTS
    ) {
        val scale = viewScale.coerceAtLeast(0.01f)
        val invScale = 1f / scale

        // Subtle translucent wash so shapes behind remain clearly visible
        fill.color = if (subtract) SUBTRACT_FILL else MERGE_FILL
        canvas.drawPath(path, fill)

        // Screen-space constant micro-dot stipple (stays tiny & crisp at every zoom, zero allocs)
        val shader = getShader(subtract, pattern, density)
        matrix.setScale(invScale, invScale)
        shader.setLocalMatrix(matrix)
        mesh.shader = shader
        canvas.drawPath(path, mesh)

        // Neutral slate hairline outline for Merge; crisp red outline for Subtract
        stroke.pathEffect = null
        stroke.color = if (subtract) SUBTRACT_RED else MERGE_OUTLINE
        stroke.strokeWidth = 1.45f * density * invScale
        canvas.drawPath(path, stroke)
    }

    fun drawTrail(
        canvas: Canvas,
        points: List<Pair<Float, Float>>,
        viewScale: Float,
        density: Float,
        subtract: Boolean
    ) {
        if (points.size < 2) return
        val scale = viewScale.coerceAtLeast(0.01f)
        val invScale = 1f / scale
        trail.rewind()
        trail.moveTo(points[0].first, points[0].second)
        for (i in 1 until points.size) trail.lineTo(points[i].first, points[i].second)

        val dashLen = 3.2f * density * invScale
        val gapLen = 2.6f * density * invScale

        stroke.pathEffect = null
        stroke.color = TRAIL_BACKING
        stroke.strokeWidth = 2.0f * density * invScale
        canvas.drawPath(trail, stroke)

        stroke.pathEffect = getTrailDash(dashLen, gapLen)
        stroke.color = if (subtract) SUBTRACT_RED else TRAIL_DARK
        stroke.strokeWidth = 1.15f * density * invScale
        canvas.drawPath(trail, stroke)
        stroke.pathEffect = null
    }
}
