package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.EmbossConfig
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowConfig
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RimLightConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.ShiningStyle
import com.tzerone.tzphotoedit.model.TextLayer
import java.util.WeakHashMap
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildEmbossToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val em = when (refLayer) {
        is TextLayer -> refLayer.emboss
        is ShapeLayer -> refLayer.emboss
        is ImageLayer -> refLayer.emboss
        else -> return true
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateEmboss { EmbossConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, em.enabled) { en ->
            updateEmboss { it.copy(enabled = en) }
        }
        addLightAngleControl(
            parent = content,
            initialAngle = em.lightAngle,
            initialSim = em.simulateLighting,
            showSimToggle = true,
            onSimToggle = { sim ->
                updateEmboss { it.copy(enabled = true, simulateLighting = sim) }
            },
            onAngleChanged = { ang ->
                updateEmboss { it.copy(enabled = true, lightAngle = ang) }
            }
        )
        addTzPhotoEditSlider(content, "intensity", 0, 100, em.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, intensity = v) }
        }
        addTzPhotoEditSlider(content, "ambient light", 0, 100, em.ambient.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, ambient = v) }
        }
        addTzPhotoEditSlider(content, "specular", 0, 100, em.hardness.coerceIn(0, 100), { "$it%" }) { v ->
            updateEmboss { it.copy(enabled = true, hardness = v) }
        }
        addTzPhotoEditSlider(content, "bevel", 1, 100, em.bevel.coerceIn(1, 100), { "$it" }) { v ->
            updateEmboss { it.copy(enabled = true, bevel = v) }
        }
    }
    return true
}

private fun ToolPanelHost.lightingSectionCard(title: String): LinearLayout {
    val d = isDark()
    val card = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            setColor(ThemeManager.panelSecondaryBg(d))
            cornerRadius = dp(14).toFloat()
            setStroke(dp(1), ThemeManager.borderColor(d))
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(4)
            bottomMargin = dp(6)
        }
    }
    card.addView(TextView(context).apply {
        text = title
        textSize = 12.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.textPrimary(d))
        includeFontPadding = false
        setPadding(dp(2), 0, dp(2), dp(8))
    })
    return card
}

private fun ToolPanelHost.styleLightingPill(
    pill: LinearLayout,
    active: Boolean,
    cache: WeakHashMap<LinearLayout, Boolean>,
    force: Boolean = false
) {
    if (!force && cache[pill] == active) return
    cache[pill] = active
    val d = isDark()
    val activeBg = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
    val inactiveBg = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
    val activeStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
    val inactiveStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
    val fg = if (active) {
        if (d) Color.WHITE else ThemeManager.textPrimary(false)
    } else {
        ThemeManager.textSecondary(d)
    }
    pill.background = GradientDrawable().apply {
        setColor(if (active) activeBg else inactiveBg)
        cornerRadius = dp(10).toFloat()
        setStroke(dp(1), if (active) activeStroke else inactiveStroke)
    }
    (pill.getChildAt(0) as? ImageView)?.setColorFilter(fg)
    (pill.getChildAt(1) as? TextView)?.apply {
        setTextColor(fg)
        typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

private fun ToolPanelHost.makeLightingIconPill(
    iconRes: Int,
    label: String,
    active: Boolean,
    cache: WeakHashMap<LinearLayout, Boolean>,
    heightDp: Int = 36,
    hPadDp: Int = 10,
    onClick: () -> Unit
): LinearLayout {
    val pill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dp(hPadDp), 0, dp(hPadDp), 0)
        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        addView(TextView(context).apply {
            text = label
            textSize = 11.5f
            isSingleLine = true
            includeFontPadding = false
            gravity = Gravity.CENTER_VERTICAL
        })
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(heightDp)
        )
        setOnClickListener { onClick() }
    }
    styleLightingPill(pill, active, cache, force = true)
    return pill
}

internal fun ToolPanelHost.buildShiningToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val sh = when (refLayer) {
        is TextLayer -> refLayer.shining
        is ShapeLayer -> refLayer.shining
        is ImageLayer -> refLayer.shining
        else -> return true
    }
    fun currentShining(): ShiningConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.shining
        is ShapeLayer -> cur.shining
        is ImageLayer -> cur.shining
        else -> sh
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateShining { ShiningConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, sh.enabled) { en ->
            updateShining { it.copy(enabled = en) }
        }
        val pillCache = WeakHashMap<LinearLayout, Boolean>()
        val stylePills = LinkedHashMap<ShiningStyle, LinearLayout>()

        fun syncStylePills(activeStyle: ShiningStyle = currentShining().style) {
            for ((st, pill) in stylePills) {
                styleLightingPill(pill, st == activeStyle, pillCache)
            }
        }

        // Compact horizontal icon-left + text-right Style buttons
        val styleScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, dp(6), 0, dp(6))
        }
        bindScrollMemory("shining_styles_strip", styleScroll)
        val styleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val allStyles = ShiningStyle.entries
        for ((idx, st) in allStyles.withIndex()) {
            val iconRes = when (st) {
                ShiningStyle.SWEEP -> R.drawable.ic_shining
                ShiningStyle.DUAL_BEAM -> R.drawable.ic_relight
                ShiningStyle.TOP_EDGE_GLEAM -> R.drawable.ic_brightness
                ShiningStyle.BOTTOM_EDGE_GLEAM -> R.drawable.ic_align_edge_bottom
                ShiningStyle.EDGE_DUAL_STREAK -> R.drawable.ic_contrast
                ShiningStyle.ANAMORPHIC_FLARE -> R.drawable.ic_effects
                ShiningStyle.STARBURST -> R.drawable.ic_glow
                ShiningStyle.SATIN_SHEEN -> R.drawable.ic_rim_light
            }
            val pill = makeLightingIconPill(
                iconRes = iconRes,
                label = st.label,
                active = st == sh.style,
                cache = pillCache,
                heightDp = 36,
                hPadDp = 10
            ) {
                updateShining { it.copy(enabled = true, style = st) }
                syncStylePills(st)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(36)
                ).apply {
                    if (idx < allStyles.lastIndex) marginEnd = dp(6)
                }
            }
            stylePills[st] = pill
            styleRow.addView(pill)
        }
        styleScroll.addView(styleRow)
        content.addView(styleScroll)

        // Original Color / Gradient / Auto section directly without extra wrapper box
        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_shining_color",
            modeHeading = "Shining Color",
            showEnableToggle = false,
            isAutoMode = { currentShining().colorAuto },
            isGradientMode = { currentShining().fillType == FillType.GRADIENT },
            currentColor = { currentShining().color },
            currentGradient = { currentShining().gradient },
            onSelectAuto = {
                updateShining { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curSh = currentShining()
                val nextColor = if (curSh.colorAuto) seededLuminousColorFromLayer(curLayer, curSh.color) else curSh.color
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curSh = currentShining()
                val nextGrad = if (curSh.colorAuto) seededLuminousGradientFromLayer(curLayer, curSh.gradient) else curSh.gradient
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateShining { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )

        // Direction control directly (slider on top, dial centered below)
        addLightAngleControl(
            parent = content,
            initialAngle = sh.angle,
            initialSim = false,
            showSimToggle = false,
            onAngleChanged = { ang ->
                updateShining { it.copy(enabled = true, angle = ang) }
            }
        )

        addTzPhotoEditSlider(content, "intensity", 0, 100, sh.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, intensity = v) }
        }
        addTzPhotoEditSlider(content, "beam width", 8, 100, sh.width.coerceIn(8, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, width = v) }
        }
        addTzPhotoEditSlider(content, "softness", 0, 100, sh.softness.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, softness = v) }
        }
        addTzPhotoEditSlider(content, "position", 0, 100, sh.position.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, position = v) }
        }
        addTzPhotoEditSlider(content, "specular glint", 0, 100, sh.specularBoost.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, specularBoost = v) }
        }
        addTzPhotoEditSlider(content, "opacity", 0, 100, sh.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateShining { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildGlowToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val gl = when (refLayer) {
        is TextLayer -> refLayer.glow
        is ShapeLayer -> refLayer.glow
        is ImageLayer -> refLayer.glow
        else -> return true
    }
    fun currentGlow(): GlowConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.glow
        is ShapeLayer -> cur.glow
        is ImageLayer -> cur.glow
        else -> gl
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateGlow { GlowConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, gl.enabled) { en ->
            updateGlow { it.copy(enabled = en) }
        }
        val pillCache = WeakHashMap<LinearLayout, Boolean>()
        val modePills = LinkedHashMap<GlowMode, LinearLayout>()

        fun syncGlowModePills(activeMode: GlowMode = currentGlow().mode) {
            for ((gm, pill) in modePills) {
                styleLightingPill(pill, gm == activeMode, pillCache)
            }
        }

        // Symmetrical 3-column compact icon-left + text-right Mode buttons
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(6)
            }
        }
        val allModes = GlowMode.entries
        for ((idx, gm) in allModes.withIndex()) {
            val iconRes = when (gm) {
                GlowMode.OUTER -> R.drawable.ic_glow
                GlowMode.INNER -> R.drawable.ic_inner_shadow
                GlowMode.BOTH -> R.drawable.ic_shining
            }
            val pill = makeLightingIconPill(
                iconRes = iconRes,
                label = gm.label,
                active = gm == gl.mode,
                cache = pillCache,
                heightDp = 36,
                hPadDp = 8
            ) {
                updateGlow { it.copy(enabled = true, mode = gm) }
                syncGlowModePills(gm)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    if (idx < allModes.lastIndex) marginEnd = dp(6)
                }
            }
            modePills[gm] = pill
            modeRow.addView(pill)
        }
        content.addView(modeRow)

        // Original Color / Gradient / Auto section directly without extra wrapper box
        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_glow_color",
            modeHeading = "Glow Color",
            showEnableToggle = false,
            isAutoMode = { currentGlow().colorAuto },
            isGradientMode = { currentGlow().fillType == FillType.GRADIENT },
            currentColor = { currentGlow().color },
            currentGradient = { currentGlow().gradient },
            onSelectAuto = {
                updateGlow { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curGl = currentGlow()
                val nextColor = if (curGl.colorAuto) seededLuminousColorFromLayer(curLayer, curGl.color) else curGl.color
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curGl = currentGlow()
                val nextGrad = if (curGl.colorAuto) seededLuminousGradientFromLayer(curLayer, curGl.gradient) else curGl.gradient
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateGlow { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )

        addTzPhotoEditSlider(content, "radius", 1, 120, gl.radius.roundToInt().coerceIn(1, 120), { "${it}px" }) { v ->
            updateGlow { it.copy(enabled = true, radius = v.toFloat()) }
        }
        addTzPhotoEditSlider(content, "spread", 0, 100, gl.spread.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, spread = v) }
        }
        addTzPhotoEditSlider(content, "intensity", 0, 100, gl.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, intensity = v) }
        }
        addTzPhotoEditSlider(content, "opacity", 0, 100, gl.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateGlow { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}

internal fun ToolPanelHost.buildRimLightToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val rim = when (refLayer) {
        is TextLayer -> refLayer.rimLight
        is ShapeLayer -> refLayer.rimLight
        is ImageLayer -> refLayer.rimLight
        else -> return true
    }
    fun currentRim(): RimLightConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.rimLight
        is ShapeLayer -> cur.rimLight
        is ImageLayer -> cur.rimLight
        else -> rim
    }
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateRimLight { RimLightConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addEnabledSection(left, rim.enabled) { en ->
            updateRimLight { it.copy(enabled = en) }
        }
        addAutoColorGradientSection(
            parent = content,
            sectionKey = "layer_rim_light_color",
            modeHeading = "Rim Color",
            showEnableToggle = false,
            isAutoMode = { currentRim().colorAuto },
            isGradientMode = { currentRim().fillType == FillType.GRADIENT },
            currentColor = { currentRim().color },
            currentGradient = { currentRim().gradient },
            onSelectAuto = {
                updateRimLight { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curRim = currentRim()
                val nextColor = if (curRim.colorAuto) seededLuminousColorFromLayer(curLayer, curRim.color) else curRim.color
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = nextColor) }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull {
                    it is TextLayer || it is ShapeLayer || it is ImageLayer
                } ?: getSelectedLayer()
                val curRim = currentRim()
                val nextGrad = if (curRim.colorAuto) seededLuminousGradientFromLayer(curLayer, curRim.gradient) else curRim.gradient
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = nextGrad) }
            },
            onPickColor = { c ->
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.COLOR, color = c) }
            },
            onPickGradient = { g ->
                updateRimLight { it.copy(enabled = true, colorAuto = false, fillType = FillType.GRADIENT, gradient = g) }
            }
        )
        addLightAngleControl(
            parent = content,
            initialAngle = rim.angle,
            initialSim = false,
            showSimToggle = false,
            onAngleChanged = { ang ->
                updateRimLight { it.copy(enabled = true, angle = ang) }
            }
        )
        addTzPhotoEditSlider(content, "rim width", 4, 100, rim.width.coerceIn(4, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, width = v) }
        }
        addTzPhotoEditSlider(content, "softness", 0, 100, rim.softness.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, softness = v) }
        }
        addTzPhotoEditSlider(content, "coverage", 15, 100, rim.coverage.coerceIn(15, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, coverage = v) }
        }
        addTzPhotoEditSlider(content, "intensity", 0, 100, rim.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, intensity = v) }
        }
        addTzPhotoEditSlider(content, "outer halo", 0, 100, rim.outerHalo.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, outerHalo = v) }
        }
        addTzPhotoEditSlider(content, "opacity", 0, 100, rim.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRimLight { it.copy(enabled = true, opacity = v) }
        }
    }
    return true
}
