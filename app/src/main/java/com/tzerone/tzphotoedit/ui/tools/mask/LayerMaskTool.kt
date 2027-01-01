package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.previewingShapeMaskLayerId
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MaskOverlayShape
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShapeMaskConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildLayerMaskToolUi(toolId: String, body: LinearLayout, sel: CanvasLayer?): Boolean {
    fun readShapeMask(layer: CanvasLayer?): ShapeMaskConfig? = when (layer) {
        is TextLayer -> layer.shapeMask
        is ShapeLayer -> layer.shapeMask
        is ImageLayer -> layer.shapeMask
        else -> null
    }
    fun readPathMask(layer: CanvasLayer?): Pair<Boolean, Boolean>? = when (layer) {
        is TextLayer -> layer.maskEnabled to layer.maskInvert
        is ShapeLayer -> layer.maskEnabled to layer.maskInvert
        is ImageLayer -> layer.maskEnabled to layer.maskInvert
        else -> null
    }
    val initialShapeMask = readShapeMask(sel) ?: return true
    val initialPathMask = readPathMask(sel) ?: return true
    val targetId = sel?.id ?: return true
    var activeMode = if (toolId == "layer_mask" && initialPathMask.first && !initialShapeMask.enabled) {
        "path"
    } else {
        "shape"
    }
    var redPreviewActive = true

    fun syncCanvasMaskMode() {
        val curShape = readShapeMask(getSelectedLayer()) ?: initialShapeMask
        if (activeMode == "shape") {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPE_MASK
            previewingShapeMaskLayerId =
                if (redPreviewActive && curShape.enabled) targetId else null
        } else {
            canvasStage.toolMode = CanvasStageView.StageToolMode.MASK
            previewingShapeMaskLayerId = null
        }
        canvasStage.invalidate()
    }

    fun applyShapeMask(transform: (ShapeMaskConfig) -> ShapeMaskConfig) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                is ShapeLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                is ImageLayer -> cur.copy(shapeMask = transform(cur.shapeMask))
                else -> cur
            }
        }
        val latest = readShapeMask(getSelectedLayer())
        previewingShapeMaskLayerId =
            if (activeMode == "shape" && redPreviewActive && latest?.enabled == true) targetId else null
        canvasStage.invalidate()
    }

    fun shapeIcon(shape: MaskOverlayShape): Int = when (shape) {
        MaskOverlayShape.RECTANGLE -> R.drawable.ic_mask_rect
        MaskOverlayShape.SQUARE -> R.drawable.ic_mask_square
        MaskOverlayShape.CIRCLE -> R.drawable.ic_mask_circle
        MaskOverlayShape.OVAL -> R.drawable.ic_mask_oval
        MaskOverlayShape.TRIANGLE -> R.drawable.ic_mask_triangle
        MaskOverlayShape.DIAMOND -> R.drawable.ic_mask_diamond
        MaskOverlayShape.HEXAGON -> R.drawable.ic_mask_hexagon
        MaskOverlayShape.STAR -> R.drawable.ic_mask_star
        MaskOverlayShape.HEART -> R.drawable.ic_mask_heart
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            // Single-click reset clears BOTH Shape Mask and Path Mask regardless of active tab
            previewingShapeMaskLayerId = null
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(
                        shapeMask = ShapeMaskConfig(),
                        maskEnabled = false,
                        maskInvert = false,
                        maskPoints = emptyList()
                    )
                    is ShapeLayer -> cur.copy(
                        shapeMask = ShapeMaskConfig(),
                        maskEnabled = false,
                        maskInvert = false,
                        maskPoints = emptyList()
                    )
                    is ImageLayer -> cur.copy(
                        shapeMask = ShapeMaskConfig(),
                        maskEnabled = false,
                        maskInvert = false,
                        maskPoints = emptyList()
                    )
                    else -> cur
                }
            }
            canvasStage.invalidate()
            refreshActiveTool()
        }
    ) { left ->
        val tabRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val shapePane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val pathPane = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        lateinit var btnShapeTab: LinearLayout
        lateinit var btnPathTab: LinearLayout

        fun applyTabState() {
            val isShape = activeMode == "shape"
            styleProBoxyCard(btnShapeTab, isShape)
            styleProBoxyCard(btnPathTab, !isShape)
            shapePane.visibility = if (isShape) View.VISIBLE else View.GONE
            pathPane.visibility = if (isShape) View.GONE else View.VISIBLE
            syncCanvasMaskMode()
            refreshPanelScroll(left)
        }

        btnShapeTab = createProBoxyCard(
            iconRes = R.drawable.ic_marquee_rect,
            label = "Shape Mask",
            active = activeMode == "shape",
            widthDp = 0,
            heightDp = 60
        ) {
            if (activeMode != "shape") {
                activeMode = "shape"
                applyTabState()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginEnd = dp(4)
            }
        }

        btnPathTab = createProBoxyCard(
            iconRes = R.drawable.ic_polygon_lasso,
            label = "Path Mask",
            active = activeMode == "path",
            widthDp = 0,
            heightDp = 60
        ) {
            if (activeMode != "path") {
                activeMode = "path"
                applyTabState()
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply {
                marginStart = dp(4)
            }
        }

        tabRow.addView(btnShapeTab)
        tabRow.addView(btnPathTab)
        left.addView(tabRow)
        left.addView(shapePane)
        left.addView(pathPane)

        // --- Shape Mask pane ---
        val shapeContent = addEnabledSection(shapePane, initialShapeMask.enabled) { checked ->
            applyShapeMask { it.copy(enabled = checked) }
        }



        val shapeHs = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        bindScrollMemory("shape_mask_shapes", shapeHs)
        val shapeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(6), 0, dp(6))
        }
        val darkCards = isDark()
        fun makeMaskSectionCard(title: String): LinearLayout {
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, dp(2)) }
            }
            section.addView(TextView(context).apply {
                text = title
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(darkCards))
                includeFontPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(4))
            })
            return section
        }

        val slidersBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        var edgeAllSidesMode = false
        var syncingMaskSliders = false
        var allSidesCtrl: SliderControl? = null
        var topCtrl: SliderControl? = null
        var bottomCtrl: SliderControl? = null
        var leftCtrl: SliderControl? = null
        var rightCtrl: SliderControl? = null
        var cornerCtrl: SliderControl? = null
        var sizeCtrl: SliderControl? = null
        var widthCtrl: SliderControl? = null
        var heightCtrl: SliderControl? = null
        var posXCtrl: SliderControl? = null
        var posYCtrl: SliderControl? = null

        fun syncMaskSliders(cfg: ShapeMaskConfig) {
            if (syncingMaskSliders) return
            syncingMaskSliders = true
            try {
                val curL = cfg.centerX - cfg.widthRatio * 0.5f
                val curR = 1f - (cfg.centerX + cfg.widthRatio * 0.5f)
                val curT = cfg.centerY - cfg.heightRatio * 0.5f
                val curB = 1f - (cfg.centerY + cfg.heightRatio * 0.5f)
                allSidesCtrl?.setValue((((curT + curB + curL + curR) * 0.25f) * 100f).roundToInt().coerceIn(0, 45))
                topCtrl?.setValue((curT * 100f).roundToInt().coerceIn(0, 90))
                bottomCtrl?.setValue((curB * 100f).roundToInt().coerceIn(0, 90))
                leftCtrl?.setValue((curL * 100f).roundToInt().coerceIn(0, 90))
                rightCtrl?.setValue((curR * 100f).roundToInt().coerceIn(0, 90))
                cornerCtrl?.setValue(cfg.cornerRadius.coerceIn(0, 100))
                sizeCtrl?.setValue((kotlin.math.min(cfg.widthRatio, cfg.heightRatio) * 100f).roundToInt().coerceIn(8, 200))
                widthCtrl?.setValue((cfg.widthRatio * 100f).roundToInt().coerceIn(8, 200))
                heightCtrl?.setValue((cfg.heightRatio * 100f).roundToInt().coerceIn(8, 200))
                posXCtrl?.setValue((cfg.centerX * 100f).roundToInt().coerceIn(-50, 150))
                posYCtrl?.setValue((cfg.centerY * 100f).roundToInt().coerceIn(-50, 150))
            } finally {
                syncingMaskSliders = false
            }
        }

        lateinit var rebuildSliders: () -> Unit

        val shapeCardMap = LinkedHashMap<MaskOverlayShape, LinearLayout>()
        fun syncShapeCards() {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            for ((shape, card) in shapeCardMap) {
                styleProBoxyCard(card, cur.shape == shape)
            }
        }
        for (shape in MaskOverlayShape.values()) {
            val card = createProBoxyCard(
                iconRes = shapeIcon(shape),
                label = shape.label,
                active = initialShapeMask.shape == shape,
                widthDp = 76,
                heightDp = 68
            ) {
                applyShapeMask { it.copy(enabled = true, shape = shape) }
                syncShapeCards()
                rebuildSliders()
            }
            shapeCardMap[shape] = card
            shapeRow.addView(card)
        }

        lateinit var previewActionCard: LinearLayout
        lateinit var invertActionCard: LinearLayout
        fun syncActionCards() {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            (previewActionCard.getChildAt(1) as? TextView)?.text =
                if (redPreviewActive) "Red Preview" else "Live Cutout"
            styleProBoxyCard(previewActionCard, redPreviewActive)
            (invertActionCard.getChildAt(1) as? TextView)?.text =
                if (cur.invert) "Inverted" else "Invert"
            styleProBoxyCard(invertActionCard, cur.invert)
        }

        previewActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_eye,
            label = if (redPreviewActive) "Red Preview" else "Live Cutout",
            active = redPreviewActive,
            widthDp = 72,
            heightDp = 60
        ) {
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            redPreviewActive = !redPreviewActive
            previewingShapeMaskLayerId =
                if (activeMode == "shape" && redPreviewActive && cur.enabled) targetId else null
            canvasStage.invalidate()
            syncActionCards()
        }
        invertActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_invert,
            label = if (initialShapeMask.invert) "Inverted" else "Invert",
            active = initialShapeMask.invert,
            widthDp = 78,
            heightDp = 68
        ) {
            applyShapeMask { it.copy(enabled = true, invert = !it.invert) }
            syncActionCards()
        }
        val centerActionCard = createProBoxyCard(
            iconRes = R.drawable.ic_fit_screen,
            label = "Center",
            active = false,
            widthDp = 76,
            heightDp = 68
        ) {
            applyShapeMask { it.copy(centerX = 0.5f, centerY = 0.5f, widthRatio = 0.72f, heightRatio = 0.72f) }
            rebuildSliders()
        }
        previewActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        invertActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        centerActionCard.layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply { setMargins(dp(3), dp(2), dp(3), dp(2)) }
        actionRow.addView(previewActionCard)
        actionRow.addView(invertActionCard)
        actionRow.addView(centerActionCard)

        rebuildSliders = {
            slidersBox.removeAllViews()
            allSidesCtrl = null
            topCtrl = null
            bottomCtrl = null
            leftCtrl = null
            rightCtrl = null
            cornerCtrl = null
            sizeCtrl = null
            widthCtrl = null
            heightCtrl = null
            posXCtrl = null
            posYCtrl = null
            val cur = readShapeMask(getSelectedLayer()) ?: initialShapeMask
            val isUniform = cur.shape == MaskOverlayShape.SQUARE || cur.shape == MaskOverlayShape.CIRCLE

            // Directional Edges boxy card (matching Padding tool's All Sides | Directional pattern)
            val edgesCard = makeMaskSectionCard("Directional Edges")
            val modeRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            fun styleEdgeTab(tv: TextView, active: Boolean) {
                val fill = if (active) {
                    if (darkCards) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
                } else {
                    if (darkCards) Color.parseColor("#262628") else ThemeManager.panelSecondaryBg(false)
                }
                val stroke = if (active) {
                    if (darkCards) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                } else {
                    if (darkCards) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
                }
                val fg = if (active) {
                    if (darkCards) Color.WHITE else ThemeManager.textPrimary(false)
                } else {
                    ThemeManager.textSecondary(darkCards)
                }
                tv.setTextColor(fg)
                tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tv.background = GradientDrawable().apply {
                    setColor(fill)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), stroke)
                }
            }
            val btnAllSides = TextView(context).apply {
                text = "All Sides"
                textSize = 12f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) }
                setOnClickListener {
                    if (!edgeAllSidesMode) {
                        edgeAllSidesMode = true
                        rebuildSliders()
                    }
                }
            }
            val btnDirectional = TextView(context).apply {
                text = "Directional"
                textSize = 12f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) }
                setOnClickListener {
                    if (edgeAllSidesMode) {
                        edgeAllSidesMode = false
                        rebuildSliders()
                    }
                }
            }
            styleEdgeTab(btnAllSides, edgeAllSidesMode)
            styleEdgeTab(btnDirectional, !edgeAllSidesMode)
            modeRow.addView(btnAllSides)
            modeRow.addView(btnDirectional)
            edgesCard.addView(modeRow)

            val curLeft = cur.centerX - cur.widthRatio * 0.5f
            val curRight = 1f - (cur.centerX + cur.widthRatio * 0.5f)
            val curTop = cur.centerY - cur.heightRatio * 0.5f
            val curBottom = 1f - (cur.centerY + cur.heightRatio * 0.5f)

            if (edgeAllSidesMode) {
                val avgInset = (((curTop + curBottom + curLeft + curRight) * 0.25f) * 100f).roundToInt().coerceIn(0, 45)
                allSidesCtrl = addTzPhotoEditSlider(
                    parent = edgesCard,
                    label = "All Sides",
                    min = 0,
                    max = 45,
                    current = avgInset,
                    formatValue = { "$it%" }
                ) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    val inset = v / 100f
                    val span = (1f - inset * 2f).coerceIn(0.08f, 2f)
                    applyShapeMask {
                        it.copy(enabled = true, centerX = 0.5f, centerY = 0.5f, widthRatio = span, heightRatio = span)
                    }
                    (readShapeMask(getSelectedLayer()) ?: cur).let { syncMaskSliders(it) }
                }
            } else {
                val topPct = (curTop * 100f).roundToInt().coerceIn(0, 90)
                val bottomPct = (curBottom * 100f).roundToInt().coerceIn(0, 90)
                val leftPct = (curLeft * 100f).roundToInt().coerceIn(0, 90)
                val rightPct = (curRight * 100f).roundToInt().coerceIn(0, 90)
                topCtrl = addTzPhotoEditSlider(edgesCard, "Top", 0, 90, topPct, { "$it%" }) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { cfg ->
                        val anchoredBottom = cfg.centerY + cfg.heightRatio * 0.5f
                        val newTop = (v / 100f).coerceAtMost(anchoredBottom - 0.08f)
                        val newH = (anchoredBottom - newTop).coerceIn(0.08f, 2f)
                        val newCY = anchoredBottom - newH * 0.5f
                        if (isUniform) cfg.copy(enabled = true, widthRatio = newH, heightRatio = newH, centerY = newCY)
                        else cfg.copy(enabled = true, heightRatio = newH, centerY = newCY)
                    }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
                bottomCtrl = addTzPhotoEditSlider(edgesCard, "Bottom", 0, 90, bottomPct, { "$it%" }) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { cfg ->
                        val anchoredTop = cfg.centerY - cfg.heightRatio * 0.5f
                        val newBottom = (1f - v / 100f).coerceAtLeast(anchoredTop + 0.08f)
                        val newH = (newBottom - anchoredTop).coerceIn(0.08f, 2f)
                        val newCY = anchoredTop + newH * 0.5f
                        if (isUniform) cfg.copy(enabled = true, widthRatio = newH, heightRatio = newH, centerY = newCY)
                        else cfg.copy(enabled = true, heightRatio = newH, centerY = newCY)
                    }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
                leftCtrl = addTzPhotoEditSlider(edgesCard, "Left", 0, 90, leftPct, { "$it%" }) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { cfg ->
                        val anchoredRight = cfg.centerX + cfg.widthRatio * 0.5f
                        val newLeft = (v / 100f).coerceAtMost(anchoredRight - 0.08f)
                        val newW = (anchoredRight - newLeft).coerceIn(0.08f, 2f)
                        val newCX = anchoredRight - newW * 0.5f
                        if (isUniform) cfg.copy(enabled = true, widthRatio = newW, heightRatio = newW, centerX = newCX)
                        else cfg.copy(enabled = true, widthRatio = newW, centerX = newCX)
                    }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
                rightCtrl = addTzPhotoEditSlider(edgesCard, "Right", 0, 90, rightPct, { "$it%" }) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { cfg ->
                        val anchoredLeft = cfg.centerX - cfg.widthRatio * 0.5f
                        val newRight = (1f - v / 100f).coerceAtLeast(anchoredLeft + 0.08f)
                        val newW = (newRight - anchoredLeft).coerceIn(0.08f, 2f)
                        val newCX = anchoredLeft + newW * 0.5f
                        if (isUniform) cfg.copy(enabled = true, widthRatio = newW, heightRatio = newW, centerX = newCX)
                        else cfg.copy(enabled = true, widthRatio = newW, centerX = newCX)
                    }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
            }
            slidersBox.addView(edgesCard)

            // Size & Position boxy card
            val sizePosCard = makeMaskSectionCard("Size & Position")
            if (cur.supportsCornerRadius()) {
                cornerCtrl = addTzPhotoEditSlider(
                    parent = sizePosCard,
                    label = "Corner Radius",
                    min = 0,
                    max = 100,
                    current = cur.cornerRadius.coerceIn(0, 100),
                    formatValue = { "$it%" }
                ) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { it.copy(enabled = true, cornerRadius = v.coerceIn(0, 100)) }
                }
            }
            if (isUniform) {
                val sizePct = (kotlin.math.min(cur.widthRatio, cur.heightRatio) * 100f).roundToInt().coerceIn(8, 200)
                sizeCtrl = addTzPhotoEditSlider(
                    parent = sizePosCard,
                    label = "Size",
                    min = 8,
                    max = 200,
                    current = sizePct,
                    formatValue = { "$it%" }
                ) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    val r = v / 100f
                    applyShapeMask { it.copy(enabled = true, widthRatio = r, heightRatio = r) }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
            } else {
                widthCtrl = addTzPhotoEditSlider(
                    parent = sizePosCard,
                    label = "Width",
                    min = 8,
                    max = 200,
                    current = (cur.widthRatio * 100f).roundToInt().coerceIn(8, 200),
                    formatValue = { "$it%" }
                ) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { it.copy(enabled = true, widthRatio = v / 100f) }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
                heightCtrl = addTzPhotoEditSlider(
                    parent = sizePosCard,
                    label = "Height",
                    min = 8,
                    max = 200,
                    current = (cur.heightRatio * 100f).roundToInt().coerceIn(8, 200),
                    formatValue = { "$it%" }
                ) { v ->
                    if (syncingMaskSliders) return@addTzPhotoEditSlider
                    applyShapeMask { it.copy(enabled = true, heightRatio = v / 100f) }
                    readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
                }
            }
            posXCtrl = addTzPhotoEditSlider(
                parent = sizePosCard,
                label = "Position X",
                min = -50,
                max = 150,
                current = (cur.centerX * 100f).roundToInt().coerceIn(-50, 150),
                formatValue = { "$it%" }
            ) { v ->
                if (syncingMaskSliders) return@addTzPhotoEditSlider
                applyShapeMask { it.copy(enabled = true, centerX = v / 100f) }
                readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
            }
            posYCtrl = addTzPhotoEditSlider(
                parent = sizePosCard,
                label = "Position Y",
                min = -50,
                max = 150,
                current = (cur.centerY * 100f).roundToInt().coerceIn(-50, 150),
                formatValue = { "$it%" }
            ) { v ->
                if (syncingMaskSliders) return@addTzPhotoEditSlider
                applyShapeMask { it.copy(enabled = true, centerY = v / 100f) }
                readShapeMask(getSelectedLayer())?.let { syncMaskSliders(it) }
            }
            slidersBox.addView(sizePosCard)
            refreshPanelScroll(left)
        }

        rebuildSliders()
        shapeHs.addView(shapeRow)
        shapeContent.addView(shapeHs)
        shapeContent.addView(actionRow)
        shapeContent.addView(slidersBox)

        // --- Path Mask pane ---
        val pathContent = addEnabledSection(pathPane, initialPathMask.first) { checked ->
            updateTargetLayersLive { cur ->
                when (cur) {
                    is TextLayer -> cur.copy(maskEnabled = checked)
                    is ShapeLayer -> cur.copy(maskEnabled = checked)
                    is ImageLayer -> cur.copy(maskEnabled = checked)
                    else -> cur
                }
            }
        }


        val pathBtnWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun rebuildPathButtons() {
            pathBtnWrap.removeAllViews()
            val curInv = readPathMask(getSelectedLayer())?.second ?: initialPathMask.second
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            fun addPathBox(iconRes: Int, label: String, active: Boolean = false, onClick: () -> Unit) {
                val card = createProBoxyCard(
                    iconRes = iconRes,
                    label = label,
                    active = active,
                    widthDp = 72,
                    heightDp = 60,
                    onClick = onClick
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        setMargins(dp(3), dp(2), dp(3), dp(2))
                    }
                }
                row.addView(card)
            }
            addPathBox(
                iconRes = if (curInv) R.drawable.ic_invert else R.drawable.ic_mask,
                label = if (curInv) "Mode: Out" else "Mode: In",
                active = curInv
            ) {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        is ShapeLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        is ImageLayer -> cur.copy(maskInvert = !cur.maskInvert)
                        else -> cur
                    }
                }
                rebuildPathButtons()
            }
            addPathBox(R.drawable.ic_undo, "Undo Point") {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        is ShapeLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        is ImageLayer -> cur.copy(maskPoints = cur.maskPoints.dropLast(1))
                        else -> cur
                    }
                }
            }
            addPathBox(R.drawable.ic_delete, "Clear Mask") {
                updateTargetLayersLive { cur ->
                    when (cur) {
                        is TextLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        is ShapeLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        is ImageLayer -> cur.copy(maskEnabled = false, maskPoints = emptyList())
                        else -> cur
                    }
                }
                refreshActiveTool()
            }
            pathBtnWrap.addView(row)
        }
        rebuildPathButtons()
        pathContent.addView(pathBtnWrap)

        canvasStage.onShapeMaskChanged = {
            if (body.isAttachedToWindow) {
                previewingShapeMaskLayerId =
                    if (activeMode == "shape" && redPreviewActive && it.enabled) targetId else null
                syncMaskSliders(it)
            }
        }

        applyTabState()
    }
    return true
}
