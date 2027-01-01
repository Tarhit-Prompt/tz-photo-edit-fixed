package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.applyGuideCount
import com.tzerone.tzphotoedit.view.deleteSelectedGuide
import com.tzerone.tzphotoedit.view.getSelectedGuidePosition
import com.tzerone.tzphotoedit.view.getViewportMetrics
import com.tzerone.tzphotoedit.view.setSelectedGuidePosition

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.showGridSnapSettingsDialogImpl
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.StickerDialog
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min
import kotlin.math.roundToInt

internal fun MainActivity.syncGridOverlayStateImpl() {
    if (!isBindingInitialized) return
    val hasRulers = project.grid.advancedGrid.rulers
    if (!project.grid.enabled && !hasRulers && binding.gridOverlayView.visibility != View.VISIBLE) return
    val advancedGrid = cachedAdvancedGridTool ?: AppSettingsStore.get(this).advancedGridTool.also {
        cachedAdvancedGridTool = it
    }
    val metrics = binding.canvasStage.getViewportMetrics()
    val dark = ThemeManager.isDark(this)
    binding.gridOverlayView.updateState(
        grid = project.grid,
        advancedGridTool = advancedGrid,
        stageLeft = metrics[0],
        stageTop = metrics[1],
        baseScale = metrics[2],
        artboardWidth = metrics[3],
        artboardHeight = metrics[4],
        guideHighlightColor = ThemeManager.accentPrimary(dark),
        isDark = dark
    )
}



/**
 * Bottom-docked, compact & symmetrical popup for controlling Grid guides / columns & rows
 * (with theme-matched Sync toggle, +/- steppers, Normal Grid +H/-H/xH/+V/-V/xV quick controls,
 * presets, and Reset) without covering the artboard so grid lines stay clearly visible above it.
 */
internal fun MainActivity.showGridSlidersBottomPopup(initialTab: Int = 0) {
    val dark = ThemeManager.isDark(this)
    val advOn = cachedAdvancedGridTool ?: AppSettingsStore.get(this).advancedGridTool.also {
        cachedAdvancedGridTool = it
    }
    val bgCard = ThemeManager.cardBg(dark)
    val txtPri = ThemeManager.textPrimary(dark)
    val txtSec = ThemeManager.textSecondary(dark)
    val danger = ThemeManager.dangerColor(dark)
    val topRadius = dp(18).toFloat()

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(4), dp(16), dp(14))
        background = GradientDrawable().apply {
            setColor(bgCard)
            cornerRadii = floatArrayOf(topRadius, topRadius, topRadius, topRadius, 0f, 0f, 0f, 0f)
            setStroke(dp(1), ThemeManager.dividerColor(dark))
        }
    }

    // Drag handle bar with smooth drag-to-close gesture
    val handleWrap = android.widget.FrameLayout(this).apply {
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(22)
        )
    }
    val handle = View(this).apply {
        background = GradientDrawable().apply {
            setColor(ThemeManager.dividerColor(dark))
            cornerRadius = dp(2).toFloat()
        }
        layoutParams = android.widget.FrameLayout.LayoutParams(dp(40), dp(4)).apply {
            gravity = Gravity.CENTER
        }
    }
    handleWrap.addView(handle)
    card.addView(handleWrap)

    // Pinned header row: Title + Reset + DONE
    val hdr = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dp(8))
    }
    val tvTitle = TextView(this).apply {
        text = if (advOn) "Advance Grid & Snap" else "Grid & Snap"
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(txtPri)
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    }
    val btnClose = TextView(this).apply {
        text = "DONE"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(txtPri)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = true, radiusDp = 8)
    }
    hdr.addView(tvTitle)
    hdr.addView(btnClose)
    card.addView(hdr)

    // Segmented section tab strip: Count | Position/Mode | Snap | Style | Switch
    val tabLabels = if (advOn) {
        listOf("Count", "Mode", "Snap", "Style", "Switch")
    } else {
        listOf("Count", "Position", "Snap", "Style", "Switch")
    }
    val tabBar = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(3), dp(3), dp(3), dp(3))
        background = GradientDrawable().apply {
            setColor(ThemeManager.panelSecondaryBg(dark))
            cornerRadius = dp(10).toFloat()
            setStroke(dp(1), ThemeManager.borderColor(dark))
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) }
    }

    val tabViews = ArrayList<TextView>(tabLabels.size)
    val sectionContainers = ArrayList<LinearLayout>(tabLabels.size)

    val bodyScroll = android.widget.ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(255)
        )
    }
    val bodyStack = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    bodyScroll.addView(bodyStack)

    var activeTab = initialTab.coerceIn(0, tabLabels.lastIndex)
    fun selectTab(i: Int) {
        activeTab = i
        tabViews.forEachIndexed { idx, tv ->
            val on = idx == i
            tv.background = if (on) ThemeManager.pillDrawable(this, dark, active = true, radiusDp = 8) else null
            tv.setTextColor(if (on) txtPri else txtSec)
        }
        sectionContainers.forEachIndexed { idx, c ->
            c.visibility = if (idx == i) View.VISIBLE else View.GONE
        }
        bodyScroll.scrollTo(0, 0)
    }

    tabLabels.forEachIndexed { idx, label ->
        val tv = TextView(this).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(2), dp(8), dp(2), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx != tabLabels.lastIndex) marginEnd = dp(3)
            }
            setOnClickListener { selectTab(idx) }
        }
        tabViews.add(tv)
        tabBar.addView(tv)

        val sec = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (idx == activeTab) View.VISIBLE else View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        sectionContainers.add(sec)
        bodyStack.addView(sec)
    }
    card.addView(tabBar)
    card.addView(bodyScroll)

    var syncing = false

    fun addToggleRowTo(
        parent: LinearLayout,
        label: String,
        initial: Boolean,
        onToggle: (Boolean) -> Unit
    ): com.google.android.material.switchmaterial.SwitchMaterial {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(8), dp(4))
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 10)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        row.addView(TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = com.google.android.material.switchmaterial.SwitchMaterial(this).apply {
            isChecked = initial
            ThemeManager.applySwitchTheme(this, dark)
            setOnCheckedChangeListener { _, checked ->
                if (!syncing) onToggle(checked)
            }
        }
        row.addView(sw)
        parent.addView(row)
        return sw
    }

    fun addSliderRowTo(
        parent: LinearLayout,
        label: String,
        minVal: Int,
        maxVal: Int,
        initialVal: Int,
        suffix: String,
        enabled: Boolean = true,
        onChange: (Int) -> Unit
    ): (Int) -> Unit {
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            alpha = if (enabled) 1f else 0.45f
            setPadding(0, dp(2), 0, dp(6))
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(2))
        }
        val tvLbl = TextView(this).apply {
            text = label
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtSec)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvVal = TextView(this).apply {
            text = "$initialVal$suffix"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
        }
        top.addView(tvLbl)
        top.addView(tvVal)

        val ctrlRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val sb = SeekBar(this).apply {
            isEnabled = enabled
            max = (maxVal - minVal).coerceAtLeast(1)
            progress = initialVal.coerceIn(minVal, maxVal) - minVal
            ThemeManager.applySeekBarTheme(this, dark)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun makeStepBtn(symbol: String, delta: Int) = TextView(this).apply {
            text = symbol
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            gravity = Gravity.CENTER
            isEnabled = enabled
            background = ThemeManager.circleButtonDrawable(this@showGridSlidersBottomPopup, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply {
                if (delta < 0) marginEnd = dp(6) else marginStart = dp(6)
            }
            setOnClickListener {
                if (!enabled) return@setOnClickListener
                val cur = minVal + sb.progress
                val next = (cur + delta).coerceIn(minVal, maxVal)
                if (next != cur) {
                    sb.progress = next - minVal
                    tvVal.text = "$next$suffix"
                    if (!syncing) onChange(next)
                }
            }
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = minVal + progress
                tvVal.text = "$v$suffix"
                if (fromUser && !syncing && enabled) onChange(v)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        ctrlRow.addView(makeStepBtn("−", -1))
        ctrlRow.addView(sb)
        ctrlRow.addView(makeStepBtn("+", 1))

        wrap.addView(top)
        wrap.addView(ctrlRow)
        parent.addView(wrap)
        return { v: Int ->
            val cl = v.coerceIn(minVal, maxVal)
            sb.progress = cl - minVal
            tvVal.text = "$cl$suffix"
        }
    }

    val secCount = sectionContainers[0]
    val secPosOrMode = sectionContainers[1]
    val secSnap = sectionContainers[2]
    val secStyle = sectionContainers[3]
    val secSwitch = sectionContainers[4]

    // Helper: push live snap settings to stage
    fun updateSnap(transform: (com.tzerone.tzphotoedit.model.AppSettingsData) -> com.tzerone.tzphotoedit.model.AppSettingsData) {
        val next = AppSettingsStore.update(this, transform)
        applyAppSettingsImpl(next)
        project = project.copy(grid = project.grid.copy(snap = next.snapEnabled))
        binding.canvasStage.project = project
        binding.canvasStage.grid = project.grid
        syncFloatingGridBar()
    }

    // Populate Snap section (shared cleanly by both Normal & Advance Grid)
    val curS = AppSettingsStore.get(this)
    val swSnapOn = addToggleRowTo(secSnap, "Snap Enabled", curS.snapEnabled) { c -> updateSnap { it.copy(snapEnabled = c) } }
    val swArtSnap = addToggleRowTo(secSnap, "Snap to Artboard", curS.artboardSnapEnabled) { c -> updateSnap { it.copy(artboardSnapEnabled = c) } }
    val swPosSnap = addToggleRowTo(secSnap, "Position Snap", curS.positionSnapEnabled) { c -> updateSnap { it.copy(positionSnapEnabled = c) } }
    val swRotSnap = addToggleRowTo(secSnap, "Rotation Snap", curS.rotationSnapEnabled) { c -> updateSnap { it.copy(rotationSnapEnabled = c) } }
    val setSnapFieldUi = addSliderRowTo(secSnap, "Magnetic Field", 4, 40, curS.defaultMagneticField.coerceIn(4, 40), " px") { v ->
        updateSnap { it.copy(defaultMagneticField = v) }
    }

    val dlg = android.app.Dialog(this).apply {
        requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        setContentView(card)
        setCanceledOnTouchOutside(false)
    }

    var currentAdvOn = advOn

    // Build separate Normal & Advance sub-containers inside shared tabs so switching is INSTANT with zero flicker
    fun makeSubWrap() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    val advCountWrap = makeSubWrap()
    val normCountWrap = makeSubWrap()
    secCount.addView(advCountWrap)
    secCount.addView(normCountWrap)

    val advModeWrap = makeSubWrap()
    val normPosWrap = makeSubWrap()
    secPosOrMode.addView(advModeWrap)
    secPosOrMode.addView(normPosWrap)

    val advStyleWrap = makeSubWrap()
    val normStyleWrap = makeSubWrap()
    secStyle.addView(advStyleWrap)
    secStyle.addView(normStyleWrap)

    lateinit var btnSwitchNormal: LinearLayout
    lateinit var btnSwitchAdvance: LinearLayout
    lateinit var tvSwitchNormalIc: TextView
    lateinit var tvSwitchNormalLbl: TextView
    lateinit var tvSwitchAdvanceIc: TextView
    lateinit var tvSwitchAdvanceLbl: TextView

    fun refreshSwitchUi() {
        tvTitle.text = if (currentAdvOn) "Advance Grid & Snap" else "Grid & Snap"
        tabViews[1].text = if (currentAdvOn) "Mode" else "Position"
        advCountWrap.visibility = if (currentAdvOn) View.VISIBLE else View.GONE
        normCountWrap.visibility = if (!currentAdvOn) View.VISIBLE else View.GONE
        advModeWrap.visibility = if (currentAdvOn) View.VISIBLE else View.GONE
        normPosWrap.visibility = if (!currentAdvOn) View.VISIBLE else View.GONE
        advStyleWrap.visibility = if (currentAdvOn) View.VISIBLE else View.GONE
        normStyleWrap.visibility = if (!currentAdvOn) View.VISIBLE else View.GONE

        btnSwitchNormal.background = if (!currentAdvOn) ThemeManager.pillDrawable(this, dark, active = true, radiusDp = 9) else null
        tvSwitchNormalIc.setTextColor(if (!currentAdvOn) txtPri else txtSec)
        tvSwitchNormalLbl.setTextColor(if (!currentAdvOn) txtPri else txtSec)
        btnSwitchAdvance.background = if (currentAdvOn) ThemeManager.pillDrawable(this, dark, active = true, radiusDp = 9) else null
        tvSwitchAdvanceIc.setTextColor(if (currentAdvOn) txtPri else txtSec)
        tvSwitchAdvanceLbl.setTextColor(if (currentAdvOn) txtPri else txtSec)
    }

    // Zero-flicker in-place mode switch: popup stays open, grid lines never disappear
    fun switchGridMode(toAdvance: Boolean) {
        if (currentAdvOn == toAdvance) return
        currentAdvOn = toAdvance
        cachedAdvancedGridTool = toAdvance
        val nextGrid = project.grid.copy(enabled = true)
        project = project.copy(grid = nextGrid)
        binding.canvasStage.advancedGridTool = toAdvance
        binding.canvasStage.project = project
        binding.canvasStage.grid = nextGrid
        val updated = AppSettingsStore.update(this) { it.copy(advancedGridTool = toAdvance) }
        applyAppSettingsImpl(updated)
        syncGridOverlayState()
        syncFloatingGridBar()
        refreshSwitchUi()
    }

    // Compact, symmetrical Switch tab (single segmented 2-button pill — no big cards, no duplicate button)
    run {
        val segWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(dark))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        btnSwitchNormal = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(3)
            }
            tvSwitchNormalIc = TextView(this@showGridSlidersBottomPopup).apply {
                text = "▦"
                textSize = 17f
                gravity = Gravity.CENTER
            }
            tvSwitchNormalLbl = TextView(this@showGridSlidersBottomPopup).apply {
                text = "Normal Grid"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(0, dp(4), 0, 0)
            }
            addView(tvSwitchNormalIc)
            addView(tvSwitchNormalLbl)
            setOnClickListener { switchGridMode(false) }
        }
        btnSwitchAdvance = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(12), dp(8), dp(12))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            tvSwitchAdvanceIc = TextView(this@showGridSlidersBottomPopup).apply {
                text = "⊞"
                textSize = 17f
                gravity = Gravity.CENTER
            }
            tvSwitchAdvanceLbl = TextView(this@showGridSlidersBottomPopup).apply {
                text = "Advance Grid"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(0, dp(4), 0, 0)
            }
            addView(tvSwitchAdvanceIc)
            addView(tvSwitchAdvanceLbl)
            setOnClickListener { switchGridMode(true) }
        }
        segWrap.addView(btnSwitchNormal)
        segWrap.addView(btnSwitchAdvance)
        secSwitch.addView(segWrap)

        secSwitch.addView(TextView(this).apply {
            text = "One mode stays active so your grid lines never disappear. Switch freely between standard guides and the 9-mode advance grid."
            textSize = 11f
            setTextColor(txtSec)
            gravity = Gravity.CENTER
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(12), dp(12), dp(12), dp(14))
        })
    }

    // ---- ADVANCE GRID SECTIONS ----
    val cfg0 = project.grid.advancedGrid.normalized()
    lateinit var setColsUi: (Int) -> Unit
    lateinit var setRowsUi: (Int) -> Unit
    lateinit var setOpacUiAdv: (Int) -> Unit

    fun commitAdv(transform: (com.tzerone.tzphotoedit.model.AdvancedGridConfig) -> com.tzerone.tzphotoedit.model.AdvancedGridConfig) {
        val nextAdv = transform(project.grid.advancedGrid).normalized()
        val nextGrid = project.grid.copy(enabled = true, advancedGrid = nextAdv)
        project = project.copy(grid = nextGrid)
        binding.canvasStage.project = project
        binding.canvasStage.grid = nextGrid
        AppSettingsStore.update(this) { it.copy(defaultAdvancedGrid = nextAdv) }
        syncGridOverlayState()
        syncFloatingGridBar()
    }

    val swSyncAdv = addToggleRowTo(advCountWrap, "Sync Columns & Rows", cfg0.linkColsRows) { checked ->
        commitAdv { it.copy(linkColsRows = checked) }
    }
    setColsUi = addSliderRowTo(advCountWrap, "Columns", 2, 64, cfg0.cols, "") { v ->
        val linked = swSyncAdv.isChecked
        syncing = true
        if (linked) setRowsUi(v)
        syncing = false
        commitAdv { if (linked) it.copy(cols = v, rows = v) else it.copy(cols = v) }
    }
    setRowsUi = addSliderRowTo(advCountWrap, "Rows", 2, 64, cfg0.rows, "") { v ->
        val linked = swSyncAdv.isChecked
        syncing = true
        if (linked) setColsUi(v)
        syncing = false
        commitAdv { if (linked) it.copy(cols = v, rows = v) else it.copy(rows = v) }
    }
    val advPresetRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, 0)
    }
    for (p in listOf(4, 8, 12, 16, 20, 32)) {
        advPresetRow.addView(TextView(this).apply {
            text = "${p}×${p}"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 8)
            setPadding(dp(4), dp(7), dp(4), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (p != 32) marginEnd = dp(4)
            }
            setOnClickListener {
                syncing = true; setColsUi(p); setRowsUi(p); syncing = false
                commitAdv { it.copy(mode = com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_DIVISIONS, cols = p, rows = p) }
            }
        })
    }
    advCountWrap.addView(advPresetRow)

    // Mode tab (9-mode symmetrical icon grid matching Settings)
    val modes = listOf(
        Triple("▦", "Symmetrical", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_DIVISIONS),
        Triple("⊞", "Pixel Size", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_SIZE),
        Triple("△", "Isometric", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_ISOMETRIC),
        Triple("φ", "Golden φ", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_GOLDEN),
        Triple("◎", "Radial Polar", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_RADIAL),
        Triple("⬡", "Hexagonal", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_HEX),
        Triple("ƒ", "Fibonacci", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_FIBONACCI),
        Triple("⌖", "Perspective", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_PERSPECTIVE),
        Triple("⌸", "Swiss", com.tzerone.tzphotoedit.model.AdvancedGridConfig.MODE_SWISS)
    )
    val modeViews = ArrayList<Triple<String, LinearLayout, Pair<TextView, TextView>>>(9)
    fun refreshModePills(activeMode: String) {
        for ((mId, cell, tvs) in modeViews) {
            val on = mId == activeMode
            cell.background = ThemeManager.pillDrawable(this, dark, active = on, radiusDp = 10)
            tvs.first.setTextColor(txtPri)
            tvs.second.setTextColor(if (on) txtPri else txtSec)
        }
    }
    modes.chunked(3).forEachIndexed { rowIdx, chunk ->
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = if (rowIdx < 2) dp(6) else 0 }
        }
        chunk.forEachIndexed { idx, (iconTxt, label, mId) ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(10), dp(4), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx != chunk.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    commitAdv { it.copy(mode = mId) }
                    refreshModePills(mId)
                }
            }
            val tvIc = TextView(this).apply {
                text = iconTxt
                textSize = 16f
                gravity = Gravity.CENTER
            }
            val tvLbl = TextView(this).apply {
                text = label
                textSize = 10.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(0, dp(3), 0, 0)
            }
            cell.addView(tvIc)
            cell.addView(tvLbl)
            modeViews.add(Triple(mId, cell, tvIc to tvLbl))
            r.addView(cell)
        }
        advModeWrap.addView(r)
    }
    refreshModePills(cfg0.mode)

    setOpacUiAdv = addSliderRowTo(advStyleWrap, "Line Opacity", 5, 100, cfg0.opacity, "%") { v ->
        commitAdv { it.copy(opacity = v) }
    }
    addToggleRowTo(advStyleWrap, "Center Lines", cfg0.centerLines) { c -> commitAdv { it.copy(centerLines = c) } }
    addToggleRowTo(advStyleWrap, "Diagonals (X)", cfg0.diagonals) { c -> commitAdv { it.copy(diagonals = c) } }
    addToggleRowTo(advStyleWrap, "Outer Border", cfg0.border) { c -> commitAdv { it.copy(border = c) } }
    addToggleRowTo(advStyleWrap, "Safe Margin (5%)", cfg0.safeMargin) { c -> commitAdv { it.copy(safeMargin = c) } }

    // ---- NORMAL GRID SECTIONS ----
    lateinit var setHUi: (Int) -> Unit
    lateinit var setVUi: (Int) -> Unit

    fun applyNormalGuides(h: Int, v: Int) {
        binding.canvasStage.applyGuideCount(h, v)
        syncGridOverlayState()
        syncFloatingGridBar()
    }

    val swSyncNorm = addToggleRowTo(normCountWrap, "Sync Columns & Rows", true) { _ -> }
    val quickGuideRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dp(6))
    }
    fun addQuickGuideBtn(label: String, isClear: Boolean = false, marginEndDp: Int = 4, onClick: () -> Unit) {
        quickGuideRow.addView(TextView(this).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (isClear) danger else txtPri)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 8)
            setPadding(dp(2), dp(7), dp(2), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (marginEndDp > 0) marginEnd = dp(marginEndDp)
            }
            setOnClickListener { onClick() }
        })
    }
    addQuickGuideBtn("+H") {
        val h = (project.grid.hGuides.size + 1).coerceAtMost(50)
        val v = project.grid.vGuides.size.coerceIn(0, 50)
        syncing = true; setHUi(h); syncing = false
        applyNormalGuides(h, v)
    }
    addQuickGuideBtn("−H") {
        val h = (project.grid.hGuides.size - 1).coerceAtLeast(0)
        val v = project.grid.vGuides.size.coerceIn(0, 50)
        syncing = true; setHUi(h); syncing = false
        applyNormalGuides(h, v)
    }
    addQuickGuideBtn("×H", isClear = true, marginEndDp = 6) {
        val v = project.grid.vGuides.size.coerceIn(0, 50)
        syncing = true; setHUi(0); syncing = false
        applyNormalGuides(0, v)
    }
    addQuickGuideBtn("+V") {
        val h = project.grid.hGuides.size.coerceIn(0, 50)
        val v = (project.grid.vGuides.size + 1).coerceAtMost(50)
        syncing = true; setVUi(v); syncing = false
        applyNormalGuides(h, v)
    }
    addQuickGuideBtn("−V") {
        val h = project.grid.hGuides.size.coerceIn(0, 50)
        val v = (project.grid.vGuides.size - 1).coerceAtLeast(0)
        syncing = true; setVUi(v); syncing = false
        applyNormalGuides(h, v)
    }
    addQuickGuideBtn("×V", isClear = true, marginEndDp = 0) {
        val h = project.grid.hGuides.size.coerceIn(0, 50)
        syncing = true; setVUi(0); syncing = false
        applyNormalGuides(h, 0)
    }
    normCountWrap.addView(quickGuideRow)

    setHUi = addSliderRowTo(normCountWrap, "Rows (Horizontal)", 0, 50, project.grid.hGuides.size.coerceIn(0, 50), "") { r ->
        val c = if (swSyncNorm.isChecked) r else project.grid.vGuides.size.coerceIn(0, 50)
        syncing = true; if (swSyncNorm.isChecked) setVUi(c); syncing = false
        applyNormalGuides(r, c)
    }
    setVUi = addSliderRowTo(normCountWrap, "Columns (Vertical)", 0, 50, project.grid.vGuides.size.coerceIn(0, 50), "") { c ->
        val r = if (swSyncNorm.isChecked) c else project.grid.hGuides.size.coerceIn(0, 50)
        syncing = true; if (swSyncNorm.isChecked) setHUi(r); syncing = false
        applyNormalGuides(r, c)
    }

    val normPresetRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, 0)
    }
    for (pair in listOf("2×2" to 2, "3×3" to 3, "4×4" to 4, "5×5" to 5, "Clear" to 0)) {
        normPresetRow.addView(TextView(this).apply {
            text = pair.first
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (pair.second == 0) danger else txtPri)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 8)
            setPadding(dp(4), dp(7), dp(4), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (pair.second != 0) marginEnd = dp(4)
            }
            setOnClickListener {
                syncing = true; setHUi(pair.second); setVUi(pair.second); syncing = false
                applyNormalGuides(pair.second, pair.second)
            }
        })
    }
    normCountWrap.addView(normPresetRow)

    // Position tab (Normal Grid) — clean reference layout, responds to canvas guide selection
    val curGuidePos = binding.canvasStage.getSelectedGuidePosition()
    val guidePctInit = if (curGuidePos != null) (curGuidePos * 100f).roundToInt().coerceIn(1, 99) else 50
    val posLabel = if (curGuidePos != null) "Selected Guide Position" else "Guide Position (tap a guide line first)"
    val setPosUi = addSliderRowTo(normPosWrap, posLabel, 1, 99, guidePctInit, "%", enabled = curGuidePos != null) { pct ->
        binding.canvasStage.setSelectedGuidePosition(pct / 100f)
    }
    val posPresetRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        alpha = if (curGuidePos != null) 1f else 0.45f
        setPadding(0, dp(4), 0, dp(10))
    }
    for (pct in listOf(20, 25, 33, 50, 67, 75, 80)) {
        posPresetRow.addView(TextView(this).apply {
            text = "$pct%"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 8)
            setPadding(dp(2), dp(8), dp(2), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (pct != 80) marginEnd = dp(4)
            }
            setOnClickListener {
                if (curGuidePos == null) return@setOnClickListener
                syncing = true; setPosUi(pct); syncing = false
                binding.canvasStage.setSelectedGuidePosition(pct / 100f)
            }
        })
    }
    normPosWrap.addView(posPresetRow)
    if (curGuidePos != null) {
        normPosWrap.addView(TextView(this).apply {
            text = "Delete Selected Guide"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(danger)
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setOnClickListener {
                binding.canvasStage.deleteSelectedGuide()
                syncFloatingGridBar()
                dlg.dismiss()
            }
        })
    }

    // Style tab (Normal Grid)
    addToggleRowTo(normStyleWrap, "Custom Guide Lines", project.grid.showGuides) { c ->
        project = project.copy(grid = project.grid.copy(showGuides = c))
        binding.canvasStage.project = project
        binding.canvasStage.grid = project.grid
        syncGridOverlayState()
    }
    val setSizeUi = addSliderRowTo(normStyleWrap, "Grid Size", 8, 400, project.grid.size.coerceIn(8, 400), " px") { v ->
        project = project.copy(grid = project.grid.copy(size = v))
        binding.canvasStage.project = project
        binding.canvasStage.grid = project.grid
        AppSettingsStore.update(this) { it.copy(defaultGridSize = v) }
        syncGridOverlayState()
    }
    val setOpacUiNorm = addSliderRowTo(normStyleWrap, "Grid Opacity", 5, 100, project.grid.opacity.coerceIn(5, 100), "%") { v ->
        project = project.copy(grid = project.grid.copy(opacity = v))
        binding.canvasStage.project = project
        binding.canvasStage.grid = project.grid
        AppSettingsStore.update(this) { it.copy(defaultGridOpacity = v) }
        syncGridOverlayState()
    }

    val btnResetDefaults = TextView(this).apply {
        text = "Reset to Defaults"
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(danger)
        gravity = Gravity.CENTER
        background = ThemeManager.pillDrawable(this@showGridSlidersBottomPopup, dark, active = false, radiusDp = 10)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        setOnClickListener {
            val confirmScaffold = ThemeManager.buildUnifiedPopupScaffold(
                context = this@showGridSlidersBottomPopup,
                title = "Reset to Defaults",
                footerActions = listOf(
                    ThemeManager.PopupFooterAction("CANCEL", txtSec) { d -> d.dismiss() },
                    ThemeManager.PopupFooterAction("RESET", danger) { d ->
                        d.dismiss()
                        if (currentAdvOn) {
                            val def = com.tzerone.tzphotoedit.model.AdvancedGridConfig()
                            syncing = true
                            swSyncAdv.isChecked = def.linkColsRows
                            setColsUi(def.cols)
                            setRowsUi(def.rows)
                            setOpacUiAdv(def.opacity)
                            swSnapOn.isChecked = true
                            swArtSnap.isChecked = true
                            swPosSnap.isChecked = true
                            swRotSnap.isChecked = true
                            setSnapFieldUi(14)
                            syncing = false
                            commitAdv { def }
                            refreshModePills(def.mode)
                        } else {
                            syncing = true
                            setHUi(3)
                            setVUi(3)
                            setSizeUi(50)
                            setOpacUiNorm(85)
                            swSnapOn.isChecked = true
                            swArtSnap.isChecked = true
                            swPosSnap.isChecked = true
                            swRotSnap.isChecked = true
                            setSnapFieldUi(14)
                            syncing = false
                            applyNormalGuides(3, 3)
                            project = project.copy(grid = project.grid.copy(size = 50, opacity = 85, showGuides = true))
                            binding.canvasStage.project = project
                            binding.canvasStage.grid = project.grid
                            syncGridOverlayState()
                        }
                        Toast.makeText(this@showGridSlidersBottomPopup, "Grid & Snap reset to defaults", Toast.LENGTH_SHORT).show()
                    }
                )
            ) { body, _ ->
                body.addView(TextView(this@showGridSlidersBottomPopup).apply {
                    text = "Reset all Grid, Guide, and Snap settings for the current mode back to their default values?"
                    textSize = 13f
                    setTextColor(txtSec)
                    setLineSpacing(dp(2).toFloat(), 1f)
                    setPadding(dp(2), dp(6), dp(2), dp(6))
                })
            }
            confirmScaffold.dialog.show()
        }
    }
    secSwitch.addView(btnResetDefaults)

    refreshSwitchUi()
        selectTab(activeTab)

    // Smooth drag-to-close on ENTIRE header area (handle bar + title bar)
    var dragStartRawY = 0f
    val headerDragListener = android.view.View.OnTouchListener { _, event ->
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                dragStartRawY = event.rawY
                true
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = (event.rawY - dragStartRawY).coerceAtLeast(0f)
                card.translationY = dy
                true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val dy = (event.rawY - dragStartRawY).coerceAtLeast(0f)
                if (dy > dp(60).toFloat()) {
                    card.animate()
                        .translationY(card.height.toFloat().coerceAtLeast(dp(300).toFloat()))
                        .setDuration(150L)
                        .withEndAction { dlg.dismiss() }
                        .start()
                } else {
                    card.animate()
                        .translationY(0f)
                        .setDuration(150L)
                        .start()
                }
                true
            }
            else -> false
        }
    }
    handleWrap.setOnTouchListener(headerDragListener)
    hdr.setOnTouchListener(headerDragListener)

    btnClose.setOnClickListener { dlg.dismiss() }
    dlg.window?.apply {
        setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))
        decorView.setPadding(0, 0, 0, 0)
        setGravity(Gravity.BOTTOM)
        setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.WRAP_CONTENT
        )
        clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL)
        addFlags(android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
    }
    dlg.show()
}
