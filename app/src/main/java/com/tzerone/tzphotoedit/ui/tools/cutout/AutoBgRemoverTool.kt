package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.hasCutoutImageChanges
import com.tzerone.tzphotoedit.view.hasCutoutSelection
import com.tzerone.tzphotoedit.view.hasCutoutSession
import com.tzerone.tzphotoedit.view.hideBrushCenterPreview
import com.tzerone.tzphotoedit.view.invertCutoutSelection
import com.tzerone.tzphotoedit.view.resetCutout
import com.tzerone.tzphotoedit.view.setCutoutRubylithOverlay
import com.tzerone.tzphotoedit.view.showBrushCenterPreview
import com.tzerone.tzphotoedit.view.updateCutoutModifiers

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.AutoBgDetectedRegion
import com.tzerone.tzphotoedit.view.applyAutoBgRegionsImpl
import com.tzerone.tzphotoedit.view.detectAutoBgRegionsImpl
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildAutoBgRemoverToolUi(body: LinearLayout) {
    val d = isDark()

    // Default state: Auto mode active, Brush OFF by default, Refine sliders shown below.
    var brushModeOn = false
    var detectMode = "subject" // "subject", "box", "elements"
    var detectedRegions: List<AutoBgDetectedRegion> = emptyList()
    val selectedRegionIds = LinkedHashSet<Int>()

    // Track Expand (positive) and Contract (negative / Photoshop-style shrink) cleanly
    var expandVal = canvasStage.cutoutExpand.coerceAtLeast(0).coerceIn(0, 25)
    var contractVal = (-canvasStage.cutoutExpand).coerceAtLeast(0).coerceIn(0, 25)

    canvasStage.cutoutMode = CutoutEngine.CutoutMode.AUTO_SELECT
    canvasStage.cutoutLiveBgRemoval = true
    canvasStage.setCutoutRubylithOverlay(true)

    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            brushModeOn = false
            detectMode = "subject"
            detectedRegions = emptyList()
            selectedRegionIds.clear()
            expandVal = 0
            contractVal = 0
            canvasStage.resetCutout()
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.AUTO_SELECT
            canvasStage.cutoutLiveBgRemoval = true
            canvasStage.setCutoutRubylithOverlay(true)
            canvasStage.hideBrushCenterPreview()
            refreshActiveTool()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(10), dp(6), dp(10), dp(6))

        fun styleBoxBtn(btn: LinearLayout, active: Boolean, danger: Boolean = false) {
            val iv = btn.getChildAt(0) as? ImageView
            val tv = btn.getChildAt(1) as? TextView
            val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            val actStroke = if (danger) Color.parseColor("#EF4444") else if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            val fill = when {
                active && danger && d -> Color.parseColor("#2A1D21")
                active -> actFill
                d -> Color.parseColor("#262628")
                else -> ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active -> actStroke
                d -> Color.parseColor("#37363B")
                else -> ThemeManager.borderColor(false)
            }
            val fg = when {
                active && danger -> Color.parseColor("#F87171")
                active -> if (d) Color.WHITE else ThemeManager.textPrimary(false)
                d -> Color.parseColor("#E5E7EB")
                else -> ThemeManager.textPrimary(false)
            }
            iv?.setColorFilter(fg)
            tv?.setTextColor(fg)
            btn.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), strokeCol)
            }
        }

        fun stylePillBtn(btn: LinearLayout, active: Boolean, danger: Boolean = false) {
            val iv = btn.getChildAt(0) as? ImageView
            val tv = btn.getChildAt(1) as? TextView
            val fill = when {
                active && danger -> Color.parseColor("#2A1D21")
                active -> if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
                d -> Color.parseColor("#262628")
                else -> ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active && danger -> Color.parseColor("#EF4444")
                active -> if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                d -> Color.parseColor("#37363B")
                else -> ThemeManager.borderColor(false)
            }
            val fg = when {
                active && danger -> Color.parseColor("#F87171")
                active -> if (d) Color.WHITE else ThemeManager.textPrimary(false)
                d -> Color.parseColor("#E5E7EB")
                else -> ThemeManager.textPrimary(false)
            }
            iv?.setColorFilter(fg)
            tv?.setTextColor(fg)
            btn.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), strokeCol)
            }
        }

        fun styleChip(tv: TextView, active: Boolean) {
            tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
            tv.setTextColor(ThemeManager.pillTextColor(d, active))
        }

        fun makeEqualBoxBtn(iconRes: Int, label: String, hasEndMargin: Boolean = true, onClick: () -> Unit): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(4), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(56),
                    1f
                ).apply {
                    if (hasEndMargin) marginEnd = dp(6)
                }
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(19), dp(19)).apply {
                        bottomMargin = dp(4)
                    }
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    includeFontPadding = false
                })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }

        fun makeEqualPillBtn(iconRes: Int, label: String, hasEndMargin: Boolean = true, onClick: () -> Unit): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(10), dp(8), dp(10), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(38),
                    1f
                ).apply {
                    if (hasEndMargin) marginEnd = dp(6)
                }
                addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                        marginEnd = dp(6)
                    }
                })
                addView(TextView(context).apply {
                    text = label
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    includeFontPadding = false
                })
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            }
        }

        // Symmetrical top action grid (in-tool Undo/Redo removed — main toolbar Undo/Redo controls this session)
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }

        val brushSubRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
        }

        // Symmetrical Detection Mode card matching GradientCrop / 3D Shadow section cards
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Detected elements selector row (shown after detection returns regions)
        val regionScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
            }
        }
        val regionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        regionScroll.addView(regionRow)

        lateinit var btnAutoRemove: LinearLayout
        lateinit var btnBrushToggle: LinearLayout
        lateinit var btnErase: LinearLayout
        lateinit var btnRestore: LinearLayout
        lateinit var btnMask: LinearLayout
        lateinit var btnInvert: LinearLayout

        val modeChips = LinkedHashMap<String, TextView>()
        val sliderWrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun rebuildRegionChips() {
            regionRow.removeAllViews()
            if (detectedRegions.isEmpty()) {
                regionScroll.visibility = View.GONE
                return
            }
            regionScroll.visibility = View.VISIBLE
            val allSelected = selectedRegionIds.size == detectedRegions.size
            val allChip = TextView(context).apply {
                text = "All (${detectedRegions.size})"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(6) }
                styleChip(this, allSelected)
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    selectedRegionIds.clear()
                    detectedRegions.forEach { selectedRegionIds.add(it.id) }
                    canvasStage.applyAutoBgRegionsImpl(detectedRegions, selectedRegionIds, applyTransparentNow = true)
                    rebuildRegionChips()
                }
            }
            regionRow.addView(allChip)

            for (r in detectedRegions) {
                val active = r.id in selectedRegionIds
                val chip = TextView(context).apply {
                    text = r.label
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = dp(6) }
                    styleChip(this, active)
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                        if (r.id in selectedRegionIds && selectedRegionIds.size > 1) {
                            selectedRegionIds.remove(r.id)
                        } else if (r.id !in selectedRegionIds) {
                            selectedRegionIds.add(r.id)
                        } else {
                            selectedRegionIds.clear()
                            detectedRegions.forEach { selectedRegionIds.add(it.id) }
                        }
                        canvasStage.applyAutoBgRegionsImpl(detectedRegions, selectedRegionIds, applyTransparentNow = true)
                        rebuildRegionChips()
                    }
                }
                regionRow.addView(chip)
            }
        }

        fun syncButtons() {
            val running = canvasStage.isAutoBgRunning
            btnAutoRemove.isEnabled = !running
            btnAutoRemove.alpha = if (running) 0.55f else 1f
            (btnAutoRemove.getChildAt(1) as? TextView)?.text = if (running) "Working" else "Auto"
            styleBoxBtn(btnAutoRemove, !brushModeOn || running)

            (btnBrushToggle.getChildAt(1) as? TextView)?.text = if (brushModeOn) "Brush ON" else "Brush"
            styleBoxBtn(btnBrushToggle, brushModeOn)

            brushSubRow.visibility = if (brushModeOn) View.VISIBLE else View.GONE
            stylePillBtn(btnErase, brushModeOn && canvasStage.cutoutMode == CutoutEngine.CutoutMode.BRUSH_ERASE, danger = true)
            stylePillBtn(btnRestore, brushModeOn && canvasStage.cutoutMode == CutoutEngine.CutoutMode.BRUSH_RESTORE)

            val maskOn = canvasStage.cutoutOverlayVisible
            (btnMask.getChildAt(1) as? TextView)?.text = if (maskOn) "Hide Mask" else "Show Mask"
            styleBoxBtn(btnMask, maskOn)
            styleBoxBtn(btnInvert, false)

            for ((key, tv) in modeChips) {
                styleChip(tv, key == detectMode)
            }
        }

        fun renderSliders() {
            sliderWrap.removeAllViews()
            if (brushModeOn) {
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Brush Size",
                    min = 6,
                    max = 150,
                    current = canvasStage.cutoutBrushRadius.roundToInt().coerceIn(6, 150),
                    formatValue = { "${it}px" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    canvasStage.cutoutBrushRadius = v.toFloat()
                    cancelHideBrushPreview()
                    canvasStage.showBrushCenterPreview(v * 2f, "$v px")
                    scheduleHideBrushPreview()
                }
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Hardness",
                    min = 10,
                    max = 100,
                    current = canvasStage.cutoutBrushHardness.coerceIn(10, 100),
                    formatValue = { "$it%" },
                    onStopTracking = { scheduleHideBrushPreview() }
                ) { v ->
                    canvasStage.cutoutBrushHardness = v.coerceIn(10, 100)
                    cancelHideBrushPreview()
                    canvasStage.showBrushCenterPreview(canvasStage.cutoutBrushRadius * 2f, "Hardness $v%")
                    scheduleHideBrushPreview()
                }
            } else {
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Feather",
                    min = 0,
                    max = 40,
                    current = canvasStage.cutoutFeather.coerceIn(0, 40),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(featherPx = v, contrastPct = 0)
                }
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Expand",
                    min = 0,
                    max = 25,
                    current = expandVal,
                    formatValue = { "${it}px" }
                ) { v ->
                    expandVal = v.coerceIn(0, 25)
                    canvasStage.updateCutoutModifiers(expandPx = expandVal - contractVal, contrastPct = 0)
                }
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Contract",
                    min = 0,
                    max = 25,
                    current = contractVal,
                    formatValue = { "${it}px" }
                ) { v ->
                    contractVal = v.coerceIn(0, 25)
                    canvasStage.updateCutoutModifiers(expandPx = expandVal - contractVal, contrastPct = 0)
                }
                addTzPhotoEditSlider(
                    parent = sliderWrap,
                    label = "Smooth",
                    min = 0,
                    max = 25,
                    current = canvasStage.cutoutSmooth.coerceIn(0, 25),
                    formatValue = { "${it}px" }
                ) { v ->
                    canvasStage.updateCutoutModifiers(smoothPx = v, contrastPct = 0)
                }
            }
        }

        fun triggerAutoDetect() {
            if (!canvasStage.hasCutoutSession()) {
                Toast.makeText(context, "Preparing image...", Toast.LENGTH_SHORT).show()
                return
            }
            if (canvasStage.isAutoBgRunning) return
            canvasStage.cutoutLiveBgRemoval = true
            canvasStage.setCutoutRubylithOverlay(true)
            canvasStage.cutoutOverlayVisible = true
            canvasStage.detectAutoBgRegionsImpl(
                mode = detectMode,
                applyTransparentNow = true,
                onStart = {
                    syncButtons()
                    canvasStage.invalidate()
                },
                onComplete = { regions, _ ->
                    if (!body.isAttachedToWindow) return@detectAutoBgRegionsImpl
                    if (regions.isEmpty()) {
                        Toast.makeText(context, "Detection failed — toggle Brush to refine", Toast.LENGTH_SHORT).show()
                    } else {
                        detectedRegions = regions
                        selectedRegionIds.clear()
                        regions.forEach { selectedRegionIds.add(it.id) }
                        if (canvasStage.cutoutFeather == 0 && canvasStage.cutoutSmooth == 0 && detectMode != "box") {
                            canvasStage.updateCutoutModifiers(featherPx = 1, smoothPx = 1, contrastPct = 0)
                            renderSliders()
                        }
                        rebuildRegionChips()
                    }
                    syncButtons()
                }
            )
        }

        btnAutoRemove = makeEqualBoxBtn(R.drawable.ic_auto_select, "Auto") {
            brushModeOn = false
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.AUTO_SELECT
            canvasStage.hideBrushCenterPreview()
            renderSliders()
            syncButtons()
            triggerAutoDetect()
        }
        btnBrushToggle = makeEqualBoxBtn(R.drawable.ic_draw, "Brush") {
            brushModeOn = !brushModeOn
            if (brushModeOn) {
                if (canvasStage.cutoutMode != CutoutEngine.CutoutMode.BRUSH_ERASE &&
                    canvasStage.cutoutMode != CutoutEngine.CutoutMode.BRUSH_RESTORE
                ) {
                    canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
                }
            } else {
                canvasStage.cutoutMode = CutoutEngine.CutoutMode.AUTO_SELECT
                canvasStage.hideBrushCenterPreview()
            }
            renderSliders()
            syncButtons()
        }
        btnMask = makeEqualBoxBtn(R.drawable.ic_eye, "Hide Mask") {
            canvasStage.cutoutOverlayVisible = !canvasStage.cutoutOverlayVisible
            syncButtons()
        }
        btnInvert = makeEqualBoxBtn(R.drawable.ic_invert, "Invert", hasEndMargin = false) {
            canvasStage.invertCutoutSelection()
            syncButtons()
        }

        btnErase = makeEqualPillBtn(R.drawable.ic_eraser, "Erase") {
            brushModeOn = true
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_ERASE
            renderSliders()
            syncButtons()
        }
        btnRestore = makeEqualPillBtn(R.drawable.ic_draw, "Restore", hasEndMargin = false) {
            brushModeOn = true
            canvasStage.cutoutMode = CutoutEngine.CutoutMode.BRUSH_RESTORE
            renderSliders()
            syncButtons()
        }

        actionRow.addView(btnAutoRemove)
        actionRow.addView(btnBrushToggle)
        actionRow.addView(btnMask)
        actionRow.addView(btnInvert)

        brushSubRow.addView(btnErase)
        brushSubRow.addView(btnRestore)

        val modeSpecs = listOf(
            "subject" to "Subject",
            "box" to "Box / Edges",
            "elements" to "Elements"
        )
        modeSpecs.forEachIndexed { idx, (key, label) ->
            val tv = TextView(context).apply {
                text = label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setPadding(dp(6), dp(8), dp(6), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply {
                    if (idx < modeSpecs.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    if (detectMode != key) {
                        detectMode = key
                        brushModeOn = false
                        canvasStage.cutoutMode = CutoutEngine.CutoutMode.AUTO_SELECT
                        renderSliders()
                        syncButtons()
                        triggerAutoDetect()
                    }
                }
            }
            modeChips[key] = tv
            modeRow.addView(tv)
        }

        val actionCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        (actionRow.layoutParams as? LinearLayout.LayoutParams)?.bottomMargin = 0
        (brushSubRow.layoutParams as? LinearLayout.LayoutParams)?.apply {
            topMargin = dp(6)
            bottomMargin = 0
        }
        actionCard.addView(actionRow)
        actionCard.addView(brushSubRow)
        leftCol.addView(actionCard)

        // Grouped detection mode & detected items card matching GradientCrop / 3D Shadow styling
        val detectGroup = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        detectGroup.addView(modeRow)
        detectGroup.addView(regionScroll)
        leftCol.addView(detectGroup)

        // Flat sliders below with clean Mask-style spacing
        leftCol.addView(sliderWrap)

        syncButtons()
        renderSliders()

        val tryStartAutoDetect = {
            if (body.isAttachedToWindow &&
                canvasStage.hasCutoutSession() &&
                !canvasStage.hasCutoutImageChanges() &&
                !canvasStage.hasCutoutSelection() &&
                !canvasStage.isAutoBgRunning
            ) {
                triggerAutoDetect()
            }
        }
        if (canvasStage.hasCutoutSession()) {
            body.post { tryStartAutoDetect() }
        } else {
            canvasStage.onCutoutSessionReady = {
                tryStartAutoDetect()
            }
        }
    }
}
