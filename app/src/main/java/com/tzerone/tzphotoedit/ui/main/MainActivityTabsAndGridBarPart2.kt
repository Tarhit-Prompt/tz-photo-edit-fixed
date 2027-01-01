package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.applyGuideCount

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

internal fun MainActivity.showGuideCountDialogImpl() {
    val dark = ThemeManager.isDark(this)
    val maxGuides = 500
    var hCount = project.grid.hGuides.size.coerceIn(0, maxGuides)
    var vCount = project.grid.vGuides.size.coerceIn(0, maxGuides)

    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(10), dp(18), dp(6))
    }

    fun makeStepper(label: String, initial: Int, onChange: (Int) -> Unit): Pair<LinearLayout, (Int) -> Unit> {
        var count = initial.coerceIn(0, maxGuides)
        var syncing = false
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(10))
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(6))
        }
        val tv = TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val etCount = EditText(this).apply {
            setText(count.toString())
            inputType = InputType.TYPE_CLASS_NUMBER
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            isSingleLine = true
            setPadding(dp(8), dp(2), dp(8), dp(2))
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            layoutParams = LinearLayout.LayoutParams(dp(64), dp(32)).apply {
                marginEnd = dp(6)
            }
        }
        val sb = SeekBar(this).apply {
            max = maxGuides
            progress = count
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ThemeManager.applySeekBarTheme(this, dark)
        }
        fun update(v: Int, syncText: Boolean = true) {
            count = v.coerceIn(0, maxGuides)
            syncing = true
            sb.progress = count
            if (syncText && etCount.text?.toString() != count.toString()) {
                etCount.setText(count.toString())
                etCount.setSelection(etCount.text.length)
            }
            syncing = false
            onChange(count)
        }
        val btnClearAxis = TextView(this).apply {
            text = "×"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.dangerColor(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(0) }
        }
        topRow.addView(tv)
        topRow.addView(etCount)
        topRow.addView(btnClearAxis)

        etCount.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (syncing) return
                val parsed = s?.toString()?.trim()?.toIntOrNull() ?: return
                val clamped = parsed.coerceIn(0, maxGuides)
                if (clamped != parsed) {
                    update(clamped, syncText = true)
                } else {
                    update(clamped, syncText = false)
                }
            }
        })

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val btnMinus = TextView(this).apply {
            text = "−"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@showGuideCountDialogImpl, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(count - 1) }
        }
        val btnPlus = TextView(this).apply {
            text = "+"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            background = ThemeManager.circleButtonDrawable(this@showGuideCountDialogImpl, dark)
            ThemeManager.styleOutlineCircleView(this)
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            setOnClickListener { update(count + 1) }
        }
        sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                if (fromUser && !syncing) update(p)
            }
            override fun onStartTrackingTouch(s: SeekBar?) = Unit
            override fun onStopTrackingTouch(s: SeekBar?) = Unit
        })
        row.addView(btnMinus)
        row.addView(sb)
        row.addView(btnPlus)
        col.addView(topRow)
        col.addView(row)
        return col to { v: Int -> update(v, syncText = true) }
    }

    val (hView, setH) = makeStepper("Horizontal Guides", hCount) { hCount = it }
    val (vView, setV) = makeStepper("Vertical Guides", vCount) { vCount = it }
    root.addView(hView)
    root.addView(vView)

    val quickRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(4), 0, 0)
    }
    fun addQuick(lbl: String, h: Int, v: Int, isLast: Boolean = false) {
        quickRow.addView(TextView(this).apply {
            text = lbl
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (h == 0 && v == 0) ThemeManager.dangerColor(dark) else ThemeManager.textPrimary(dark))
            gravity = Gravity.CENTER
            isSingleLine = true
            background = ThemeManager.pillDrawable(this@showGuideCountDialogImpl, dark, active = false, radiusDp = 8)
            setPadding(dp(4), dp(7), dp(4), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (!isLast) marginEnd = dp(5)
            }
            setOnClickListener {
                setH(h)
                setV(v)
            }
        })
    }
    addQuick("2×2", 2, 2)
    addQuick("3×3", 3, 3)
    addQuick("4×4", 4, 4)
    addQuick("5×5", 5, 5)
    addQuick("Clear", 0, 0, isLast = true)
    root.addView(quickRow)

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Guide Count",
        footerActions = listOf(
            ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("OK", ThemeManager.accentPrimary(dark)) { d ->
                d.dismiss()
                binding.canvasStage.applyGuideCount(hCount, vCount)
            }
        )
    ) { body, _ ->
        root.setPadding(dp(2), dp(4), dp(2), dp(4))
        body.addView(root)
    }
    scaffold.dialog.show()
}

internal var cachedAdvancedGridTool: Boolean? = null

internal fun MainActivity.applyAppSettingsImpl(settings: AppSettingsData) {
    cachedAdvancedGridTool = settings.advancedGridTool
    binding.canvasStage.advancedGridTool = settings.advancedGridTool
    binding.canvasStage.cutoutHighContrastAnts = settings.cutoutHighContrastAnts
    binding.canvasStage.dragToSelectEnabled = settings.dragToSelectEnabled
    binding.canvasStage.rotationSnapEnabled = settings.rotationSnapEnabled
    if (isLayersDrawerInitialized) {
        layersDrawerController.setMarkToSelectEnabled(settings.markToSelectEnabled)
    }
    rebuildFooterTabs(settings)
    applyMainToolsLayout()

    if (!isTabVisibleInFooter(activeTab, settings)) {
        activeTab = fallbackVisibleFooterTab(settings, preferred = lastNonEffectsTab)
        lastNonEffectsTab = activeTab
        syncTabHighlight()
        if (isOptionExpandInitialized && !optionExpandController.isOpen()) {
            renderBottomOptionsStrip()
        }
    }
    syncGridOverlayState()
}

