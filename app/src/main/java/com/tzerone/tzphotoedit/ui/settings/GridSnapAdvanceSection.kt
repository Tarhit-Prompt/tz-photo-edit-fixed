package com.tzerone.tzphotoedit.ui

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.AdvancedGridMath
import com.tzerone.tzphotoedit.engine.GridGuideMath
import com.tzerone.tzphotoedit.model.AdvancedGridConfig
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.GridState
import kotlin.math.abs
import kotlin.math.roundToInt


internal fun buildGridSnapAdvanceSection(
    ui: SettingsTabUiContext,
    advanceContainer: LinearLayout,
    curAppSettings: AppSettingsData,
    curGrid: GridState,
    swGridOverlay: TzStretchSwitch,
    onEnableAdvEngineCreated: (TzStretchSwitch) -> Unit,
    addCardIntSlider: (LinearLayout, String, Int, Int, Int, Int, String, Boolean, (Int) -> Unit) -> ((Int) -> Unit)
): (AppSettingsData, GridState) -> Unit {
    val context = ui.context
    val callbacks = ui.callbacks
    val dp = ui.dp
    val makeSectionLabel = ui.makeSectionLabel
    val makeSectionCard = ui.makeSectionCard
    val addSwitchRow = ui.addSwitchRow
    val makeActionButton = ui.makeActionButton
    val themeRefreshHooks = ui.themeRefreshHooks
    lateinit var syncAdvanceGridUi: (AppSettingsData, GridState) -> Unit
    lateinit var swEnableAdvEngine: TzStretchSwitch

    // =========================================================================
    // SUB-SECTION 2: ADVANCE GRID (Full port of TZ Photo Edit.html Grid Engine)
    // =========================================================================
    fun applyAdvGrid(enableEngine: Boolean? = null, gridEnabled: Boolean? = null, transform: (AdvancedGridConfig) -> AdvancedGridConfig) {
        val curProjGrid = callbacks.getProject().grid
        val nextAdv = transform(curProjGrid.advancedGrid).normalized()
        val nextGrid = curProjGrid.copy(
            enabled = gridEnabled ?: curProjGrid.enabled,
            advancedGrid = nextAdv
        )
        val updatedSettings = AppSettingsStore.update(context) {
            it.copy(
                advancedGridTool = enableEngine ?: it.advancedGridTool,
                defaultAdvancedGrid = nextAdv
            )
        }
        callbacks.onSettingsChanged(updatedSettings)
        callbacks.onUpdateGrid(nextGrid, false)
        syncAdvanceGridUi(updatedSettings, nextGrid)
    }

    // Helper for segmented button row
    fun <T> makeSegmentedRow(
        items: List<Pair<String, T>>,
        onSelect: (T) -> Unit
    ): Pair<LinearLayout, (T) -> Unit> {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(6) }
        }
        val btns = ArrayList<Pair<T, TextView>>(items.size)
        var currentVal: T? = null
        fun paintBtns(d: Boolean) {
            for ((v, tv) in btns) {
                val active = v == currentVal
                tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
                tv.setTextColor(if (active) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
            }
        }
        for ((idx, pair) in items.withIndex()) {
            val (lbl, value) = pair
            val tv = TextView(context).apply {
                text = lbl
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < items.lastIndex) marginEnd = dp(4)
                }
                setOnClickListener {
                    if (!ui.syncingGridUi) onSelect(value)
                }
            }
            row.addView(tv)
            btns.add(value to tv)
        }
        themeRefreshHooks.add { d -> paintBtns(d) }
        return row to { v: T ->
            currentVal = v
            paintBtns(ui.isDark())
        }
    }

    fun makeSubLabel(textStr: String): TextView {
        return TextView(context).apply {
            text = textStr
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(2), dp(6), dp(2), dp(2))
        }.also { tv ->
            themeRefreshHooks.add { d -> tv.setTextColor(ThemeManager.textSecondary(d)) }
        }
    }

    val advanceToggleCard = makeSectionCard()
    swEnableAdvEngine = addSwitchRow(
        advanceToggleCard,
        "Advance Grid",
        "Enable 9-mode Advance Grid",
        curAppSettings.advancedGridTool,
        false
    ) { checked ->
        if (!ui.syncingGridUi) {
            // Always keep one grid mode active: turning Advance OFF auto-enables Normal Grid
            val enableAdv = checked
            val updated = AppSettingsStore.update(context) { it.copy(advancedGridTool = enableAdv) }
            val nextG = callbacks.getProject().grid.copy(enabled = true)
            callbacks.onSettingsChanged(updated)
            callbacks.onUpdateGrid(nextG, false)
            ui.syncingGridUi = true
            if (swGridOverlay.isChecked != !updated.advancedGridTool) {
                swGridOverlay.setCheckedAnimatedSilently(!updated.advancedGridTool)
            }
            ui.syncingGridUi = false
            syncAdvanceGridUi(updated, nextG)
        }
    }
    advanceContainer.addView(advanceToggleCard)

    // Card 1: Grid Engine
    advanceContainer.addView(makeSectionLabel("GRID ENGINE"))
    val engineCard = makeSectionCard()

    val engineHeaderRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(8), dp(2), dp(6))
    }
    val tvAdvInfoPill = TextView(context).apply {
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(10), dp(4), dp(10), dp(4))
        isSingleLine = true
    }
    val headerSpacer = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }
    engineHeaderRow.addView(tvAdvInfoPill)
    engineHeaderRow.addView(headerSpacer)
    engineCard.addView(engineHeaderRow)
    themeRefreshHooks.add { d ->
        tvAdvInfoPill.background = ThemeManager.pillDrawable(context, d, active = true, radiusDp = 20)
        tvAdvInfoPill.setTextColor(ThemeManager.textPrimary(d))
    }
    val swAdvShowGrid = addSwitchRow(
        engineCard,
        "Show Grid",
        "Display active grid overlay on artboard",
        curGrid.enabled,
        true
    ) { checked ->
        if (!ui.syncingGridUi) {
            callbacks.onUpdateGrid(callbacks.getProject().grid.copy(enabled = checked), false)
        }
    }
    val swAdvRulers = addSwitchRow(
        engineCard,
        "Pixel Rulers",
        "Show top and left coordinate rulers",
        curGrid.advancedGrid.rulers,
        true
    ) { checked ->
        if (!ui.syncingGridUi) {
            applyAdvGrid { it.copy(rulers = checked) }
        }
    }

    // 3x3 Mode Grid
    val modeItems = listOf(
        Triple("▦", "Symmetrical", AdvancedGridConfig.MODE_DIVISIONS),
        Triple("⊞", "Pixel Size", AdvancedGridConfig.MODE_SIZE),
        Triple("△", "Isometric", AdvancedGridConfig.MODE_ISOMETRIC),
        Triple("φ", "Golden φ", AdvancedGridConfig.MODE_GOLDEN),
        Triple("◎", "Radial Polar", AdvancedGridConfig.MODE_RADIAL),
        Triple("⬡", "Hexagonal", AdvancedGridConfig.MODE_HEX),
        Triple("ƒ", "Fibonacci", AdvancedGridConfig.MODE_FIBONACCI),
        Triple("⌖", "Perspective", AdvancedGridConfig.MODE_PERSPECTIVE),
        Triple("⌸", "Swiss", AdvancedGridConfig.MODE_SWISS)
    )
    val modeGridWrap = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(8), 0, dp(6))
    }
    val modeBtns = ArrayList<Triple<String, LinearLayout, Pair<TextView, TextView>>>(9)
    var currentAdvMode = curGrid.advancedGrid.mode
    fun paintModeButtons(d: Boolean) {
        for ((mId, cell, tvs) in modeBtns) {
            val active = mId == currentAdvMode
            cell.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 10)
            tvs.first.setTextColor(ThemeManager.textPrimary(d))
            tvs.second.setTextColor(if (active) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
        }
    }
    for (rowIdx in 0 until 3) {
        val r = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = if (rowIdx < 2) dp(6) else 0 }
        }
        for (colIdx in 0 until 3) {
            val (icTxt, lbl, mId) = modeItems[rowIdx * 3 + colIdx]
            val cell = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (colIdx < 2) marginEnd = dp(6)
                }
                setOnClickListener {
                    if (!ui.syncingGridUi) {
                        applyAdvGrid(enableEngine = true, gridEnabled = true) { it.copy(mode = mId) }
                    }
                }
            }
            val tvIc = TextView(context).apply {
                text = icTxt
                textSize = 15f
                gravity = Gravity.CENTER
            }
            val tvLbl = TextView(context).apply {
                text = lbl
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(0, dp(2), 0, 0)
            }
            cell.addView(tvIc)
            cell.addView(tvLbl)
            r.addView(cell)
            modeBtns.add(Triple(mId, cell, tvIc to tvLbl))
        }
        modeGridWrap.addView(r)
    }
    themeRefreshHooks.add { d -> paintModeButtons(d) }
    engineCard.addView(modeGridWrap)
    advanceContainer.addView(engineCard)

    // Card 2: Geometry & Density (dynamic per mode)
    advanceContainer.addView(makeSectionLabel("GEOMETRY & DENSITY"))
    val geoCard = makeSectionCard()

    // 2a. Divisions (Symmetrical)
    val divBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val presetBtns = ArrayList<Pair<Int, TextView>>()
    var curColsPreset = curGrid.advancedGrid.cols
    var curRowsPreset = curGrid.advancedGrid.rows
    fun paintPresets(d: Boolean) {
        for ((v, tv) in presetBtns) {
            val active = curColsPreset == v && curRowsPreset == v
            tv.background = ThemeManager.pillDrawable(context, d, active = active, radiusDp = 8)
            tv.setTextColor(if (active) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
        }
    }
    for (pRow in 0 until 2) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = if (pRow == 0) dp(6) else dp(4) }
        }
        for (pCol in 0 until 4) {
            val v = AdvancedGridConfig.DIVISION_PRESETS[pRow * 4 + pCol]
            val tv = TextView(context).apply {
                text = "${v}×${v}"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(7), dp(4), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (pCol < 3) marginEnd = dp(4)
                }
                setOnClickListener {
                    if (!ui.syncingGridUi) {
                        applyAdvGrid { it.copy(cols = v, rows = v) }
                    }
                }
            }
            row.addView(tv)
            presetBtns.add(v to tv)
        }
        divBox.addView(row)
    }
    themeRefreshHooks.add { d -> paintPresets(d) }

    val swAdvLink = addSwitchRow(
        divBox,
        "Sync Columns & Rows",
        "Keep columns and rows locked together",
        curGrid.advancedGrid.linkColsRows,
        true
    ) { checked ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(linkColsRows = checked) }
    }
    divBox.addView(makeSubLabel("Subdivisions (Minor Lines)"))
    val (subRow, setSubSeg) = makeSegmentedRow(
        listOf("Off" to 1, "2×" to 2, "4×" to 4)
    ) { sub -> applyAdvGrid { it.copy(subdiv = sub) } }
    divBox.addView(subRow)

    val setAdvCols = addCardIntSlider(divBox, "Columns", 2, 64, curGrid.advancedGrid.cols, 1, "", true) { v ->
        applyAdvGrid { cfg -> if (cfg.linkColsRows) cfg.copy(cols = v, rows = v) else cfg.copy(cols = v) }
    }
    val setAdvRows = addCardIntSlider(divBox, "Rows", 2, 64, curGrid.advancedGrid.rows, 1, "", false) { v ->
        applyAdvGrid { cfg -> if (cfg.linkColsRows) cfg.copy(cols = v, rows = v) else cfg.copy(rows = v) }
    }
    geoCard.addView(divBox)

    // 2b. Pixel Size
    val sizeBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val setAdvSize = addCardIntSlider(sizeBox, "Cell Size", 8, 400, curGrid.advancedGrid.size, 1, " px", true) { v ->
        applyAdvGrid { it.copy(size = v) }
    }
    val setAdvMajor = addCardIntSlider(sizeBox, "Major Line Every", 2, 10, curGrid.advancedGrid.majorEvery, 1, "", false) { v ->
        applyAdvGrid { it.copy(majorEvery = v) }
    }
    geoCard.addView(sizeBox)

    // 2c. Isometric
    val isoBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    isoBox.addView(makeSubLabel("Projection Angle"))
    val (isoAngRow, setIsoAngSeg) = makeSegmentedRow(
        listOf("26.6° (2:1)" to 26.565f, "30° Iso" to 30f, "35° Steep" to 35f)
    ) { ang -> applyAdvGrid { it.copy(isoAngle = ang) } }
    isoBox.addView(isoAngRow)
    val setAdvIsoSize = addCardIntSlider(isoBox, "Isometric Spacing", 16, 240, curGrid.advancedGrid.isoSize, 1, " px", false) { v ->
        applyAdvGrid { it.copy(isoSize = v) }
    }
    geoCard.addView(isoBox)

    // 2d. Golden Ratio
    val goldenBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val swAdvSpiral = addSwitchRow(
        goldenBox,
        "Golden Spiral Curve",
        "Overlay recursive Fibonacci arc spiral",
        curGrid.advancedGrid.spiral,
        true
    ) { checked ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(spiral = checked) }
    }
    goldenBox.addView(makeSubLabel("Spiral Anchor Corner"))
    val (spiralRow, setSpiralCornerSeg) = makeSegmentedRow(
        listOf("TL" to 0, "TR" to 1, "BR" to 2, "BL" to 3)
    ) { sc -> applyAdvGrid { it.copy(spiralCorner = sc) } }
    goldenBox.addView(spiralRow)
    geoCard.addView(goldenBox)

    // 2e. Radial Polar
    val radialBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val setAdvRings = addCardIntSlider(radialBox, "Concentric Rings", 2, 24, curGrid.advancedGrid.rings, 1, "", true) { v ->
        applyAdvGrid { it.copy(rings = v) }
    }
    val setAdvSpokes = addCardIntSlider(radialBox, "Radial Spokes", 4, 36, curGrid.advancedGrid.spokes, 2, "", false) { v ->
        applyAdvGrid { it.copy(spokes = v) }
    }
    geoCard.addView(radialBox)

    // 2f. Hexagonal
    val hexBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    hexBox.addView(makeSubLabel("Hex Orientation"))
    val (hexOriRow, setHexOriSeg) = makeSegmentedRow(
        listOf("Flat Top" to AdvancedGridConfig.HEX_FLAT, "Pointy Top" to AdvancedGridConfig.HEX_POINTY)
    ) { ori -> applyAdvGrid { it.copy(hexOri = ori) } }
    hexBox.addView(hexOriRow)
    val setAdvHexSize = addCardIntSlider(hexBox, "Hex Radius", 16, 200, curGrid.advancedGrid.hexSize, 1, " px", false) { v ->
        applyAdvGrid { it.copy(hexSize = v) }
    }
    geoCard.addView(hexBox)

    // 2g. Fibonacci
    val fibBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val swAdvFibMirror = addSwitchRow(
        fibBox,
        "Mirror Both Axes",
        "Symmetrically mirror harmonic lines across center",
        curGrid.advancedGrid.fibMirror,
        true
    ) { checked ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(fibMirror = checked) }
    }
    val setAdvFibSteps = addCardIntSlider(fibBox, "Harmonic Steps", 3, 9, curGrid.advancedGrid.fibSteps, 1, "", false) { v ->
        applyAdvGrid { it.copy(fibSteps = v) }
    }
    geoCard.addView(fibBox)

    // 2h. Perspective
    val perspBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    perspBox.addView(makeSubLabel("Vanishing Points"))
    val (vpRow, setPerspPtsSeg) = makeSegmentedRow(
        listOf("1-Point Center" to 1, "2-Point Horizon" to 2)
    ) { pts -> applyAdvGrid { it.copy(perspPts = pts) } }
    perspBox.addView(vpRow)
    val setAdvHorizon = addCardIntSlider(perspBox, "Horizon Height", 5, 95, curGrid.advancedGrid.horizon, 1, "%", true) { v ->
        applyAdvGrid { it.copy(horizon = v) }
    }
    val setAdvRays = addCardIntSlider(perspBox, "Ray Density", 6, 36, curGrid.advancedGrid.rays, 2, "", false) { v ->
        applyAdvGrid { it.copy(rays = v) }
    }
    geoCard.addView(perspBox)

    // 2i. Swiss Hairline
    val swissBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    val setAdvSwissV = addCardIntSlider(swissBox, "Vertical Divisions", 2, 16, curGrid.advancedGrid.swissV, 1, "", true) { v ->
        applyAdvGrid { it.copy(swissV = v) }
    }
    val setAdvSwissBase = addCardIntSlider(swissBox, "Baseline Rhythm", 16, 160, curGrid.advancedGrid.swissBase, 1, " px", false) { v ->
        applyAdvGrid { it.copy(swissBase = v) }
    }
    geoCard.addView(swissBox)
    advanceContainer.addView(geoCard)

    // Card 3: Style & Guides
    advanceContainer.addView(makeSectionLabel("STYLE & GUIDES"))
    val styleCard = makeSectionCard()

    val advColorRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(10), dp(2), dp(10))
    }
    val advColorCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val tvAdvColorTitle = TextView(context).apply {
        text = "Grid Color"
        textSize = 13.5f
        typeface = Typeface.DEFAULT_BOLD
    }
    val tvAdvColorHex = TextView(context).apply {
        textSize = 11f
    }
    advColorCol.addView(tvAdvColorTitle)
    advColorCol.addView(tvAdvColorHex)
    val advColorSwatch = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(38), dp(26))
    }
    fun updateAdvColorSwatch(color: Int, d: Boolean) {
        advColorSwatch.background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(7).toFloat()
            setStroke(dp(1), ThemeManager.borderColor(d))
        }
        tvAdvColorHex.text = String.format("#%06X", 0xFFFFFF and color)
    }
    advColorRow.addView(advColorCol)
    advColorRow.addView(advColorSwatch)
    advColorRow.setOnClickListener {
        val prev = callbacks.getProject().grid.advancedGrid
        ColorAndGradientDialogs.showColorPickerDialog(
            context = context,
            initialColor = prev.color,
            project = callbacks.getProject(),
            allowImportExport = false,
            onLiveChange = { c ->
                updateAdvColorSwatch(c, ui.isDark())
                applyAdvGrid { it.copy(color = c) }
            },
            onCancel = {
                updateAdvColorSwatch(prev.color, ui.isDark())
                applyAdvGrid { prev }
            },
            isNested = true,
            nestedMatchHeight = ThemeManager.standardPopupDialogHeight(context)
        ) { picked ->
            updateAdvColorSwatch(picked, ui.isDark())
            applyAdvGrid { it.copy(color = picked) }
        }
    }
    styleCard.addView(advColorRow)
    themeRefreshHooks.add { d ->
        tvAdvColorTitle.setTextColor(ThemeManager.textPrimary(d))
        tvAdvColorHex.setTextColor(ThemeManager.textSecondary(d))
        updateAdvColorSwatch(callbacks.getProject().grid.advancedGrid.color, d)
    }

    styleCard.addView(makeSubLabel("Pattern Style"))
    val (styleSegRow, setStyleSeg) = makeSegmentedRow(
        listOf(
            "Lines" to AdvancedGridConfig.STYLE_LINES,
            "Dots" to AdvancedGridConfig.STYLE_DOTS,
            "Crosses" to AdvancedGridConfig.STYLE_CROSS,
            "Dashed" to AdvancedGridConfig.STYLE_DASHED
        )
    ) { st -> applyAdvGrid { it.copy(style = st) } }
    styleCard.addView(styleSegRow)

    styleCard.addView(makeSubLabel("Center Line Color"))
    val (centerColRow, setCenterColSeg) = makeSegmentedRow(
        listOf(
            "Match Grid" to AdvancedGridConfig.CENTER_COLOR_GRID,
            "Accent Color" to AdvancedGridConfig.CENTER_COLOR_ACCENT
        )
    ) { cc -> applyAdvGrid { it.copy(centerColor = cc) } }
    styleCard.addView(centerColRow)

    val swAdvCenterLines = addSwitchRow(styleCard, "Center Lines", "Crisp horizontal & vertical center crosshair", curGrid.advancedGrid.centerLines, true) { c ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(centerLines = c) }
    }
    val swAdvDiagonals = addSwitchRow(styleCard, "Diagonals (X)", "Corner-to-corner composition diagonals", curGrid.advancedGrid.diagonals, true) { c ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(diagonals = c) }
    }
    val swAdvBorder = addSwitchRow(styleCard, "Outer Border", "Highlight artboard outer frame", curGrid.advancedGrid.border, true) { c ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(border = c) }
    }
    val swAdvSafeMargin = addSwitchRow(styleCard, "Safe Margin (5%)", "Dashed inner safe-area frame", curGrid.advancedGrid.safeMargin, true) { c ->
        if (!ui.syncingGridUi) applyAdvGrid { it.copy(safeMargin = c) }
    }

    val setAdvOpacity = addCardIntSlider(styleCard, "Opacity", 5, 100, curGrid.advancedGrid.opacity, 1, "%", true) { v ->
        applyAdvGrid { it.copy(opacity = v) }
    }

    // Line Weight slider (0.5 to 3.0 step 0.25 -> 0..10)
    val lwBox = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(2), dp(8), dp(2), dp(8))
    }
    val lwTop = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val tvLwLbl = TextView(context).apply {
        text = "Line Weight"
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val tvLwVal = TextView(context).apply {
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
    }
    lwTop.addView(tvLwLbl)
    lwTop.addView(tvLwVal)
    val sbLw = SeekBar(context).apply {
        max = 10
        minimumHeight = 0
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(28))
    }
    fun formatLw(w: Float): String {
        return if (abs(w - w.roundToInt()) < 0.01f) "${w.roundToInt()} px" else "$w px"
    }
    sbLw.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            val w = 0.5f + p * 0.25f
            tvLwVal.text = formatLw(w)
            if (fromUser && !ui.syncingGridUi) {
                applyAdvGrid { it.copy(lineWidth = w) }
            }
        }
        override fun onStartTrackingTouch(s: SeekBar?) = Unit
        override fun onStopTrackingTouch(s: SeekBar?) = Unit
    })
    lwBox.addView(lwTop)
    lwBox.addView(sbLw)
    styleCard.addView(lwBox)
    themeRefreshHooks.add { d ->
        tvLwLbl.setTextColor(ThemeManager.textPrimary(d))
        tvLwVal.setTextColor(ThemeManager.textPrimary(d))
        ThemeManager.applySeekBarTheme(sbLw, d)
    }
    advanceContainer.addView(styleCard)

    val btnResetAdvance = makeActionButton("Reset to default", false, 0) {
        DialogUiHelpers.showConfirmDialog(
            context = context,
            title = "Confirmation :",
            message = "Are you sure you want to reset Advance Grid settings to default?",
            isNested = true
        ) {
            val defAdv = AdvancedGridConfig()
            applyAdvGrid(enableEngine = true, gridEnabled = true) { defAdv }
            Toast.makeText(context, "Restored default Advance Grid settings", Toast.LENGTH_SHORT).show()
        }
    }
    advanceContainer.addView(btnResetAdvance)

    val modeVisibilityMap = mapOf(
        AdvancedGridConfig.MODE_DIVISIONS to divBox,
        AdvancedGridConfig.MODE_SIZE to sizeBox,
        AdvancedGridConfig.MODE_ISOMETRIC to isoBox,
        AdvancedGridConfig.MODE_GOLDEN to goldenBox,
        AdvancedGridConfig.MODE_RADIAL to radialBox,
        AdvancedGridConfig.MODE_HEX to hexBox,
        AdvancedGridConfig.MODE_FIBONACCI to fibBox,
        AdvancedGridConfig.MODE_PERSPECTIVE to perspBox,
        AdvancedGridConfig.MODE_SWISS to swissBox
    )

    syncAdvanceGridUi = { s, g ->
        val wasSync = ui.syncingGridUi
        ui.syncingGridUi = true
        val cfg = g.advancedGrid.normalized()
        val ab = callbacks.getProject().activeArtboard()
        tvAdvInfoPill.text = AdvancedGridMath.formatInfoLabel(ab.width.toFloat(), ab.height.toFloat(), cfg)
        if (swEnableAdvEngine.isChecked != s.advancedGridTool) swEnableAdvEngine.setCheckedSilently(s.advancedGridTool)
        swAdvShowGrid.setCheckedSilently(g.enabled)
        swAdvRulers.setCheckedSilently(cfg.rulers)
        currentAdvMode = cfg.mode
        paintModeButtons(ui.isDark())
        modeVisibilityMap.forEach { (k, v) -> v.visibility = if (k == cfg.mode) View.VISIBLE else View.GONE }
        curColsPreset = cfg.cols
        curRowsPreset = cfg.rows
        paintPresets(ui.isDark())
        swAdvLink.setCheckedSilently(cfg.linkColsRows)
        setSubSeg(cfg.subdiv)
        setAdvCols(cfg.cols)
        setAdvRows(cfg.rows)
        setAdvSize(cfg.size)
        setAdvMajor(cfg.majorEvery)
        setIsoAngSeg(
            when {
                abs(cfg.isoAngle - 26.565f) < 1.5f -> 26.565f
                abs(cfg.isoAngle - 35f) < 1.5f -> 35f
                else -> 30f
            }
        )
        setAdvIsoSize(cfg.isoSize)
        swAdvSpiral.setCheckedSilently(cfg.spiral)
        setSpiralCornerSeg(cfg.spiralCorner)
        setAdvRings(cfg.rings)
        setAdvSpokes(cfg.spokes)
        setHexOriSeg(cfg.hexOri)
        setAdvHexSize(cfg.hexSize)
        swAdvFibMirror.setCheckedSilently(cfg.fibMirror)
        setAdvFibSteps(cfg.fibSteps)
        setPerspPtsSeg(cfg.perspPts)
        setAdvHorizon(cfg.horizon)
        setAdvRays(cfg.rays)
        setAdvSwissV(cfg.swissV)
        setAdvSwissBase(cfg.swissBase)
        updateAdvColorSwatch(cfg.color, ui.isDark())
        setStyleSeg(cfg.style)
        setCenterColSeg(cfg.centerColor)
        swAdvCenterLines.setCheckedSilently(cfg.centerLines)
        swAdvDiagonals.setCheckedSilently(cfg.diagonals)
        swAdvBorder.setCheckedSilently(cfg.border)
        swAdvSafeMargin.setCheckedSilently(cfg.safeMargin)
        setAdvOpacity(cfg.opacity)
        sbLw.progress = ((cfg.lineWidth - 0.5f) / 0.25f).roundToInt().coerceIn(0, 10)
        tvLwVal.text = formatLw(cfg.lineWidth)
        ui.syncingGridUi = wasSync
    }


    onEnableAdvEngineCreated(swEnableAdvEngine)
    return syncAdvanceGridUi
}
