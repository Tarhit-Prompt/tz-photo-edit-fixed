package com.tzerone.tzphotoedit.ui.tools.shadow3d

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.engine.render.RenderPools
import com.tzerone.tzphotoedit.engine.ShadowPolarMath
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ThreeDShadowConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.ui.tools.SliderControl
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.LightAngleDialView
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addAutoColorGradientSection
import com.tzerone.tzphotoedit.ui.tools.addTzPhotoEditSlider
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark
import com.tzerone.tzphotoedit.ui.tools.refreshPanelScroll
import com.tzerone.tzphotoedit.ui.tools.shadow3d.attach.Shadow3DAttachSection
import com.tzerone.tzphotoedit.ui.tools.shadow3d.floorline.Shadow3DFloorLineSection
import com.tzerone.tzphotoedit.ui.tools.shadow3d.shape.Shadow3DShapeSection
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildThreeDShadowToolUi(body: LinearLayout, sel: CanvasLayer?) {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val tdSh = when (refLayer) {
        is TextLayer -> refLayer.threeDShadow
        is ShapeLayer -> refLayer.threeDShadow
        is ImageLayer -> refLayer.threeDShadow
        else -> return
    }

    fun updateThreeDShadowLocal(transform: (ThreeDShadowConfig) -> ThreeDShadowConfig) {
        updateTargetLayersLive { layer ->
            when (layer) {
                is TextLayer -> layer.copy(threeDShadow = transform(layer.threeDShadow))
                is ShapeLayer -> layer.copy(threeDShadow = transform(layer.threeDShadow))
                is ImageLayer -> layer.copy(threeDShadow = transform(layer.threeDShadow))
                else -> layer
            }
        }
    }

    fun currentThreeDShadow(): ThreeDShadowConfig = when (val cur = getTargetLayers().firstOrNull() ?: getSelectedLayer()) {
        is TextLayer -> cur.threeDShadow
        is ShapeLayer -> cur.threeDShadow
        is ImageLayer -> cur.threeDShadow
        else -> tdSh
    }

    fun seededShadowColorFromLayer(curLayer: CanvasLayer?): Int {
        val raw = when (curLayer) {
            is TextLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                curLayer.gradient.stops.first().color
            } else {
                curLayer.color
            }
            is ShapeLayer -> if (curLayer.fillType == FillType.GRADIENT && curLayer.gradient.stops.isNotEmpty()) {
                curLayer.gradient.stops.first().color
            } else {
                curLayer.color
            }
            is ImageLayer -> if (curLayer.colorOverlayEnabled) {
                if (curLayer.colorOverlayFillType == FillType.GRADIENT && curLayer.colorOverlayGradient.stops.isNotEmpty()) {
                    curLayer.colorOverlayGradient.stops.first().color
                } else {
                    curLayer.colorOverlay
                }
            } else {
                RenderPools.loadBitmap(context, curLayer.uriString)?.let { RenderPools.getOrSampleDominantColor(it) }
                    ?: Color.parseColor("#252B36")
            }
            else -> Color.parseColor("#252B36")
        }
        return RenderPools.deriveAutoShadowColor(raw)
    }

    fun seededShadowGradientFromLayer(curLayer: CanvasLayer?, fallback: GradientFill): GradientFill {
        val baseGrad = when (curLayer) {
            is TextLayer -> if (curLayer.textureUri == null && curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
            is ShapeLayer -> if (curLayer.textureUri == null && curLayer.fillType == FillType.GRADIENT) curLayer.gradient else null
            is ImageLayer -> if (curLayer.colorOverlayEnabled && curLayer.colorOverlayFillType == FillType.GRADIENT) {
                curLayer.colorOverlayGradient
            } else null
            else -> null
        }
        return if (baseGrad != null) RenderPools.deriveAutoShadowGradient(baseGrad) else fallback
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            updateThreeDShadowLocal { ThreeDShadowConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val content = addAutoColorGradientSection(
            parent = left,
            sectionKey = "${activeToolId ?: "three_d_shadow"}_color",
            modeHeading = "Shadow Color",
            showEnableToggle = true,
            initialEnabled = tdSh.enabled,
            onToggleEnabled = { en ->
                updateThreeDShadowLocal { it.copy(enabled = en) }
            },
            isAutoMode = { currentThreeDShadow().colorAuto },
            isGradientMode = { currentThreeDShadow().isGradient },
            currentColor = { currentThreeDShadow().color },
            currentGradient = { currentThreeDShadow().gradient },
            onSelectAuto = {
                updateThreeDShadowLocal { it.copy(enabled = true, colorAuto = true) }
            },
            onSelectColorMode = {
                val curLayer = getTargetLayers().firstOrNull() ?: getSelectedLayer()
                val curSh = currentThreeDShadow()
                val nextColor = if (curSh.colorAuto) seededShadowColorFromLayer(curLayer) else curSh.color
                updateThreeDShadowLocal {
                    it.copy(enabled = true, colorAuto = false, isGradient = false, color = nextColor)
                }
            },
            onSelectGradientMode = {
                val curLayer = getTargetLayers().firstOrNull() ?: getSelectedLayer()
                val curSh = currentThreeDShadow()
                val nextGrad = if (curSh.colorAuto) seededShadowGradientFromLayer(curLayer, curSh.gradient) else curSh.gradient
                updateThreeDShadowLocal {
                    it.copy(enabled = true, colorAuto = false, isGradient = true, gradient = nextGrad)
                }
            },
            onPickColor = { c ->
                updateThreeDShadowLocal { it.copy(enabled = true, colorAuto = false, isGradient = false, color = c) }
            },
            onPickGradient = { g ->
                updateThreeDShadowLocal { it.copy(enabled = true, colorAuto = false, isGradient = true, gradient = g) }
            }
        )

        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(4), 0, dp(6))
        }
        bindScrollMemory("td_shadow_presets_${activeToolId}", presetScroll)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val presets = listOf(
            Triple(Shadow3DAttachSection.preset, Shadow3DAttachSection.label, Shadow3DAttachSection.iconRes),
            Triple(Shadow3DShapeSection.preset, Shadow3DShapeSection.label, Shadow3DShapeSection.iconRes),
            Triple(Shadow3DFloorLineSection.preset, Shadow3DFloorLineSection.label, Shadow3DFloorLineSection.iconRes)
        )
        fun currentPreset(): ThreeDShadowPreset = currentThreeDShadow().preset

        val floorSizeBox = Shadow3DFloorLineSection.buildControls(
            host = this@buildThreeDShadowToolUi,
            initial = tdSh,
            visibleInitially = currentPreset() == ThreeDShadowPreset.FLOOR_LINE,
            onUpdate = ::updateThreeDShadowLocal
        )

        fun rebuildPresetPills() {
            presetRow.removeAllViews()
            val activePreset = currentPreset()
            floorSizeBox.visibility = if (activePreset == ThreeDShadowPreset.FLOOR_LINE) View.VISIBLE else View.GONE
            refreshPanelScroll(left)
            val darkMode = isDark()
            for ((pIdx, presetItem) in presets.withIndex()) {
                val (presetVal, label, _) = presetItem
                val isAct = presetVal == activePreset
                val pill = TextView(context).apply {
                    text = label
                    textSize = 11.8f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    setTextColor(ThemeManager.pillTextColor(darkMode, isAct))
                    setPadding(dp(14), dp(8), dp(14), dp(8))
                    background = GradientDrawable().apply {
                        setColor(if (isAct) ThemeManager.accentSoftBg(darkMode) else ThemeManager.panelSecondaryBg(darkMode))
                        cornerRadius = dp(11).toFloat()
                        setStroke(
                            dp(1),
                            if (isAct) {
                                if (darkMode) android.graphics.Color.parseColor("#8A8A94") else android.graphics.Color.parseColor("#5FA399")
                            } else ThemeManager.borderColor(darkMode)
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        dp(44),
                        1f
                    ).apply {
                        leftMargin = if (pIdx == 0) 0 else dp(3)
                        rightMargin = if (pIdx == presets.lastIndex) 0 else dp(3)
                        topMargin = dp(2)
                        bottomMargin = dp(4)
                    }
                    setOnClickListener {
                        updateThreeDShadowLocal { cur ->
                            when (presetVal) {
                                ThreeDShadowPreset.ATTACHED -> Shadow3DAttachSection.applyDefaults(cur)
                                ThreeDShadowPreset.EXTRUDED_PROJECTION -> Shadow3DShapeSection.applyDefaults(cur)
                                ThreeDShadowPreset.FLOOR_LINE -> Shadow3DFloorLineSection.applyDefaults(cur)
                            }
                        }
                        rebuildPresetPills()
                    }
                }
                presetRow.addView(pill)
            }
        }
        rebuildPresetPills()
        content.addView(presetRow)

        val darkCards = isDark()
        fun addSectionHeading(title: String, topDp: Int = 8) {
            content.addView(TextView(context).apply {
                text = title
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(darkCards))
                includeFontPadding = false
                setPadding(dp(2), dp(topDp), dp(2), dp(4))
            })
        }

        addSectionHeading("Shape & Depth", topDp = 4)
        addTzPhotoEditSlider(content, "opacity", 0, 100, tdSh.opacity.coerceIn(0, 100), { "$it%" }) { v ->
            updateThreeDShadowLocal { it.copy(enabled = true, opacity = v) }
        }
        content.addView(floorSizeBox)
        addTzPhotoEditSlider(content, "stretch", 15, 350, tdSh.stretch.coerceIn(15, 350), { "$it%" }) { v ->
            updateThreeDShadowLocal { it.copy(enabled = true, stretch = v) }
        }
        addTzPhotoEditSlider(content, "expand", 0, 200, tdSh.expand.coerceIn(0, 200), { "$it%" }) { v ->
            updateThreeDShadowLocal { it.copy(enabled = true, expand = v) }
        }
        addTzPhotoEditSlider(content, "hardness", 0, 100, tdSh.hardness.coerceIn(0, 100), { "$it%" }) { v ->
            updateThreeDShadowLocal { it.copy(enabled = true, hardness = v) }
        }
        addTzPhotoEditSlider(content, "blur radius", 0, 100, tdSh.blur.roundToInt().coerceIn(0, 100), { "$it" }) { v ->
            updateThreeDShadowLocal { it.copy(enabled = true, blur = v.toFloat()) }
        }

        addSectionHeading("Angle & Offset", topDp = 8)
        val initPolar = ShadowPolarMath.toPolar(tdSh.offsetX, tdSh.offsetY)
        var curAngle = tdSh.shadowAngle.roundToInt().coerceIn(0, 360)
        var curDist = initPolar.distancePx
        var curOx = tdSh.offsetX
        var curOy = tdSh.offsetY
        lateinit var angleCtrl: SliderControl
        lateinit var angleDial: LightAngleDialView
        lateinit var distCtrl: SliderControl
        lateinit var oxCtrl: SliderControl
        lateinit var oyCtrl: SliderControl

        angleDial = LightAngleDialView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
                bottomMargin = dp(4)
            }
            angleDeg = ((curAngle % 360) + 360) % 360
        }
        angleCtrl = addTzPhotoEditSlider(content, "angle", 0, 360, curAngle, { "${it}°" }) { ang ->
            curAngle = ang
            angleDial.angleDeg = ((ang % 360) + 360) % 360
            updateThreeDShadowLocal { it.copy(enabled = true, shadowAngle = ang.toFloat()) }
        }
        angleDial.onAngleChanged = { rawDeg ->
            val deg = ((rawDeg % 360) + 360) % 360
            curAngle = deg
            angleCtrl.setValue(deg)
            updateThreeDShadowLocal { it.copy(enabled = true, shadowAngle = deg.toFloat()) }
        }
        content.addView(angleDial)
        distCtrl = addTzPhotoEditSlider(content, "distance", 0, 700, curDist.roundToInt().coerceIn(0, 700), { "${it}px" }) { d ->
            curDist = d.toFloat()
            val cart = ShadowPolarMath.fromPolar(curAngle, curDist)
            curOx = cart.offsetX.coerceIn(-500f, 500f)
            curOy = cart.offsetY.coerceIn(-500f, 500f)
            oxCtrl.setValue(curOx.roundToInt())
            oyCtrl.setValue(curOy.roundToInt())
            updateThreeDShadowLocal { it.copy(enabled = true, offsetX = curOx, offsetY = curOy) }
        }
        oxCtrl = addTzPhotoEditSlider(content, "horizontal offset", -500, 500, tdSh.offsetX.roundToInt().coerceIn(-500, 500), { "${it}px" }) { v ->
            curOx = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curDist = polar.distancePx
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateThreeDShadowLocal { it.copy(enabled = true, offsetX = curOx) }
        }
        oyCtrl = addTzPhotoEditSlider(content, "vertical offset", -500, 500, tdSh.offsetY.roundToInt().coerceIn(-500, 500), { "${it}px" }) { v ->
            curOy = v.toFloat()
            val polar = ShadowPolarMath.toPolar(curOx, curOy)
            curDist = polar.distancePx
            distCtrl.setValue(curDist.roundToInt().coerceIn(0, 700))
            updateThreeDShadowLocal { it.copy(enabled = true, offsetY = curOy) }
        }
    }
}
