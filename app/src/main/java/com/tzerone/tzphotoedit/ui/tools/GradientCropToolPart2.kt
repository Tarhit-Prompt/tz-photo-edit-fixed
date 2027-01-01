package com.tzerone.tzphotoedit.ui.tools

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.GradientCropPreviewSession
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.GradCropCurve
import com.tzerone.tzphotoedit.model.GradCropDirection
import com.tzerone.tzphotoedit.model.GradCropMode
import com.tzerone.tzphotoedit.model.GradCropPreset
import com.tzerone.tzphotoedit.model.GradientCropConfig
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun showNumericAngleInputDialog(
    context: Context,
    dark: Boolean,
    currentDeg: Int,
    onApply: (Int) -> Unit
) {
    val d = dark
    val density = context.resources.displayMetrics.density
    fun dp(v: Int): Int = (v * density).roundToInt()

    val input = EditText(context).apply {
        setText(currentDeg.toString())
        inputType = InputType.TYPE_CLASS_NUMBER
        textSize = 15f
        setTextColor(ThemeManager.textPrimary(d))
        setPadding(dp(14), dp(11), dp(14), dp(11))
        background = GradientDrawable().apply {
            setColor(ThemeManager.cardElevatedBg(d))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), ThemeManager.borderColor(d))
        }
        selectAll()
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Angle (0° - 360°)",
        scrollableBody = false,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("Cancel", ThemeManager.textSecondary(d)) { dlg ->
                dlg.dismiss()
            },
            ThemeManager.PopupFooterAction("Apply", ThemeManager.accentBlue(d)) { dlg ->
                val parsed = input.text?.toString()?.trim()?.toIntOrNull()
                if (parsed != null) {
                    onApply(((parsed % 360) + 360) % 360)
                }
                dlg.dismiss()
            }
        )
    ) { body, _ ->
        val lp = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(4)
        }
        body.addView(input, lp)
    }
    scaffold.dialog.show()
}

internal class BezierCurveEditorView(context: Context) : View(context) {
    private var x1 = 0.42f
    private var y1 = 0f
    private var x2 = 0.58f
    private var y2 = 1f
    private var activePoint = 0 // 1 or 2

    var onBezierChanged: ((Float, Float, Float, Float) -> Unit)? = null

    private val dark: Boolean
        get() = ThemeManager.isDark(context)
    private val density = context.resources.displayMetrics.density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val curvePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val handleLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val curvePath = Path()

    private fun dpF(v: Float) = v * density

    fun setControlPoints(nx1: Float, ny1: Float, nx2: Float, ny2: Float) {
        x1 = nx1.coerceIn(0f, 1f)
        y1 = ny1.coerceIn(0f, 1f)
        x2 = nx2.coerceIn(0f, 1f)
        y2 = ny2.coerceIn(0f, 1f)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val d = dark
        val pad = dpF(12f)
        val l = pad
        val t = pad
        val r = (width - pad).coerceAtLeast(l + 1f)
        val b = (height - pad).coerceAtLeast(t + 1f)
        val gw = r - l
        val gh = b - t

        bgPaint.color = ThemeManager.cardElevatedBg(d)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dpF(10f), dpF(10f), bgPaint)

        gridPaint.strokeWidth = dpF(1f)
        gridPaint.color = ThemeManager.borderColor(d)
        for (i in 0..4) {
            val f = i / 4f
            canvas.drawLine(l + gw * f, t, l + gw * f, b, gridPaint)
            canvas.drawLine(l, t + gh * f, r, t + gh * f, gridPaint)
        }

        val p0x = l
        val p0y = b
        val p3x = r
        val p3y = t
        val c1x = l + x1 * gw
        val c1y = b - y1 * gh
        val c2x = l + x2 * gw
        val c2y = b - y2 * gh

        handleLinePaint.strokeWidth = dpF(1.5f)
        handleLinePaint.color = ThemeManager.textSecondary(d)
        canvas.drawLine(p0x, p0y, c1x, c1y, handleLinePaint)
        canvas.drawLine(p3x, p3y, c2x, c2y, handleLinePaint)

        val accent = ThemeManager.accentBlue(d)
        curvePaint.strokeWidth = dpF(2.5f)
        curvePaint.color = accent
        curvePath.reset()
        curvePath.moveTo(p0x, p0y)
        curvePath.cubicTo(c1x, c1y, c2x, c2y, p3x, p3y)
        canvas.drawPath(curvePath, curvePaint)

        fun drawHandle(hx: Float, hy: Float, selected: Boolean) {
            handleFillPaint.color = if (selected) accent else Color.WHITE
            canvas.drawCircle(hx, hy, dpF(6.5f), handleFillPaint)
            gridPaint.strokeWidth = dpF(1.8f)
            gridPaint.color = accent
            canvas.drawCircle(hx, hy, dpF(6.5f), gridPaint)
        }
        drawHandle(c1x, c1y, activePoint == 1)
        drawHandle(c2x, c2y, activePoint == 2)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val pad = dpF(12f)
        val gw = (width - 2f * pad).coerceAtLeast(1f)
        val gh = (height - 2f * pad).coerceAtLeast(1f)
        val nx = ((event.x - pad) / gw).coerceIn(0f, 1f)
        val ny = (1f - (event.y - pad) / gh).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                RenderCacheManager.setInteractiveDrag(true)
                val d1 = hypot((nx - x1) * gw, (ny - y1) * gh)
                val d2 = hypot((nx - x2) * gw, (ny - y2) * gh)
                activePoint = if (d1 <= d2) 1 else 2
                if (activePoint == 1) {
                    x1 = nx; y1 = ny
                } else {
                    x2 = nx; y2 = ny
                }
                invalidate()
                onBezierChanged?.invoke(x1, y1, x2, y2)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (activePoint == 1) {
                    x1 = nx; y1 = ny
                } else if (activePoint == 2) {
                    x2 = nx; y2 = ny
                }
                invalidate()
                onBezierChanged?.invoke(x1, y1, x2, y2)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                RenderCacheManager.setInteractiveDrag(false)
                activePoint = 0
                invalidate()
                performClick()
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
