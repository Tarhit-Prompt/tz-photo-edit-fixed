package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.getEyedropperCoords
import com.tzerone.tzphotoedit.view.setEyedropperPositionAndSample

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView

internal fun ToolPanelHost.buildImageFiltersToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val il = (getTargetLayers().firstOrNull { it is ImageLayer } ?: sel) as? ImageLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is ImageLayer) {
                    cur.copy(brightness = 0, contrast = 0, saturation = 0, hue = 0, details = 0, grain = 0)
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addTzPhotoEditSlider(left, "brightness", -100, 100, il.brightness, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(brightness = v) else cur }
        }
        addTzPhotoEditSlider(left, "contrast", -80, 150, il.contrast, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(contrast = v) else cur }
        }
        addTzPhotoEditSlider(left, "saturation", -100, 150, il.saturation, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(saturation = v) else cur }
        }
        addTzPhotoEditSlider(left, "hue", -180, 180, il.hue, { "${it}°" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(hue = v) else cur }
        }
        addTzPhotoEditSlider(left, "details", -100, 100, il.details, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(details = v) else cur }
        }
        addTzPhotoEditSlider(left, "grain", 0, 100, il.grain, { "$it" }) { v ->
            updateTargetLayersLive { cur -> if (cur is ImageLayer) cur.copy(grain = v) else cur }
        }
    }
    return true
}

internal fun ToolPanelHost.buildRemoveColorToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val il = (getTargetLayers().firstOrNull { it is ImageLayer } ?: sel) as? ImageLayer ?: return true
    val d = isDark()
    var stopCanvasPickHook: (() -> Unit)? = null
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            stopCanvasPickHook?.invoke()
            updateTargetLayersLive { cur ->
                if (cur is ImageLayer) {
                    cur.copy(
                        removeColorEnabled = false,
                        removeColorTarget = Color.WHITE,
                        removeColorTolerance = 25,
                        removeColorSmoothEdges = 0,
                        removeColorAdditional = emptyList()
                    )
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        var selectedSlot = 0
        var pendingAddMode = false
        var canvasPicking = false

        val cardBg = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
        val cardStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)

        lateinit var swEnable: SwitchMaterial
        lateinit var contentBox: LinearLayout
        lateinit var swatchRow: LinearLayout
        lateinit var pickingBanner: LinearLayout
        lateinit var tvPickStatus: TextView
        lateinit var pickLiveDot: View

        fun activePrimaryImage(): ImageLayer? =
            (getTargetLayers().firstOrNull { it is ImageLayer } ?: getSelectedLayer()) as? ImageLayer

        fun updatePickLiveDot(col: Int) {
            pickLiveDot.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(5).toFloat()
                setColor(col)
                setStroke(dp(1), cardStroke)
            }
        }

        fun currentTargets(layer: ImageLayer): List<Int> =
            listOf(layer.removeColorTarget) + layer.removeColorAdditional

        fun applyColorToSlot(pickedColor: Int) {
            val primary = activePrimaryImage() ?: return
            val addMode = pendingAddMode
            pendingAddMode = false
            val newSlotIndex = if (addMode) primary.removeColorAdditional.size + 1 else selectedSlot
            updateTargetLayersLive { layer ->
                if (layer !is ImageLayer) return@updateTargetLayersLive layer
                if (addMode) {
                    val nextExtra = layer.removeColorAdditional + pickedColor
                    layer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                } else if (selectedSlot <= 0) {
                    layer.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                } else {
                    val extraIdx = (selectedSlot - 1).coerceIn(0, (layer.removeColorAdditional.size - 1).coerceAtLeast(0))
                    if (layer.removeColorAdditional.isEmpty()) {
                        layer.copy(removeColorEnabled = true, removeColorTarget = pickedColor)
                    } else {
                        val nextExtra = layer.removeColorAdditional.toMutableList()
                        nextExtra[extraIdx] = pickedColor
                        layer.copy(removeColorEnabled = true, removeColorAdditional = nextExtra)
                    }
                }
            }
            selectedSlot = newSlotIndex
            if (!swEnable.isChecked) {
                swEnable.isChecked = true
            }
        }

        fun stopCanvasPick() {
            canvasPicking = false
            pendingAddMode = false
            if (canvasStage.toolMode == CanvasStageView.StageToolMode.EYEDROPPER) {
                canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            }
            pickingBanner.visibility = View.GONE
        }
        stopCanvasPickHook = ::stopCanvasPick

        lateinit var renderSwatchesRef: () -> Unit

        fun startCanvasPick(isAddingNew: Boolean) {
            val cur = activePrimaryImage() ?: il
            val seedCol = currentTargets(cur).getOrNull(selectedSlot) ?: cur.removeColorTarget
            pendingAddMode = isAddingNew
            canvasPicking = true
            pickingBanner.visibility = View.GONE
            updatePickLiveDot(seedCol)
            tvPickStatus.text = if (isAddingNew) {
                "Drag on image to add erase color"
            } else {
                "Drag on image to pick erase color"
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.EYEDROPPER
            val (cx, cy) = canvasStage.getEyedropperCoords()
            canvasStage.setEyedropperPositionAndSample(cx, cy, notifyCallbacks = false)
        }

        fun renderSwatches() {
            swatchRow.removeAllViews()
            val cur = activePrimaryImage() ?: il
            val targets = currentTargets(cur)
            if (selectedSlot !in targets.indices) {
                selectedSlot = 0
            }

            // Rounded-boxy Pick button on the left matching GradientCrop / Color tool styling
            val btnEyedrop = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(if (canvasPicking) (if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")) else cardBg)
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(1), if (canvasPicking) (if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")) else cardStroke)
                }
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(36)
                ).apply { marginEnd = dp(8) }
                addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_eyedropper)
                    setColorFilter(if (canvasPicking) (if (d) Color.WHITE else ThemeManager.textPrimary(false)) else ThemeManager.textPrimary(d))
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(5) }
                })
                addView(TextView(context).apply {
                    text = "Pick"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(if (canvasPicking) (if (d) Color.WHITE else ThemeManager.textPrimary(false)) else ThemeManager.textPrimary(d))
                    includeFontPadding = false
                })
                setOnClickListener {
                    if (canvasPicking) {
                        stopCanvasPick()
                    } else {
                        startCanvasPick(isAddingNew = false)
                    }
                    renderSwatches()
                }
            }
            swatchRow.addView(btnEyedrop)

            // Rounded square/boxy color swatches (NOT circles)
            targets.forEachIndexed { idx, col ->
                val isSel = selectedSlot == idx
                val slotWrap = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38)).apply {
                        setMargins(dp(3), dp(1), dp(3), dp(1))
                    }
                }
                val box = View(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(9).toFloat()
                        setColor(col)
                        setStroke(
                            dp(if (isSel) 2 else 1),
                            if (isSel) accentBlue() else cardStroke
                        )
                    }
                    setOnClickListener {
                        selectedSlot = idx
                        if (isSel) {
                            startCanvasPick(isAddingNew = false)
                        } else {
                            stopCanvasPick()
                        }
                        renderSwatches()
                    }
                }
                slotWrap.addView(box)
                if (idx > 0 && isSel) {
                    val badge = TextView(context).apply {
                        text = "×"
                        textSize = 9.5f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(Color.WHITE)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(4).toFloat()
                            setColor(ThemeManager.dangerColor(d))
                        }
                        layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP or Gravity.END)
                        setOnClickListener {
                            stopCanvasPick()
                            val rmIdx = idx - 1
                            updateTargetLayersLive { curLayer ->
                                if (curLayer !is ImageLayer) return@updateTargetLayersLive curLayer
                                val nextExtra = curLayer.removeColorAdditional.toMutableList()
                                if (rmIdx in nextExtra.indices) {
                                    nextExtra.removeAt(rmIdx)
                                    curLayer.copy(removeColorAdditional = nextExtra)
                                } else curLayer
                            }
                            selectedSlot = (idx - 1).coerceAtLeast(0)
                            renderSwatches()
                        }
                    }
                    slotWrap.addView(badge)
                }
                swatchRow.addView(slotWrap)
            }

            // '+' rounded box button — directly launches on-canvas eyedropper (NO popup dialog!)
            val btnAddColor = TextView(context).apply {
                text = "+"
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTextColor(ThemeManager.textPrimary(d))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(9).toFloat()
                    setColor(if (canvasPicking && pendingAddMode) (if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")) else cardBg)
                    setStroke(dp(1), if (canvasPicking && pendingAddMode) accentBlue() else cardStroke)
                }
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    marginStart = dp(4)
                }
                setOnClickListener {
                    if (canvasPicking && pendingAddMode) {
                        stopCanvasPick()
                    } else {
                        startCanvasPick(isAddingNew = true)
                    }
                    renderSwatches()
                }
            }
            swatchRow.addView(btnAddColor)
        }
        renderSwatchesRef = ::renderSwatches

        // Never auto-erase default White on open — consume flag and start eyedropper pick instead
        if (com.tzerone.tzphotoedit.ui.tools.pendingAutoEnableOnToolOpen) {
            com.tzerone.tzphotoedit.ui.tools.pendingAutoEnableOnToolOpen = false
        }
        val effectiveRemoveEnabled = il.removeColorEnabled

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(36)
            ).apply { bottomMargin = dp(4) }
            setPadding(dp(2), 0, dp(2), 0)
        }
        val tvRemoveEnLabel = TextView(context).apply {
            text = if (effectiveRemoveEnabled) "Enabled : " else "Disabled : "
            textSize = 13f
            typeface = if (effectiveRemoveEnabled) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (effectiveRemoveEnabled) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
        }
        headerRow.addView(tvRemoveEnLabel)

        contentBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.VISIBLE
            alpha = if (effectiveRemoveEnabled) 1f else 0.78f
        }

        swEnable = SwitchMaterial(context).apply {
            isChecked = effectiveRemoveEnabled
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(28)
            )
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                tvRemoveEnLabel.text = if (checked) "Enabled : " else "Disabled : "
                tvRemoveEnLabel.typeface = if (checked) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                tvRemoveEnLabel.setTextColor(if (checked) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
                contentBox.visibility = View.VISIBLE
                contentBox.alpha = if (checked) 1f else 0.78f
                if (!checked) {
                    stopCanvasPick()
                }
                updateTargetLayersLive { curLayer ->
                    if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = checked) else curLayer
                }
            }
        }
        headerRow.addView(swEnable)
        pinHeaderRow(left, headerRow)
        left.addView(contentBox)

        // Clean GradientCrop-style container card holding the pick banner + boxy swatch row
        val swatchCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(cardBg)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), cardStroke)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }

        pickLiveDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                marginEnd = dp(6)
            }
        }
        updatePickLiveDot(il.removeColorTarget)
        tvPickStatus = TextView(context).apply {
            text = "Drag on image to pick erase color"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnCancelPick = TextView(context).apply {
            text = "Done"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.pillTextColor(d, active = false))
            background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            setOnClickListener {
                stopCanvasPick()
                renderSwatches()
            }
        }
        pickingBanner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            setPadding(dp(2), dp(2), dp(2), dp(6))
            addView(pickLiveDot)
            addView(tvPickStatus)
            addView(btnCancelPick)
        }
        // pickingBanner removed per user request

        val hsSwatches = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        swatchRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hsSwatches.addView(swatchRow)
        swatchCard.addView(hsSwatches)
        contentBox.addView(swatchCard)

        addTzPhotoEditSlider(contentBox, "tolerance", 1, 80, il.removeColorTolerance.coerceIn(1, 80), { "$it%" }) { v ->
            contentBox.alpha = 1f
            if (!swEnable.isChecked) swEnable.isChecked = true
            updateTargetLayersLive { curLayer ->
                if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = true, removeColorTolerance = v) else curLayer
            }
        }
        addTzPhotoEditSlider(contentBox, "smooth edges", 0, 100, il.removeColorSmoothEdges.coerceIn(0, 100), { "$it%" }) { v ->
            contentBox.alpha = 1f
            if (!swEnable.isChecked) swEnable.isChecked = true
            updateTargetLayersLive { curLayer ->
                if (curLayer is ImageLayer) curLayer.copy(removeColorEnabled = true, removeColorSmoothEdges = v) else curLayer
            }
        }

        canvasStage.onEyedropperColor = { picked ->
            if (canvasPicking) {
                updatePickLiveDot(picked)
                // Keep layout fixed — no expanding banner during color pick
            }
        }
        canvasStage.onEyedropperCommit = { picked ->
            if (canvasPicking) {
                applyColorToSlot(picked)
                stopCanvasPick()
                renderSwatchesRef()
            }
        }

        renderSwatches()

        // If not yet enabled, immediately activate on-canvas eyedropper so the user picks the color first
        if (!effectiveRemoveEnabled) {
            left.post {
                if (left.isAttachedToWindow && !canvasPicking) {
                    startCanvasPick(isAddingNew = false)
                    renderSwatches()
                }
            }
        }
    }
    return true
}
