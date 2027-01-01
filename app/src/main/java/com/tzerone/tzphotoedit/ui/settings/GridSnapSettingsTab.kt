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

/**
 * Dedicated Grid tab inside Settings containing two sub-sections:
 *  - Normal Grid (standard grid overlay, custom guides, size, opacity, color)
 *  - Advance Grid (full refactored port of TZ Photo Edit.html's 9-mode Grid Engine)
 *
 * All snapping controls have been moved to the adjacent Snap tab ([buildSnapSettingsTab]).
 */
internal fun buildGridSnapSettingsTab(
    ui: SettingsTabUiContext,
    onRefreshTheme: (Boolean) -> Unit
): Pair<ScrollView, (AppSettingsData, GridState) -> Unit> {
    val context = ui.context
    val callbacks = ui.callbacks
    val dp = ui.dp
    val makeSectionLabel = ui.makeSectionLabel
    val makeSectionCard = ui.makeSectionCard
    val addSwitchRow = ui.addSwitchRow
    val makeActionButton = ui.makeActionButton
    val wrapInScrollPage = ui.wrapInScrollPage
    val themeRefreshHooks = ui.themeRefreshHooks

    // Normal Grid control references
    lateinit var swGridOverlay: TzStretchSwitch
    lateinit var swCustomGuides: TzStretchSwitch
    lateinit var gridColorSwatch: View
    lateinit var setGridSizeSlider: (Int) -> Unit
    lateinit var setGridOpacitySlider: (Int) -> Unit
    lateinit var syncGuidesCardUi: (GridState) -> Unit

    // Advance Grid control references
    lateinit var swEnableAdvEngine: TzStretchSwitch
    lateinit var syncAdvanceGridUi: (AppSettingsData, GridState) -> Unit

    var showingAdvanceSection = AppSettingsStore.get(context).advancedGridTool

    val pageGrid = wrapInScrollPage { root ->
        val curAppSettings = AppSettingsStore.get(context)
        val curGrid = callbacks.getProject().grid

        // Top segmented pill switcher: Normal Grid | Advance Grid
        val modeSwitcher = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val btnTabNormal = TextView(context).apply {
            text = "Normal Grid"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
        }
        val btnTabAdvance = TextView(context).apply {
            text = "Advance Grid"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        modeSwitcher.addView(btnTabNormal)
        modeSwitcher.addView(btnTabAdvance)
        root.addView(modeSwitcher)

        val normalContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val advanceContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun refreshSubSectionSwitcher(d: Boolean) {
            modeSwitcher.background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(d))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            val activeBgN = if (!showingAdvanceSection) ThemeManager.pillDrawable(context, d, active = true, radiusDp = 9) else null
            val activeBgA = if (showingAdvanceSection) ThemeManager.pillDrawable(context, d, active = true, radiusDp = 9) else null
            btnTabNormal.background = activeBgN
            btnTabAdvance.background = activeBgA
            btnTabNormal.setTextColor(if (!showingAdvanceSection) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
            btnTabAdvance.setTextColor(if (showingAdvanceSection) ThemeManager.textPrimary(d) else ThemeManager.textSecondary(d))
            normalContainer.visibility = if (!showingAdvanceSection) View.VISIBLE else View.GONE
            advanceContainer.visibility = if (showingAdvanceSection) View.VISIBLE else View.GONE
        }

        btnTabNormal.setOnClickListener {
            if (!showingAdvanceSection) return@setOnClickListener
            showingAdvanceSection = false
            refreshSubSectionSwitcher(ui.isDark())
        }
        btnTabAdvance.setOnClickListener {
            if (showingAdvanceSection) return@setOnClickListener
            showingAdvanceSection = true
            refreshSubSectionSwitcher(ui.isDark())
            syncAdvanceGridUi(AppSettingsStore.get(context), callbacks.getProject().grid)
        }
        themeRefreshHooks.add { d -> refreshSubSectionSwitcher(d) }

        // =========================================================================
        // SUB-SECTION 1: NORMAL GRID (Preserved original app grid controls)
        // =========================================================================
        val normalToggleCard = makeSectionCard()
        swGridOverlay = addSwitchRow(
            normalToggleCard,
            "Normal Grid",
            "Enable standard grid overlay",
            !curAppSettings.advancedGridTool,
            false
        ) { checked ->
            if (!ui.syncingGridUi) {
                // Always keep one grid mode active: turning Normal OFF auto-enables Advance Grid
                val enableAdv = !checked
                val updatedS = AppSettingsStore.update(context) {
                    it.copy(advancedGridTool = enableAdv)
                }
                val nextG = callbacks.getProject().grid.copy(enabled = true)
                callbacks.onSettingsChanged(updatedS)
                callbacks.onUpdateGrid(nextG, false)
                ui.syncingGridUi = true
                if (swEnableAdvEngine.isChecked != updatedS.advancedGridTool) {
                    swEnableAdvEngine.setCheckedAnimatedSilently(updatedS.advancedGridTool)
                }
                ui.syncingGridUi = false
                syncAdvanceGridUi(updatedS, nextG)
            }
        }
        normalContainer.addView(normalToggleCard)

        normalContainer.addView(makeSectionLabel("GUIDES OVERLAY"))
        val customGuidesToggleCard = makeSectionCard()
        swCustomGuides = addSwitchRow(
            customGuidesToggleCard,
            "Custom Guide Lines",
            "Display draggable horizontal & vertical guides",
            curGrid.showGuides,
            false
        ) { checked ->
            if (!ui.syncingGridUi) {
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(showGuides = checked), false)
            }
        }
        normalContainer.addView(customGuidesToggleCard)

        normalContainer.addView(makeSectionLabel("GUIDES, COUNT & POSITION"))
        val guidesCard = makeSectionCard()
        var guideSelHoriz = true
        var guideSelIdx = 0

        val axisRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        fun applyGuideUpdate(nextGrid: GridState, nh: Boolean, ni: Int) {
            guideSelHoriz = nh
            guideSelIdx = ni
            callbacks.onUpdateGrid(nextGrid, true)
            syncGuidesCardUi(nextGrid)
            ui.syncingGridUi = true
            swGridOverlay.setCheckedSilently(nextGrid.enabled)
            swCustomGuides.setCheckedSilently(nextGrid.showGuides)
            ui.syncingGridUi = false
        }
        fun makeGuideAxisChip(label: String, isDanger: Boolean = false, marginEndDp: Int = 4, onTap: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(4), dp(6), dp(4), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(marginEndDp)
                }
                setOnClickListener { onTap() }
            }.also { tv ->
                themeRefreshHooks.add { d ->
                    tv.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                    tv.setTextColor(if (isDanger) ThemeManager.dangerColor(d) else ThemeManager.textPrimary(d))
                }
            }
        }
        val btnAxisAddH = makeGuideAxisChip("+H") {
            val g = callbacks.getProject().grid
            val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, true, g.hGuides.size + 1, true, g.hGuides.size)
            applyGuideUpdate(ng, nh, ni)
        }
        val btnAxisSubH = makeGuideAxisChip("-H") {
            val g = callbacks.getProject().grid
            if (g.hGuides.isEmpty()) return@makeGuideAxisChip
            val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, true, g.hGuides.size - 1, guideSelHoriz, guideSelIdx)
            applyGuideUpdate(ng, nh, ni)
        }
        val btnAxisClearH = makeGuideAxisChip("×H", isDanger = true) {
            val g = callbacks.getProject().grid
            if (g.hGuides.isEmpty()) return@makeGuideAxisChip
            val (ng, nh, ni) = GridGuideMath.clearAxis(g, true, guideSelHoriz, guideSelIdx)
            applyGuideUpdate(ng, nh, ni)
        }
        val btnAxisAddV = makeGuideAxisChip("+V") {
            val g = callbacks.getProject().grid
            val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, false, g.vGuides.size + 1, false, g.vGuides.size)
            applyGuideUpdate(ng, nh, ni)
        }
        val btnAxisSubV = makeGuideAxisChip("-V") {
            val g = callbacks.getProject().grid
            if (g.vGuides.isEmpty()) return@makeGuideAxisChip
            val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, false, g.vGuides.size - 1, guideSelHoriz, guideSelIdx)
            applyGuideUpdate(ng, nh, ni)
        }
        val btnAxisClearV = makeGuideAxisChip("×V", isDanger = true, marginEndDp = 0) {
            val g = callbacks.getProject().grid
            if (g.vGuides.isEmpty()) return@makeGuideAxisChip
            val (ng, nh, ni) = GridGuideMath.clearAxis(g, false, guideSelHoriz, guideSelIdx)
            applyGuideUpdate(ng, nh, ni)
        }
        axisRow.addView(btnAxisAddH)
        axisRow.addView(btnAxisSubH)
        axisRow.addView(btnAxisClearH)
        axisRow.addView(btnAxisAddV)
        axisRow.addView(btnAxisSubV)
        axisRow.addView(btnAxisClearV)
        guidesCard.addView(axisRow)

        val axisDiv = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        guidesCard.addView(axisDiv)
        themeRefreshHooks.add { d -> axisDiv.setBackgroundColor(ThemeManager.dividerColor(d)) }

        fun addCountBlock(label: String, isHorizontal: Boolean): (Int) -> Unit {
            val sliderCap = 50
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvLbl = TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val etCnt = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                setPadding(dp(6), dp(2), dp(6), dp(2))
                layoutParams = LinearLayout.LayoutParams(dp(54), dp(28))
            }
            top.addView(tvLbl)
            top.addView(etCnt)

            val sbRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, 0)
            }
            val sb = SeekBar(context).apply {
                max = sliderCap
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            fun commitCount(raw: Int, updateText: Boolean) {
                val g = callbacks.getProject().grid
                val c = raw.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                val (ng, nh, ni) = GridGuideMath.applyAxisCount(g, isHorizontal, c, guideSelHoriz, guideSelIdx)
                ui.syncingGridUi = true
                sb.progress = c.coerceAtMost(sliderCap)
                if (updateText && etCnt.text?.toString() != c.toString()) {
                    etCnt.setText(c.toString())
                    etCnt.setSelection(etCnt.text.length)
                }
                ui.syncingGridUi = false
                applyGuideUpdate(ng, nh, ni)
            }
            val btnM = TextView(context).apply {
                text = "−"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setOnClickListener {
                    val g = callbacks.getProject().grid
                    val cur = if (isHorizontal) g.hGuides.size else g.vGuides.size
                    commitCount(cur - 1, true)
                }
            }
            val btnP = TextView(context).apply {
                text = "+"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setOnClickListener {
                    val g = callbacks.getProject().grid
                    val cur = if (isHorizontal) g.hGuides.size else g.vGuides.size
                    commitCount(cur + 1, true)
                }
            }
            etCnt.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    if (ui.syncingGridUi) return
                    val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                    val clamped = parsed.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                    commitCount(clamped, updateText = (clamped != parsed))
                }
            })
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !ui.syncingGridUi) commitCount(p, true)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
            sbRow.addView(btnM)
            sbRow.addView(sb)
            sbRow.addView(btnP)
            box.addView(top)
            box.addView(sbRow)
            guidesCard.addView(box)

            val div = View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
            }
            guidesCard.addView(div)

            themeRefreshHooks.add { d ->
                tvLbl.setTextColor(ThemeManager.textPrimary(d))
                etCnt.setTextColor(ThemeManager.textPrimary(d))
                etCnt.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
                btnM.setTextColor(ThemeManager.textPrimary(d))
                btnM.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnM)
                btnP.setTextColor(ThemeManager.textPrimary(d))
                btnP.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnP)
                ThemeManager.applySeekBarTheme(sb, d)
                div.setBackgroundColor(ThemeManager.dividerColor(d))
            }

            return { actualCount: Int ->
                val clamped = actualCount.coerceIn(0, GridGuideMath.MAX_GUIDE_COUNT)
                sb.progress = clamped.coerceAtMost(sliderCap)
                if (etCnt.text?.toString() != clamped.toString()) {
                    etCnt.setText(clamped.toString())
                }
            }
        }

        val setHCountUi = addCountBlock("Horizontal Count", true)
        val setVCountUi = addCountBlock("Vertical Count", false)

        // Active Guide Pos block
        val posBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        val posTop = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tvPosLbl = TextView(context).apply {
            text = "Pos"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnPrevG = TextView(context).apply {
            text = "‹"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply { marginEnd = dp(4) }
            setOnClickListener {
                val g = callbacks.getProject().grid
                val (nh, ni) = GridGuideMath.stepGuideSelection(g, guideSelHoriz, guideSelIdx, -1)
                guideSelHoriz = nh
                guideSelIdx = ni
                syncGuidesCardUi(g)
            }
        }
        val btnNextG = TextView(context).apply {
            text = "›"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(26), dp(24)).apply { marginEnd = dp(6) }
            setOnClickListener {
                val g = callbacks.getProject().grid
                val (nh, ni) = GridGuideMath.stepGuideSelection(g, guideSelHoriz, guideSelIdx, +1)
                guideSelHoriz = nh
                guideSelIdx = ni
                syncGuidesCardUi(g)
            }
        }
        val tvPosPct = TextView(context).apply {
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        posTop.addView(tvPosLbl)
        posTop.addView(btnPrevG)
        posTop.addView(btnNextG)
        posTop.addView(tvPosPct)

        val posSbRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val sbPos = SeekBar(context).apply {
            max = 98
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        fun applyPosPct(pct: Int) {
            val g = callbacks.getProject().grid
            val (nh, ni) = GridGuideMath.normalizeActiveGuide(g, guideSelHoriz, guideSelIdx)
            guideSelHoriz = nh
            guideSelIdx = ni
            val ng = GridGuideMath.updateGuidePositionPct(g, nh, ni, pct)
            if (ng !== g) applyGuideUpdate(ng, nh, ni)
        }
        val btnPosM = TextView(context).apply {
            text = "−"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener {
                val pct = GridGuideMath.activeGuidePositionPct(callbacks.getProject().grid, guideSelHoriz, guideSelIdx)
                    ?: return@setOnClickListener
                applyPosPct(pct - 1)
            }
        }
        val btnPosP = TextView(context).apply {
            text = "+"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            setOnClickListener {
                val pct = GridGuideMath.activeGuidePositionPct(callbacks.getProject().grid, guideSelHoriz, guideSelIdx)
                    ?: return@setOnClickListener
                applyPosPct(pct + 1)
            }
        }
        sbPos.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !ui.syncingGridUi) applyPosPct(p + 1)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        posSbRow.addView(btnPosM)
        posSbRow.addView(sbPos)
        posSbRow.addView(btnPosP)
        posBox.addView(posTop)
        posBox.addView(posSbRow)
        guidesCard.addView(posBox)

        themeRefreshHooks.add { d ->
            tvPosLbl.setTextColor(ThemeManager.textPrimary(d))
            tvPosPct.setTextColor(ThemeManager.textPrimary(d))
            btnPrevG.setTextColor(ThemeManager.textPrimary(d))
            btnPrevG.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 6)
            btnNextG.setTextColor(ThemeManager.textPrimary(d))
            btnNextG.background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 6)
            btnPosM.setTextColor(ThemeManager.textPrimary(d))
            btnPosM.background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(btnPosM)
            btnPosP.setTextColor(ThemeManager.textPrimary(d))
            btnPosP.background = ThemeManager.circleButtonDrawable(context, d)
            ThemeManager.styleOutlineCircleView(btnPosP)
            ThemeManager.applySeekBarTheme(sbPos, d)
        }

        syncGuidesCardUi = { g ->
            val wasSync = ui.syncingGridUi
            ui.syncingGridUi = true
            val hCnt = g.hGuides.size
            val vCnt = g.vGuides.size
            btnAxisSubH.isEnabled = hCnt > 0
            btnAxisSubH.alpha = if (hCnt > 0) 1f else 0.45f
            btnAxisClearH.isEnabled = hCnt > 0
            btnAxisClearH.alpha = if (hCnt > 0) 1f else 0.45f
            btnAxisSubV.isEnabled = vCnt > 0
            btnAxisSubV.alpha = if (vCnt > 0) 1f else 0.45f
            btnAxisClearV.isEnabled = vCnt > 0
            btnAxisClearV.alpha = if (vCnt > 0) 1f else 0.45f
            setHCountUi(hCnt)
            setVCountUi(vCnt)
            val (nh, ni) = GridGuideMath.normalizeActiveGuide(g, guideSelHoriz, guideSelIdx)
            guideSelHoriz = nh
            guideSelIdx = ni
            val totalG = hCnt + vCnt
            btnPrevG.isEnabled = totalG > 1
            btnNextG.isEnabled = totalG > 1
            btnPrevG.alpha = if (totalG > 1) 1f else 0.4f
            btnNextG.alpha = if (totalG > 1) 1f else 0.4f
            val pct = GridGuideMath.activeGuidePositionPct(g, nh, ni)
            if (pct != null) {
                val axisName = if (nh) "H#${ni + 1}" else "V#${ni + 1}"
                tvPosLbl.text = "Pos ($axisName)"
                tvPosPct.text = "$pct%"
                sbPos.progress = pct - 1
                sbPos.isEnabled = true
                btnPosM.isEnabled = true
                btnPosP.isEnabled = true
                posSbRow.alpha = 1f
            } else {
                tvPosLbl.text = "Pos"
                tvPosPct.text = "No guide"
                sbPos.progress = 49
                sbPos.isEnabled = false
                btnPosM.isEnabled = false
                btnPosP.isEnabled = false
                posSbRow.alpha = 0.45f
            }
            ui.syncingGridUi = wasSync
        }
        syncGuidesCardUi(curGrid)
        normalContainer.addView(guidesCard)

        normalContainer.addView(makeSectionLabel("GRID APPEARANCE"))
        val tuneCard = makeSectionCard()

        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(10))
        }
        val colorTitleCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvColorTitle = TextView(context).apply {
            text = "Grid Color"
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
        }
        val tvColorDesc = TextView(context).apply {
            text = "Tap swatch to choose grid line tint"
            textSize = 11f
        }
        colorTitleCol.addView(tvColorTitle)
        colorTitleCol.addView(tvColorDesc)

        gridColorSwatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(26))
        }
        fun updateColorSwatch(color: Int, d: Boolean) {
            gridColorSwatch.background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(7).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
        }
        colorRow.addView(colorTitleCol)
        colorRow.addView(gridColorSwatch)
        tuneCard.addView(colorRow)

        val colorDiv = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
        }
        tuneCard.addView(colorDiv)

        themeRefreshHooks.add { d ->
            tvColorTitle.setTextColor(ThemeManager.textPrimary(d))
            tvColorDesc.setTextColor(ThemeManager.textSecondary(d))
            colorDiv.setBackgroundColor(ThemeManager.dividerColor(d))
            updateColorSwatch(callbacks.getProject().grid.color, d)
        }

        colorRow.setOnClickListener {
            val prevGrid = callbacks.getProject().grid
            ColorAndGradientDialogs.showColorPickerDialog(
                context = context,
                initialColor = prevGrid.color,
                project = callbacks.getProject(),
                allowImportExport = false,
                onLiveChange = { liveCol ->
                    updateColorSwatch(liveCol, ui.isDark())
                    callbacks.onUpdateGrid(callbacks.getProject().grid.copy(color = liveCol), false)
                },
                onCancel = {
                    updateColorSwatch(prevGrid.color, ui.isDark())
                    callbacks.onUpdateGrid(prevGrid, false)
                },
                isNested = true,
                nestedMatchHeight = ThemeManager.standardPopupDialogHeight(context)
            ) { picked ->
                updateColorSwatch(picked, ui.isDark())
                AppSettingsStore.update(context) { it.copy(defaultGridColor = picked) }
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(color = picked), false)
            }
        }

        fun addCardIntSlider(
            card: LinearLayout,
            label: String,
            minVal: Int,
            maxVal: Int,
            initialVal: Int,
            stepSize: Int = 1,
            suffix: String,
            hasDivider: Boolean,
            onChanged: (Int) -> Unit
        ): (Int) -> Unit {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(8))
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val tvLbl = TextView(context).apply {
                text = label
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val tvVal = TextView(context).apply {
                text = "${initialVal.coerceIn(minVal, maxVal)}$suffix"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
            }
            top.addView(tvLbl)
            top.addView(tvVal)
            box.addView(top)

            val sbRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
            }
            val safeStep = stepSize.coerceAtLeast(1)
            val stepsCount = ((maxVal - minVal) / safeStep).coerceAtLeast(1)
            val sb = SeekBar(context).apply {
                max = stepsCount
                progress = ((initialVal.coerceIn(minVal, maxVal) - minVal) / safeStep).coerceIn(0, stepsCount)
                minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
            }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = (minVal + p * safeStep).coerceIn(minVal, maxVal)
                    tvVal.text = "$v$suffix"
                    if (fromUser && !ui.syncingGridUi) onChanged(v)
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
            fun stepBy(delta: Int) {
                val next = (minVal + sb.progress * safeStep + delta * safeStep).coerceIn(minVal, maxVal)
                sb.progress = ((next - minVal) / safeStep).coerceIn(0, stepsCount)
                tvVal.text = "$next$suffix"
                if (!ui.syncingGridUi) onChanged(next)
            }
            val btnMinus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setImageResource(R.drawable.ic_minus)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepBy(-1) }
            }
            val btnPlus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setImageResource(R.drawable.ic_plus_simple)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepBy(1) }
            }
            sbRow.addView(btnMinus)
            sbRow.addView(sb)
            sbRow.addView(btnPlus)
            box.addView(sbRow)
            card.addView(box)

            val div = if (hasDivider) {
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                }.also { card.addView(it) }
            } else null

            themeRefreshHooks.add { d ->
                tvLbl.setTextColor(ThemeManager.textPrimary(d))
                tvVal.setTextColor(ThemeManager.textPrimary(d))
                ThemeManager.applySeekBarTheme(sb, d)
                btnMinus.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnMinus)
                btnMinus.setColorFilter(ThemeManager.textPrimary(d))
                btnPlus.background = ThemeManager.circleButtonDrawable(context, d)
                ThemeManager.styleOutlineCircleView(btnPlus)
                btnPlus.setColorFilter(ThemeManager.textPrimary(d))
                div?.setBackgroundColor(ThemeManager.dividerColor(d))
            }

            return { newVal: Int ->
                val clamped = newVal.coerceIn(minVal, maxVal)
                sb.progress = ((clamped - minVal) / safeStep).coerceIn(0, stepsCount)
                tvVal.text = "$clamped$suffix"
            }
        }

        setGridSizeSlider = addCardIntSlider(tuneCard, "Grid Size", 8, 400, curGrid.size, 1, " px", true) { v ->
            AppSettingsStore.update(context) { it.copy(defaultGridSize = v) }
            callbacks.onUpdateGrid(callbacks.getProject().grid.copy(size = v), false)
        }
        setGridOpacitySlider = addCardIntSlider(tuneCard, "Grid Opacity", 5, 100, curGrid.opacity, 1, "%", false) { v ->
            AppSettingsStore.update(context) { it.copy(defaultGridOpacity = v) }
            callbacks.onUpdateGrid(callbacks.getProject().grid.copy(opacity = v), false)
        }
        normalContainer.addView(tuneCard)

        val quickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val btnSetup = makeActionButton("Grid Setup", false, 0) {
            // handled via tag in SettingsDialogController
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        btnSetup.tag = "open_grid_setup"
        val btnFit = makeActionButton("Fit Canvas Zoom", false, 0) {
            callbacks.onFitCanvasZoom()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        quickRow.addView(btnSetup)
        quickRow.addView(btnFit)
        normalContainer.addView(quickRow)

        val btnResetNormal = makeActionButton("Reset to default", false, 0) {
            DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Confirmation :",
                message = "Are you sure you want to reset Normal Grid settings to default?",
                isNested = true
            ) {
                val defG = GridState()
                val defS = AppSettingsData()
                val updatedS = AppSettingsStore.update(context) {
                    it.copy(
                        defaultGridSize = defS.defaultGridSize,
                        defaultGridOpacity = defS.defaultGridOpacity,
                        defaultGridColor = defS.defaultGridColor
                    )
                }
                val nextG = callbacks.getProject().grid.copy(
                    showGuides = defG.showGuides,
                    size = defG.size,
                    opacity = defG.opacity,
                    color = defG.color,
                    hGuides = defG.hGuides,
                    vGuides = defG.vGuides
                )
                callbacks.onSettingsChanged(updatedS)
                callbacks.onUpdateGrid(nextG, true)
                Toast.makeText(context, "Restored default Normal Grid settings", Toast.LENGTH_SHORT).show()
            }
        }.apply {
            (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(8)
        }
        normalContainer.addView(btnResetNormal)

        syncAdvanceGridUi = buildGridSnapAdvanceSection(
            ui = ui,
            advanceContainer = advanceContainer,
            curAppSettings = curAppSettings,
            curGrid = curGrid,
            swGridOverlay = swGridOverlay,
            onEnableAdvEngineCreated = { swEnableAdvEngine = it },
            addCardIntSlider = { card, label, minVal, maxVal, initialVal, stepSize, suffix, hasDivider, onChanged ->
                addCardIntSlider(card, label, minVal, maxVal, initialVal, stepSize, suffix, hasDivider, onChanged)
            }
        )

        root.addView(normalContainer)
        root.addView(advanceContainer)

        refreshSubSectionSwitcher(ui.isDark())
        syncAdvanceGridUi(curAppSettings, curGrid)
    }

    val syncFromState: (AppSettingsData, GridState) -> Unit = { s, g ->
        syncGuidesCardUi(g)
        if (swGridOverlay.isChecked != !s.advancedGridTool) swGridOverlay.setCheckedSilently(!s.advancedGridTool)
        swCustomGuides.setCheckedSilently(g.showGuides)
        setGridSizeSlider(g.size)
        setGridOpacitySlider(g.opacity)
        syncAdvanceGridUi(s, g)
    }
    return pageGrid to syncFromState
}
