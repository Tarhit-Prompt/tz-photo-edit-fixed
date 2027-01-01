package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.addGuide
import com.tzerone.tzphotoedit.view.clearAxisGuides
import com.tzerone.tzphotoedit.view.deleteSelectedGuide
import com.tzerone.tzphotoedit.view.fitToScreen
import com.tzerone.tzphotoedit.view.getSelectedGuidePosition
import com.tzerone.tzphotoedit.view.removeGuide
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

internal fun MainActivity.setupTabsImpl() {
    binding.tabThemes.setOnClickListener { switchTab(StudioTab.THEMES) }
    binding.tabText.setOnClickListener { switchTab(StudioTab.TEXT) }
    binding.tabImage.setOnClickListener { switchTab(StudioTab.IMAGE) }
    binding.tabShapes.setOnClickListener { switchTab(StudioTab.SHAPES) }
    binding.tabBg.setOnClickListener { switchTab(StudioTab.BG) }
    binding.tabEffects.setOnClickListener { switchTab(StudioTab.EFFECTS) }

    binding.tabsBarScroll.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
        val newWidth = right - left
        if (newWidth > 0 && newWidth != lastFooterTabWidth) {
            lastFooterTabWidth = newWidth
            binding.tabsBarScroll.post {
                if (!isDestroyed && !isFinishing) rebuildFooterTabs()
            }
        }
    }
    rebuildFooterTabs()
}

internal fun MainActivity.footerTabForToolIdImpl(toolId: String): Pair<StudioTab, View>? = when (toolId) {
    "footer_themes" -> StudioTab.THEMES to binding.tabThemes
    "footer_text" -> StudioTab.TEXT to binding.tabText
    "footer_image" -> StudioTab.IMAGE to binding.tabImage
    "footer_shapes" -> StudioTab.SHAPES to binding.tabShapes
    "footer_bg" -> StudioTab.BG to binding.tabBg
    "footer_effects" -> StudioTab.EFFECTS to binding.tabEffects
    else -> null
}

internal fun MainActivity.rebuildFooterTabsImpl(settings: AppSettingsData = AppSettingsStore.get(this)) {
    if (!isBindingInitialized) return
    val entries = ToolsModifierStore.getTools(this, ToolArea.FOOTER)
    val orderedTabs = ArrayList<Triple<StudioTab, View, Boolean>>(entries.size)
    val seenIds = HashSet<String>(entries.size)
    for (entry in entries) {
        val pair = footerTabForToolId(entry.id) ?: continue
        seenIds.add(entry.id)
        val visible = isTabVisibleInFooter(pair.first, settings)
        orderedTabs.add(Triple(pair.first, pair.second, visible))
    }
    for (fallbackId in listOf(
        "footer_themes",
        "footer_text",
        "footer_image",
        "footer_shapes",
        "footer_bg",
        "footer_effects"
    )) {
        if (fallbackId !in seenIds) {
            footerTabForToolId(fallbackId)?.let { pair ->
                orderedTabs.add(Triple(pair.first, pair.second, isTabVisibleInFooter(pair.first, settings)))
            }
        }
    }

    val visibleCount = orderedTabs.count { it.third }.coerceAtLeast(1)
    val slotsInViewport = visibleCount.coerceAtMost(5)
    val availW = binding.tabsBarScroll.width.takeIf { it > 0 }
        ?: resources.displayMetrics.widthPixels
    val baseTabW = (availW / slotsInViewport).coerceAtLeast(dp(56))
    val remPx = availW % slotsInViewport

    binding.tabsBar.removeAllViews()
    var visibleIdx = 0
    for ((_, view, isVisible) in orderedTabs) {
        val w = if (isVisible) {
            val extra = if (visibleIdx < remPx) 1 else 0
            visibleIdx++
            baseTabW + extra
        } else {
            baseTabW
        }
        val lp = LinearLayout.LayoutParams(w, LinearLayout.LayoutParams.MATCH_PARENT)
        view.visibility = if (isVisible) View.VISIBLE else View.GONE
        binding.tabsBar.addView(view, lp)
    }
    syncTabHighlight()
}

internal fun MainActivity.isTabVisibleInFooterImpl(tab: StudioTab, settings: AppSettingsData): Boolean {
    val footerVisibility = ToolsModifierStore.getTools(this, ToolArea.FOOTER).associate { it.id to it.visible }
    return when (tab) {
        StudioTab.THEMES -> footerVisibility["footer_themes"] ?: settings.footerShowTemplates
        StudioTab.TEXT -> footerVisibility["footer_text"] ?: settings.footerShowText
        StudioTab.IMAGE -> footerVisibility["footer_image"] ?: settings.footerShowImage
        StudioTab.SHAPES -> footerVisibility["footer_shapes"] ?: settings.footerShowShapes
        StudioTab.BG -> footerVisibility["footer_bg"] ?: settings.footerShowBg
        StudioTab.EFFECTS -> settings.effectsEnabled && (footerVisibility["footer_effects"] ?: settings.footerShowEffectsTab)
    }
}

internal fun MainActivity.fallbackVisibleFooterTabImpl(settings: AppSettingsData, preferred: StudioTab? = null): StudioTab {
    if (preferred != null && preferred != StudioTab.EFFECTS && isTabVisibleInFooter(preferred, settings)) {
        return preferred
    }
    for (entry in ToolsModifierStore.getTools(this, ToolArea.FOOTER)) {
        val tab = footerTabForToolId(entry.id)?.first ?: continue
        if (isTabVisibleInFooter(tab, settings)) return tab
    }
    val order = listOf(StudioTab.TEXT, StudioTab.THEMES, StudioTab.IMAGE, StudioTab.SHAPES, StudioTab.BG)
    return order.firstOrNull { isTabVisibleInFooter(it, settings) } ?: StudioTab.TEXT
}

internal fun MainActivity.switchTabImpl(tab: StudioTab) {
    val settings = AppSettingsStore.get(this)
    val resolvedTab = if (tab == StudioTab.EFFECTS && !settings.effectsEnabled) {
        Toast.makeText(this, "Effects drawer is disabled in Settings", Toast.LENGTH_SHORT).show()
        return
    } else tab
    val isSameTab = (resolvedTab == activeTab)
    if (resolvedTab != StudioTab.EFFECTS) {
        lastNonEffectsTab = resolvedTab
    }
    if (isSameTab && !optionExpandController.isOpen()) {
        hideStylesPopup()
        if (isBottomStripInitialized) {
            bottomStripController.scrollToStart()
        }
        return
    }
    activeTab = resolvedTab
    hideStylesPopup()
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    syncTabHighlight()
    renderBottomOptionsStrip()
    if (isSameTab && isBottomStripInitialized) {
        bottomStripController.scrollToStart()
    }
}

internal fun MainActivity.syncTabHighlightImpl() {
    val dark = ThemeManager.isDark(this)
    val activeColor = ThemeManager.tabActiveColor(dark)
    val inactiveColor = ThemeManager.tabInactiveColor(dark)
    val items = listOf(
        Triple(StudioTab.THEMES, binding.ivTabThemes, binding.tvTabThemes),
        Triple(StudioTab.TEXT, binding.ivTabText, binding.tvTabText),
        Triple(StudioTab.IMAGE, binding.ivTabImage, binding.tvTabImage),
        Triple(StudioTab.SHAPES, binding.ivTabShapes, binding.tvTabShapes),
        Triple(StudioTab.BG, binding.ivTabBg, binding.tvTabBg),
        Triple(StudioTab.EFFECTS, binding.ivTabEffects, binding.tvTabEffects)
    )
    for ((tab, iv, tv) in items) {
        val selected = tab == activeTab
        val tint = if (selected) activeColor else inactiveColor
        iv.alpha = 1f
        tv.alpha = 1f
        iv.setColorFilter(tint)
        tv.setTextColor(tint)
        tv.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

internal fun MainActivity.getBorderlessBgResImpl(): Int {
    cachedBorderlessBgRes?.let { return it }
    val outVal = TypedValue()
    theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, outVal, true)
    return outVal.resourceId.also { cachedBorderlessBgRes = it }
}

internal fun MainActivity.renderBottomOptionsStripImpl() {
    if (isBottomStripInitialized) {
        bottomStripController.render()
    }
}

internal fun MainActivity.openStickersDialogImpl() {
    StickerDialog.show(
        context = this,
        onRequestAddStickers = { onAdded ->
            pendingStickerRefresh = onAdded
            pickCustomStickersLauncher.launch(Unit)
        },
        onStickerSelected = { file, label ->
            val path = file.absolutePath
            val dims = MediaImportHelper.readBitmapDimensions(path)
            val ab = project.activeArtboard()
            val maxSide = (min(ab.width, ab.height) * 0.42f).coerceIn(180f, 440f)
            val scale = min(
                maxSide / dims.first.coerceAtLeast(1),
                maxSide / dims.second.coerceAtLeast(1)
            ).coerceAtMost(1f)
            val w = (dims.first * scale).coerceAtLeast(72f)
            val h = (dims.second * scale).coerceAtLeast(72f)
            activeTab = StudioTab.IMAGE
            lastNonEffectsTab = StudioTab.IMAGE
            addLayer(
                ImageLayer(
                    id = "sticker_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                    name = label.ifBlank { "Sticker" },
                    x = ab.x + ab.width / 2f,
                    y = ab.y + ab.height / 2f,
                    width = w,
                    height = h,
                    uriString = path
                )
            )
        }
    )
}

internal fun MainActivity.startNewBezierImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val prevProject = project
    val prevSelectedId = selectedLayerId
    val ab = project.activeArtboard()
    val bz = BezierLayer(
        id = "bezier_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = "Bezier Curve",
        x = ab.x + ab.width / 2f,
        y = ab.y + ab.height / 2f,
        width = ab.width * 0.7f,
        height = ab.height * 0.7f
    )
    selectedLayerIds = emptySet()
    selectedLayerId = bz.id
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
    }
    applyProjectLive(project.copy(layers = project.layers + bz))
    syncUi()
    optionExpandController.openTool(
        toolId = "bezier_edit",
        title = "Bezier (Tap to add points)",
        snapshotOverride = prevProject,
        selectedIdOverride = prevSelectedId
    )
}

internal fun MainActivity.openTextEditorForImpl(layer: TextLayer) {
    dismissLayerQuickContextPopup()
    Dialogs.showTextEditorDialog(this, layer.text) { newText ->
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l is TextLayer && l.id == layer.id) {
                    val updated = l.copy(text = newText, name = newText.take(18))
                    TzPhotoEditRenderer.remeasureTextLayer(updated, l, this)
                } else l
            })
        }
    }
}

internal fun MainActivity.openAdvanceImageSizeImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    AdvanceDialogs.showAdvanceImageSizeDialog(this, project) { updated ->
        mutateProject(pushToHistory = true) {
            if (updated.artboards.isNotEmpty()) {
                updated.resizingArtboard(updated.activeArtboard().id, updated.width, updated.height)
            } else {
                updated
            }
        }
        binding.canvasStage.fitToScreen()
    }
}

internal fun MainActivity.openGridSnapSettingsImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val curSettings = AppSettingsStore.get(this)
    AdvanceDialogs.showGridSnapSettingsDialogImpl(
        context = this,
        initialGrid = project.grid,
        project = project,
        selectedGuideIsHorizontal = binding.canvasStage.selectedGuideIsHorizontal,
        selectedGuideIndex = binding.canvasStage.selectedGuideIndex,
        initialAdvancedGrid = curSettings.advancedGridTool,
        onAdvancedGridChange = { en ->
            binding.canvasStage.advancedGridTool = en
            syncGridOverlayState()
        },
        onLiveChange = { g ->
            binding.canvasStage.grid = g
            project = project.copy(grid = g)
            syncFloatingGridBar()
        },
        onConfirm = { g ->
            AppSettingsStore.update(this) {
                it.copy(
                    snapEnabled = g.snap,
                    artboardSnapEnabled = g.artboardSnap,
                    advancedGridTool = binding.canvasStage.advancedGridTool
                )
            }
            mutateProject(pushToHistory = true) { p -> p.copy(grid = g) }
            syncFloatingGridBar()
        }
    )
}

internal fun MainActivity.setupFloatingGridBarImpl() {
    binding.btnGridMagnet.setOnClickListener {
        val nextSnap = !project.grid.snap
        val next = project.grid.copy(snap = nextSnap)
        AppSettingsStore.update(this) { it.copy(snapEnabled = nextSnap) }
        project = project.copy(grid = next)
        binding.canvasStage.project = project
        binding.canvasStage.grid = next
        syncFloatingGridBar()
        saveAutoSave()
    }
    binding.btnGridEditToggle.setOnClickListener {
        binding.canvasStage.gridEditMode = !binding.canvasStage.gridEditMode
        syncFloatingGridBar()
    }
    binding.btnGridAddH.setOnClickListener {
        binding.canvasStage.addGuide(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridSubH.setOnClickListener {
        binding.canvasStage.removeGuide(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridClearH.setOnClickListener {
        binding.canvasStage.clearAxisGuides(horizontal = true)
        syncFloatingGridBar()
    }
    binding.btnGridAddV.setOnClickListener {
        binding.canvasStage.addGuide(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridSubV.setOnClickListener {
        binding.canvasStage.removeGuide(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridClearV.setOnClickListener {
        binding.canvasStage.clearAxisGuides(horizontal = false)
        syncFloatingGridBar()
    }
    binding.btnGridPos.setOnClickListener {
        showGuidePositionDialog()
    }
    binding.btnGridDelGuide.setOnClickListener {
        val res = binding.canvasStage.deleteSelectedGuide()
        if (res == null) {
            Toast.makeText(this, "Tap a guide line to select it first", Toast.LENGTH_SHORT).show()
        }
    }
    binding.btnGridCount.setOnClickListener {
        showGridSlidersBottomPopup()
    }
    binding.btnGridSettings.setOnClickListener {
        showGridSlidersBottomPopup()
    }
    syncFloatingGridBar()
}

internal fun MainActivity.syncFloatingGridBarImpl() {
    val dark = ThemeManager.isDark(this)
    val gridOn = project.grid.enabled
    binding.btnGrid.alpha = 1f
    val blue = ThemeManager.accentBlue(dark)
    val blueFill = Color.argb(if (dark) 62 else 34, Color.red(blue), Color.green(blue), Color.blue(blue))
    fun makeGridBlueActiveDrawable() = GradientDrawable().apply {
        setColor(blueFill)
        cornerRadius = dp(8).toFloat()
        setStroke(dp(1), blue)
    }

    if (gridOn) {
        binding.btnGrid.background = makeGridBlueActiveDrawable()
        binding.btnGrid.setColorFilter(blue)
    } else {
        val borderlessRes = getBorderlessBgRes()
        if (borderlessRes != 0) {
            binding.btnGrid.setBackgroundResource(borderlessRes)
        } else {
            binding.btnGrid.background = null
        }
        binding.btnGrid.setColorFilter(ThemeManager.textPrimary(dark))
    }
    val showBar = gridOn && !isFullscreen && (!optionExpandController.isOpen() || optionExpandController.activeToolId == "pick_shape")
    binding.floatingGridBar.visibility = if (showBar) View.VISIBLE else View.GONE
    if (!showBar) return

    val divColor = ThemeManager.dividerColor(dark)
    binding.floatingGridBarCard.background = hudCardBackground(dark)
    binding.gridBarDividerMid.setBackgroundColor(divColor)
    binding.gridEditDivider.setBackgroundColor(divColor)
    binding.gridSettingsDivider.setBackgroundColor(divColor)

    val snapOn = project.grid.snap
    val editOn = binding.canvasStage.gridEditMode
    val txtPri = ThemeManager.textPrimary(dark)
    val danger = ThemeManager.dangerColor(dark)

    binding.btnGridMagnet.background = if (snapOn) makeGridBlueActiveDrawable() else null
    binding.btnGridMagnet.setColorFilter(if (snapOn) blue else txtPri)

    binding.btnGridEditToggle.background = if (editOn) makeGridBlueActiveDrawable() else null
    binding.btnGridEditToggle.setColorFilter(if (editOn) blue else txtPri)

    binding.gridEditDivider.visibility = if (editOn) View.VISIBLE else View.GONE
    binding.gridEditControlsGroup.visibility = if (editOn) View.VISIBLE else View.GONE

    if (editOn) {
        val hasH = project.grid.hGuides.isNotEmpty()
        val hasV = project.grid.vGuides.isNotEmpty()

        // Replace cluttered +H/-H/+V/-V buttons with the compact bottom-docked Sliders popup
        binding.btnGridAddH.visibility = View.GONE
        binding.btnGridSubH.visibility = View.GONE
        binding.btnGridAddV.visibility = View.GONE
        binding.btnGridSubV.visibility = View.GONE

        val advOn = cachedAdvancedGridTool ?: AppSettingsStore.get(this).advancedGridTool.also {
            cachedAdvancedGridTool = it
        }
        // ×H, ×V, Grid/Cols-Rows, and POS moved cleanly into the unified tabbed Settings bottom sheet
        binding.btnGridClearH.visibility = View.GONE
        binding.btnGridClearV.visibility = View.GONE
        binding.btnGridCount.visibility = View.GONE
        binding.btnGridPos.visibility = View.GONE
        binding.btnGridDelGuide.background = null
        binding.btnGridDelGuide.setColorFilter(danger)
        binding.btnGridDelGuide.alpha = if (binding.canvasStage.selectedGuideIndex >= 0) 1f else 0.45f
        binding.btnGridDelGuide.visibility = if (advOn) View.GONE else View.VISIBLE
        binding.btnGridSettings.background = null
        binding.btnGridSettings.setColorFilter(txtPri)
    }
}

internal fun MainActivity.showGuidePositionDialogImpl() {
    val curPos = binding.canvasStage.getSelectedGuidePosition()
    if (curPos == null) {
        Toast.makeText(this, "Tap a guide line on canvas first", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(this)
    val initPct = (curPos * 100f).roundToInt().coerceIn(1, 99)
    var curPct = initPct
    var committed = false

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(8))
    }
    val tvVal = TextView(this).apply {
        val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
        text = "$axis : $curPct%"
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        setPadding(0, 0, 0, dp(8))
    }
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val sb = SeekBar(this).apply {
        max = 98
        progress = curPct - 1
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        ThemeManager.applySeekBarTheme(this, dark)
    }
    fun applyPct(p: Int) {
        curPct = p.coerceIn(1, 99)
        val axis = if (binding.canvasStage.selectedGuideIsHorizontal) "Horizontal Guide" else "Vertical Guide"
        tvVal.text = "$axis : $curPct%"
        sb.progress = curPct - 1
        binding.canvasStage.setSelectedGuidePosition(curPct / 100f)
    }
    val btnMinus = TextView(this).apply {
        text = "−"
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(this@showGuidePositionDialogImpl, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener { applyPct(curPct - 1) }
    }
    val btnPlus = TextView(this).apply {
        text = "+"
        textSize = 16f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(dark))
        gravity = Gravity.CENTER
        background = ThemeManager.circleButtonDrawable(this@showGuidePositionDialogImpl, dark)
        ThemeManager.styleOutlineCircleView(this)
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener { applyPct(curPct + 1) }
    }
    sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
            if (fromUser) applyPct(p + 1)
        }
        override fun onStartTrackingTouch(s: SeekBar?) = Unit
        override fun onStopTrackingTouch(s: SeekBar?) = Unit
    })
    row.addView(btnMinus)
    row.addView(sb)
    row.addView(btnPlus)
    root.addView(tvVal)
    root.addView(row)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Guide Position",
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                binding.canvasStage.setSelectedGuidePosition(curPos)
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                committed = true
                d.dismiss()
            }
        )
    ) { body, _ ->
        root.setPadding(dp(2), dp(4), dp(2), dp(4))
        body.addView(root)
    }
    scaffold.dialog.setOnDismissListener {
        if (!committed) binding.canvasStage.setSelectedGuidePosition(curPos)
    }
    scaffold.dialog.show()
}

