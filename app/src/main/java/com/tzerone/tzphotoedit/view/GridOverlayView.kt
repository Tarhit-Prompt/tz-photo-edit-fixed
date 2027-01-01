package com.tzerone.tzphotoedit.view

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.tzerone.tzphotoedit.engine.AdvancedGridMath
import com.tzerone.tzphotoedit.model.AdvancedGridConfig
import com.tzerone.tzphotoedit.model.GridState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Hardware-friendly overlay view implementing the refactored Advanced Grid Engine
 * ported line-by-line from TZ Photo Edit.html:
 * - 9 grid modes (Symmetrical, Pixel Size, Isometric, Golden Ratio + Spiral,
 *   Radial Polar, Hexagonal, Fibonacci, Perspective 1PT/2PT, Swiss Hairline)
 * - 4 pattern styles (Lines, Dots, Crosses, Dashed)
 * - Minor subdivisions, Center Lines (+Match Grid/Accent), Diagonals (X),
 *   Outer Border, Safe Margin (5%), Opacity, Line Weight
 * - Theme-aware top & left Pixel Rulers
 * - Active magnetic snap guide lines & custom draggable guide preview
 */
class GridOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var gridState: GridState = GridState()
    private var advancedEnabled: Boolean = false
    private var isDarkTheme: Boolean = true
    private var stageLeft: Float = 0f
    private var stageTop: Float = 0f
    private var zoomScale: Float = 1f
    private var artboardWidth: Float = 1080f
    private var artboardHeight: Float = 1080f

    private var snapGuideX: Float? = null
    private var snapGuideY: Float? = null
    private var guideLineColor: Int = Color.parseColor("#2F6BFF")

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.BUTT
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val rulerBgPaint = Paint().apply {
        style = Paint.Style.FILL
    }

    private val rulerBorderPaint = Paint().apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }

    private val rulerTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private val activeSnapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
    }

    private val customGuidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.25f
        pathEffect = DashPathEffect(floatArrayOf(8f, 6f), 0f)
    }

    private val dashEffect = DashPathEffect(floatArrayOf(8f, 8f), 0f)
    private val safeMarginDash = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    private val tempPath = Path()
    private val tempArcRect = RectF()

    // Reusable coordinate buffers to avoid per-frame allocations
    private val xsBuf = ArrayList<Float>(128)
    private val ysBuf = ArrayList<Float>(128)
    private val majXBuf = ArrayList<Float>(64)
    private val majYBuf = ArrayList<Float>(64)

    fun updateState(
        grid: GridState,
        advancedGridTool: Boolean,
        stageLeft: Float,
        stageTop: Float,
        baseScale: Float,
        artboardWidth: Float,
        artboardHeight: Float,
        guideHighlightColor: Int,
        activeGuideX: Float? = snapGuideX,
        activeGuideY: Float? = snapGuideY,
        isDark: Boolean = isDarkTheme
    ) {
        this.gridState = grid
        this.advancedEnabled = advancedGridTool
        this.stageLeft = stageLeft
        this.stageTop = stageTop
        this.zoomScale = max(0.05f, baseScale)
        this.artboardWidth = max(1f, artboardWidth)
        this.artboardHeight = max(1f, artboardHeight)
        this.guideLineColor = guideHighlightColor
        this.snapGuideX = activeGuideX
        this.snapGuideY = activeGuideY
        this.isDarkTheme = isDark

        val shouldShow = advancedGridTool && (
            grid.enabled ||
                grid.advancedGrid.rulers ||
                activeGuideX != null ||
                activeGuideY != null
            )
        visibility = if (shouldShow) VISIBLE else GONE
        if (shouldShow) invalidate()
    }

    fun setActiveSnapGuides(guideX: Float?, guideY: Float?) {
        if (snapGuideX == guideX && snapGuideY == guideY) return
        snapGuideX = guideX
        snapGuideY = guideY
        val shouldShow = advancedEnabled && (
            gridState.enabled ||
                gridState.advancedGrid.rulers ||
                guideX != null ||
                guideY != null
            )
        visibility = if (shouldShow) VISIBLE else GONE
        if (shouldShow) invalidate()
    }

    private fun crisp(v: Float): Float = round(v) + 0.5f

    private fun withAlpha(rgb: Int, alpha01: Float): Int {
        val a = (alpha01.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!advancedEnabled) return

        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 1f || vh <= 1f) return

        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        val cfg = gridState.advancedGrid.normalized()
        val z = zoomScale
        val ox = stageLeft
        val oy = stageTop
        val aw = artboardWidth * z
        val ah = artboardHeight * z

        if (!gridState.enabled) {
            if (cfg.rulers) {
                drawRulers(canvas, vw, vh, density, z, ox, oy)
            }
            drawActiveSnapLines(canvas, max(0f, ox), max(0f, oy), min(vw, ox + aw), min(vh, oy + ah), ox, oy, z, density)
            return
        }

        val x0 = max(0f, ox)
        val x1 = min(vw, ox + aw)
        val y0 = max(0f, oy)
        val y1 = min(vh, oy + ah)
        if (x1 <= x0 || y1 <= y0) {
            if (cfg.rulers) {
                drawRulers(canvas, vw, vh, density, z, ox, oy)
            }
            return
        }

        val go = (cfg.opacity.coerceIn(5, 100) / 100f).coerceIn(0.05f, 1f)
        val col = cfg.color
        val acc = guideLineColor
        val ccol = if (cfg.centerColor == AdvancedGridConfig.CENTER_COLOR_ACCENT) acc else col
        val mode = cfg.mode
        val style = cfg.style
        val lw = (cfg.lineWidth.coerceIn(0.5f, 3f) * max(1f, density * 0.55f)).coerceAtLeast(0.75f)
        val isDashed = style == AdvancedGridConfig.STYLE_DASHED

        canvas.save()
        canvas.clipRect(x0, y0, x1, y1)

        strokePaint.pathEffect = if (isDashed) dashEffect else null
        strokePaint.strokeCap = Paint.Cap.BUTT

        fun renderXY(xs: List<Float>, ys: List<Float>, alpha: Float, widthPx: Float) {
            when (style) {
                AdvancedGridConfig.STYLE_LINES, AdvancedGridConfig.STYLE_DASHED -> {
                    strokePaint.pathEffect = if (isDashed) dashEffect else null
                    strokePaint.strokeWidth = widthPx
                    strokePaint.color = withAlpha(col, alpha)
                    for (i in xs.indices) {
                        val vx = crisp(xs[i])
                        if (vx >= x0 && vx <= x1) {
                            canvas.drawLine(vx, y0, vx, y1, strokePaint)
                        }
                    }
                    for (j in ys.indices) {
                        val hy = crisp(ys[j])
                        if (hy >= y0 && hy <= y1) {
                            canvas.drawLine(x0, hy, x1, hy, strokePaint)
                        }
                    }
                }
                AdvancedGridConfig.STYLE_DOTS -> {
                    val r = (1.25f + cfg.lineWidth * 0.35f).coerceIn(1f, 2.6f) * (density * 0.55f).coerceAtLeast(1f)
                    fillPaint.color = withAlpha(col, min(1f, alpha * 1.25f))
                    for (i in xs.indices) {
                        val px = round(xs[i])
                        if (px < x0 || px > x1) continue
                        for (j in ys.indices) {
                            val py = round(ys[j])
                            if (py < y0 || py > y1) continue
                            canvas.drawCircle(px, py, r, fillPaint)
                        }
                    }
                }
                else -> { // Crosses
                    val arm = (3f + cfg.lineWidth * 1.2f).coerceIn(2.5f, 6f) * (density * 0.55f).coerceAtLeast(1f)
                    strokePaint.pathEffect = null
                    strokePaint.strokeWidth = widthPx
                    strokePaint.color = withAlpha(col, min(1f, alpha * 1.15f))
                    for (i in xs.indices) {
                        val px = crisp(xs[i])
                        if (px < x0 || px > x1) continue
                        for (j in ys.indices) {
                            val py = crisp(ys[j])
                            if (py < y0 || py > y1) continue
                            canvas.drawLine(max(x0, px - arm), py, min(x1, px + arm), py, strokePaint)
                            canvas.drawLine(px, max(y0, py - arm), px, min(y1, py + arm), strokePaint)
                        }
                    }
                }
            }
        }

        when (mode) {
            AdvancedGridConfig.MODE_DIVISIONS -> {
                val cols = cfg.cols.coerceIn(2, 64)
                val rows = cfg.rows.coerceIn(2, 64)
                val sub = if (cfg.subdiv == 2 || cfg.subdiv == 4) cfg.subdiv else 1
                xsBuf.clear()
                ysBuf.clear()
                for (i in 1 until cols) xsBuf.add(ox + i * aw / cols)
                for (j in 1 until rows) ysBuf.add(oy + j * ah / rows)

                if ((style == AdvancedGridConfig.STYLE_LINES || style == AdvancedGridConfig.STYLE_DASHED) && sub > 1) {
                    val showSubX = aw / cols / sub >= 11f
                    val showSubY = ah / rows / sub >= 11f
                    if (showSubX || showSubY) {
                        strokePaint.strokeWidth = max(0.5f, lw * 0.8f)
                        strokePaint.color = withAlpha(col, go * 0.28f)
                        strokePaint.pathEffect = if (isDashed) dashEffect else null
                        if (showSubX) {
                            val totalX = cols * sub
                            for (i in 1 until totalX) {
                                if (i % sub == 0) continue
                                val vx = crisp(ox + i * aw / totalX)
                                if (vx >= x0 && vx <= x1) canvas.drawLine(vx, y0, vx, y1, strokePaint)
                            }
                        }
                        if (showSubY) {
                            val totalY = rows * sub
                            for (j in 1 until totalY) {
                                if (j % sub == 0) continue
                                val hy = crisp(oy + j * ah / totalY)
                                if (hy >= y0 && hy <= y1) canvas.drawLine(x0, hy, x1, hy, strokePaint)
                            }
                        }
                    }
                }
                renderXY(xsBuf, ysBuf, go * 0.72f, lw)
            }

            AdvancedGridConfig.MODE_SIZE -> {
                var step = max(1f, cfg.size.toFloat())
                while (step * z < 10f) step *= 2f
                val sp = step * z
                val maj = cfg.majorEvery.coerceIn(2, 10)
                val cx = ox + aw * 0.5f
                val cy = oy + ah * 0.5f
                xsBuf.clear()
                ysBuf.clear()
                majXBuf.clear()
                majYBuf.clear()
                majXBuf.add(cx)
                majYBuf.add(cy)
                var k = 1
                while (true) {
                    val d = k * sp
                    if (cx - d < x0 - 1f && cx + d > x1 + 1f) break
                    if (k % maj == 0) {
                        majXBuf.add(cx - d)
                        majXBuf.add(cx + d)
                    } else {
                        xsBuf.add(cx - d)
                        xsBuf.add(cx + d)
                    }
                    k++
                }
                k = 1
                while (true) {
                    val d = k * sp
                    if (cy - d < y0 - 1f && cy + d > y1 + 1f) break
                    if (k % maj == 0) {
                        majYBuf.add(cy - d)
                        majYBuf.add(cy + d)
                    } else {
                        ysBuf.add(cy - d)
                        ysBuf.add(cy + d)
                    }
                    k++
                }
                if (style == AdvancedGridConfig.STYLE_LINES || style == AdvancedGridConfig.STYLE_DASHED) {
                    renderXY(xsBuf, ysBuf, go * 0.35f, max(0.5f, lw * 0.85f))
                    renderXY(majXBuf, majYBuf, go * 0.85f, max(lw, lw * 1.2f))
                } else {
                    xsBuf.addAll(majXBuf)
                    ysBuf.addAll(majYBuf)
                    renderXY(xsBuf, ysBuf, go * 0.75f, lw)
                }
            }

            AdvancedGridConfig.MODE_ISOMETRIC -> {
                var step = max(12f, cfg.isoSize.toFloat())
                while (step * z < 14f) step *= 2f
                val sp = step * z
                val angRad = cfg.isoAngle * PI.toFloat() / 180f
                val slope = tan(angRad)
                val span = max(aw, ah) * 1.5f
                strokePaint.pathEffect = if (isDashed) dashEffect else null
                strokePaint.strokeWidth = max(0.5f, lw * 0.8f)
                strokePaint.color = withAlpha(col, go * 0.42f)
                var d = -span
                while (d <= span) {
                    val vx = crisp(ox + aw * 0.5f + d)
                    if (vx >= x0 && vx <= x1) {
                        canvas.drawLine(vx, y0, vx, y1, strokePaint)
                    }
                    d += sp
                }
                val vStep = sp / max(0.2f, cos(angRad))
                val cy = oy + ah * 0.5f
                val halfWSlope = (aw * 0.5f) * slope
                val dyMax = halfWSlope + ah * 0.5f + vStep
                strokePaint.strokeWidth = lw
                strokePaint.color = withAlpha(col, go * 0.72f)
                d = -dyMax
                while (d <= dyMax) {
                    canvas.drawLine(ox, cy + d - halfWSlope, ox + aw, cy + d + halfWSlope, strokePaint)
                    canvas.drawLine(ox, cy + d + halfWSlope, ox + aw, cy + d - halfWSlope, strokePaint)
                    d += vStep
                }
            }

            AdvancedGridConfig.MODE_GOLDEN -> {
                val p = AdvancedGridMath.GOLDEN_RATIO_COMPLEMENT
                xsBuf.clear()
                ysBuf.clear()
                xsBuf.add(ox + aw * p)
                xsBuf.add(ox + aw * (1f - p))
                ysBuf.add(oy + ah * p)
                ysBuf.add(oy + ah * (1f - p))
                renderXY(xsBuf, ysBuf, go * 0.8f, lw)

                if (cfg.spiral) {
                    val sc = cfg.spiralCorner.coerceIn(0, 3)
                    strokePaint.pathEffect = null
                    strokePaint.color = withAlpha(acc, min(0.9f, go * 0.85f))
                    strokePaint.strokeWidth = max(1.2f, lw * 1.4f)
                    tempPath.reset()
                    var rx = ox
                    var ry = oy
                    var rw = aw
                    var rh = ah
                    for (it in 0 until 9) {
                        if (rw < 2f || rh < 2f) break
                        val sq = min(rw, rh)
                        if (rw >= rh) {
                            if (sc == 0 || sc == 3) {
                                tempPath.addRect(rx, ry, rx + sq, ry + sq, Path.Direction.CW)
                                tempArcRect.set(rx, ry, rx + sq * 2f, ry + sq * 2f)
                                tempPath.addArc(tempArcRect, 180f, 90f)
                                rx += sq
                                rw -= sq
                            } else {
                                val lx = rx + rw - sq
                                tempPath.addRect(lx, ry, lx + sq, ry + sq, Path.Direction.CW)
                                tempArcRect.set(lx - sq, ry, lx + sq, ry + sq * 2f)
                                tempPath.addArc(tempArcRect, 270f, 90f)
                                rw -= sq
                            }
                        } else {
                            if (sc == 0 || sc == 1) {
                                tempPath.addRect(rx, ry, rx + sq, ry + sq, Path.Direction.CW)
                                tempArcRect.set(rx, ry, rx + sq * 2f, ry + sq * 2f)
                                tempPath.addArc(tempArcRect, 180f, 90f)
                                ry += sq
                                rh -= sq
                            } else {
                                val ty = ry + rh - sq
                                tempPath.addRect(rx, ty, rx + sq, ty + sq, Path.Direction.CW)
                                tempArcRect.set(rx, ty - sq, rx + sq * 2f, ty + sq)
                                tempPath.addArc(tempArcRect, 90f, 90f)
                                rh -= sq
                            }
                        }
                    }
                    canvas.drawPath(tempPath, strokePaint)
                }
            }

            AdvancedGridConfig.MODE_RADIAL -> {
                val rings = cfg.rings.coerceIn(2, 24)
                val spokes = cfg.spokes.coerceIn(4, 36)
                val cx = ox + aw * 0.5f
                val cy = oy + ah * 0.5f
                val baseR = min(aw, ah) * 0.5f
                val maxR = hypot(aw * 0.5f, ah * 0.5f)
                strokePaint.pathEffect = if (isDashed) dashEffect else null
                strokePaint.strokeWidth = lw
                strokePaint.color = withAlpha(col, go * 0.72f)
                for (i in 1..rings) {
                    val r = baseR * i / rings
                    canvas.drawCircle(cx, cy, r, strokePaint)
                }
                strokePaint.strokeWidth = max(0.5f, lw * 0.85f)
                strokePaint.color = withAlpha(col, go * 0.55f)
                for (i in 0 until spokes) {
                    val a = i * (2.0 * PI / spokes)
                    canvas.drawLine(
                        cx,
                        cy,
                        cx + (cos(a) * maxR).toFloat(),
                        cy + (sin(a) * maxR).toFloat(),
                        strokePaint
                    )
                }
            }

            AdvancedGridConfig.MODE_HEX -> {
                var rHex = max(12f, cfg.hexSize * z)
                while (rHex < 10f) rHex *= 2f
                val flat = cfg.hexOri != AdvancedGridConfig.HEX_POINTY
                val s3 = sqrt(3f)
                val dx = if (flat) rHex * 1.5f else rHex * s3
                val dy = if (flat) rHex * s3 else rHex * 1.5f
                val c0 = floor((x0 - ox) / dx).toInt() - 1
                val c1 = ceil((x1 - ox) / dx).toInt() + 1
                val r0 = floor((y0 - oy) / dy).toInt() - 1
                val r1 = ceil((y1 - oy) / dy).toInt() + 1
                val startAng = if (flat) 0.0 else PI / 6.0
                tempPath.reset()
                for (c in c0..c1) {
                    for (r in r0..r1) {
                        val hx = ox + c * dx + (if (flat) 0f else (r and 1) * dx * 0.5f)
                        val hy = oy + r * dy + (if (flat) (c and 1) * dy * 0.5f else 0f)
                        for (k in 0 until 6) {
                            val a = startAng + k * (PI / 3.0)
                            val px = hx + (cos(a) * rHex).toFloat()
                            val py = hy + (sin(a) * rHex).toFloat()
                            if (k == 0) tempPath.moveTo(px, py) else tempPath.lineTo(px, py)
                        }
                        tempPath.close()
                    }
                }
                strokePaint.pathEffect = if (isDashed) dashEffect else null
                strokePaint.strokeWidth = lw
                strokePaint.color = withAlpha(col, go * 0.65f)
                canvas.drawPath(tempPath, strokePaint)
            }

            AdvancedGridConfig.MODE_FIBONACCI -> {
                val rats = AdvancedGridMath.getFibRatios(cfg.fibSteps)
                xsBuf.clear()
                ysBuf.clear()
                for (r in rats) {
                    xsBuf.add(ox + aw * 0.5f * r)
                    ysBuf.add(oy + ah * 0.5f * r)
                    if (cfg.fibMirror) {
                        xsBuf.add(ox + aw - aw * 0.5f * r)
                        ysBuf.add(oy + ah - ah * 0.5f * r)
                    }
                }
                renderXY(xsBuf, ysBuf, go * 0.78f, lw)
            }

            AdvancedGridConfig.MODE_PERSPECTIVE -> {
                val vp = if (cfg.perspPts == 2) 2 else 1
                val hy = oy + ah * (cfg.horizon.coerceIn(5, 95) / 100f)
                val rays = cfg.rays.coerceIn(6, 36)
                val maxR = hypot(aw, ah) * 1.2f
                strokePaint.pathEffect = if (isDashed) dashEffect else null
                strokePaint.strokeWidth = max(1.1f, lw * 1.2f)
                strokePaint.color = withAlpha(col, min(1f, go * 0.9f))
                canvas.drawLine(x0, crisp(hy), x1, crisp(hy), strokePaint)

                val pts = if (vp == 2) {
                    arrayOf(floatArrayOf(ox + aw * 0.08f, hy), floatArrayOf(ox + aw * 0.92f, hy))
                } else {
                    arrayOf(floatArrayOf(ox + aw * 0.5f, hy))
                }
                strokePaint.strokeWidth = max(0.6f, lw * 0.85f)
                strokePaint.color = withAlpha(col, go * 0.55f)
                for (pt in pts) {
                    val vx = pt[0]
                    val vy = pt[1]
                    for (i in 0 until rays) {
                        val a = i * (2.0 * PI / rays)
                        canvas.drawLine(
                            vx,
                            vy,
                            vx + (cos(a) * maxR).toFloat(),
                            vy + (sin(a) * maxR).toFloat(),
                            strokePaint
                        )
                    }
                }
                fillPaint.color = withAlpha(acc, 0.9f)
                val vpR = 3.5f * max(1f, density * 0.65f)
                for (pt in pts) {
                    canvas.drawCircle(pt[0], pt[1], vpR, fillPaint)
                }
            }

            AdvancedGridConfig.MODE_SWISS -> {
                val nv = cfg.swissV.coerceIn(2, 16)
                var step = max(16f, cfg.swissBase.toFloat())
                while (step * z < 12f) step *= 2f
                val sp = step * z
                val cy = oy + ah * 0.5f
                xsBuf.clear()
                ysBuf.clear()
                ysBuf.add(cy)
                for (i in 1 until nv) xsBuf.add(ox + i * aw / nv)
                var k = 1
                while (true) {
                    val d = k * sp
                    if (cy - d < y0 - 1f && cy + d > y1 + 1f) break
                    ysBuf.add(cy - d)
                    ysBuf.add(cy + d)
                    k++
                }
                renderXY(xsBuf, ysBuf, go * 0.65f, lw)
            }
        }

        // Common overlays
        strokePaint.pathEffect = null

        if (cfg.diagonals) {
            strokePaint.strokeWidth = max(0.8f, lw)
            strokePaint.color = withAlpha(col, go * 0.45f)
            canvas.drawLine(ox, oy, ox + aw, oy + ah, strokePaint)
            canvas.drawLine(ox + aw, oy, ox, oy + ah, strokePaint)
        }

        if (cfg.safeMargin) {
            val sx = aw * 0.05f
            val sy = ah * 0.05f
            strokePaint.pathEffect = safeMarginDash
            strokePaint.strokeWidth = max(1f, lw)
            strokePaint.color = withAlpha(acc, min(0.85f, go * 0.7f))
            canvas.drawRect(
                crisp(ox + sx),
                crisp(oy + sy),
                crisp(ox + aw - sx),
                crisp(oy + ah - sy),
                strokePaint
            )
            strokePaint.pathEffect = null
        }

        if (cfg.centerLines) {
            val cx = crisp(ox + aw * 0.5f)
            val cy = crisp(oy + ah * 0.5f)
            val inX = cx >= x0 && cx <= x1
            val inY = cy >= y0 && cy <= y1
            strokePaint.strokeWidth = max(1.15f, lw * 1.2f)
            strokePaint.color = withAlpha(ccol, min(0.9f, go * 0.85f))
            if (inX) canvas.drawLine(cx, y0, cx, y1, strokePaint)
            if (inY) canvas.drawLine(x0, cy, x1, cy, strokePaint)
            if (inX && inY) {
                strokePaint.strokeWidth = max(1.2f, lw * 1.3f)
                strokePaint.color = withAlpha(ccol, min(1f, go * 0.95f))
                canvas.drawCircle(cx, cy, 3.5f * max(1f, density * 0.65f), strokePaint)
            }
        }

        if (cfg.border) {
            val bx0 = crisp(ox)
            val by0 = crisp(oy)
            val bx1 = crisp(ox + aw)
            val by1 = crisp(oy + ah)
            strokePaint.strokeWidth = max(1.1f, lw * 1.25f)
            strokePaint.color = withAlpha(col, min(1f, go))
            canvas.drawLine(max(x0, bx0), by0, min(x1, bx1), by0, strokePaint)
            canvas.drawLine(max(x0, bx0), by1, min(x1, bx1), by1, strokePaint)
            canvas.drawLine(bx0, max(y0, by0), bx0, min(y1, by1), strokePaint)
            canvas.drawLine(bx1, max(y0, by0), bx1, min(y1, by1), strokePaint)
        }

        if (gridState.showGuides) {
            customGuidePaint.color = guideLineColor
            customGuidePaint.alpha = (go * 190f).roundToInt().coerceIn(45, 220)
            for (i in gridState.vGuides.indices) {
                val gx = crisp(ox + gridState.vGuides[i] * aw)
                if (gx >= x0 && gx <= x1) canvas.drawLine(gx, y0, gx, y1, customGuidePaint)
            }
            for (i in gridState.hGuides.indices) {
                val gy = crisp(oy + gridState.hGuides[i] * ah)
                if (gy >= y0 && gy <= y1) canvas.drawLine(x0, gy, x1, gy, customGuidePaint)
            }
        }

        canvas.restore()

        if (cfg.rulers) {
            drawRulers(canvas, vw, vh, density, z, ox, oy)
        }

        drawActiveSnapLines(canvas, x0, y0, x1, y1, ox, oy, z, density)
    }

    private fun drawActiveSnapLines(
        canvas: Canvas,
        x0: Float,
        y0: Float,
        x1: Float,
        y1: Float,
        ox: Float,
        oy: Float,
        z: Float,
        density: Float
    ) {
        val gx = snapGuideX
        val gy = snapGuideY
        if (gx == null && gy == null) return
        activeSnapPaint.color = guideLineColor
        activeSnapPaint.strokeWidth = 1.4f * density
        activeSnapPaint.pathEffect = safeMarginDash
        if (gx != null) {
            val sx = crisp(ox + gx * z)
            canvas.drawLine(sx, y0, sx, y1, activeSnapPaint)
        }
        if (gy != null) {
            val sy = crisp(oy + gy * z)
            canvas.drawLine(x0, sy, x1, sy, activeSnapPaint)
        }
        activeSnapPaint.pathEffect = null
    }

    private fun drawRulers(
        canvas: Canvas,
        vw: Float,
        vh: Float,
        density: Float,
        z: Float,
        ox: Float,
        oy: Float
    ) {
        val rs = 18f * density
        val bg = if (isDarkTheme) Color.argb(224, 24, 24, 28) else Color.argb(230, 255, 255, 255)
        val cornerBg = if (isDarkTheme) Color.rgb(30, 30, 34) else Color.rgb(242, 242, 245)
        val bd = if (isDarkTheme) Color.argb(36, 255, 255, 255) else Color.argb(36, 0, 0, 0)
        val fg = if (isDarkTheme) Color.argb(209, 230, 230, 238) else Color.argb(191, 30, 30, 40)

        rulerBgPaint.color = bg
        canvas.drawRect(0f, 0f, vw, rs, rulerBgPaint)
        canvas.drawRect(0f, rs, rs, vh, rulerBgPaint)

        rulerBorderPaint.color = bd
        rulerBorderPaint.strokeWidth = max(1f, density * 0.6f)
        canvas.drawLine(0f, crisp(rs), vw, crisp(rs), rulerBorderPaint)
        canvas.drawLine(crisp(rs), 0f, crisp(rs), vh, rulerBorderPaint)

        val (major, minor) = AdvancedGridMath.computeRulerSpacing(z, 72f * density * 0.65f)
        rulerTextPaint.color = fg
        rulerTextPaint.textSize = 8.5f * density
        rulerBorderPaint.color = fg
        rulerBorderPaint.strokeWidth = max(0.8f, density * 0.55f)

        // Horizontal ruler ticks & labels
        val i0 = floor((rs - ox) / (minor * z)).toInt()
        val i1 = ceil((vw - ox) / (minor * z)).toInt()
        val majTick = 9f * density
        val minTick = 4f * density
        for (i in i0..i1) {
            val u = i * minor
            val tx = crisp(ox + u * z)
            if (tx < rs) continue
            val isMaj = abs(u / major - round(u / major)) < 1e-4f
            canvas.drawLine(tx, if (isMaj) rs - majTick else rs - minTick, tx, rs, rulerBorderPaint)
            if (isMaj) {
                canvas.drawText(u.roundToInt().toString(), tx + 2f * density, 9f * density, rulerTextPaint)
            }
        }

        // Vertical ruler ticks & labels
        val j0 = floor((rs - oy) / (minor * z)).toInt()
        val j1 = ceil((vh - oy) / (minor * z)).toInt()
        for (j in j0..j1) {
            val v = j * minor
            val ty = crisp(oy + v * z)
            if (ty < rs) continue
            val isMaj = abs(v / major - round(v / major)) < 1e-4f
            canvas.drawLine(if (isMaj) rs - majTick else rs - minTick, ty, rs, ty, rulerBorderPaint)
            if (isMaj) {
                canvas.save()
                canvas.translate(9f * density, ty + 2f * density)
                canvas.rotate(-90f)
                canvas.drawText(v.roundToInt().toString(), 0f, 0f, rulerTextPaint)
                canvas.restore()
            }
        }

        // Corner cap
        rulerBgPaint.color = cornerBg
        canvas.drawRect(0f, 0f, rs, rs, rulerBgPaint)
    }
}
