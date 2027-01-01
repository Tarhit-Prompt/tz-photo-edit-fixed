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

internal fun makeCheckerShader(ctx: Context): BitmapShader {
    val cell = (6 * ctx.resources.displayMetrics.density).roundToInt().coerceAtLeast(6)
    val bmp = Bitmap.createBitmap(cell * 2, cell * 2, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint()
    p.color = Color.WHITE
    c.drawRect(0f, 0f, cell * 2f, cell * 2f, p)
    p.color = Color.parseColor("#CBD5E1")
    c.drawRect(cell.toFloat(), 0f, cell * 2f, cell.toFloat(), p)
    c.drawRect(0f, cell.toFloat(), cell.toFloat(), cell * 2f, p)
    return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
}

internal class ColorWheelView(ctx: Context, private val maxWheelPx: Int) : View(ctx) {
    private var hue = 0f
    private var sat = 1f
    var onChange: ((Float, Float) -> Unit)? = null

    private var wheelBmp: Bitmap? = null
    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#CBD5E1")
    }
    private val selDarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#1E293B")
    }
    private val selWhitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * ctx.resources.displayMetrics.density
        color = Color.WHITE
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val wMode = MeasureSpec.getMode(widthMeasureSpec)
        val hMode = MeasureSpec.getMode(heightMeasureSpec)
        val availW = if (wMode == MeasureSpec.UNSPECIFIED) maxWheelPx else MeasureSpec.getSize(widthMeasureSpec)
        val availH = if (hMode == MeasureSpec.UNSPECIFIED) maxWheelPx else MeasureSpec.getSize(heightMeasureSpec)
        val side = min(min(availW, availH), maxWheelPx).coerceAtLeast(1)
        setMeasuredDimension(side, side)
    }

    fun setHueSat(h: Float, s: Float) {
        hue = ((h % 360f) + 360f) % 360f
        sat = s.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        wheelBmp?.recycle()
        wheelBmp = null
        if (w <= 0 || h <= 0) return
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f - 4f * resources.displayMetrics.density
        if (r > 4f) {
            val hueColors = intArrayOf(
                Color.RED, Color.YELLOW, Color.GREEN, Color.CYAN,
                Color.BLUE, Color.MAGENTA, Color.RED
            )
            val sweep = SweepGradient(cx, cy, hueColors, null)
            val radial = RadialGradient(cx, cy, r, Color.WHITE, 0x00FFFFFF, Shader.TileMode.CLAMP)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            c.save()
            c.rotate(180f, cx, cy)
            p.shader = sweep
            c.drawCircle(cx, cy, r, p)
            c.restore()
            p.shader = radial
            c.drawCircle(cx, cy, r, p)
            c.drawCircle(cx, cy, r, outerRingPaint)
        }
        wheelBmp = bmp
    }

    override fun onDetachedFromWindow() {
        wheelBmp?.recycle()
        wheelBmp = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        wheelBmp?.let { canvas.drawBitmap(it, 0f, 0f, bmpPaint) }
        val cx = width / 2f
        val cy = height / 2f
        val r = (min(width, height) / 2f - 4f * resources.displayMetrics.density).coerceAtLeast(1f)
        val rad = Math.toRadians((hue + 180f).toDouble())
        val sx = cx + (cos(rad) * sat * r).toFloat()
        val sy = cy + (sin(rad) * sat * r).toFloat()
        val ringR = 5.5f * resources.displayMetrics.density
        canvas.drawCircle(sx, sy, ringR, selDarkPaint)
        canvas.drawCircle(sx, sy, ringR - resources.displayMetrics.density, selWhitePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val cx = width / 2f
                val cy = height / 2f
                val r = (min(width, height) / 2f - 4f * resources.displayMetrics.density).coerceAtLeast(1f)
                val dx = event.x - cx
                val dy = event.y - cy
                val dist = hypot(dx.toDouble(), dy.toDouble()).toFloat()
                val newSat = (dist / r).coerceIn(0f, 1f)
                val rawDeg = Math.toDegrees(atan2(-dy.toDouble(), -dx.toDouble())).toFloat()
                val newHue = ((rawDeg % 360f) + 360f) % 360f
                hue = newHue
                sat = newSat
                onChange?.invoke(hue, sat)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal class GradientRangeBar(
    ctx: Context,
    useChecker: Boolean,
    private val colorsProvider: () -> Pair<Int, Int>
) : View(ctx) {
    private var progress = 1f
    var onValueChange: ((Float) -> Unit)? = null

    private val checkerPaint = if (useChecker) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    } else null
    private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#94A3B8")
    }
    private val thumbFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val thumbStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * ctx.resources.displayMetrics.density
        color = Color.parseColor("#475569")
    }
    private val trackRect = RectF()
    private var cachedLeft = Float.NaN
    private var cachedRight = Float.NaN
    private var cachedC0 = 0
    private var cachedC1 = 0
    private var cachedShader: LinearGradient? = null

    fun setProgress(p: Float) {
        progress = p.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val pad = height * 0.48f
        val left = pad
        val right = (width - pad).coerceAtLeast(left + 1f)
        val top = 2f * resources.displayMetrics.density
        val bottom = height - top
        trackRect.set(left, top, right, bottom)

        if (checkerPaint != null) {
            canvas.drawRect(trackRect, checkerPaint)
        }
        val (c0, c1) = colorsProvider()
        if (cachedShader == null || cachedLeft != left || cachedRight != right || cachedC0 != c0 || cachedC1 != c1) {
            cachedLeft = left
            cachedRight = right
            cachedC0 = c0
            cachedC1 = c1
            cachedShader = LinearGradient(left, 0f, right, 0f, c0, c1, Shader.TileMode.CLAMP)
        }
        gradPaint.shader = cachedShader
        canvas.drawRect(trackRect, gradPaint)
        canvas.drawRect(trackRect, borderPaint)

        val tx = left + progress * (right - left)
        val ty = height / 2f
        val tr = (height / 2f - 1.5f * resources.displayMetrics.density).coerceAtLeast(6f)
        canvas.drawCircle(tx, ty, tr, thumbFill)
        canvas.drawCircle(tx, ty, tr, thumbStroke)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = height * 0.48f
        val left = pad
        val right = (width - pad).coerceAtLeast(left + 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val frac = ((event.x - left) / (right - left)).coerceIn(0f, 1f)
                progress = frac
                onValueChange?.invoke(frac)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}

internal class EyedropperCanvasView(ctx: Context) : View(ctx) {
    private var targetBmp: Bitmap? = null
    private var crossNormX = 0.5f
    private var crossNormY = 0.5f
    private var lastSampledColor = Color.WHITE
    private var isSamplingDrag = false
    private var isPanningDrag = false

    var handToolEnabled: Boolean = false
    var pickingEnabled: Boolean = false

    private var zoom = 1f
    private var panX = 0f
    private var panY = 0f
    private var baseScale = 1f
    private var baseLeft = 0f
    private var baseTop = 0f

    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var prevFocusX = 0f
    private var prevFocusY = 0f
    private var isMultiTouchGesture = false

    var onColorSampled: ((Int) -> Unit)? = null
    var onSampleCommitted: ((Int) -> Unit)? = null
    var onZoomStateChanged: ((Float) -> Unit)? = null
    var onLoupeOverlayInvalidated: (() -> Unit)? = null

    private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val checkerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(ctx) }
    private val dstRect = RectF()
    private val loupeDrawer = PixelLoupeDrawer(ctx.resources.displayMetrics.density)
    private val scrollTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(160, 148, 163, 184)
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private val scaleDetector = ScaleGestureDetector(
        ctx,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                prevFocusX = detector.focusX
                prevFocusY = detector.focusY
                lastPanX = detector.focusX
                lastPanY = detector.focusY
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val prevZoom = zoom
                zoom = (zoom * detector.scaleFactor).coerceIn(1f, 8f)
                val factor = zoom / prevZoom
                val prevFx = prevFocusX - width / 2f
                val prevFy = prevFocusY - height / 2f
                val currFx = detector.focusX - width / 2f
                val currFy = detector.focusY - height / 2f
                panX = (panX - prevFx) * factor + currFx
                panY = (panY - prevFy) * factor + currFy
                prevFocusX = detector.focusX
                prevFocusY = detector.focusY
                lastPanX = detector.focusX
                lastPanY = detector.focusY
                clampPan(snapAtBaseZoom = !handToolEnabled)
                onZoomStateChanged?.invoke(zoom)
                invalidate()
                return true
            }
        }
    )

    private val gestureDetector = GestureDetector(
        ctx,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                resetZoom()
                return true
            }
        }
    )

    fun setTargetBitmap(bmp: Bitmap) {
        targetBmp = bmp
        crossNormX = 0.5f
        crossNormY = 0.5f
        isSamplingDrag = false
        isPanningDrag = false
        zoom = 1f
        panX = 0f
        panY = 0f
        recomputeBaseMetrics()
        onZoomStateChanged?.invoke(zoom)
        if (pickingEnabled) {
            sampleAtCrosshair()
        }
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }

    fun clearTargetBitmap() {
        targetBmp = null
        isSamplingDrag = false
        isPanningDrag = false
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }

    fun cycleZoom() {
        val target = when {
            zoom < 1.95f -> 2f
            zoom < 3.95f -> 4f
            else -> 1f
        }
        if (target <= 1.01f) resetZoom() else zoomTo(target)
    }

    fun zoomTo(targetZoom: Float) {
        val bmp = targetBmp ?: return
        zoom = targetZoom.coerceIn(1f, 8f)
        if (zoom <= 1.01f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        } else if (width > 0 && height > 0) {
            val drawW = bmp.width * baseScale * zoom
            val drawH = bmp.height * baseScale * zoom
            panX = -(crossNormX - 0.5f) * drawW
            panY = -(crossNormY - 0.5f) * drawH
            clampPan()
        }
        onZoomStateChanged?.invoke(zoom)
        invalidate()
    }

    fun resetZoom() {
        zoom = 1f
        panX = 0f
        panY = 0f
        onZoomStateChanged?.invoke(zoom)
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeBaseMetrics()
        clampPan()
    }

    private fun recomputeBaseMetrics() {
        val bmp = targetBmp ?: return
        if (width <= 0 || height <= 0) return
        baseScale = min(width.toFloat() / bmp.width.coerceAtLeast(1), height.toFloat() / bmp.height.coerceAtLeast(1))
        val drawW = bmp.width * baseScale
        val drawH = bmp.height * baseScale
        baseLeft = (width - drawW) / 2f
        baseTop = (height - drawH) / 2f
    }

    private fun clampPan(snapAtBaseZoom: Boolean = false) {
        val bmp = targetBmp ?: return
        if (zoom <= 1f && (snapAtBaseZoom || (!handToolEnabled && panX == 0f && panY == 0f))) {
            panX = 0f
            panY = 0f
            return
        }
        val scaledW = bmp.width * baseScale * zoom
        val scaledH = bmp.height * baseScale * zoom
        val margin = 40f * resources.displayMetrics.density
        val extraX = if (handToolEnabled || zoom <= 1.01f) width * 0.45f else 0f
        val extraY = if (handToolEnabled || zoom <= 1.01f) height * 0.45f else 0f
        val maxPanX = max(extraX, (scaledW - width) / 2f + margin)
        val maxPanY = max(extraY, (scaledH - height) / 2f + margin)
        panX = panX.coerceIn(-maxPanX, maxPanX)
        panY = panY.coerceIn(-maxPanY, maxPanY)
    }

    private fun currentDrawRect(): RectF {
        val bmp = targetBmp ?: return RectF()
        val drawW = bmp.width * baseScale * zoom
        val drawH = bmp.height * baseScale * zoom
        val cx = width / 2f + panX
        val cy = height / 2f + panY
        dstRect.set(cx - drawW / 2f, cy - drawH / 2f, cx + drawW / 2f, cy + drawH / 2f)
        return dstRect
    }

    private fun sampleAtCrosshair() {
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val px = (crossNormX * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
        val py = (crossNormY * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
        lastSampledColor = bmp.getPixel(px, py)
        onColorSampled?.invoke(lastSampledColor)
    }

    fun drawExternalLoupeOverlay(canvas: Canvas, rootContainer: View) {
        if (!isSamplingDrag) return
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val rect = currentDrawRect()
        var ox = 0f
        var oy = 0f
        var cur: View? = this
        while (cur != null && cur !== rootContainer) {
            ox += cur.left
            oy += cur.top
            cur = cur.parent as? View
        }
        val touchRootX = ox + rect.left + crossNormX * rect.width()
        val touchRootY = oy + rect.top + crossNormY * rect.height()
        val px = (crossNormX * (bmp.width - 1)).roundToInt().coerceIn(0, bmp.width - 1)
        val py = (crossNormY * (bmp.height - 1)).roundToInt().coerceIn(0, bmp.height - 1)
        loupeDrawer.drawLoupeWithCrosshair(
            canvas = canvas,
            viewWidth = rootContainer.width.toFloat(),
            viewHeight = rootContainer.height.toFloat(),
            bitmap = bmp,
            sampleBmpX = px,
            sampleBmpY = py,
            touchX = touchRootX,
            touchY = touchRootY,
            sampledColor = lastSampledColor,
            showLoupe = true,
            flipThresholdTopPx = 52f * resources.displayMetrics.density
        )
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = targetBmp ?: return
        if (bmp.isRecycled) return
        val rect = currentDrawRect()
        canvas.drawRect(rect, checkerPaint)
        bmpPaint.isFilterBitmap = rect.width() <= bmp.width * 1.35f
        canvas.drawBitmap(bmp, null, rect, bmpPaint)

        if (!isSamplingDrag) {
            val cx = rect.left + crossNormX * rect.width()
            val cy = rect.top + crossNormY * rect.height()
            val crossColor = if (pickingEnabled) {
                lastSampledColor
            } else {
                Color.argb(110, Color.red(lastSampledColor), Color.green(lastSampledColor), Color.blue(lastSampledColor))
            }
            loupeDrawer.drawCrosshairOnly(canvas, cx, cy, crossColor)
        }

        if (zoom > 1.02f) {
            val barThick = 3.5f * resources.displayMetrics.density
            val margin = 4f * resources.displayMetrics.density
            if (rect.height() > height) {
                val thumbH = max(dp(24).toFloat(), height * (height / rect.height()))
                val fracY = ((-rect.top) / (rect.height() - height)).coerceIn(0f, 1f)
                val topY = fracY * (height - thumbH)
                canvas.drawRoundRect(
                    width - barThick - margin, topY,
                    width - margin, topY + thumbH,
                    barThick, barThick, scrollTrackPaint
                )
            }
            if (rect.width() > width) {
                val thumbW = max(dp(24).toFloat(), width * (width / rect.width()))
                val fracX = ((-rect.left) / (rect.width() - width)).coerceIn(0f, 1f)
                val leftX = fracX * (width - thumbW)
                canvas.drawRoundRect(
                    leftX, height - barThick - margin,
                    leftX + thumbW, height - margin,
                    barThick, barThick, scrollTrackPaint
                )
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN && event.pointerCount >= 2) {
            isMultiTouchGesture = true
            isPanningDrag = false
            isSamplingDrag = false
            lastPanX = (event.getX(0) + event.getX(1)) / 2f
            lastPanY = (event.getY(0) + event.getY(1)) / 2f
            prevFocusX = lastPanX
            prevFocusY = lastPanY
            invalidate()
            onLoupeOverlayInvalidated?.invoke()
        } else if (event.actionMasked == MotionEvent.ACTION_POINTER_UP && event.pointerCount == 2) {
            val remIdx = if (event.actionIndex == 0) 1 else 0
            activePointerId = event.getPointerId(remIdx)
            lastPanX = event.getX(remIdx)
            lastPanY = event.getY(remIdx)
        }
        gestureDetector.onTouchEvent(event)
        scaleDetector.onTouchEvent(event)
        if (scaleDetector.isInProgress) {
            isMultiTouchGesture = true
            isPanningDrag = false
            if (isSamplingDrag) {
                isSamplingDrag = false
                invalidate()
                onLoupeOverlayInvalidated?.invoke()
            }
            return true
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                isMultiTouchGesture = false
                lastPanX = event.x
                lastPanY = event.y
                if (handToolEnabled || !pickingEnabled) {
                    isPanningDrag = true
                    isSamplingDrag = false
                } else {
                    isPanningDrag = false
                    isSamplingDrag = true
                    updateCrosshairAt(event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount >= 2 || isMultiTouchGesture) {
                    if (event.pointerCount >= 2) {
                        val mx = (event.getX(0) + event.getX(1)) / 2f
                        val my = (event.getY(0) + event.getY(1)) / 2f
                        panX += mx - lastPanX
                        panY += my - lastPanY
                        lastPanX = mx
                        lastPanY = my
                        clampPan()
                        invalidate()
                    } else if (handToolEnabled || !pickingEnabled) {
                        val pIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                        val cx = event.getX(pIdx)
                        val cy = event.getY(pIdx)
                        panX += cx - lastPanX
                        panY += cy - lastPanY
                        lastPanX = cx
                        lastPanY = cy
                        clampPan()
                        invalidate()
                    }
                } else if (handToolEnabled || !pickingEnabled) {
                    isPanningDrag = true
                    isSamplingDrag = false
                    val pIdx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                    val cx = event.getX(pIdx)
                    val cy = event.getY(pIdx)
                    panX += cx - lastPanX
                    panY += cy - lastPanY
                    lastPanX = cx
                    lastPanY = cy
                    clampPan()
                    invalidate()
                } else {
                    isSamplingDrag = true
                    updateCrosshairAt(event.x, event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val shouldCommit = event.actionMasked == MotionEvent.ACTION_UP &&
                    isSamplingDrag && pickingEnabled && !handToolEnabled && !isMultiTouchGesture
                if (shouldCommit) {
                    updateCrosshairAt(event.x, event.y)
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                isMultiTouchGesture = false
                isPanningDrag = false
                isSamplingDrag = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                onLoupeOverlayInvalidated?.invoke()
                if (shouldCommit) {
                    onSampleCommitted?.invoke(lastSampledColor)
                }
                return true
            }
        }
        return true
    }

    private fun updateCrosshairAt(x: Float, y: Float) {
        val rect = currentDrawRect()
        if (rect.width() <= 1f || rect.height() <= 1f) return
        crossNormX = ((x - rect.left) / rect.width()).coerceIn(0f, 1f)
        crossNormY = ((y - rect.top) / rect.height()).coerceIn(0f, 1f)
        sampleAtCrosshair()
        invalidate()
        onLoupeOverlayInvalidated?.invoke()
    }
}
