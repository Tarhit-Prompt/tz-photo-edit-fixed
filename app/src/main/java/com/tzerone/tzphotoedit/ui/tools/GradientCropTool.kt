package com.tzerone.tzphotoedit.ui.tools

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.GradientCropPreviewSession
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.GradCropCurve
import com.tzerone.tzphotoedit.model.GradCropDirection
import com.tzerone.tzphotoedit.model.GradCropMode
import com.tzerone.tzphotoedit.model.GradCropPreset
import com.tzerone.tzphotoedit.model.GradientCropConfig
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import com.tzerone.tzphotoedit.view.LightAngleDialView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal fun ToolPanelHost.buildGradCropToolUi(body: LinearLayout, sel: CanvasLayer?) {
    val refLayer = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: sel
    val initialCfg = when (refLayer) {
        is TextLayer -> refLayer.gradientCrop
        is ShapeLayer -> refLayer.gradientCrop
        is ImageLayer -> refLayer.gradientCrop
        else -> return
    }

    fun readCurrentCfg(): GradientCropConfig = when (val cur = getTargetLayers().firstOrNull {
        it is TextLayer || it is ShapeLayer || it is ImageLayer
    } ?: getSelectedLayer()) {
        is TextLayer -> cur.gradientCrop
        is ShapeLayer -> cur.gradientCrop
        is ImageLayer -> cur.gradientCrop
        else -> initialCfg
    }

    fun updateGradCrop(transform: (GradientCropConfig) -> GradientCropConfig) {
        updateTargetLayersLive { layer ->
            when (layer) {
                is TextLayer -> layer.copy(gradientCrop = transform(layer.gradientCrop))
                is ShapeLayer -> layer.copy(gradientCrop = transform(layer.gradientCrop))
                is ImageLayer -> layer.copy(gradientCrop = transform(layer.gradientCrop))
                else -> layer
            }
        }
        canvasStage.toolMode = CanvasStageView.StageToolMode.GRAD_CROP
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            GradientCropPreviewSession.maskPreviewLayerId = null
            updateGradCrop { GradientCropConfig(enabled = false) }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        var activePreset: GradCropPreset? = null
        var lastSnappedAngle: Float? = null

        val activeBgColor = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
        val inactiveBgColor = if (d) Color.parseColor("#262628") else ThemeManager.cardElevatedBg(false)
        val activeStrokeColor = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
        val inactiveStrokeColor = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
        val activeFgColor = if (d) Color.WHITE else ThemeManager.textPrimary(false)
        val inactiveFgColor = ThemeManager.textSecondary(d)

        // Track current visual state per pill so unchanged buttons NEVER reallocate drawables during drag
        val pillActiveState = java.util.WeakHashMap<LinearLayout, Boolean>()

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
            heightDp: Int = 38,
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
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(d))
                setPadding(dp(2), 0, dp(2), dp(8))
            })
            return card
        }

        val content = addEnabledSection(left, initialCfg.enabled) { en ->
            updateGradCrop { it.copy(enabled = en) }
            if (!en && GradientCropPreviewSession.maskPreviewLayerId == refLayer.id) {
                GradientCropPreviewSession.maskPreviewLayerId = null
            }
            canvasStage.invalidate()
        }

        // --- Quick Actions Row (flush 3-column icon + text buttons) ---
        val utilRow = LinearLayout(context).apply {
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

        lateinit var btnMaskPreview: LinearLayout
        lateinit var btnInvert: LinearLayout

        btnMaskPreview = makeIconTextButton(
            iconRes = R.drawable.ic_eye,
            label = "Preview",
            active = GradientCropPreviewSession.maskPreviewLayerId == refLayer.id,
            heightDp = 40
        ) {
            val targetId = refLayer.id
            val nextOn = GradientCropPreviewSession.maskPreviewLayerId != targetId
            GradientCropPreviewSession.maskPreviewLayerId = if (nextOn) targetId else null
            if (nextOn && !readCurrentCfg().enabled) {
                updateGradCrop { it.copy(enabled = true) }
            }
            styleIconPill(btnMaskPreview, nextOn)
            canvasStage.invalidate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(4) }
        }

        val btnFlipDir = makeIconTextButton(
            iconRes = R.drawable.ic_flip_h,
            label = "Flip",
            active = false,
            heightDp = 40
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        }

        btnInvert = makeIconTextButton(
            iconRes = R.drawable.ic_invert,
            label = "Invert",
            active = initialCfg.inverted,
            heightDp = 40
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4) }
        }

        utilRow.addView(btnMaskPreview)
        utilRow.addView(btnFlipDir)
        utilRow.addView(btnInvert)
        content.addView(utilRow)

        // --- Mode Section Card (2x2 symmetrical icon + text grid) ---
        val modeCard = makeSectionCard("Fade Mode")
        val modeRow1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val modeRow2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        modeCard.addView(modeRow1)
        modeCard.addView(modeRow2)
        content.addView(modeCard)

        val modeViews = LinkedHashMap<GradCropMode, LinearLayout>()
        val presetViews = LinkedHashMap<GradCropPreset, LinearLayout>()
        val dirChipViews = LinkedHashMap<GradCropDirection, LinearLayout>()
        val curveChipViews = LinkedHashMap<GradCropCurve, LinearLayout>()

        // --- Presets Section Card ---
        val presetCard = makeSectionCard("Presets")
        val presetScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        bindScrollMemory("grad_crop_presets", presetScroll)
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        presetScroll.addView(presetRow)
        presetCard.addView(presetScroll)
        content.addView(presetCard)

        fun makeFlatSection(title: String): LinearLayout {
            val section = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(0, dp(6), 0, dp(2)) }
            }
            section.addView(TextView(context).apply {
                text = title
                textSize = 12.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textSecondary(d))
                includeFontPadding = false
                setPadding(dp(2), dp(2), dp(2), dp(4))
            })
            return section
        }

        // Keep boxy cards for Fade Mode, Presets, Direction & Angle (buttons+dial), and Transition Curve.
        // Flatten slider-only sections to match LayerMaskTool's clean spacing.
        val linearMirroredBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val linearDirCard = makeSectionCard("Direction")
        linearMirroredBox.addView(linearDirCard)
        val linearSlidersBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(2), 0, dp(4)) }
        }
        linearMirroredBox.addView(linearSlidersBox)
        val radialBox = makeFlatSection("Radial Settings")
        val edgesBox = makeFlatSection("Edges Fade")
        val curveBox = makeSectionCard("Transition Curve")
        val finishBox = makeFlatSection("Opacity & Finish")
        val bezierEditorBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        // Declarations for bidirectional sync hooks
        lateinit var angleDial: LightAngleDialView
        lateinit var angleCtrl: SliderControl
        lateinit var angleNumericBadge: TextView
        lateinit var startPosCtrl: SliderControl
        lateinit var endPosCtrl: SliderControl
        lateinit var featherCtrl: SliderControl
        lateinit var startOpacityCtrl: SliderControl
        lateinit var endOpacityCtrl: SliderControl
        lateinit var hardnessCtrl: SliderControl
        lateinit var strengthCtrl: SliderControl
        lateinit var ditherSwitch: SwitchMaterial
        lateinit var radCxCtrl: SliderControl
        lateinit var radCyCtrl: SliderControl
        lateinit var radInnerCtrl: SliderControl
        lateinit var radOuterCtrl: SliderControl
        lateinit var radRatioCtrl: SliderControl
        lateinit var radRotCtrl: SliderControl
        lateinit var edgeTopCtrl: SliderControl
        lateinit var edgeBottomCtrl: SliderControl
        lateinit var edgeLeftCtrl: SliderControl
        lateinit var edgeRightCtrl: SliderControl
        lateinit var bezierEditorView: BezierCurveEditorView

        fun syncPresetPills() {
            for ((p, pill) in presetViews) {
                styleIconPill(pill, p == activePreset)
            }
        }

        // Ultra-lightweight live sync strictly for 60-120Hz canvas handle dragging (ZERO scroll/layout/drawable churn)
        fun syncLiveFromCanvas(cfg: GradientCropConfig) {
            when (cfg.mode) {
                GradCropMode.RADIAL -> {
                    radCxCtrl.setValue((cfg.radialCenterX * 100f).roundToInt().coerceIn(0, 100))
                    radCyCtrl.setValue((cfg.radialCenterY * 100f).roundToInt().coerceIn(0, 100))
                    radOuterCtrl.setValue(cfg.radialOuterRadius.coerceIn(5, 150))
                    radRotCtrl.setValue((((cfg.radialRotationDeg.roundToInt()) % 360) + 360) % 360)
                }
                GradCropMode.LINEAR, GradCropMode.MIRRORED -> {
                    val angInt = (((cfg.angleDeg.roundToInt()) % 360) + 360) % 360
                    angleDial.angleDeg = angInt
                    angleCtrl.setValue(angInt)
                    angleNumericBadge.text = "${angInt}°"
                    startPosCtrl.setValue(cfg.startPos.coerceIn(0, 100))
                    endPosCtrl.setValue(cfg.endPos.coerceIn(0, 100))
                    featherCtrl.setValue(cfg.feather.coerceIn(0, 100))
                    for ((dir, pill) in dirChipViews) {
                        val match = abs((((dir.angleDeg - cfg.angleDeg + 540f) % 360f) - 180f)) < 2f
                        styleIconPill(pill, match)
                    }
                }
                GradCropMode.EDGES -> Unit
            }
            syncPresetPills()
        }

        fun syncAllControlsFromCfg(cfg: GradientCropConfig) {
            val mode = cfg.mode
            for ((m, pill) in modeViews) {
                styleIconPill(pill, m == mode)
            }
            linearMirroredBox.visibility = if (mode == GradCropMode.LINEAR || mode == GradCropMode.MIRRORED) View.VISIBLE else View.GONE
            radialBox.visibility = if (mode == GradCropMode.RADIAL) View.VISIBLE else View.GONE
            edgesBox.visibility = if (mode == GradCropMode.EDGES) View.VISIBLE else View.GONE
            bezierEditorBox.visibility = if (cfg.curve == GradCropCurve.CUSTOM) View.VISIBLE else View.GONE

            styleIconPill(btnInvert, cfg.inverted)
            val angInt = (((cfg.angleDeg.roundToInt()) % 360) + 360) % 360
            angleDial.angleDeg = angInt
            angleCtrl.setValue(angInt)
            angleNumericBadge.text = "${angInt}°"

            for ((dir, pill) in dirChipViews) {
                val match = abs((((dir.angleDeg - cfg.angleDeg + 540f) % 360f) - 180f)) < 2f
                styleIconPill(pill, match)
            }

            startPosCtrl.setValue(cfg.startPos.coerceIn(0, 100))
            endPosCtrl.setValue(cfg.endPos.coerceIn(0, 100))
            featherCtrl.setValue(cfg.feather.coerceIn(0, 100))

            for ((c, pill) in curveChipViews) {
                styleIconPill(pill, c == cfg.curve)
            }
            bezierEditorView.setControlPoints(cfg.bezierX1, cfg.bezierY1, cfg.bezierX2, cfg.bezierY2)

            startOpacityCtrl.setValue(cfg.startOpacity.coerceIn(0, 100))
            endOpacityCtrl.setValue(cfg.endOpacity.coerceIn(0, 100))
            hardnessCtrl.setValue(cfg.hardness.coerceIn(0, 100))
            strengthCtrl.setValue(cfg.strength.coerceIn(0, 100))
            if (ditherSwitch.isChecked != cfg.dither) {
                ditherSwitch.isChecked = cfg.dither
            }

            radCxCtrl.setValue((cfg.radialCenterX * 100f).roundToInt().coerceIn(0, 100))
            radCyCtrl.setValue((cfg.radialCenterY * 100f).roundToInt().coerceIn(0, 100))
            radInnerCtrl.setValue(cfg.radialInnerRadius.coerceIn(0, 100))
            radOuterCtrl.setValue(cfg.radialOuterRadius.coerceIn(5, 150))
            radRatioCtrl.setValue(cfg.radialEllipseRatio.coerceIn(25, 200))
            radRotCtrl.setValue((((cfg.radialRotationDeg.roundToInt()) % 360) + 360) % 360)

            edgeTopCtrl.setValue(cfg.edgeTop.coerceIn(0, 100))
            edgeBottomCtrl.setValue(cfg.edgeBottom.coerceIn(0, 100))
            edgeLeftCtrl.setValue(cfg.edgeLeft.coerceIn(0, 100))
            edgeRightCtrl.setValue(cfg.edgeRight.coerceIn(0, 100))

            syncPresetPills()
            refreshPanelScroll(left)
        }

        // Populate Mode 2x2 buttons
        val modesList = GradCropMode.values()
        modesList.forEachIndexed { idx, m ->
            val iconRes = when (m) {
                GradCropMode.LINEAR -> R.drawable.ic_gcrop_mode_linear
                GradCropMode.MIRRORED -> R.drawable.ic_gcrop_mode_mirrored
                GradCropMode.RADIAL -> R.drawable.ic_gcrop_mode_radial
                GradCropMode.EDGES -> R.drawable.ic_gcrop_mode_edges
            }
            val isLeftCol = (idx % 2) == 0
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = m.label,
                active = m == initialCfg.mode,
                heightDp = 38
            ) {
                activePreset = null
                updateGradCrop { it.copy(enabled = true, mode = m) }
                syncAllControlsFromCfg(readCurrentCfg())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (isLeftCol) marginEnd = dp(3) else marginStart = dp(3)
                }
            }
            modeViews[m] = pill
            if (idx < 2) modeRow1.addView(pill) else modeRow2.addView(pill)
        }

        // Populate Presets horizontal icon + text pills
        GradCropPreset.values().forEachIndexed { idx, p ->
            val iconRes = when (p) {
                GradCropPreset.FADE_TOP -> R.drawable.ic_gcrop_fade_top
                GradCropPreset.FADE_BOTTOM -> R.drawable.ic_gcrop_fade_bottom
                GradCropPreset.FADE_LEFT -> R.drawable.ic_gcrop_fade_left
                GradCropPreset.FADE_RIGHT -> R.drawable.ic_gcrop_fade_right
                GradCropPreset.FADE_BOTH_SIDES -> R.drawable.ic_gcrop_fade_sides
                GradCropPreset.SOFT_VIGNETTE -> R.drawable.ic_gcrop_vignette
                GradCropPreset.DIAGONAL_FADE -> R.drawable.ic_gcrop_diagonal
            }
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = p.label,
                active = false,
                heightDp = 36,
                hPadDp = 11
            ) {
                activePreset = p
                val next = GradientCropMath.presetConfig(p, readCurrentCfg())
                updateGradCrop { next }
                syncAllControlsFromCfg(next)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(36)
                ).apply {
                    if (idx > 0) marginStart = dp(6)
                }
            }
            presetViews[p] = pill
            presetRow.addView(pill)
        }

        btnFlipDir.setOnClickListener {
            activePreset = null
            val cur = readCurrentCfg()
            val next = when (cur.mode) {
                GradCropMode.LINEAR, GradCropMode.MIRRORED ->
                    cur.copy(enabled = true, angleDeg = (cur.angleDeg + 180f) % 360f)
                GradCropMode.EDGES -> cur.copy(
                    enabled = true,
                    edgeTop = cur.edgeBottom,
                    edgeBottom = cur.edgeTop,
                    edgeLeft = cur.edgeRight,
                    edgeRight = cur.edgeLeft
                )
                GradCropMode.RADIAL -> cur.copy(enabled = true, inverted = !cur.inverted)
            }
            updateGradCrop { next }
            syncAllControlsFromCfg(next)
        }

        btnInvert.setOnClickListener {
            activePreset = null
            updateGradCrop { it.copy(enabled = true, inverted = !it.inverted) }
            syncAllControlsFromCfg(readCurrentCfg())
        }

        // --- Linear / Mirrored Section Card ---
        val dirScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        bindScrollMemory("grad_crop_dirs", dirScroll)
        val dirRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        GradCropDirection.values().forEachIndexed { idx, dir ->
            val iconRes = when (dir) {
                GradCropDirection.TOP -> R.drawable.ic_gcrop_dir_up
                GradCropDirection.BOTTOM -> R.drawable.ic_gcrop_dir_down
                GradCropDirection.LEFT -> R.drawable.ic_gcrop_dir_left
                GradCropDirection.RIGHT -> R.drawable.ic_gcrop_dir_right
                GradCropDirection.TOP_LEFT -> R.drawable.ic_gcrop_dir_tl
                GradCropDirection.TOP_RIGHT -> R.drawable.ic_gcrop_dir_tr
                GradCropDirection.BOTTOM_LEFT -> R.drawable.ic_gcrop_dir_bl
                GradCropDirection.BOTTOM_RIGHT -> R.drawable.ic_gcrop_dir_br
            }
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = dir.label,
                active = false,
                heightDp = 34,
                hPadDp = 10
            ) {
                activePreset = null
                updateGradCrop { it.copy(enabled = true, angleDeg = dir.angleDeg) }
                syncLiveFromCanvas(readCurrentCfg())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply {
                    if (idx > 0) marginStart = dp(6)
                }
            }
            dirChipViews[dir] = pill
            dirRow.addView(pill)
        }
        dirScroll.addView(dirRow)
        linearDirCard.addView(dirScroll)

        // Dial + Angle slider + clickable numeric badge
        val dialRow = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setPadding(0, dp(2), 0, dp(6))
        }
        angleDial = LightAngleDialView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(84), dp(84)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
                bottomMargin = dp(2)
            }
            angleDeg = (((initialCfg.angleDeg.roundToInt()) % 360) + 360) % 360
        }
        val dialRightCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val angleHeaderRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(2))
        }
        angleHeaderRow.addView(TextView(context).apply {
            text = "Angle (snap 45°)"
            textSize = 12f
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        angleNumericBadge = TextView(context).apply {
            text = "${(((initialCfg.angleDeg.roundToInt()) % 360) + 360) % 360}°"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentBlue())
            background = ThemeManager.pillDrawable(context, d, active = false, radiusDp = 8)
            setPadding(dp(9), dp(3), dp(9), dp(3))
            setOnClickListener {
                showNumericAngleInputDialog(context, d, readCurrentCfg().angleDeg.roundToInt()) { newDeg ->
                    activePreset = null
                    updateGradCrop { it.copy(enabled = true, angleDeg = newDeg.toFloat()) }
                    syncLiveFromCanvas(readCurrentCfg())
                }
            }
        }
        angleHeaderRow.addView(angleNumericBadge)
        dialRightCol.addView(angleHeaderRow)

        fun applySnappedAngle(rawDeg: Int, originView: View) {
            activePreset = null
            val (snapped, didSnap) = GradientCropMath.snapAngle(rawDeg.toFloat(), 3.5f)
            if (didSnap) {
                if (lastSnappedAngle != snapped) {
                    lastSnappedAngle = snapped
                    originView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
            } else {
                lastSnappedAngle = null
            }
            val degInt = snapped.roundToInt() % 360
            angleDial.angleDeg = degInt
            angleCtrl.setValue(degInt)
            angleNumericBadge.text = "${degInt}°"
            updateGradCrop { it.copy(enabled = true, angleDeg = degInt.toFloat()) }
            for ((dir, pill) in dirChipViews) {
                val match = abs((((dir.angleDeg - degInt + 540f) % 360f) - 180f)) < 2f
                styleIconPill(pill, match)
            }
        }

        angleCtrl = addTzPhotoEditSlider(
            dialRightCol,
            "angle",
            0,
            360,
            (((initialCfg.angleDeg.roundToInt()) % 360) + 360) % 360,
            { "${it}°" }
        ) { raw ->
            applySnappedAngle(raw, dialRightCol)
        }
        angleDial.onAngleChanged = { raw ->
            applySnappedAngle(raw, angleDial)
        }
        dialRow.addView(dialRightCol)
        dialRow.addView(angleDial)
        linearSlidersBox.addView(TextView(context).apply {
            text = "Angle"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            includeFontPadding = false
            setPadding(dp(2), dp(6), dp(2), dp(4))
        })
        linearSlidersBox.addView(dialRow)

        startPosCtrl = addTzPhotoEditSlider(linearSlidersBox, "start position", 0, 100, initialCfg.startPos.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            val cur = readCurrentCfg()
            val f = abs(cur.endPos - v).coerceIn(0, 100)
            featherCtrl.setValue(f)
            updateGradCrop { it.copy(enabled = true, startPos = v, feather = f) }
        }
        endPosCtrl = addTzPhotoEditSlider(linearSlidersBox, "end position", 0, 100, initialCfg.endPos.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            val cur = readCurrentCfg()
            val f = abs(v - cur.startPos).coerceIn(0, 100)
            featherCtrl.setValue(f)
            updateGradCrop { it.copy(enabled = true, endPos = v, feather = f) }
        }
        featherCtrl = addTzPhotoEditSlider(linearSlidersBox, "feather length", 0, 100, initialCfg.feather.coerceIn(0, 100), { "$it%" }) { f ->
            activePreset = null
            val cur = readCurrentCfg()
            val newEnd = (cur.startPos + f).coerceAtMost(100)
            val newStart = if (cur.startPos + f > 100) (100 - f).coerceAtLeast(0) else cur.startPos
            startPosCtrl.setValue(newStart)
            endPosCtrl.setValue(newEnd)
            updateGradCrop { it.copy(enabled = true, startPos = newStart, endPos = newEnd, feather = f) }
        }
        content.addView(linearMirroredBox)

        // --- Radial Section Card ---
        radCxCtrl = addTzPhotoEditSlider(radialBox, "center x", 0, 100, (initialCfg.radialCenterX * 100f).roundToInt().coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialCenterX = v / 100f) }
        }
        radCyCtrl = addTzPhotoEditSlider(radialBox, "center y", 0, 100, (initialCfg.radialCenterY * 100f).roundToInt().coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialCenterY = v / 100f) }
        }
        radInnerCtrl = addTzPhotoEditSlider(radialBox, "inner radius", 0, 100, initialCfg.radialInnerRadius.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialInnerRadius = v) }
        }
        radOuterCtrl = addTzPhotoEditSlider(radialBox, "outer radius", 5, 150, initialCfg.radialOuterRadius.coerceIn(5, 150), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialOuterRadius = v) }
        }
        radRatioCtrl = addTzPhotoEditSlider(radialBox, "ellipse ratio", 25, 200, initialCfg.radialEllipseRatio.coerceIn(25, 200), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialEllipseRatio = v) }
        }
        radRotCtrl = addTzPhotoEditSlider(radialBox, "ellipse rotation", 0, 360, (((initialCfg.radialRotationDeg.roundToInt()) % 360) + 360) % 360, { "${it}°" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, radialRotationDeg = v.toFloat()) }
        }
        content.addView(radialBox)

        // --- Edges Section Card ---
        edgeTopCtrl = addTzPhotoEditSlider(edgesBox, "top edge fade", 0, 100, initialCfg.edgeTop.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, edgeTop = v) }
        }
        edgeBottomCtrl = addTzPhotoEditSlider(edgesBox, "bottom edge fade", 0, 100, initialCfg.edgeBottom.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, edgeBottom = v) }
        }
        edgeLeftCtrl = addTzPhotoEditSlider(edgesBox, "left edge fade", 0, 100, initialCfg.edgeLeft.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, edgeLeft = v) }
        }
        edgeRightCtrl = addTzPhotoEditSlider(edgesBox, "right edge fade", 0, 100, initialCfg.edgeRight.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, edgeRight = v) }
        }
        content.addView(edgesBox)

        // --- Transition Curve Section Card ---
        val curveScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val curveRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        GradCropCurve.values().forEachIndexed { idx, c ->
            val iconRes = when (c) {
                GradCropCurve.LINEAR -> R.drawable.ic_gcrop_curve_linear
                GradCropCurve.EASE_IN -> R.drawable.ic_gcrop_curve_ease_in
                GradCropCurve.EASE_OUT -> R.drawable.ic_gcrop_curve_ease_out
                GradCropCurve.SMOOTH -> R.drawable.ic_gcrop_curve_smooth
                GradCropCurve.CUSTOM -> R.drawable.ic_gcrop_curve_custom
            }
            val pill = makeIconTextButton(
                iconRes = iconRes,
                label = c.label,
                active = c == initialCfg.curve,
                heightDp = 36,
                hPadDp = 10
            ) {
                activePreset = null
                updateGradCrop { it.copy(enabled = true, curve = c) }
                syncAllControlsFromCfg(readCurrentCfg())
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(36)
                ).apply {
                    if (idx > 0) marginStart = dp(6)
                }
            }
            curveChipViews[c] = pill
            curveRow.addView(pill)
        }
        curveScroll.addView(curveRow)
        curveBox.addView(curveScroll)

        bezierEditorView = BezierCurveEditorView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(116)
            ).apply { setMargins(0, dp(8), 0, dp(2)) }
            setControlPoints(initialCfg.bezierX1, initialCfg.bezierY1, initialCfg.bezierX2, initialCfg.bezierY2)
            onBezierChanged = { x1, y1, x2, y2 ->
                activePreset = null
                updateGradCrop {
                    it.copy(
                        enabled = true,
                        curve = GradCropCurve.CUSTOM,
                        bezierX1 = x1,
                        bezierY1 = y1,
                        bezierX2 = x2,
                        bezierY2 = y2
                    )
                }
            }
        }
        bezierEditorBox.addView(bezierEditorView)
        curveBox.addView(bezierEditorBox)
        content.addView(curveBox)

        // --- Opacity & Finish Section Card ---
        startOpacityCtrl = addTzPhotoEditSlider(finishBox, "start opacity", 0, 100, initialCfg.startOpacity.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, startOpacity = v) }
        }
        endOpacityCtrl = addTzPhotoEditSlider(finishBox, "end opacity", 0, 100, initialCfg.endOpacity.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, endOpacity = v) }
        }
        hardnessCtrl = addTzPhotoEditSlider(finishBox, "hardness", 0, 100, initialCfg.hardness.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, hardness = v) }
        }
        strengthCtrl = addTzPhotoEditSlider(finishBox, "strength", 0, 100, initialCfg.strength.coerceIn(0, 100), { "$it%" }) { v ->
            activePreset = null
            updateGradCrop { it.copy(enabled = true, strength = v) }
        }

        val ditherRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(6), dp(2), dp(2))
        }
        ditherRow.addView(TextView(context).apply {
            text = "Dither (prevent banding)"
            textSize = 12.5f
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        ditherSwitch = SwitchMaterial(context).apply {
            isChecked = initialCfg.dither
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            ThemeManager.applySwitchTheme(this, d)
            setOnCheckedChangeListener { _, checked ->
                activePreset = null
                updateGradCrop { it.copy(enabled = true, dither = checked) }
            }
        }
        ditherRow.addView(ditherSwitch)
        finishBox.addView(ditherRow)
        content.addView(finishBox)

        syncAllControlsFromCfg(initialCfg)

        // Ultra-smooth lightweight live sync when dragging handles directly on canvas
        canvasStage.onGradCropChanged = { updatedCfg ->
            activePreset = null
            syncLiveFromCanvas(updatedCfg)
        }
    }
}

