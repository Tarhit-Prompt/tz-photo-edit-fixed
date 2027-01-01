package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.getShapeBuilderColor
import com.tzerone.tzphotoedit.view.getShapeBuilderCutMode
import com.tzerone.tzphotoedit.view.getShapeBuilderMode
import com.tzerone.tzphotoedit.view.getShapeBuilderSession
import com.tzerone.tzphotoedit.view.getShapeBuilderStrokeColor
import com.tzerone.tzphotoedit.view.getShapeBuilderStrokeWidth
import com.tzerone.tzphotoedit.view.initShapeBuilder
import com.tzerone.tzphotoedit.view.isShapeBuilderFillEnabled
import com.tzerone.tzphotoedit.view.isShapeBuilderStrokeEnabled
import com.tzerone.tzphotoedit.view.setShapeBuilderColor
import com.tzerone.tzphotoedit.view.setShapeBuilderCutMode
import com.tzerone.tzphotoedit.view.setShapeBuilderFillNone
import com.tzerone.tzphotoedit.view.setShapeBuilderMode
import com.tzerone.tzphotoedit.view.setShapeBuilderStrokeColor
import com.tzerone.tzphotoedit.view.setShapeBuilderStrokeNone
import com.tzerone.tzphotoedit.view.setShapeBuilderStrokeWidth

import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ShapeBuilderCutMode
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.RecognizedShaperKind
import com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine
import com.tzerone.tzphotoedit.engine.ShaperEngine
import com.tzerone.tzphotoedit.engine.PathfinderEngine
import com.tzerone.tzphotoedit.engine.PathfinderOp
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.max
import kotlin.math.roundToInt


internal fun ToolPanelHost.buildShapeBuilderToolUi(body: LinearLayout, sel: CanvasLayer?, proj: ProjectState): Boolean {
    val sbTargets = getTargetLayers().filter { VectorBooleanEngine.isBooleanSupported(it) }
    if (sbTargets.size < 2) {
        Toast.makeText(context, "Select 2 or more shapes to use Shape Builder", Toast.LENGTH_SHORT).show()
        cancelCurrentTool()
        return true
    }
    val targets = resolveVectorTargets(proj, sel, getSelectedLayerIds())
    if (canvasStage.getShapeBuilderSession() == null) {
        if (targets.isEmpty() || !canvasStage.initShapeBuilder(targets)) {
            Toast.makeText(
                context,
                "Select a closed shape or overlapping vector layers first",
                Toast.LENGTH_SHORT
            ).show()
            cancelCurrentTool()
            return true
        }
    }
    canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPE_BUILDER

    buildPopupShell(
        body = body,
        centerVertically = true,
        showActionCol = true,
        onReset = null
    ) { left ->
        val d = isDark()
        val tvHint = TextView(context).apply {
            text = "Tap or drag across regions to merge"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(0), dp(2), dp(6))
        }
        left.addView(tvHint)

        val controlsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(2), 0, dp(2))
        }

        // Inline sub-options containers (no extra AlertDialog popups!)
        var activeInlinePanel = "none" // "none" | "cut" | "fill" | "stroke"

        val cutOptionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val fillOptionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }

        val strokeOptionsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val strokePillsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        fun makeNoneSlashDrawable(sizePx: Int, isStrokeRing: Boolean): android.graphics.drawable.Drawable {
            return object : android.graphics.drawable.Drawable() {
                private val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                private val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#EF4444")
                    strokeWidth = 2.2f * context.resources.displayMetrics.density
                    strokeCap = android.graphics.Paint.Cap.ROUND
                }
                override fun draw(c: android.graphics.Canvas) {
                    val b = bounds
                    val cx = b.exactCenterX()
                    val cy = b.exactCenterY()
                    val r = (minOf(b.width(), b.height()) * 0.5f) - 1.5f * context.resources.displayMetrics.density
                    bgPaint.style = android.graphics.Paint.Style.FILL
                    bgPaint.color = Color.WHITE
                    c.drawCircle(cx, cy, r, bgPaint)
                    bgPaint.style = android.graphics.Paint.Style.STROKE
                    bgPaint.strokeWidth = (if (isStrokeRing) 3.0f else 1.5f) * context.resources.displayMetrics.density
                    bgPaint.color = if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
                    c.drawCircle(cx, cy, r, bgPaint)
                    val off = r * 0.68f
                    c.drawLine(cx - off, cy + off, cx + off, cy - off, linePaint)
                }
                override fun setAlpha(alpha: Int) {}
                override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
                override fun getIntrinsicWidth(): Int = sizePx
                override fun getIntrinsicHeight(): Int = sizePx
            }
        }

        fun makeModeCard(
            iconRes: Int,
            label: String,
            active: Boolean,
            onClick: () -> Unit
        ): LinearLayout {
            return createProBoxyCard(
                iconRes = iconRes,
                label = label,
                active = active,
                widthDp = 64,
                heightDp = 60,
                onClick = onClick
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                    setMargins(dp(3), dp(2), dp(3), dp(2))
                }
            }
        }

        fun makeSubPill(label: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    setMargins(dp(4), dp(0), dp(4), dp(0))
                }
                setOnClickListener { onClick() }
            }
        }

        fun styleSubPill(pill: TextView, active: Boolean) {
            val accent = ThemeManager.accentPrimary(d)
            pill.setTextColor(if (active) Color.WHITE else ThemeManager.textPrimary(d))
            pill.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (active) accent else ThemeManager.cardElevatedBg(d))
                setStroke(dp(1), if (active) accent else ThemeManager.borderColor(d))
            }
        }

        lateinit var mergeBtn: LinearLayout
        lateinit var subBtn: LinearLayout
        lateinit var cutBtn: LinearLayout
        lateinit var colorSwatchView: View
        lateinit var colorBtn: LinearLayout
        lateinit var strokeSwatchView: View
        lateinit var strokeBtn: LinearLayout
        lateinit var cutStraightPill: TextView
        lateinit var cutRandomPill: TextView
        lateinit var fillNonePill: TextView
        lateinit var fillColorPill: TextView
        lateinit var strokeNonePill: TextView
        lateinit var strokeColorPill: TextView

        fun syncSbUi() {
            val mode = canvasStage.getShapeBuilderMode()
            val cutMode = canvasStage.getShapeBuilderCutMode()
            val fillOn = canvasStage.isShapeBuilderFillEnabled()
            val stOn = canvasStage.isShapeBuilderStrokeEnabled()

            styleProBoxyCard(mergeBtn, activeInlinePanel == "none" && mode == ShapeBuilderMode.MERGE)
            styleProBoxyCard(subBtn, activeInlinePanel == "none" && mode == ShapeBuilderMode.SUBTRACT)
            styleProBoxyCard(cutBtn, mode == ShapeBuilderMode.CUT || activeInlinePanel == "cut")
            styleProBoxyCard(colorBtn, activeInlinePanel == "fill")
            styleProBoxyCard(strokeBtn, activeInlinePanel == "stroke")

            cutOptionsRow.visibility = if (activeInlinePanel == "cut" || (activeInlinePanel == "none" && mode == ShapeBuilderMode.CUT)) View.VISIBLE else View.GONE
            fillOptionsRow.visibility = if (activeInlinePanel == "fill") View.VISIBLE else View.GONE
            strokeOptionsCol.visibility = if (activeInlinePanel == "stroke") View.VISIBLE else View.GONE

            styleSubPill(cutStraightPill, cutMode == ShapeBuilderCutMode.STRAIGHT_90)
            styleSubPill(cutRandomPill, cutMode == ShapeBuilderCutMode.RANDOM)
            styleSubPill(fillNonePill, !fillOn)
            styleSubPill(fillColorPill, fillOn)
            styleSubPill(strokeNonePill, !stOn)
            styleSubPill(strokeColorPill, stOn)

            colorSwatchView.background = if (fillOn) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(canvasStage.getShapeBuilderColor())
                    setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                }
            } else {
                makeNoneSlashDrawable(dp(22), isStrokeRing = false)
            }

            strokeSwatchView.background = if (stOn) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(4), canvasStage.getShapeBuilderStrokeColor())
                }
            } else {
                makeNoneSlashDrawable(dp(22), isStrokeRing = true)
            }

            tvHint.text = when (activeInlinePanel) {
                "fill" -> if (fillOn) "Fill color active — tap Color to change" else "Fill set to None"
                "stroke" -> if (stOn) "Stroke active — adjust width below" else "Stroke set to None"
                else -> when (mode) {
                    ShapeBuilderMode.MERGE -> "Tap or drag across regions to merge"
                    ShapeBuilderMode.SUBTRACT -> "Tap or drag regions to subtract"
                    ShapeBuilderMode.CUT -> if (cutMode == ShapeBuilderCutMode.STRAIGHT_90) {
                        "Drag for exact 90° horizontal/vertical cut"
                    } else {
                        "Draw freehand to cut randomly"
                    }
                }
            }
        }

        mergeBtn = makeModeCard(R.drawable.ic_merge_layers, "Merge", true) {
            activeInlinePanel = "none"
            canvasStage.setShapeBuilderMode(ShapeBuilderMode.MERGE)
            syncSbUi()
        }
        subBtn = makeModeCard(R.drawable.ic_boolean_subtract, "Subtract", false) {
            activeInlinePanel = "none"
            canvasStage.setShapeBuilderMode(ShapeBuilderMode.SUBTRACT)
            syncSbUi()
        }
        cutBtn = makeModeCard(R.drawable.ic_cut_scissors, "Cut", false) {
            activeInlinePanel = "cut"
            canvasStage.setShapeBuilderMode(ShapeBuilderMode.CUT)
            syncSbUi()
        }

        colorSwatchView = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { bottomMargin = dp(4) }
        }
        colorBtn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(8), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            addView(colorSwatchView)
            addView(TextView(context).apply {
                text = "Fill"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            })
            setOnClickListener {
                activeInlinePanel = if (activeInlinePanel == "fill") "none" else "fill"
                syncSbUi()
            }
        }
        styleProBoxyCard(colorBtn, active = false)

        strokeSwatchView = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply { bottomMargin = dp(4) }
        }
        strokeBtn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(8), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            addView(strokeSwatchView)
            addView(TextView(context).apply {
                text = "Stroke"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            })
            setOnClickListener {
                activeInlinePanel = if (activeInlinePanel == "stroke") "none" else "stroke"
                syncSbUi()
            }
        }
        styleProBoxyCard(strokeBtn, active = false)

        // Cut inline pills
        cutStraightPill = makeSubPill("Straight (90°)") {
            canvasStage.setShapeBuilderCutMode(ShapeBuilderCutMode.STRAIGHT_90)
            syncSbUi()
        }
        cutRandomPill = makeSubPill("Random") {
            canvasStage.setShapeBuilderCutMode(ShapeBuilderCutMode.RANDOM)
            syncSbUi()
        }
        cutOptionsRow.addView(cutStraightPill)
        cutOptionsRow.addView(cutRandomPill)

        // Fill inline pills (None | Color)
        fillNonePill = makeSubPill("None") {
            canvasStage.setShapeBuilderFillNone()
            syncSbUi()
        }
        fillColorPill = makeSubPill("Color") {
            Dialogs.showColorPickerDialog(
                context = context,
                initialColor = canvasStage.getShapeBuilderColor(),
                project = getProject(),
                onConfirm = { picked ->
                    canvasStage.setShapeBuilderColor(picked)
                    syncSbUi()
                }
            )
        }
        fillOptionsRow.addView(fillNonePill)
        fillOptionsRow.addView(fillColorPill)

        // Stroke inline pills (None | Color) + theme-matched +/- Stroke Width slider
        strokeNonePill = makeSubPill("None") {
            canvasStage.setShapeBuilderStrokeNone()
            syncSbUi()
        }
        strokeColorPill = makeSubPill("Color") {
            Dialogs.showColorPickerDialog(
                context = context,
                initialColor = canvasStage.getShapeBuilderStrokeColor(),
                project = getProject(),
                onConfirm = { picked ->
                    canvasStage.setShapeBuilderStrokeColor(picked)
                    syncSbUi()
                }
            )
        }
        strokePillsRow.addView(strokeNonePill)
        strokePillsRow.addView(strokeColorPill)
        strokeOptionsCol.addView(strokePillsRow)

        addTzPhotoEditSlider(
            parent = strokeOptionsCol,
            label = "Stroke Width",
            min = 1,
            max = 40,
            current = canvasStage.getShapeBuilderStrokeWidth().roundToInt().coerceIn(1, 40),
            formatValue = { "${it}px" }
        ) { v ->
            canvasStage.setShapeBuilderStrokeWidth(v.coerceIn(1, 40).toFloat())
            syncSbUi()
        }

        controlsRow.addView(mergeBtn)
        controlsRow.addView(subBtn)
        controlsRow.addView(cutBtn)
        controlsRow.addView(colorBtn)
        controlsRow.addView(strokeBtn)
        left.addView(controlsRow)
        left.addView(cutOptionsRow)
        left.addView(fillOptionsRow)
        left.addView(strokeOptionsCol)

        canvasStage.onShapeBuilderStateChanged = {
            left.post {
                if (left.isAttachedToWindow) syncSbUi()
            }
        }
        syncSbUi()
    }
    return true
}
