package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.viewToProject

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.model.ArrowHeadStyle
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal var shapePlaceAtViewportFocus: Boolean = false

internal fun ToolPanelHost.buildPickShapeToolUi(body: LinearLayout, sel: CanvasLayer?, proj: ProjectState): Boolean {
    // Always start with Focus unhighlighted when opening the Shapes tool
    shapePlaceAtViewportFocus = false

    fun resolveSpawnCenter(ab: com.tzerone.tzphotoedit.model.ArtboardState): Pair<Float, Float> {
        if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
            return canvasStage.viewToProject(
                canvasStage.width * 0.5f,
                canvasStage.height * 0.5f
            )
        }
        return (ab.x + ab.width / 2f) to (ab.y + ab.height / 2f)
    }

    val initialShape = sel as? ShapeLayer ?: run {
        val ab = proj.activeArtboard()
        val side = (min(ab.width, ab.height) * 0.36f).coerceIn(160f, 440f)
        val (spawnX, spawnY) = resolveSpawnCenter(ab)
        val remembered = AppSettingsStore.getRememberedShapeStyle(context)
        ShapeLayer(
            id = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = "Square",
            x = spawnX,
            y = spawnY,
            width = side,
            height = side,
            shapeLabel = BoundedShapeLabel.RECT,
            fillType = remembered.fillType,
            colorEnabled = remembered.fillType != FillType.NONE,
            color = remembered.fillColor,
            gradient = remembered.fillGradient,
            stroke = remembered.toStrokeConfig(joinStyle = 2, capStyle = 0)
        ).also { addLayer(it) }
    }
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            val orig = snapshotBeforeEdit?.layers?.firstOrNull { it.id == initialShape.id } as? ShapeLayer
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                val base = orig ?: initialShape
                updateSelectedLayerLive(
                    cur.copy(
                        shapeLabel = base.shapeLabel,
                        name = base.name,
                        width = base.width,
                        height = base.height,
                        cornerRadius = if (orig != null) orig.cornerRadius else 0,
                        cornerRadii = orig?.cornerRadii,
                        colorEnabled = if (orig != null) orig.colorEnabled else false,
                        fillType = orig?.fillType ?: FillType.COLOR,
                        color = orig?.color ?: Color.WHITE,
                        gradient = orig?.gradient ?: GradientFill(),
                        fillOpacity = orig?.fillOpacity ?: 100,
                        stroke = orig?.stroke ?: com.tzerone.tzphotoedit.model.StrokeConfig(enabled = false),
                        customVectorPath = orig?.customVectorPath ?: cur.customVectorPath
                    )
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        lateinit var radiusSlider: SliderControl
        lateinit var previewIconView: View

        // 1. Centered Shape Selector Preview Card + Viewport Focus Toggle
        val selectorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        val selectorCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(54))
            background = GradientDrawable().apply {
                setColor(if (d) ThemeManager.cardElevatedBg(true) else Color.parseColor("#2B3445"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (d) ThemeManager.borderColor(true) else Color.parseColor("#3E4A5E"))
            }
            isClickable = true
            isFocusable = true
        }

        val btnFocus = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(54)).apply {
                marginStart = dp(10)
            }
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val focusIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply {
                bottomMargin = dp(2)
                gravity = Gravity.CENTER_HORIZONTAL
            }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(R.drawable.ic_focus_target)
        }
        val focusLabel = TextView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            }
            text = "Focus"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            isSingleLine = true
            includeFontPadding = false
        }
        btnFocus.addView(focusIcon)
        btnFocus.addView(focusLabel)

        fun refreshFocusBtn() {
            val active = shapePlaceAtViewportFocus
            val bgCol = when {
                d && active -> Color.parseColor("#3A3A40")
                d -> Color.parseColor("#262628")
                active -> Color.parseColor("#DCECE9")
                else -> ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active && d -> Color.parseColor("#8A8A94")
                active -> Color.parseColor("#5FA399")
                d -> Color.parseColor("#37363B")
                else -> ThemeManager.borderColor(false)
            }
            val fgCol = if (d) Color.WHITE else ThemeManager.textPrimary(false)
            btnFocus.background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), strokeCol)
            }
            focusIcon.setColorFilter(fgCol)
            focusLabel.setTextColor(fgCol)
        }
        refreshFocusBtn()
        btnFocus.setOnClickListener {
            shapePlaceAtViewportFocus = !shapePlaceAtViewportFocus
            refreshFocusBtn()
            if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
                val vw = canvasStage.width.toFloat()
                val vh = canvasStage.height.toFloat()
                val (vx, vy) = canvasStage.viewToProject(vw * 0.5f, vh * 0.5f)
                val (p0x, p0y) = canvasStage.viewToProject(0f, 0f)
                val (p1x, p1y) = canvasStage.viewToProject(vw, vh)
                val visibleSpan = min(kotlin.math.abs(p1x - p0x), kotlin.math.abs(p1y - p0y))
                (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                    val maxDim = max(cur.width, cur.height).coerceAtLeast(1f)
                    val targetSpan = (visibleSpan * 0.42f).coerceAtLeast(24f)
                    if (maxDim > targetSpan) {
                        val scale = targetSpan / maxDim
                        updateSelectedLayerLive(
                            cur.copy(
                                x = vx,
                                y = vy,
                                width = (cur.width * scale).coerceAtLeast(12f),
                                height = (cur.height * scale).coerceAtLeast(12f)
                            )
                        )
                    } else {
                        updateSelectedLayerLive(cur.copy(x = vx, y = vy))
                    }
                }
            }
        }

        previewIconView = object : View(context) {
            private val customPreviewPath = Path()
            private val customPreviewPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                val cur = getSelectedLayer() as? ShapeLayer ?: initialShape
                val cvp = cur.customVectorPath
                if (cur.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
                    val pad = min(width, height) * 0.16f
                    val availW = (width - pad * 2f).coerceAtLeast(4f)
                    val availH = (height - pad * 2f).coerceAtLeast(4f)
                    val ratio = (cur.width / cur.height.coerceAtLeast(1f)).coerceIn(0.2f, 5f)
                    val drawW = min(availW, availH * ratio)
                    val drawH = (drawW / ratio).coerceAtMost(availH)
                    ShapePathBuilder.buildCustomPathInto(customPreviewPath, cvp.commands, cvp.fillEvenOdd, drawW, drawH)
                    canvas.save()
                    canvas.translate(width * 0.5f, height * 0.5f)
                    customPreviewPaint.style = if (cur.colorEnabled) Paint.Style.FILL else Paint.Style.STROKE
                    customPreviewPaint.strokeWidth = 2.5f
                    canvas.drawPath(customPreviewPath, customPreviewPaint)
                    canvas.restore()
                    return
                }
                val activeChoiceId = AdvanceDialogs.resolveActiveChoiceId(
                    cur.shapeLabel,
                    cur.width,
                    cur.height,
                    cur.cornerRadius
                )
                AdvanceDialogs.drawVectorShapeIcon(
                    canvas = canvas,
                    availW = width.toFloat(),
                    availH = height.toFloat(),
                    choiceId = activeChoiceId,
                    shapeLabel = cur.shapeLabel,
                    width = cur.width,
                    height = cur.height,
                    cornerRadiusPct = cur.cornerRadius,
                    fillColor = Color.WHITE
                )
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                setMargins(dp(4), dp(4), dp(4), dp(4))
            }
        }

        val chevronDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), LinearLayout.LayoutParams.MATCH_PARENT)
            setBackgroundColor(Color.argb(65, 255, 255, 255))
        }
        val chevronView = object : View(context) {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                color = Color.WHITE
            }
            private val tri = Path()
            override fun onDraw(canvas: Canvas) {
                val cx = width * 0.5f
                val cy = height * 0.5f
                val r = dp(4).toFloat()
                tri.reset()
                tri.moveTo(cx - r, cy - r * 0.45f)
                tri.lineTo(cx + r, cy - r * 0.45f)
                tri.lineTo(cx, cy + r * 0.65f)
                tri.close()
                canvas.drawPath(tri, p)
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), LinearLayout.LayoutParams.MATCH_PARENT)
        }

        selectorCard.addView(previewIconView)
        selectorCard.addView(chevronDivider)
        selectorCard.addView(chevronView)
        selectorCard.setOnClickListener {
            val cur = getSelectedLayer() as? ShapeLayer ?: return@setOnClickListener
            AdvanceDialogs.showShapePickerDialog(
                context = context,
                currentLabel = cur.shapeLabel,
                currentWidth = cur.width,
                currentHeight = cur.height,
                currentCornerRadius = cur.cornerRadius
            ) { choice ->
                val latest = getSelectedLayer() as? ShapeLayer ?: return@showShapePickerDialog
                val baseSpan = max(latest.width, latest.height).coerceIn(24f, min(proj.width, proj.height).toFloat().coerceAtLeast(160f))
                val isSwitchingToLine = choice.id == "line" || choice.shapeLabel == BoundedShapeLabel.LINE
                val wasLine = latest.shapeLabel == BoundedShapeLabel.LINE
                val lineStrokeWidth = if (latest.stroke.enabled && latest.stroke.width > 0f) latest.stroke.width else 4f
                val lineStrokeColor = when {
                    latest.stroke.enabled && Color.alpha(latest.stroke.color) > 0 -> latest.stroke.color
                    Color.alpha(latest.color) > 0 -> latest.color
                    else -> Color.BLACK
                }
                val newW: Float
                val newH: Float
                when {
                    isSwitchingToLine -> {
                        newW = max(baseSpan, 280f)
                        newH = lineStrokeWidth.coerceAtLeast(4f)
                    }
                    choice.isSquareVariant -> {
                        val side = if (kotlin.math.abs(latest.width - latest.height) <= max(4f, baseSpan * 0.04f)) latest.width else baseSpan
                        newW = side
                        newH = side
                    }
                    else -> {
                        newW = baseSpan.coerceAtLeast(0.5f)
                        newH = (newW * choice.heightRatioToWidth).coerceAtLeast(0.5f)
                    }
                }
                val nextRadius = choice.defaultCornerRadius
                val (targetX, targetY) = if (shapePlaceAtViewportFocus && canvasStage.width > 0 && canvasStage.height > 0) {
                    canvasStage.viewToProject(canvasStage.width * 0.5f, canvasStage.height * 0.5f)
                } else {
                    latest.x to latest.y
                }
                val updatedLayer = when {
                    isSwitchingToLine -> latest.copy(
                        shapeLabel = BoundedShapeLabel.LINE,
                        name = choice.label,
                        x = targetX,
                        y = targetY,
                        width = newW,
                        height = newH,
                        cornerRadius = 0,
                        cornerRadii = null,
                        colorEnabled = false,
                        fillOpacity = 0,
                        stroke = com.tzerone.tzphotoedit.model.StrokeConfig(
                            enabled = true,
                            color = lineStrokeColor,
                            width = lineStrokeWidth,
                            fillType = FillType.COLOR
                        )
                    )
                    wasLine -> latest.copy(
                        shapeLabel = choice.shapeLabel,
                        name = choice.label,
                        x = targetX,
                        y = targetY,
                        width = newW,
                        height = newH,
                        cornerRadius = nextRadius,
                        cornerRadii = null,
                        colorEnabled = true,
                        color = if (Color.alpha(latest.color) > 0) latest.color else lineStrokeColor,
                        fillOpacity = 100,
                        stroke = com.tzerone.tzphotoedit.model.StrokeConfig(enabled = false)
                    )
                    else -> latest.copy(
                        shapeLabel = choice.shapeLabel,
                        name = choice.label,
                        x = targetX,
                        y = targetY,
                        width = newW,
                        height = newH,
                        cornerRadius = nextRadius,
                        cornerRadii = null
                    )
                }
                updateSelectedLayerLive(updatedLayer)
                radiusSlider.setValue(nextRadius)
                previewIconView.invalidate()
            }
        }
        selectorRow.addView(selectorCard)
        selectorRow.addView(btnFocus)
        left.addView(selectorRow)

        // 2. Radius slider (0..100%)
        radiusSlider = addTzPhotoEditSlider(
            left,
            "radius",
            0,
            100,
            initialShape.cornerRadius.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(cornerRadius = v, cornerRadii = null))
                previewIconView.invalidate()
            }
        }

        // 3. Fill Section: opacity + fill color / gradient
        left.addView(TextView(context).apply {
            text = "Fill"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            setPadding(dp(2), dp(6), dp(2), dp(2))
        })

        addTzPhotoEditSlider(
            left,
            "opacity",
            0,
            100,
            initialShape.fillOpacity.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(fillOpacity = v))
            }
        }

        left.addView(TextView(context).apply {
            text = "fill color :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(4))
        })

        // Clean two-button selector: [No Color] | [Color] (use the dedicated Color/Gradient tool for hues & gradients)
        val fillModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val btnNoColor = TextView(context).apply {
            text = "No Color"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
        }
        val btnColorFill = TextView(context).apply {
            text = "Color"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        fun styleFillModeButtons() {
            val isNone = ((getSelectedLayer() as? ShapeLayer)?.effectiveFillType() ?: initialShape.effectiveFillType()) == FillType.NONE
            btnNoColor.setTextColor(ThemeManager.pillTextColor(d, isNone))
            btnNoColor.background = ThemeManager.pillDrawable(context, d, active = isNone, radiusDp = 10)
            btnColorFill.setTextColor(ThemeManager.pillTextColor(d, !isNone))
            btnColorFill.background = ThemeManager.pillDrawable(context, d, active = !isNone, radiusDp = 10)
        }
        btnNoColor.setOnClickListener {
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(
                    cur.copy(
                        colorEnabled = false,
                        fillType = FillType.NONE,
                        color = Color.TRANSPARENT,
                        textureUri = null
                    )
                )
            }
            styleFillModeButtons()
        }
        btnColorFill.setOnClickListener {
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                val restoreColor = if (cur.color == Color.TRANSPARENT) Color.WHITE else cur.color
                updateSelectedLayerLive(
                    cur.copy(
                        colorEnabled = true,
                        fillType = FillType.COLOR,
                        color = restoreColor,
                        fillOpacity = if (cur.fillOpacity <= 0) 100 else cur.fillOpacity,
                        textureUri = null
                    )
                )
            }
            styleFillModeButtons()
        }
        fillModeRow.addView(btnNoColor)
        fillModeRow.addView(btnColorFill)
        styleFillModeButtons()
        left.addView(fillModeRow)

        // 4. Stroke Section: stroke width + opacity + stroke color/gradient + 3 join buttons + blur radius
        left.addView(TextView(context).apply {
            text = "Stroke"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            setPadding(dp(2), dp(8), dp(2), dp(2))
        })

        val initStrokeW = if (initialShape.stroke.enabled) initialShape.stroke.width.roundToInt().coerceIn(0, 150) else 0
        addTzPhotoEditSlider(
            left,
            "stroke width",
            0,
            150,
            initStrokeW,
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(
                    cur.copy(stroke = cur.stroke.copy(enabled = v > 0, width = v.toFloat()))
                )
            }
        }

        addTzPhotoEditSlider(
            left,
            "opacity",
            0,
            100,
            initialShape.stroke.opacity.coerceIn(0, 100),
            { "$it%" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(opacity = v)))
            }
        }

        left.addView(TextView(context).apply {
            text = "stroke color :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(2), dp(2), dp(2))
        })

        // Clean two-button selector: [No Color] | [Color] (use the dedicated Stroke tool for hues & gradients)
        val strokeModeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val btnNoStrokeColor = TextView(context).apply {
            text = "No Color"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
        }
        val btnStrokeColor = TextView(context).apply {
            text = "Color"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            minimumHeight = dp(40)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
        }
        fun styleStrokeModeButtons() {
            val st = (getSelectedLayer() as? ShapeLayer)?.stroke ?: initialShape.stroke
            val isNone = !st.enabled || st.width <= 0f || st.fillType == FillType.NONE
            btnNoStrokeColor.setTextColor(ThemeManager.pillTextColor(d, isNone))
            btnNoStrokeColor.background = ThemeManager.pillDrawable(context, d, active = isNone, radiusDp = 10)
            btnStrokeColor.setTextColor(ThemeManager.pillTextColor(d, !isNone))
            btnStrokeColor.background = ThemeManager.pillDrawable(context, d, active = !isNone, radiusDp = 10)
        }
        btnNoStrokeColor.setOnClickListener {
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(
                    cur.copy(
                        stroke = cur.stroke.copy(
                            enabled = false,
                            fillType = FillType.NONE
                        )
                    )
                )
            }
            styleStrokeModeButtons()
        }
        btnStrokeColor.setOnClickListener {
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                val w = if (cur.stroke.width > 0f) cur.stroke.width else AppDefaults.DEFAULT_STROKE_WIDTH_PX
                val restoreColor = if (cur.stroke.color == Color.TRANSPARENT) Color.BLACK else cur.stroke.color
                updateSelectedLayerLive(
                    cur.copy(
                        stroke = cur.stroke.copy(
                            enabled = true,
                            width = w,
                            fillType = FillType.COLOR,
                            color = restoreColor
                        )
                    )
                )
            }
            styleStrokeModeButtons()
        }
        strokeModeRow.addView(btnNoStrokeColor)
        strokeModeRow.addView(btnStrokeColor)
        styleStrokeModeButtons()
        left.addView(strokeModeRow)

        // Stroke Join Style Buttons (Round / Bevel / Miter) — full-width symmetrical match with No Color / Color
        left.addView(TextView(context).apply {
            text = "stroke join :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(6), dp(2), dp(2))
        })
        val joinRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val joinLabels = listOf("Round", "Bevel", "Miter")
        val joinButtons = mutableListOf<LinearLayout>()
        fun syncJoinButtons() {
            val curJoin = ((getSelectedLayer() as? ShapeLayer)?.stroke?.joinStyle ?: 0).coerceIn(0, 2)
            for (idx in joinButtons.indices) {
                val active = idx == curJoin
                val box = joinButtons[idx]
                box.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 10)
                val fg = ThemeManager.pillTextColor(d, active)
                box.getChildAt(0)?.apply {
                    tag = fg
                    invalidate()
                }
                (box.getChildAt(1) as? TextView)?.setTextColor(fg)
            }
        }
        for (joinIdx in 0..2) {
            val iconView = object : View(context) {
                private val strokeP = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = resources.displayMetrics.density * 2.4f
                }
                private val cornerPath = Path()
                override fun onDraw(canvas: Canvas) {
                    super.onDraw(canvas)
                    strokeP.color = (tag as? Int) ?: ThemeManager.textPrimary(d)
                    val l = width * 0.16f
                    val r = width * 0.84f
                    val t = height * 0.22f
                    val b = height * 0.84f
                    when (joinIdx) {
                        0 -> {
                            strokeP.strokeCap = Paint.Cap.ROUND
                            strokeP.strokeJoin = Paint.Join.ROUND
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t + height * 0.24f)
                            cornerPath.quadTo(l, t, l + width * 0.24f, t)
                            cornerPath.lineTo(r - width * 0.24f, t)
                            cornerPath.quadTo(r, t, r, t + height * 0.24f)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                        1 -> {
                            strokeP.strokeCap = Paint.Cap.BUTT
                            strokeP.strokeJoin = Paint.Join.BEVEL
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t + height * 0.26f)
                            cornerPath.lineTo(l + width * 0.26f, t)
                            cornerPath.lineTo(r - width * 0.26f, t)
                            cornerPath.lineTo(r, t + height * 0.26f)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                        else -> {
                            strokeP.strokeCap = Paint.Cap.SQUARE
                            strokeP.strokeJoin = Paint.Join.MITER
                            cornerPath.reset()
                            cornerPath.moveTo(l, b)
                            cornerPath.lineTo(l, t)
                            cornerPath.lineTo(r, t)
                            cornerPath.lineTo(r, b)
                            canvas.drawPath(cornerPath, strokeP)
                        }
                    }
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(6) }
            }
            val btn = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                minimumHeight = dp(40)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (joinIdx < 2) marginEnd = dp(6)
                }
                addView(iconView)
                addView(TextView(context).apply {
                    text = joinLabels[joinIdx]
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    includeFontPadding = false
                })
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(joinStyle = joinIdx)))
                        syncJoinButtons()
                    }
                }
            }
            joinButtons.add(btn)
            joinRow.addView(btn)
        }
        syncJoinButtons()
        left.addView(joinRow)

        // Stroke Cap Style Buttons (Butt / Round / Square)
        left.addView(TextView(context).apply {
            text = "stroke cap :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(4), dp(2), dp(2))
        })
        val capRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val capLabels = listOf("Butt", "Round", "Square")
        val capButtons = mutableListOf<TextView>()
        fun syncCapButtons() {
            val curCap = ((getSelectedLayer() as? ShapeLayer)?.stroke?.resolvedCapStyle() ?: 1).coerceIn(0, 2)
            for (idx in capButtons.indices) {
                val active = idx == curCap
                val tv = capButtons[idx]
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 10)
                tv.setTextColor(ThemeManager.pillTextColor(d, active))
            }
        }
        for (capIdx in capLabels.indices) {
            val btn = TextView(context).apply {
                text = capLabels[capIdx]
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER
                minimumHeight = dp(40)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (capIdx < capLabels.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(capStyle = capIdx)))
                        syncCapButtons()
                    }
                }
            }
            capButtons.add(btn)
            capRow.addView(btn)
        }
        syncCapButtons()
        left.addView(capRow)

        addTzPhotoEditSlider(
            left,
            "miter limit",
            1,
            20,
            initialShape.stroke.miterLimit.roundToInt().coerceIn(1, 20),
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(miterLimit = v.toFloat())))
            }
        }

        // Dash Pattern presets
        left.addView(TextView(context).apply {
            text = "dash pattern :"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            setPadding(dp(2), dp(4), dp(2), dp(2))
        })
        val dashRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val dashPresets = listOf(
            "Solid" to emptyList(),
            "Dash" to listOf(18f, 10f),
            "Dot" to listOf(4f, 10f),
            "Dash-Dot" to listOf(18f, 8f, 4f, 8f)
        )
        val dashButtons = mutableListOf<TextView>()
        fun syncDashButtons() {
            val curDash = (getSelectedLayer() as? ShapeLayer)?.stroke?.dashPattern.orEmpty()
            val curIdx = when {
                curDash.isEmpty() -> 0
                curDash.size >= 4 -> 3
                curDash.firstOrNull()?.let { it <= 6f } == true -> 2
                else -> 1
            }
            for (idx in dashButtons.indices) {
                val active = idx == curIdx
                val tv = dashButtons[idx]
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 10)
                tv.setTextColor(ThemeManager.pillTextColor(d, active))
            }
        }
        for ((dashIdx, pair) in dashPresets.withIndex()) {
            val (label, pat) = pair
            val btn = TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER
                minimumHeight = dp(40)
                setPadding(dp(4), 0, dp(4), 0)
                layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                    if (dashIdx < dashPresets.lastIndex) marginEnd = dp(5)
                }
                setOnClickListener {
                    (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                        val sw = cur.stroke.width.coerceAtLeast(2f)
                        val scaled = if (pat.isEmpty()) emptyList() else pat.map { (it / 6f) * sw }
                        updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(enabled = cur.stroke.width > 0f, dashPattern = scaled)))
                        syncDashButtons()
                    }
                }
            }
            dashButtons.add(btn)
            dashRow.addView(btn)
        }
        syncDashButtons()
        left.addView(dashRow)

        // Blur Radius slider (0..60)
        addTzPhotoEditSlider(
            left,
            "blur radius",
            0,
            60,
            initialShape.stroke.blurRadius.roundToInt().coerceIn(0, 60),
            { "$it" }
        ) { v ->
            (getSelectedLayer() as? ShapeLayer)?.let { cur ->
                updateSelectedLayerLive(cur.copy(stroke = cur.stroke.copy(blurRadius = v.toFloat())))
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildArrowEditToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val al = sel as? ArrowLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            (getSelectedLayer() as? ArrowLayer)?.let { cur ->
                val strokeW = if (cur.stroke.enabled) cur.stroke.width else 0f
                val h = ShapePathBuilder.computeArrowBoundsHeight(
                    18f, 48f, ArrowHeadStyle.NONE, ArrowHeadStyle.TRIANGLE, strokeW
                )
                updateSelectedLayerLive(
                    cur.copy(
                        startStyle = ArrowHeadStyle.NONE,
                        endStyle = ArrowHeadStyle.TRIANGLE,
                        headSize = 48f,
                        stemWidth = 18f,
                        height = h
                    )
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        fun addSelectableArrowStyleRow(
            labelPrefix: String,
            getCurStyle: (ArrowLayer) -> ArrowHeadStyle,
            onSelect: (ArrowLayer, ArrowHeadStyle) -> ArrowLayer
        ) {
            val hs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
            bindScrollMemory("pills_arrow_${labelPrefix.lowercase()}", hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(3), 0, dp(3))
            }
            val pills = mutableListOf<Pair<ArrowHeadStyle, TextView>>()
            fun syncPills() {
                val curStyle = (getSelectedLayer() as? ArrowLayer)?.let(getCurStyle)
                for ((st, tv) in pills) {
                    val active = (st == curStyle)
                    tv.setTextColor(ThemeManager.pillTextColor(isDark(), active))
                    tv.background = cardPillDrawable(active)
                }
            }
            for (style in ArrowHeadStyle.entries) {
                val tv = TextView(context).apply {
                    text = "$labelPrefix: ${style.name}"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(dp(4), dp(2), dp(4), dp(2)) }
                    setOnClickListener {
                        (getSelectedLayer() as? ArrowLayer)?.let { cur ->
                            updateSelectedLayerLive(onSelect(cur, style))
                            syncPills()
                        }
                    }
                }
                pills.add(style to tv)
                row.addView(tv)
            }
            syncPills()
            hs.addView(row)
            left.addView(hs)
        }

        fun applyArrowGeometryUpdate(updated: ArrowLayer) {
            val strokeW = if (updated.stroke.enabled) updated.stroke.width else 0f
            val fittedH = ShapePathBuilder.computeArrowBoundsHeight(
                updated.stemWidth,
                updated.headSize,
                updated.startStyle,
                updated.endStyle,
                strokeW
            )
            updateSelectedLayerLive(updated.copy(height = fittedH))
        }

        addSelectableArrowStyleRow("End", { it.endStyle }) { cur, st ->
            val next = cur.copy(endStyle = st)
            val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
            next.copy(
                height = ShapePathBuilder.computeArrowBoundsHeight(
                    next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                )
            )
        }
        addSelectableArrowStyleRow("Start", { it.startStyle }) { cur, st ->
            val next = cur.copy(startStyle = st)
            val strokeW = if (next.stroke.enabled) next.stroke.width else 0f
            next.copy(
                height = ShapePathBuilder.computeArrowBoundsHeight(
                    next.stemWidth, next.headSize, next.startStyle, next.endStyle, strokeW
                )
            )
        }
        addTzPhotoEditSlider(left, "stem width", 4, 150, al.stemWidth.toInt().coerceIn(4, 150), { "${it}px" }) { v ->
            (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(stemWidth = v.toFloat())) }
        }
        addTzPhotoEditSlider(left, "head size", 12, 250, al.headSize.toInt().coerceIn(12, 250), { "${it}px" }) { v ->
            (getSelectedLayer() as? ArrowLayer)?.let { applyArrowGeometryUpdate(it.copy(headSize = v.toFloat())) }
        }
    }
    return true
}
