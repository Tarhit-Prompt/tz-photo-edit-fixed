package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.MaterialEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.EmbossConfig
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextBackgroundConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.TextureHistoryStore
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildTextSizeToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) TzPhotoEditRenderer.remeasureTextLayer(cur.copy(fontSize = 96f), cur, context) else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        addTzPhotoEditSlider(left, "size", 1, 1200, tl.fontSize.toInt().coerceIn(1, 1200), { "${it}px" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) TzPhotoEditRenderer.remeasureTextLayer(cur.copy(fontSize = v.toFloat()), cur, context) else cur
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildPaddingToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val target = getTargetLayers().firstOrNull {
        it is TextLayer || it is ImageLayer || it is ShapeLayer
    } ?: sel ?: return true

    fun readPad(l: CanvasLayer): com.tzerone.tzphotoedit.model.LayerPaddingConfig = when (l) {
        is TextLayer -> l.boxPadding
        is ImageLayer -> l.boxPadding
        is ShapeLayer -> l.boxPadding
        else -> com.tzerone.tzphotoedit.model.LayerPaddingConfig()
    }

    fun applyPad(
        transform: (com.tzerone.tzphotoedit.model.LayerPaddingConfig) -> com.tzerone.tzphotoedit.model.LayerPaddingConfig
    ) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> {
                    val next = transform(cur.boxPadding)
                    val effL = if (next.enabled) (12f + next.left).coerceIn(0f, 360f) else 12f
                    val effR = if (next.enabled) (12f + next.right).coerceIn(0f, 360f) else 12f
                    TzPhotoEditRenderer.remeasureTextLayer(
                        cur.copy(boxPadding = next, paddingLeft = effL, paddingRight = effR),
                        cur,
                        context
                    )
                }
                is ImageLayer -> cur.copy(boxPadding = transform(cur.boxPadding))
                is ShapeLayer -> cur.copy(boxPadding = transform(cur.boxPadding))
                else -> cur
            }
        }
    }

    val initPad = readPad(target)
    var isLocked = initPad.locked
    val d = isDark()
    val lockAccentBlue = if (d) Color.parseColor("#2F6BFF") else Color.parseColor("#1E88E5")

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            applyPad {
                com.tzerone.tzphotoedit.model.LayerPaddingConfig(
                    enabled = false,
                    locked = true,
                    top = 0f,
                    bottom = 0f,
                    left = 0f,
                    right = 0f
                )
            }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, initPad.enabled) { en ->
            applyPad { it.copy(enabled = en) }
        }

        // Modern boxy mode cards matching Relative Position / Align theme
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(10) }
        }

        val slidersContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(12) }
        }
        val presetValues = listOf(0, 8, 16, 24, 40, 64)
        val presetBtns = ArrayList<TextView>(presetValues.size)

        lateinit var btnLockedMode: TextView
        lateinit var btnUnlockedMode: TextView

        fun refreshPresetChips() {
            val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
            val allEqual = curPad.top == curPad.bottom && curPad.bottom == curPad.left && curPad.left == curPad.right
            val activeVal = if (allEqual && curPad.enabled) curPad.top.roundToInt() else -1
            val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
            val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
            val fg = if (d) Color.WHITE else ThemeManager.textPrimary(false)
            for (i in presetValues.indices) {
                val isAct = presetValues[i] == activeVal
                presetBtns[i].background = GradientDrawable().apply {
                    setColor(if (isAct) actFill else offFill)
                    cornerRadius = dp(9).toFloat()
                    setStroke(dp(1), if (isAct) actStroke else offStroke)
                }
                presetBtns[i].setTextColor(fg)
            }
        }

        fun styleModeBtn(btn: TextView, active: Boolean) {
            val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
            val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
            val fg = if (d) Color.WHITE else ThemeManager.textPrimary(false)
            btn.background = GradientDrawable().apply {
                setColor(if (active) actFill else offFill)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (active) actStroke else offStroke)
            }
            btn.setTextColor(fg)
            btn.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }

        fun refreshLockVisual() {
            styleModeBtn(btnLockedMode, isLocked)
            styleModeBtn(btnUnlockedMode, !isLocked)
            refreshPresetChips()
        }

        fun rebuildSliders() {
            slidersContainer.removeAllViews()
            val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
            if (isLocked) {
                val avg = ((curPad.top + curPad.bottom + curPad.left + curPad.right) / 4f)
                    .roundToInt().coerceIn(0, 300)
                addTzPhotoEditSlider(slidersContainer, "padding (all sides)", 0, 300, avg, { "${it}px" }) { v ->
                    val fv = v.toFloat()
                    applyPad {
                        it.copy(enabled = true, locked = true, top = fv, bottom = fv, left = fv, right = fv)
                    }
                    refreshPresetChips()
                }
            } else {
                addTzPhotoEditSlider(slidersContainer, "top", 0, 300, curPad.top.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, top = v.toFloat()) }
                    refreshPresetChips()
                }
                addTzPhotoEditSlider(slidersContainer, "bottom", 0, 300, curPad.bottom.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, bottom = v.toFloat()) }
                    refreshPresetChips()
                }
                addTzPhotoEditSlider(slidersContainer, "left", 0, 300, curPad.left.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, left = v.toFloat()) }
                    refreshPresetChips()
                }
                addTzPhotoEditSlider(slidersContainer, "right", 0, 300, curPad.right.roundToInt().coerceIn(0, 300), { "${it}px" }) { v ->
                    applyPad { it.copy(enabled = true, locked = false, right = v.toFloat()) }
                    refreshPresetChips()
                }
            }
            refreshPanelScroll(left)
        }

        btnLockedMode = TextView(context).apply {
            text = "All Sides"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) }
            setOnClickListener {
                if (!isLocked) {
                    isLocked = true
                    val curPad = readPad(getTargetLayers().firstOrNull() ?: getSelectedLayer() ?: target)
                    val uni = maxOf(curPad.top, curPad.bottom, curPad.left, curPad.right)
                    applyPad { it.copy(locked = true, top = uni, bottom = uni, left = uni, right = uni) }
                    refreshLockVisual()
                    rebuildSliders()
                }
            }
        }

        btnUnlockedMode = TextView(context).apply {
            text = "Directional"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(6) }
            setOnClickListener {
                if (isLocked) {
                    isLocked = false
                    applyPad { it.copy(locked = false) }
                    refreshLockVisual()
                    rebuildSliders()
                }
            }
        }

        modeRow.addView(btnLockedMode)
        modeRow.addView(btnUnlockedMode)

        for ((pIdx, pv) in presetValues.withIndex()) {
            val chip = TextView(context).apply {
                text = "${pv}"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    val mStart = if (pIdx == 0) 0 else dp(3)
                    val mEnd = if (pIdx == presetValues.lastIndex) 0 else dp(3)
                    setMargins(mStart, 0, mEnd, 0)
                }
                setOnClickListener {
                    val fv = pv.toFloat()
                    applyPad {
                        it.copy(enabled = pv > 0, locked = true, top = fv, bottom = fv, left = fv, right = fv)
                    }
                    isLocked = true
                    refreshLockVisual()
                    rebuildSliders()
                }
            }
            presetBtns.add(chip)
            presetRow.addView(chip)
        }
        content.addView(modeRow)
        content.addView(slidersContainer)
        content.addView(presetRow)

        refreshLockVisual()
        rebuildSliders()
    }
    return true
}

internal fun ToolPanelHost.buildTextStyleToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) {
                    TzPhotoEditRenderer.remeasureTextLayer(
                        cur.copy(bold = false, italic = false, underline = false, strikethrough = false),
                        cur,
                        context
                    )
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        fun applyStyleUpdate(transform: (TextLayer) -> TextLayer) {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) TzPhotoEditRenderer.remeasureTextLayer(transform(cur), cur, context) else cur
            }
        }

        lateinit var cardBold: LinearLayout
        lateinit var cardItalic: LinearLayout
        lateinit var cardUnderline: LinearLayout
        lateinit var cardStrike: LinearLayout

        fun syncCards() {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            styleBoxyGridIconCard(cardBold, cur.bold)
            styleBoxyGridIconCard(cardItalic, cur.italic)
            styleBoxyGridIconCard(cardUnderline, cur.underline)
            styleBoxyGridIconCard(cardStrike, cur.strikethrough)
        }

        val styleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(4), 0, dp(4))
        }

        fun makeBox(iconRes: Int, active: Boolean, onClick: () -> Unit): LinearLayout {
            return createBoxyGridIconCard(
                iconRes = iconRes,
                active = active,
                forceDarkCardWhiteIcon = true,
                iconSizeDp = 26,
                onClick = onClick
            ).apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(62), 1f).apply {
                    setMargins(dp(4), dp(2), dp(4), dp(2))
                }
            }
        }

        cardBold = makeBox(R.drawable.ic_text_bold, tl.bold) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(bold = !cur.bold) }
            syncCards()
        }
        cardItalic = makeBox(R.drawable.ic_text_italic, tl.italic) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(italic = !cur.italic) }
            syncCards()
        }
        cardUnderline = makeBox(R.drawable.ic_text_underline, tl.underline) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(underline = !cur.underline) }
            syncCards()
        }
        cardStrike = makeBox(R.drawable.ic_text_strikethrough, tl.strikethrough) {
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            applyStyleUpdate { it.copy(strikethrough = !cur.strikethrough) }
            syncCards()
        }

        styleRow.addView(cardBold)
        styleRow.addView(cardItalic)
        styleRow.addView(cardUnderline)
        styleRow.addView(cardStrike)
        left.addView(styleRow)
    }
    return true
}

internal fun ToolPanelHost.buildTextCurveToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    var advanceMode = tl.curveDecimal != 0f

    fun applyCurveFloat(value: Float) {
        val clamped = (kotlin.math.round(value * 10f) / 10f).coerceIn(-100f, 100f)
        val intPart = kotlin.math.truncate(clamped).toInt()
        val decPart = kotlin.math.round((clamped - intPart.toFloat()) * 10f) / 10f
        updateTargetLayersLive { cur ->
            if (cur is TextLayer) {
                TzPhotoEditRenderer.remeasureTextLayer(
                    cur.copy(curve = intPart, curveDecimal = decPart),
                    cur,
                    context
                )
            } else cur
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            advanceMode = false
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) {
                    TzPhotoEditRenderer.remeasureTextLayer(cur.copy(curve = 0, curveDecimal = 0f), cur, context)
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        left.clipChildren = false
        left.clipToPadding = false
        left.setPadding(dp(12), dp(6), dp(12), dp(6))

        val sliderHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun styleModeBtn(tv: TextView, active: Boolean) {
            val fill = if (active) {
                if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
            } else {
                if (d) Color.parseColor("#262628") else ThemeManager.panelSecondaryBg(false)
            }
            val stroke = if (active) {
                if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
            } else {
                if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
            }
            val fg = if (active) {
                if (d) Color.WHITE else ThemeManager.textPrimary(false)
            } else {
                ThemeManager.textSecondary(d)
            }
            tv.setTextColor(fg)
            tv.typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            tv.background = GradientDrawable().apply {
                setColor(fill)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), stroke)
            }
        }

        lateinit var btnNormal: TextView
        lateinit var btnAdvance: TextView

        fun rebuildCurveSlider() {
            sliderHost.removeAllViews()
            val curLayer = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer() ?: tl) as? TextLayer ?: tl
            val eff = curLayer.effectiveCurve().coerceIn(-100f, 100f)
            if (advanceMode) {
                val curTenths = (eff * 10f).roundToInt().coerceIn(-1000, 1000)
                addTzPhotoEditSlider(
                    parent = sliderHost,
                    label = "bending",
                    min = -1000,
                    max = 1000,
                    current = curTenths,
                    formatValue = { String.format(java.util.Locale.US, "%.1f°", it / 10f) }
                ) { v ->
                    applyCurveFloat(v / 10f)
                }
            } else {
                val curInt = eff.roundToInt().coerceIn(-100, 100)
                addTzPhotoEditSlider(
                    parent = sliderHost,
                    label = "bending",
                    min = -100,
                    max = 100,
                    current = curInt,
                    formatValue = { "${it}°" }
                ) { v ->
                    applyCurveFloat(v.toFloat())
                }
            }
            styleModeBtn(btnNormal, !advanceMode)
            styleModeBtn(btnAdvance, advanceMode)
        }

        btnNormal = TextView(context).apply {
            text = "Normal"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = 0
                marginEnd = dp(4)
            }
            setOnClickListener {
                if (advanceMode) {
                    advanceMode = false
                    val curLayer = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer() ?: tl) as? TextLayer ?: tl
                    val snapped = curLayer.effectiveCurve().roundToInt().toFloat()
                    applyCurveFloat(snapped)
                    rebuildCurveSlider()
                }
            }
        }
        btnAdvance = TextView(context).apply {
            text = "Advance"
            textSize = 12.5f
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(4)
                marginEnd = 0
            }
            setOnClickListener {
                if (!advanceMode) {
                    advanceMode = true
                    rebuildCurveSlider()
                }
            }
        }
        modeRow.addView(btnNormal)
        modeRow.addView(btnAdvance)
        left.addView(sliderHost)
        left.addView(modeRow)
        rebuildCurveSlider()
    }
    return true
}

internal fun ToolPanelHost.buildTextBgToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    fun updateTextBg(transform: (TextBackgroundConfig) -> TextBackgroundConfig) {
        updateTargetLayersLive { cur ->
            if (cur is TextLayer) {
                val next = cur.copy(background = transform(cur.background))
                TzPhotoEditRenderer.remeasureTextLayer(next, cur, context)
            } else cur
        }
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateTextBg { TextBackgroundConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addUnifiedColorSection(
            parent = left,
            sectionKey = "text_bg",
            showEnableToggle = true,
            initialEnabled = tl.background.enabled,
            supportsGradient = true,
            initialGradientMode = tl.background.fillType == FillType.GRADIENT,
            currentColor = { ((getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer)?.background?.color ?: tl.background.color },
            currentGradient = { ((getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer)?.background?.gradient ?: tl.background.gradient },
            onToggleEnabled = { en ->
                updateTextBg { it.copy(enabled = en) }
            },
            onPickColor = { c ->
                updateTextBg { it.copy(enabled = true, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateTextBg { it.copy(enabled = true, fillType = FillType.GRADIENT, gradient = g) }
            }
        )
        addTzPhotoEditSlider(content, "corner radius", 0, 200, tl.background.radius.toInt().coerceIn(0, 200), { "${it}px" }) { v ->
            updateTextBg { it.copy(enabled = true, radius = v.toFloat()) }
        }
        addTzPhotoEditSlider(content, "background size", 0, 500, tl.background.size.coerceIn(0, 500), { "$it%" }) { v ->
            updateTextBg { it.copy(enabled = true, size = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildTextAlignToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = null
    ) { left ->
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        fun rebuild() {
            row.removeAllViews()
            val cur = (getTargetLayers().firstOrNull { it is TextLayer } ?: getSelectedLayer()) as? TextLayer ?: tl
            fun addAlignBox(iconRes: Int, alignValue: Int) {
                val card = createBoxyGridIconCard(
                    iconRes = iconRes,
                    active = cur.align == alignValue,
                    forceDarkCardWhiteIcon = true,
                    iconSizeDp = 26
                ) {
                    updateTargetLayersLive { if (it is TextLayer) it.copy(align = alignValue) else it }
                    rebuild()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(58), 1f).apply {
                        setMargins(dp(4), dp(3), dp(4), dp(3))
                    }
                }
                row.addView(card)
            }
            addAlignBox(R.drawable.ic_text_align_left, 0)
            addAlignBox(R.drawable.ic_text_align_center, 1)
            addAlignBox(R.drawable.ic_text_align_right, 2)
        }
        rebuild()
        left.addView(row)
    }
    return true
}

internal fun ToolPanelHost.buildTextSpacingToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val tl = (getTargetLayers().firstOrNull { it is TextLayer } ?: sel) as? TextLayer ?: return true
    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) {
                    TzPhotoEditRenderer.remeasureTextLayer(cur.copy(letterSpacing = 0f, lineSpacing = 1.15f), cur, context)
                } else cur
            }
            refreshActiveTool()
        }
    ) { left ->
        // Balanced ~132dp total inside 145dp optionExpandBody: zero vertical scroll needed, full 32dp +/- buttons, clean 16dp gap between sliders
        left.clipChildren = false
        left.clipToPadding = false
        left.setPadding(dp(12), dp(8), dp(12), dp(8))
        addTzPhotoEditSlider(left, "letter spacing", -30, 200, (tl.letterSpacing * 100f).roundToInt().coerceIn(-30, 200), { "$it" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) TzPhotoEditRenderer.remeasureTextLayer(cur.copy(letterSpacing = v / 100f), cur, context) else cur
            }
        }
        addTzPhotoEditSlider(left, "line spacing", 40, 400, (tl.lineSpacing * 100f).roundToInt().coerceIn(40, 400), { "$it" }) { v ->
            updateTargetLayersLive { cur ->
                if (cur is TextLayer) TzPhotoEditRenderer.remeasureTextLayer(cur.copy(lineSpacing = v / 100f), cur, context) else cur
            }
        }
        for (i in 0 until left.childCount) {
            val block = left.getChildAt(i) as? LinearLayout ?: continue
            block.clipChildren = false
            block.clipToPadding = false
            block.setPadding(0, 0, 0, 0)
            val bLp = block.layoutParams as? LinearLayout.LayoutParams
            if (bLp != null) {
                bLp.topMargin = 0
                bLp.bottomMargin = if (i == 0) dp(16) else 0
                block.layoutParams = bLp
            }
            if (block.childCount >= 1) {
                val labelRow = block.getChildAt(0) as? LinearLayout
                labelRow?.setPadding(dp(2), 0, dp(2), dp(4))
                if (labelRow != null) {
                    for (j in 0 until labelRow.childCount) {
                        val tv = labelRow.getChildAt(j) as? TextView ?: continue
                        tv.textSize = 12f
                        tv.includeFontPadding = false
                        tv.setPadding(tv.paddingLeft, 0, tv.paddingRight, 0)
                    }
                }
            }
            if (block.childCount >= 2) {
                val sliderRow = block.getChildAt(1) as? LinearLayout
                val srLp = sliderRow?.layoutParams as? LinearLayout.LayoutParams
                if (srLp != null) {
                    srLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
                    sliderRow.layoutParams = srLp
                }
                sliderRow?.setPadding(0, 0, 0, 0)
                sliderRow?.clipChildren = false
                sliderRow?.clipToPadding = false
            }
        }
    }
    return true
}

internal fun ToolPanelHost.buildReflectionToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull { it is TextLayer || it is ShapeLayer || it is ImageLayer } ?: sel
    val refl = when (refLayer) {
        is TextLayer -> refLayer.reflection
        is ShapeLayer -> refLayer.reflection
        is ImageLayer -> refLayer.reflection
        else -> {
            buildPopupShell(body) { left ->
                left.addView(TextView(context).apply {
                    text = "Select a text, shape, or image layer to adjust Reflection."
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(isDark()))
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                })
            }
            return true
        }
    }
    fun updateRefl(transform: (ReflectionConfig) -> ReflectionConfig) {
        updateTargetLayersLive { cur ->
            when (cur) {
                is TextLayer -> cur.copy(reflection = transform(cur.reflection))
                is ShapeLayer -> cur.copy(reflection = transform(cur.reflection))
                is ImageLayer -> cur.copy(reflection = transform(cur.reflection))
                else -> cur
            }
        }
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateRefl { ReflectionConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, refl.enabled) { en ->
            updateRefl { it.copy(enabled = en) }
        }
        addTzPhotoEditSlider(content, "vertical offset", -500, 500, refl.offset.roundToInt().coerceIn(-500, 500), { "${it}px" }) { v ->
            updateRefl { it.copy(enabled = true, offset = v.toFloat()) }
        }
        addTzPhotoEditSlider(content, "opacity", 0, 100, refl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, opacity = v) }
        }
        addTzPhotoEditSlider(content, "stretch", 10, 300, refl.stretch.coerceIn(10, 300), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, stretch = v) }
        }
        addTzPhotoEditSlider(content, "gradient", 0, 100, refl.gradient.coerceIn(0, 100), { "$it%" }) { v ->
            updateRefl { it.copy(enabled = true, gradient = v) }
        }
        val d = isDark()
        val revRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        revRow.addView(TextView(context).apply {
            text = "Gradient Reverse"
            textSize = 13f
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val swRev = SwitchMaterial(context).apply {
            isChecked = refl.gradientReverse
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                updateRefl { it.copy(enabled = true, gradientReverse = checked) }
            }
        }
        revRow.addView(swRev)
        content.addView(revRow)
    }
    return true
}
