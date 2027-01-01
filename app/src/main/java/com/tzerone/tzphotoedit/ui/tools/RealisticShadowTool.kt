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
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.render.RealisticShadowEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RealisticShadowBlendMode
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.RealisticShadowMode
import com.tzerone.tzphotoedit.model.RealisticShadowPreset
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView
import java.util.WeakHashMap

internal fun ToolPanelHost.buildRealisticShadowToolUi(body: LinearLayout, sel: CanvasLayer?) {
    val refLayer = getTargetLayers().firstOrNull {
        it is ImageLayer || it is TextLayer || it is ShapeLayer
    } ?: sel
    val initialRs = when (refLayer) {
        is ImageLayer -> refLayer.realisticShadow
        is TextLayer -> refLayer.realisticShadow
        is ShapeLayer -> refLayer.realisticShadow
        else -> return
    }

    fun readCurrentRs(): RealisticShadowConfig = when (val cur = getTargetLayers().firstOrNull {
        it is ImageLayer || it is TextLayer || it is ShapeLayer
    } ?: getSelectedLayer()) {
        is ImageLayer -> cur.realisticShadow
        is TextLayer -> cur.realisticShadow
        is ShapeLayer -> cur.realisticShadow
        else -> initialRs
    }

    fun updateRealisticShadow(transform: (RealisticShadowConfig) -> RealisticShadowConfig) {
        updateTargetLayersLive { layer ->
            when (layer) {
                is ImageLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                is TextLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                is ShapeLayer -> layer.copy(realisticShadow = transform(layer.realisticShadow))
                else -> layer
            }
        }
    }

    val variationHistory = ArrayList<RealisticShadowConfig>()

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            variationHistory.clear()
            updateRealisticShadow { RealisticShadowConfig(enabled = false) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()

        val activeBgColor = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
        val inactiveBgColor = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
        val activeStrokeColor = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
        val inactiveStrokeColor = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
        val activeFgColor = if (d) Color.WHITE else ThemeManager.textPrimary(false)
        val inactiveFgColor = ThemeManager.textSecondary(d)

        // State cache avoids reallocating GradientDrawables during live slider/dial drag
        val pillActiveState = WeakHashMap<LinearLayout, Boolean>()

        fun styleIconPill(pill: LinearLayout, active: Boolean, force: Boolean = false) {
            if (!force && pillActiveState[pill] == active) return
            pillActiveState[pill] = active
            pill.background = GradientDrawable().apply {
                setColor(if (active) activeBgColor else inactiveBgColor)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), if (active) activeStrokeColor else inactiveStrokeColor)
            }
            val fg = if (active) activeFgColor else inactiveFgColor
            (pill.getChildAt(0) as? ImageView)?.setColorFilter(fg)
            (pill.getChildAt(1) as? TextView)?.apply {
                setTextColor(fg)
                typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            }
        }

        fun makeIconTextButton(
            iconRes: Int,
            label: String,
            active: Boolean = false,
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
            styleIconPill(pill, active, force = true)
            return pill
        }

        fun makeSectionCard(title: String): LinearLayout {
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

        val content = addEnabledSection(left, initialRs.enabled) { en ->
            if (en) {
                val cur = readCurrentRs()
                val next = if (cur.mode == RealisticShadowMode.AUTO && cur.variationSeed == 1 && !cur.enabled) {
                    RealisticShadowEngine.variationForSeed(cur.variationSeed, cur.copy(enabled = true))
                } else {
                    cur.copy(enabled = true)
                }
                updateRealisticShadow { next }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            } else {
                updateRealisticShadow { it.copy(enabled = false) }
                canvasStage.toolMode = CanvasStageView.StageToolMode.NORMAL
            }
        }

        // --- Mode Switch Row (symmetrical 2-column compact icon + text buttons) ---
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }

        lateinit var btnAutoMode: LinearLayout
        lateinit var btnManualMode: LinearLayout

        val autoBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val manualBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Forward references for syncing controls
        val presetViews = LinkedHashMap<RealisticShadowPreset, LinearLayout>()
        val blendViews = LinkedHashMap<RealisticShadowBlendMode, LinearLayout>()
        lateinit var btnPrevVariation: LinearLayout
        lateinit var angleDial: LightAngleDialView
        lateinit var directionCtrl: SliderControl
        lateinit var intensityCtrl: SliderControl
        lateinit var softnessCtrl: SliderControl
        lateinit var spreadCtrl: SliderControl
        lateinit var elevationCtrl: SliderControl
        lateinit var contactCtrl: SliderControl
        lateinit var ambientCtrl: SliderControl
        lateinit var perspectiveCtrl: SliderControl
        lateinit var groundOffsetCtrl: SliderControl
        lateinit var autoTintSwitch: SwitchMaterial
        lateinit var colorSwatch: View

        fun markCustomAndSyncPresets(nextPreset: RealisticShadowPreset = RealisticShadowPreset.CUSTOM) {
            for ((p, pill) in presetViews) {
                styleIconPill(pill, p == nextPreset)
            }
        }

        fun syncManualControls(rs: RealisticShadowConfig) {
            for ((p, pill) in presetViews) {
                styleIconPill(pill, p == rs.preset)
            }
            for ((b, pill) in blendViews) {
                styleIconPill(pill, b == rs.blendMode)
            }
            val ang = ((rs.angleDeg % 360) + 360) % 360
            angleDial.angleDeg = ang
            directionCtrl.setValue(ang)
            intensityCtrl.setValue(rs.intensity.coerceIn(0, 100))
            softnessCtrl.setValue(rs.softness.coerceIn(0, 100))
            spreadCtrl.setValue(rs.spread.coerceIn(0, 100))
            elevationCtrl.setValue(rs.elevation.coerceIn(0, 100))
            contactCtrl.setValue(rs.contactStrength.coerceIn(0, 100))
            ambientCtrl.setValue(rs.ambientStrength.coerceIn(0, 100))
            perspectiveCtrl.setValue(rs.perspective.coerceIn(0, 100))
            groundOffsetCtrl.setValue(rs.groundOffset.coerceIn(-50, 50))
            if (autoTintSwitch.isChecked != rs.autoTint) {
                autoTintSwitch.isChecked = rs.autoTint
            }
            (colorSwatch.background as? GradientDrawable)?.setColor(rs.color)
            colorSwatch.alpha = if (rs.autoTint) 0.45f else 1f
        }

        fun syncModeVisibility(mode: RealisticShadowMode) {
            styleIconPill(btnAutoMode, mode == RealisticShadowMode.AUTO)
            styleIconPill(btnManualMode, mode == RealisticShadowMode.MANUAL)
            autoBox.visibility = if (mode == RealisticShadowMode.AUTO) View.VISIBLE else View.GONE
            manualBox.visibility = if (mode == RealisticShadowMode.MANUAL) View.VISIBLE else View.GONE
            btnPrevVariation.isEnabled = variationHistory.isNotEmpty()
            btnPrevVariation.alpha = if (variationHistory.isNotEmpty()) 1f else 0.45f
            refreshPanelScroll(left)
        }

        btnAutoMode = makeIconTextButton(
            iconRes = R.drawable.ic_auto_select,
            label = "Auto",
            active = initialRs.mode == RealisticShadowMode.AUTO,
            heightDp = 38
        ) {
            val cur = readCurrentRs()
            val next = if (cur.mode != RealisticShadowMode.AUTO) {
                RealisticShadowEngine.variationForSeed(cur.variationSeed, cur.copy(enabled = true, mode = RealisticShadowMode.AUTO))
            } else {
                cur.copy(enabled = true, mode = RealisticShadowMode.AUTO)
            }
            updateRealisticShadow { next }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncModeVisibility(RealisticShadowMode.AUTO)
            syncManualControls(next)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) }
        }

        btnManualMode = makeIconTextButton(
            iconRes = R.drawable.ic_sliders,
            label = "Manual",
            active = initialRs.mode == RealisticShadowMode.MANUAL,
            heightDp = 38
        ) {
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            val cur = readCurrentRs()
            syncModeVisibility(RealisticShadowMode.MANUAL)
            syncManualControls(cur)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) }
        }

        modeRow.addView(btnAutoMode)
        modeRow.addView(btnManualMode)
        content.addView(modeRow)
        content.addView(autoBox)
        content.addView(manualBox)

        // --- AUTO MODE: Compact Section Card (no verbose text, flush 3-column buttons) ---
        val autoCard = makeSectionCard("Auto Shadow")
        val autoActionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val btnGenerateNew = makeIconTextButton(
            iconRes = R.drawable.ic_shining,
            label = "Generate",
            active = true,
            heightDp = 38,
            hPadDp = 8
        ) {
            val cur = readCurrentRs()
            if (variationHistory.size >= 20) variationHistory.removeAt(0)
            variationHistory.add(cur)
            val nextSeed = cur.variationSeed + 1
            val varied = RealisticShadowEngine.variationForSeed(nextSeed, cur)
            updateRealisticShadow { varied }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncManualControls(varied)
            btnPrevVariation.isEnabled = true
            btnPrevVariation.alpha = 1f
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) }
        }
        btnPrevVariation = makeIconTextButton(
            iconRes = R.drawable.ic_history,
            label = "Previous",
            active = false,
            heightDp = 38,
            hPadDp = 8
        ) {
            if (variationHistory.isEmpty()) return@makeIconTextButton
            val prev = variationHistory.removeAt(variationHistory.lastIndex).copy(enabled = true)
            updateRealisticShadow { prev }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            syncManualControls(prev)
            btnPrevVariation.isEnabled = variationHistory.isNotEmpty()
            btnPrevVariation.alpha = if (variationHistory.isNotEmpty()) 1f else 0.45f
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        }
        val btnReanalyzeAuto = makeIconTextButton(
            iconRes = R.drawable.ic_reset,
            label = "Re-scan",
            active = false,
            heightDp = 38,
            hPadDp = 8
        ) {
            for (layer in getTargetLayers()) {
                RealisticShadowEngine.invalidateSubjectAnalysis(layer.id)
            }
            updateRealisticShadow { it.copy(enabled = true, analysisEpoch = it.analysisEpoch + 1) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            canvasStage.invalidate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) }
        }
        autoActionsRow.addView(btnGenerateNew)
        autoActionsRow.addView(btnPrevVariation)
        autoActionsRow.addView(btnReanalyzeAuto)
        autoCard.addView(autoActionsRow)
        autoBox.addView(autoCard)

        // --- MANUAL MODE: Section Cards ---

        // 1. Presets Section Card
        val presetCard = makeSectionCard("Presets")
        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        bindScrollMemory("rshadow_presets", presetScroll)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val allPresets = RealisticShadowPreset.values()
        for ((idx, p) in allPresets.withIndex()) {
            val iconRes = when (p) {
                RealisticShadowPreset.SOFT -> R.drawable.ic_blur
                RealisticShadowPreset.HARD -> R.drawable.ic_shadow
                RealisticShadowPreset.FLOATING -> R.drawable.ic_3d_shadow
                RealisticShadowPreset.CONTACT -> R.drawable.ic_inner_shadow
                RealisticShadowPreset.LONG_CAST -> R.drawable.ic_realistic_shadow
                RealisticShadowPreset.STUDIO -> R.drawable.ic_relight
                RealisticShadowPreset.CUSTOM -> R.drawable.ic_sliders
            }
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = p.label,
                active = p == initialRs.preset,
                heightDp = 34,
                hPadDp = 10
            ) {
                if (p == RealisticShadowPreset.CUSTOM) return@makeIconTextButton
                val next = RealisticShadowEngine.presetConfig(p, readCurrentRs()).copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = p
                )
                updateRealisticShadow { next }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                syncManualControls(next)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply {
                    if (idx < allPresets.lastIndex) marginEnd = dp(6)
                }
            }
            presetViews[p] = pill
            presetRow.addView(pill)
        }
        presetScroll.addView(presetRow)
        presetCard.addView(presetScroll)
        manualBox.addView(presetCard)

        // 2. Direction Section (flat layout — no extra boxy card around slider)
        val dirCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(2)
            }
            addView(TextView(context).apply {
                text = "Direction"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                includeFontPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(4))
            })
        }
        val dialStack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val dialSliderCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        angleDial = LightAngleDialView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
            angleDeg = ((initialRs.angleDeg % 360) + 360) % 360
        }
        directionCtrl = addTzPhotoEditSlider(
            parent = dialSliderCol,
            label = "Angle",
            min = 0,
            max = 360,
            current = ((initialRs.angleDeg % 360) + 360) % 360,
            formatValue = { "${it}°" }
        ) { deg ->
            angleDial.angleDeg = deg
            updateRealisticShadow {
                it.copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = RealisticShadowPreset.CUSTOM,
                    angleDeg = deg
                )
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        angleDial.onAngleChanged = { deg ->
            directionCtrl.setValue(deg)
            updateRealisticShadow {
                it.copy(
                    enabled = true,
                    mode = RealisticShadowMode.MANUAL,
                    preset = RealisticShadowPreset.CUSTOM,
                    angleDeg = deg
                )
            }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        dialStack.addView(dialSliderCol)
        dialStack.addView(angleDial)
        dirCard.addView(dialStack)
        manualBox.addView(dirCard)

        // 3. Falloff Section (flat layout — no extra boxy card around sliders)
        val falloffCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(2)
            }
            addView(TextView(context).apply {
                text = "Falloff"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                includeFontPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(4))
            })
        }
        intensityCtrl = addTzPhotoEditSlider(falloffCard, "Intensity", 0, 100, initialRs.intensity.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, intensity = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        softnessCtrl = addTzPhotoEditSlider(falloffCard, "Softness", 0, 100, initialRs.softness.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, softness = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        spreadCtrl = addTzPhotoEditSlider(falloffCard, "Spread", 0, 100, initialRs.spread.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, spread = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        manualBox.addView(falloffCard)

        // 4. Depth & Ground Section (flat layout — no extra boxy card around sliders)
        val depthCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(2)
            }
            addView(TextView(context).apply {
                text = "Depth & Ground"
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                includeFontPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(4))
            })
        }
        elevationCtrl = addTzPhotoEditSlider(depthCard, "Distance", 0, 100, initialRs.elevation.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, elevation = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        contactCtrl = addTzPhotoEditSlider(depthCard, "Contact", 0, 100, initialRs.contactStrength.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, contactStrength = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        ambientCtrl = addTzPhotoEditSlider(depthCard, "Ambient", 0, 100, initialRs.ambientStrength.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, ambientStrength = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        perspectiveCtrl = addTzPhotoEditSlider(depthCard, "Perspective", 0, 100, initialRs.perspective.coerceIn(0, 100), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, perspective = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        groundOffsetCtrl = addTzPhotoEditSlider(depthCard, "Offset", -50, 50, initialRs.groundOffset.coerceIn(-50, 50), { "$it%" }) { v ->
            updateRealisticShadow { it.copy(enabled = true, mode = RealisticShadowMode.MANUAL, preset = RealisticShadowPreset.CUSTOM, groundOffset = v) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            markCustomAndSyncPresets()
        }
        manualBox.addView(depthCard)

        // 5. Color & Blend Section Card
        val finishCard = makeSectionCard("Color & Blend")
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(10))
        }
        colorRow.addView(TextView(context).apply {
            text = "Auto-Tint"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            includeFontPadding = false
            setPadding(0, 0, dp(8), 0)
        })
        autoTintSwitch = SwitchMaterial(context).apply {
            isChecked = initialRs.autoTint
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                updateRealisticShadow {
                    it.copy(
                        enabled = true,
                        mode = RealisticShadowMode.MANUAL,
                        preset = RealisticShadowPreset.CUSTOM,
                        autoTint = checked
                    )
                }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                colorSwatch.alpha = if (checked) 0.45f else 1f
                markCustomAndSyncPresets()
            }
        }
        colorRow.addView(autoTintSwitch)
        colorRow.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        colorRow.addView(TextView(context).apply {
            text = "Color"
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(d))
            includeFontPadding = false
            setPadding(0, 0, dp(8), 0)
        })
        colorSwatch = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(initialRs.color)
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            setOnClickListener {
                val cur = readCurrentRs()
                val prevCol = cur.color
                val prevAuto = cur.autoTint
                val prevPreset = cur.preset
                Dialogs.showColorPickerDialog(
                    context = context,
                    initialColor = prevCol,
                    project = getProject(),
                    onLiveChange = { liveCol ->
                        updateRealisticShadow {
                            it.copy(
                                enabled = true,
                                mode = RealisticShadowMode.MANUAL,
                                preset = RealisticShadowPreset.CUSTOM,
                                autoTint = false,
                                color = liveCol
                            )
                        }
                    },
                    onCancel = {
                        updateRealisticShadow {
                            it.copy(autoTint = prevAuto, color = prevCol, preset = prevPreset)
                        }
                    },
                    onConfirm = { picked ->
                        updateRealisticShadow {
                            it.copy(
                                enabled = true,
                                mode = RealisticShadowMode.MANUAL,
                                preset = RealisticShadowPreset.CUSTOM,
                                autoTint = false,
                                color = picked
                            )
                        }
                        syncManualControls(readCurrentRs())
                    }
                )
            }
        }
        colorRow.addView(colorSwatch)
        finishCard.addView(colorRow)

        val blendScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val blendRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val allBlends = RealisticShadowBlendMode.values()
        for ((idx, bm) in allBlends.withIndex()) {
            val iconRes = when (bm) {
                RealisticShadowBlendMode.MULTIPLY -> R.drawable.ic_blend_multiply
                RealisticShadowBlendMode.NORMAL -> R.drawable.ic_blend_normal
                RealisticShadowBlendMode.DARKEN -> R.drawable.ic_blend_darken
                RealisticShadowBlendMode.SOFT_LIGHT -> R.drawable.ic_blend_soft_light
                RealisticShadowBlendMode.OVERLAY -> R.drawable.ic_blend_overlay
            }
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = bm.label,
                active = bm == initialRs.blendMode,
                heightDp = 34,
                hPadDp = 10
            ) {
                updateRealisticShadow {
                    it.copy(
                        enabled = true,
                        mode = RealisticShadowMode.MANUAL,
                        preset = RealisticShadowPreset.CUSTOM,
                        blendMode = bm
                    )
                }
                canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
                syncManualControls(readCurrentRs())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply {
                    if (idx < allBlends.lastIndex) marginEnd = dp(6)
                }
            }
            blendViews[bm] = pill
            blendRow.addView(pill)
        }
        blendScroll.addView(blendRow)
        finishCard.addView(blendScroll)
        manualBox.addView(finishCard)

        // Compact Re-scan Subject utility button
        val btnReanalyzeManual = makeIconTextButton(
            iconRes = R.drawable.ic_reset,
            label = "Re-scan Subject",
            active = false,
            heightDp = 38
        ) {
            for (layer in getTargetLayers()) {
                RealisticShadowEngine.invalidateSubjectAnalysis(layer.id)
            }
            updateRealisticShadow { it.copy(enabled = true, analysisEpoch = it.analysisEpoch + 1) }
            canvasStage.toolMode = CanvasStageView.StageToolMode.REALISTIC_SHADOW
            canvasStage.invalidate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(38)
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        manualBox.addView(btnReanalyzeManual)

        syncModeVisibility(initialRs.mode)
        syncManualControls(initialRs)

        // Live sync when dragging the light source handle on canvas
        canvasStage.onRealisticShadowLightChanged = { castDeg, elev ->
            val cur = readCurrentRs()
            if (autoBox.visibility == View.VISIBLE && cur.mode == RealisticShadowMode.MANUAL) {
                syncModeVisibility(cur.mode)
            }
            angleDial.angleDeg = castDeg
            directionCtrl.setValue(castDeg)
            elevationCtrl.setValue(elev)
            markCustomAndSyncPresets(RealisticShadowPreset.CUSTOM)
        }
    }
}

