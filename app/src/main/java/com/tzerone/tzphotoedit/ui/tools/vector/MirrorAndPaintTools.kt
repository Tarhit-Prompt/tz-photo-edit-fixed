package com.tzerone.tzphotoedit.ui.tools.vector

import com.tzerone.tzphotoedit.view.clearVectorHistory
import com.tzerone.tzphotoedit.view.hideBrushCenterPreview
import com.tzerone.tzphotoedit.view.pushVectorHistorySnapshot
import com.tzerone.tzphotoedit.view.showBrushCenterPreview

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ColorAndGradientDialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.SliderControl
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addEnabledSection
import com.tzerone.tzphotoedit.ui.tools.addTzPhotoEditSlider
import com.tzerone.tzphotoedit.ui.tools.addUnifiedColorSection
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark
import com.tzerone.tzphotoedit.ui.tools.tealColor
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

/**
 * Mirror Tool — clean ON/OFF toggle panel.
 * Displays the straight vertical dashed mirror line on the canvas (no text label on the line)
 * across all shape tools while ON. Painted/mirrored shapes automatically group into a single
 * "Mirror Group" LayerGroup.
 */
internal fun ToolPanelHost.populateMirrorTool(
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
) {
    val ab = proj.activeArtboard()
    val baseMirrorEnabled = canvasStage.mirrorEnabled
    val baseAxisX = canvasStage.mirrorAxisX
    val baseAxisInit = canvasStage.mirrorAxisInitialized

    if (!canvasStage.mirrorAxisInitialized) {
        canvasStage.mirrorAxisX = ab.x + ab.width * 0.5f
        canvasStage.mirrorAxisInitialized = true
    }
    canvasStage.toolMode = CanvasStageView.StageToolMode.MIRROR
    canvasStage.onMirrorStrokeFinished = null
    canvasStage.invalidate()

    buildPopupShell(
        body = body,
        centerVertically = true,
        showActionCol = true,
        onReset = {
            canvasStage.mirrorEnabled = baseMirrorEnabled
            canvasStage.mirrorAxisX = if (baseAxisInit) baseAxisX else ab.x + ab.width * 0.5f
            canvasStage.mirrorAxisInitialized = true
            canvasStage.invalidate()
            refreshActiveTool()
        }
    ) { left ->
        // Exact same centered Enabled/Disabled toggle as Color tool — no extra card, title, or custom color
        val mirrorControls = addEnabledSection(
            parent = left,
            initialEnabled = canvasStage.mirrorEnabled
        ) { enabled ->
            canvasStage.mirrorEnabled = enabled
            if (!enabled) {
                canvasStage.mirrorGroupId = null
                canvasStage.mirrorDraggingAxis = false
            }
            canvasStage.invalidate()
        }

        val abMin = ab.x.toInt()
        val abMax = (ab.x + ab.width.coerceAtLeast(10)).toInt()
        addTzPhotoEditSlider(
            parent = mirrorControls,
            label = "Axis X",
            min = 0,
            max = 100,
            current = (((canvasStage.mirrorAxisX - abMin) / (abMax - abMin).coerceAtLeast(1)) * 100f)
                .toInt().coerceIn(0, 100),
            formatValue = { "${it}%" }
        ) { pct ->
            val oldAx = canvasStage.mirrorAxisX
            val newAx = abMin + (abMax - abMin) * (pct / 100f)
            canvasStage.mirrorAxisX = newAx
            if (canvasStage.mirrorEnabled) {
                val synced = MirrorAndVectorPaintEngine.syncMirrorAxisChange(getProject(), oldAx, newAx)
                if (synced !== getProject()) {
                    updateProjectLive(synced)
                }
            }
            canvasStage.invalidate()
        }

        val selectedShape = (getTargetLayers().firstOrNull { it is ShapeLayer } ?: sel) as? ShapeLayer
        if (selectedShape != null) {
            val d = isDark()
            mirrorControls.addView(TextView(context).apply {
                text = "Mirror Selected Shape"
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                minimumHeight = dp(44)
                setTextColor(ThemeManager.pillTextColor(d, true))
                background = GradientDrawable().apply {
                    setColor(tealColor())
                    cornerRadius = dp(10).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(44)
                ).apply { topMargin = dp(8) }
                setOnClickListener {
                    val liveShape = getProject().layers.firstOrNull { it.id == selectedShape.id } as? ShapeLayer
                        ?: selectedShape
                    val axisX = if (canvasStage.mirrorAxisInitialized) canvasStage.mirrorAxisX else ab.x + ab.width * 0.5f
                    val res = MirrorAndVectorPaintEngine.mirrorShapeAcrossAxis(
                        context = context,
                        project = getProject(),
                        shape = liveShape,
                        axisX = axisX,
                        mergeCenter = false,
                        preferredGroupId = null,
                        autoGroup = true
                    )
                    if (res != null) {
                        canvasStage.mirrorGroupId = res.first.layers.firstOrNull { it.id == res.second }?.groupId
                            ?: canvasStage.mirrorGroupId
                        updateProjectLive(res.first)
                        canvasStage.invalidate()
                    }
                }
            })
        }
    }
}

/**
 * Vector Paint Tool — exact visual/layout clone of DrawTool (Image Paint).
 * Outputs real editable vector ShapeLayers (respecting brush config and Mirror auto-grouping).
 * Live canvas preview renders in exact solid original color (no faded transparency).
 */
internal fun ToolPanelHost.populateVectorPaintTool(
    body: LinearLayout,
    proj: ProjectState
) {
    buildVectorDrawToolUi(body = body, sel = null, proj = proj, isEraserMode = false)
}

/**
 * Vector Eraser Tool — exact visual/layout clone of DrawTool (Image Eraser).
 * Performs instant live erasing on vector ShapeLayers via `Path.Op.DIFFERENCE` during ACTION_MOVE
 * with NO red preview outline/fill.
 */
internal fun ToolPanelHost.populateVectorEraserTool(
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
) {
    buildVectorDrawToolUi(body = body, sel = sel, proj = proj, isEraserMode = true)
}

private fun ToolPanelHost.buildVectorDrawToolUi(
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState,
    isEraserMode: Boolean
) {
    val brush = if (isEraserMode) canvasStage.vectorEraserBrushConfig else canvasStage.vectorPaintBrushConfig
    val baseProject = proj
    brush.eraser = isEraserMode
    canvasStage.toolMode = if (isEraserMode) {
        CanvasStageView.StageToolMode.VECTOR_ERASER
    } else {
        CanvasStageView.StageToolMode.VECTOR_PAINT
    }

    if (!isEraserMode) {
        canvasStage.onVectorEraseLiveStep = null
        canvasStage.onVectorEraseStrokeFinished = null
        canvasStage.onVectorPaintStrokeFinished = { pts ->
            val ab = getProject().activeArtboard()
            val axisOrNull = if (canvasStage.mirrorEnabled) {
                if (canvasStage.mirrorAxisInitialized) canvasStage.mirrorAxisX else ab.x + ab.width * 0.5f
            } else null
            val preStrokeProject = getProject()
            val res = MirrorAndVectorPaintEngine.paintStrokeToProject(
                context = context,
                project = preStrokeProject,
                points = pts,
                brushWidth = brush.width,
                color = brush.color,
                mirrorAxisX = axisOrNull,
                mergeOverlapping = if (axisOrNull != null) canvasStage.mirrorAutoMerge else canvasStage.vectorPaintAutoUnite,
                opacity = brush.opacity,
                hardness = brush.hardness,
                flow = brush.flow,
                presetId = brush.presetId,
                preferredGroupId = canvasStage.mirrorGroupId,
                smoothing = canvasStage.vectorPaintSmoothing
            )
            MirrorAndVectorPaintEngine.clearLivePreviewCache()
            if (res != null) {
                if (axisOrNull != null) {
                    val createdLayer = res.first.layers.firstOrNull { it.id == res.second }
                    if (createdLayer?.groupId != null) {
                        canvasStage.mirrorGroupId = createdLayer.groupId
                    }
                }
                canvasStage.pushVectorHistorySnapshot(preStrokeProject)
                updateProjectLive(res.first)
                if (canvasStage.vectorPaintKeepSelected) {
                    res.second?.let { id ->
                        onSelectLayerIds(setOf(id))
                        onRestoreSelection(id)
                    }
                }
            }
        }
    } else {
        canvasStage.onVectorPaintStrokeFinished = null
        fun applyLiveErase(pts: List<android.graphics.PointF>) {
            val preEraseProject = getProject()
            val targets = if (canvasStage.vectorEraserSelectedOnly && sel != null) setOf(sel.id) else null
            val ab = preEraseProject.activeArtboard()
            val axisOrNull = if (canvasStage.mirrorEnabled) {
                if (canvasStage.mirrorAxisInitialized) canvasStage.mirrorAxisX else ab.x + ab.width * 0.5f
            } else null
            val updated = MirrorAndVectorPaintEngine.eraseShapesWithStroke(
                context = context,
                project = preEraseProject,
                points = pts,
                eraserWidth = brush.width,
                targetLayerIds = targets,
                presetId = brush.presetId,
                mirrorAxisX = axisOrNull
            )
            if (updated != null) {
                if (!canvasStage.vectorEraseStrokeSnapshotPushed) {
                    canvasStage.pushVectorHistorySnapshot(preEraseProject)
                    canvasStage.vectorEraseStrokeSnapshotPushed = true
                }
                updateProjectLive(updated)
            }
        }
        canvasStage.onVectorEraseLiveStep = { seg ->
            applyLiveErase(seg)
        }
        canvasStage.onVectorEraseStrokeFinished = {
            canvasStage.vectorEraseStrokeSnapshotPushed = false
            // Live segments were already applied during ACTION_MOVE and final ACTION_UP tail.
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = isEraserMode,
        showActionCol = true,
        onReset = {
            if (isEraserMode) {
                brush.width = 28f
                brush.hardness = 100
                brush.opacity = 100
                brush.flow = 100
                canvasStage.vectorEraserSelectedOnly = false
            } else {
                brush.width = 18f
                brush.hardness = 100
                brush.opacity = 100
                brush.flow = 100
                canvasStage.vectorPaintAutoUnite = true
                canvasStage.vectorPaintSmoothing = 75
                canvasStage.vectorPaintKeepSelected = true
            }
            canvasStage.clearVectorHistory()
            updateProjectLive(baseProject)
            canvasStage.hideBrushCenterPreview()
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val cardBgCol = ThemeManager.cardBg(d)
        val borderCol = ThemeManager.borderColor(d)
        val txtPri = ThemeManager.textPrimary(d)
        val txtSec = ThemeManager.textSecondary(d)
        val panelSecBg = ThemeManager.panelSecondaryBg(d)
        val accentPaint = ThemeManager.accentPrimary(d)
        val accentEraser = Color.parseColor("#EF4444")

        val curPreset = BrushEngine.presetOf(brush.presetId)
        val previewTint = if (isEraserMode) accentEraser else brush.color

        fun switchVectorMode(targetEraser: Boolean) {
            if (targetEraser == isEraserMode) return
            cancelHideBrushPreview()
            canvasStage.hideBrushCenterPreview()
            canvasStage.onEyedropperColor = null
            canvasStage.onEyedropperCommit = null
            if (targetEraser) {
                openTool("shape_vector_eraser", "Eraser")
            } else {
                openTool("shape_vector_paint", "Paint")
            }
            animateBodyFade()
        }

        fun makeModeButton(
            label: String,
            iconRes: Int,
            active: Boolean,
            activeColor: Int,
            marginEndDp: Int,
            onClick: () -> Unit
        ): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = label
                background = GradientDrawable().apply {
                    setColor(if (active) activeColor else Color.TRANSPARENT)
                    cornerRadius = dp(8).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (marginEndDp > 0) marginEnd = dp(marginEndDp)
                }
                setPadding(dp(8), dp(6), dp(8), dp(6))
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(17), dp(17)).apply { marginEnd = dp(6) }
                    setImageResource(iconRes)
                    setColorFilter(if (active) Color.WHITE else txtSec)
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (active) Color.WHITE else txtPri)
                    isSingleLine = true
                })
                setOnClickListener { onClick() }
            }
        }

        // Dedicated segmented switcher matching DrawTool.kt
        val modeSwitcher = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                setColor(panelSecBg)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), borderCol)
            }
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
            addView(
                makeModeButton(
                    label = "Paint",
                    iconRes = R.drawable.ic_draw,
                    active = !isEraserMode,
                    activeColor = accentPaint,
                    marginEndDp = 4
                ) { switchVectorMode(false) }
            )
            addView(
                makeModeButton(
                    label = "Eraser",
                    iconRes = R.drawable.ic_eraser,
                    active = isEraserMode,
                    activeColor = accentEraser,
                    marginEndDp = 0
                ) { switchVectorMode(true) }
            )
        }
        left.addView(modeSwitcher)

        // Action row: Brush selector, Color swatch, Eyedropper (identical to DrawTool.kt)
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }

        val presetBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "Select Brush"
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), borderCol)
            }
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                marginEnd = if (!isEraserMode) dp(6) else 0
            }
        }
        val ivPresetPreview = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(22)).apply { marginEnd = dp(6) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, previewTint, brush.hardness))
        }
        val tvPresetName = TextView(context).apply {
            text = curPreset.name
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        presetBtn.addView(ivPresetPreview)
        presetBtn.addView(tvPresetName)
        topRow.addView(presetBtn)

        lateinit var hardnessCtrl: SliderControl

        fun updatePaintVisuals() {
            val activePreset = BrushEngine.presetOf(brush.presetId)
            val pTint = if (isEraserMode) accentEraser else brush.color
            ivPresetPreview.setImageBitmap(
                BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, pTint, brush.hardness)
            )
            tvPresetName.text = activePreset.name
        }

        fun showLiveBrushPreview(label: String = "${brush.width.roundToInt()} px") {
            cancelHideBrushPreview()
            canvasStage.showBrushCenterPreview(brush.width, label)
            scheduleHideBrushPreview()
        }

        presetBtn.setOnClickListener {
            val activeTint = if (isEraserMode) accentEraser else brush.color
            AdvanceDialogs.showBrushPickerDialog(context, brush.presetId, activeTint) { picked ->
                brush.presetId = picked.id
                brush.hardness = picked.defaultHardness
                brush.eraser = isEraserMode
                hardnessCtrl.setValue(picked.defaultHardness)
                canvasStage.toolMode = if (isEraserMode) {
                    CanvasStageView.StageToolMode.VECTOR_ERASER
                } else {
                    CanvasStageView.StageToolMode.VECTOR_PAINT
                }
                updatePaintVisuals()
            }
        }

        var syncSwatchesAction: (() -> Unit)? = null
        var syncColorSwatch: (() -> Unit)? = null

        if (!isEraserMode) {
            val btnColor = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(brush.color)
                    setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                }
            }
            syncColorSwatch = {
                (btnColor.background as? GradientDrawable)?.setColor(brush.color)
                updatePaintVisuals()
                syncSwatchesAction?.invoke()
            }
            btnColor.setOnClickListener {
                val prevCol = brush.color
                ColorAndGradientDialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = proj,
                    onLiveChange = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                    },
                    onCancel = {
                        brush.color = prevCol
                        syncColorSwatch?.invoke()
                    }
                ) { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                }
            }
            topRow.addView(btnColor)

            val btnEye = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(6) }
                ThemeManager.styleOutlineCircleView(this)
                setImageResource(R.drawable.ic_eyedropper)
                setPadding(dp(7), dp(7), dp(7), dp(7))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
            }
            fun styleEyeBtn(eyeOn: Boolean) {
                btnEye.background = ThemeManager.circleButtonDrawable(context, d, eyeOn)
                btnEye.setColorFilter(if (eyeOn) tealColor() else txtPri)
            }
            styleEyeBtn(canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER)
            btnEye.setOnClickListener {
                if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                    canvasStage.onEyedropperColor = null
                    canvasStage.onEyedropperCommit = null
                    canvasStage.toolMode = CanvasStageView.StageToolMode.VECTOR_PAINT
                    styleEyeBtn(false)
                } else {
                    canvasStage.onEyedropperColor = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                    }
                    canvasStage.onEyedropperCommit = { c ->
                        brush.color = c
                        brush.eraser = false
                        syncColorSwatch?.invoke()
                        canvasStage.onEyedropperColor = null
                        canvasStage.onEyedropperCommit = null
                        canvasStage.toolMode = CanvasStageView.StageToolMode.VECTOR_PAINT
                        styleEyeBtn(false)
                    }
                    canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
                    styleEyeBtn(true)
                }
            }
            topRow.addView(btnEye)
        }

        // Stroke undo/redo is routed through the main toolbar Undo/Redo buttons.
        left.addView(topRow)

        if (!isEraserMode) {
            addUnifiedColorSection(
                parent = left,
                sectionKey = "vector_draw_color",
                showEnableToggle = false,
                title = "Paint Color",
                supportsGradient = false,
                currentColor = { brush.color },
                onPickColor = { c ->
                    brush.color = c
                    brush.eraser = false
                    syncColorSwatch?.invoke()
                },
                onProvideSwatchRefresher = { refresher ->
                    syncSwatchesAction = refresher
                }
            )
        }

        addTzPhotoEditSlider(
            parent = left,
            label = "size",
            min = 1,
            max = 400,
            current = brush.width.roundToInt().coerceIn(1, 400),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.width = v.toFloat()
            showLiveBrushPreview()
        }
        if (!isEraserMode) {
            var smoothingCtrl: SliderControl? = null
            val presetViews = mutableListOf<Pair<Int, TextView>>()
            fun syncSmoothingChips(activeVal: Int) {
                presetViews.forEach { (preset, tv) ->
                    val active = preset == activeVal
                    tv.setTextColor(ThemeManager.pillTextColor(d, active))
                    tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 10)
                }
            }
            smoothingCtrl = addTzPhotoEditSlider(
                parent = left,
                label = "smoothing",
                min = 0,
                max = 100,
                current = canvasStage.vectorPaintSmoothing.coerceIn(0, 100),
                formatValue = { "$it%" },
                onStopTracking = { scheduleHideBrushPreview() }
            ) { v ->
                canvasStage.vectorPaintSmoothing = v
                syncSmoothingChips(v)
                val modeLabel = when {
                    v == 0 -> "Accurate"
                    v >= 85 -> "Ultra Smooth"
                    v >= 50 -> "Smooth"
                    else -> "Balanced"
                }
                showLiveBrushPreview("$modeLabel $v%")
            }
            val fidelityHintLabels = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(2); bottomMargin = dp(3) }
            }
            fidelityHintLabels.addView(TextView(context).apply {
                text = "Accurate"
                textSize = 10.5f
                setTextColor(txtSec)
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            fidelityHintLabels.addView(TextView(context).apply {
                text = "Smooth"
                textSize = 10.5f
                setTextColor(txtSec)
                includeFontPadding = false
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            left.addView(fidelityHintLabels)

            val smoothingPresets = listOf(0, 35, 70, 100)
            val fidelityHintRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            smoothingPresets.forEachIndexed { idx, preset ->
                val chip = TextView(context).apply {
                    text = "$preset%"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    includeFontPadding = false
                    minimumHeight = dp(38)
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx < smoothingPresets.lastIndex) marginEnd = dp(6)
                    }
                    setOnClickListener {
                        canvasStage.vectorPaintSmoothing = preset
                        smoothingCtrl?.setValue?.invoke(preset)
                        syncSmoothingChips(preset)
                    }
                }
                presetViews.add(preset to chip)
                fidelityHintRow.addView(chip)
            }
            syncSmoothingChips(canvasStage.vectorPaintSmoothing)
            left.addView(fidelityHintRow)


        }
        hardnessCtrl = addTzPhotoEditSlider(
            parent = left,
            label = "hardness",
            min = 0,
            max = 100,
            current = brush.hardness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.hardness = v
            updatePaintVisuals()
            showLiveBrushPreview("Hardness $v%")
        }
        addTzPhotoEditSlider(
            parent = left,
            label = "opacity",
            min = 1,
            max = 100,
            current = brush.opacity,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.opacity = v
            showLiveBrushPreview("Opacity $v%")
        }
        addTzPhotoEditSlider(
            parent = left,
            label = "flow",
            min = 1,
            max = 100,
            current = brush.flow,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            brush.flow = v
            showLiveBrushPreview("Flow $v%")
        }
    }
}
