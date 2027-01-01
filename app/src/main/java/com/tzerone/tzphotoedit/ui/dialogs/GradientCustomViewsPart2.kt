package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal class GradientThumbView(
    ctx: Context,
    private val dir: GradientDirection,
    private val sx: Float,
    private val sy: Float,
    private val ex: Float,
    private val ey: Float
) : View(ctx) {
    private var stops: List<GradientStop> = GradientFill().stops
    private var isSelected = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val rect = RectF()
    private var cachedShader: Shader? = null
    private var cachedW = -1
    private var cachedH = -1

    fun updateStops(newStops: List<GradientStop>, selected: Boolean) {
        stops = newStops.sortedBy { it.offset }
        isSelected = selected
        cachedShader = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val pad = 2f * resources.displayMetrics.density
        rect.set(pad, pad, width - pad, height - pad)
        val w = rect.width().coerceAtLeast(1f)
        val h = rect.height().coerceAtLeast(1f)
        if (cachedShader == null || cachedW != width || cachedH != height) {
            val safeStops = when {
                stops.isEmpty() -> listOf(GradientStop(0f, Color.TRANSPARENT), GradientStop(1f, Color.TRANSPARENT))
                stops.size == 1 -> listOf(stops[0].copy(offset = 0f), stops[0].copy(offset = 1f))
                else -> stops.sortedBy { it.offset }
            }
            val cols = safeStops.map { it.color }.toIntArray()
            val pos = safeStops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
            val x0 = rect.left + sx * w
            val y0 = rect.top + sy * h
            val x1 = rect.left + ex * w
            val y1 = rect.top + ey * h
            cachedShader = if (dir == GradientDirection.RADIAL) {
                val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
                RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
            } else {
                LinearGradient(x0, y0, x1, y1, cols, pos, Shader.TileMode.CLAMP)
            }
            cachedW = width
            cachedH = height
        }
        paint.shader = cachedShader
        val cr = 4f * resources.displayMetrics.density
        canvas.drawRoundRect(rect, cr, cr, paint)
        borderPaint.strokeWidth = (if (isSelected) 2.5f else 1f) * resources.displayMetrics.density
        borderPaint.color = if (isSelected) Color.parseColor("#1E88E5") else Color.parseColor("#CBD5E1")
        canvas.drawRoundRect(rect, cr, cr, borderPaint)
    }
}

internal class GradientPreviewBox(ctx: Context) : View(ctx) {
    private var dir: GradientDirection = GradientDirection.LINEAR_H
    private var stops: List<GradientStop> = GradientFill().stops
    private var sx = 0f
    private var sy = 0.5f
    private var ex = 1f
    private var ey = 0.5f
    private var draggingHandle = 0

    var onHandlesChanged: ((Float, Float, Float, Float) -> Unit)? = null

    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val lineShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(120, 0, 0, 0)
        strokeWidth = 2.6f * ctx.resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 1.6f * ctx.resources.displayMetrics.density
        style = Paint.Style.STROKE
    }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(235, 255, 255, 255) }
    private val handleRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#475569")
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * ctx.resources.displayMetrics.density
    }
    private val arrowPath = Path()
    private val boxRect = RectF()
    private var cachedShader: Shader? = null
    private var cachedW = -1
    private var cachedH = -1

    fun updateState(
        newDir: GradientDirection,
        newStops: List<GradientStop>,
        nsx: Float,
        nsy: Float,
        nex: Float,
        ney: Float
    ) {
        dir = newDir
        stops = newStops.sortedBy { it.offset }
        sx = nsx.coerceIn(0f, 1f)
        sy = nsy.coerceIn(0f, 1f)
        ex = nex.coerceIn(0f, 1f)
        ey = ney.coerceIn(0f, 1f)
        cachedShader = null
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        boxRect.set(0f, 0f, w, h)
        canvas.drawRect(boxRect, checkerPaint)

        val x0 = sx * w
        val y0 = sy * h
        val x1 = ex * w
        val y1 = ey * h

        if (cachedShader == null || cachedW != width || cachedH != height) {
            val safeStops = when {
                stops.isEmpty() -> listOf(GradientStop(0f, Color.TRANSPARENT), GradientStop(1f, Color.TRANSPARENT))
                stops.size == 1 -> listOf(stops[0].copy(offset = 0f), stops[0].copy(offset = 1f))
                else -> stops.sortedBy { it.offset }
            }
            val cols = safeStops.map { it.color }.toIntArray()
            val pos = safeStops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
            cachedShader = if (dir == GradientDirection.RADIAL) {
                val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
                RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
            } else {
                val fx1 = if (kotlin.math.abs(x1 - x0) < 0.5f && kotlin.math.abs(y1 - y0) < 0.5f) x0 + 1f else x1
                LinearGradient(x0, y0, fx1, y1, cols, pos, Shader.TileMode.CLAMP)
            }
            cachedW = width
            cachedH = height
        }
        gradPaint.shader = cachedShader
        canvas.drawRect(boxRect, gradPaint)

        canvas.drawLine(x0, y0, x1, y1, lineShadowPaint)
        canvas.drawLine(x0, y0, x1, y1, linePaint)
        val dist = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat()
        if (dist > 36f) {
            val angleDeg = Math.toDegrees(atan2((y1 - y0).toDouble(), (x1 - x0).toDouble())).toFloat()
            val chev = 5f * resources.displayMetrics.density
            for (t in floatArrayOf(0.28f, 0.5f, 0.72f)) {
                val ax = x0 + (x1 - x0) * t
                val ay = y0 + (y1 - y0) * t
                canvas.save()
                canvas.translate(ax, ay)
                canvas.rotate(angleDeg)
                arrowPath.reset()
                arrowPath.moveTo(-chev, -chev)
                arrowPath.lineTo(chev * 0.6f, 0f)
                arrowPath.lineTo(-chev, chev)
                canvas.drawPath(arrowPath, lineShadowPaint)
                canvas.drawPath(arrowPath, linePaint)
                canvas.restore()
            }
        }

        fun drawHandle(hx: Float, hy: Float, active: Boolean) {
            val r = (if (active) 17f else 11.5f) * resources.displayMetrics.density
            canvas.drawCircle(hx, hy, r, handleFill)
            canvas.drawCircle(hx, hy, r, handleRing)
            val innerR = 4.5f * resources.displayMetrics.density
            canvas.drawCircle(hx, hy, innerR, handleRing)
        }
        drawHandle(x0, y0, draggingHandle == 1)
        drawHandle(x1, y1, draggingHandle == 2)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val x0 = sx * w
                val y0 = sy * h
                val x1 = ex * w
                val y1 = ey * h
                val d0 = hypot((event.x - x0).toDouble(), (event.y - y0).toDouble())
                val d1 = hypot((event.x - x1).toDouble(), (event.y - y1).toDouble())
                val hitR = 38f * resources.displayMetrics.density
                draggingHandle = when {
                    d0 <= d1 && d0 <= hitR -> 1
                    d1 <= hitR -> 2
                    d0 <= d1 -> 1
                    else -> 2
                }
                updateDraggedHandle(event.x, event.y, w, h)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingHandle != 0) {
                    updateDraggedHandle(event.x, event.y, w, h)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingHandle = 0
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return true
    }

    private fun updateDraggedHandle(x: Float, y: Float, w: Float, h: Float) {
        val nx = (x / w).coerceIn(0f, 1f)
        val ny = (y / h).coerceIn(0f, 1f)
        if (draggingHandle == 1) {
            sx = nx
            sy = ny
        } else if (draggingHandle == 2) {
            ex = nx
            ey = ny
        }
        onHandlesChanged?.invoke(sx, sy, ex, ey)
        invalidate()
    }
}

internal class GradientStopsBar(ctx: Context) : View(ctx) {
    private var stops: List<GradientStop> = GradientFill().stops
    private var selectedIdx = 0
    private var draggingIdx = -1

    var onSelectStop: ((Int) -> Unit)? = null
    var onMoveStop: ((Int, Float) -> Unit)? = null

    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#CBD5E1")
    }
    private val markerFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markerBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val barRect = RectF()
    private val markerPath = Path()
    private var cachedShader: Shader? = null
    private var cachedLeft = Float.NaN
    private var cachedRight = Float.NaN

    fun updateState(newStops: List<GradientStop>, selIdx: Int) {
        stops = newStops.toList()
        selectedIdx = selIdx.coerceIn(0, (stops.size - 1).coerceAtLeast(0))
        cachedShader = null
        invalidate()
    }

    private fun trackBounds(): Pair<Float, Float> {
        val pad = 12f * resources.displayMetrics.density
        return pad to (width - pad).coerceAtLeast(pad + 1f)
    }

    override fun onDraw(canvas: Canvas) {
        val (left, right) = trackBounds()
        val top = 2f * resources.displayMetrics.density
        val barBottom = 26f * resources.displayMetrics.density
        barRect.set(left, top, right, barBottom)

        canvas.drawRect(barRect, checkerPaint)
        if (stops.size >= 2) {
            if (cachedShader == null || cachedLeft != left || cachedRight != right) {
                val sorted = stops.sortedBy { it.offset }
                val cols = sorted.map { it.color }.toIntArray()
                val pos = sorted.map { it.offset.coerceIn(0f, 1f) }.toFloatArray()
                cachedShader = LinearGradient(left, 0f, right, 0f, cols, pos, Shader.TileMode.CLAMP)
                cachedLeft = left
                cachedRight = right
            }
            gradPaint.shader = cachedShader
            canvas.drawRect(barRect, gradPaint)
        }
        canvas.drawRect(barRect, barBorder)

        val mw = 7.5f * resources.displayMetrics.density
        val tipY = barBottom + 1f * resources.displayMetrics.density
        val midY = tipY + 6f * resources.displayMetrics.density
        val botY = height - 2f * resources.displayMetrics.density

        for (pass in 0..1) {
            for (i in stops.indices) {
                val isSel = i == selectedIdx
                if ((pass == 0 && isSel) || (pass == 1 && !isSel)) continue
                val st = stops[i]
                val mx = left + st.offset.coerceIn(0f, 1f) * (right - left)
                markerPath.reset()
                markerPath.moveTo(mx, tipY)
                markerPath.lineTo(mx + mw, midY)
                markerPath.lineTo(mx + mw, botY)
                markerPath.lineTo(mx - mw, botY)
                markerPath.lineTo(mx - mw, midY)
                markerPath.close()

                markerFill.color = st.color
                canvas.drawPath(markerPath, markerFill)
                markerBorder.strokeWidth = (if (isSel) 2.2f else 1.2f) * resources.displayMetrics.density
                markerBorder.color = if (isSel) Color.parseColor("#F97316") else Color.parseColor("#64748B")
                canvas.drawPath(markerPath, markerBorder)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val (left, right) = trackBounds()
        val span = (right - left).coerceAtLeast(1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                var bestIdx = -1
                var bestDist = Float.MAX_VALUE
                for (i in stops.indices) {
                    val mx = left + stops[i].offset * span
                    val d = kotlin.math.abs(event.x - mx)
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = i
                    }
                }
                val hitTol = 26f * resources.displayMetrics.density
                if (bestIdx >= 0 && bestDist <= hitTol) {
                    draggingIdx = bestIdx
                    selectedIdx = bestIdx
                    onSelectStop?.invoke(bestIdx)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (draggingIdx in stops.indices) {
                    val newOff = ((event.x - left) / span).coerceIn(0f, 1f)
                    val oldIdx = draggingIdx
                    onMoveStop?.invoke(oldIdx, newOff)
                    draggingIdx = selectedIdx
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                draggingIdx = -1
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }
}
