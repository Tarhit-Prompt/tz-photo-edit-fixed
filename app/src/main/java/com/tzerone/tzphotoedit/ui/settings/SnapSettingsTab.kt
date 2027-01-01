package com.tzerone.tzphotoedit.ui

import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.ui.dialogs.DialogUiHelpers

internal fun buildSnapSettingsTab(
    ui: SettingsTabUiContext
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

    lateinit var swSnapGuides: TzStretchSwitch
    lateinit var swArtboardSnap: TzStretchSwitch
    lateinit var swRotationSnap: TzStretchSwitch
    lateinit var swPositionSnap: TzStretchSwitch
    lateinit var setSnapStrengthSlider: (Int) -> Unit
    lateinit var setMagneticFieldSlider: (Int) -> Unit

    val pageSnap = wrapInScrollPage { root ->
        val curAppSettings = AppSettingsStore.get(context)
        val curGrid = callbacks.getProject().grid

        root.addView(makeSectionLabel("MAGNETIC SNAPPING"))
        val snapCard = makeSectionCard()
        swSnapGuides = addSwitchRow(
            snapCard,
            "Snap",
            "Enable snapping for shapes, position, rotation & guides",
            curGrid.snap,
            true
        ) { checked ->
            if (!ui.syncingGridUi) {
                val updated = AppSettingsStore.update(context) { it.copy(snapEnabled = checked) }
                callbacks.onSettingsChanged(updated)
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(snap = checked), false)
            }
        }
        swArtboardSnap = addSwitchRow(
            snapCard,
            "Artboard Snap",
            "Snap artboards and elements cleanly to artboard edges & guides",
            curGrid.artboardSnap,
            true
        ) { checked ->
            if (!ui.syncingGridUi) {
                val updated = AppSettingsStore.update(context) { it.copy(artboardSnapEnabled = checked) }
                callbacks.onSettingsChanged(updated)
                callbacks.onUpdateGrid(callbacks.getProject().grid.copy(artboardSnap = checked), false)
            }
        }
        swRotationSnap = addSwitchRow(
            snapCard,
            "Rotation Snapping",
            "Smooth magnetic snapping at 45° increments (0°, ±45°, ±90°, ±135°, ±180°)",
            curAppSettings.rotationSnapEnabled,
            true
        ) { checked ->
            if (!ui.syncingGridUi) {
                val updated = AppSettingsStore.update(context) { it.copy(rotationSnapEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
        }
        swPositionSnap = addSwitchRow(
            snapCard,
            "Position Snapping",
            "Magnetic object alignment & equal-spacing snapping",
            curAppSettings.positionSnapEnabled,
            false
        ) { checked ->
            if (!ui.syncingGridUi) {
                val updated = AppSettingsStore.update(context) { it.copy(positionSnapEnabled = checked) }
                callbacks.onSettingsChanged(updated)
            }
        }
        root.addView(snapCard)

        root.addView(makeSectionLabel("SNAP SENSITIVITY"))
        val tuneCard = makeSectionCard()

        fun addTuneSlider(
            label: String,
            minVal: Int,
            maxVal: Int,
            initialVal: Int,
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
            val sb = SeekBar(context).apply {
                max = (maxVal - minVal).coerceAtLeast(1)
                progress = initialVal.coerceIn(minVal, maxVal) - minVal
                minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(0, dp(28), 1f)
            }
            sb.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    tvVal.text = "$v$suffix"
                    if (fromUser && !ui.syncingGridUi) {
                        onChanged(v)
                    }
                }
                override fun onStartTrackingTouch(s: SeekBar?) = Unit
                override fun onStopTrackingTouch(s: SeekBar?) = Unit
            })
            fun stepSliderBy(delta: Int) {
                val next = (minVal + sb.progress + delta).coerceIn(minVal, maxVal)
                sb.progress = next - minVal
                tvVal.text = "$next$suffix"
                if (!ui.syncingGridUi) {
                    onChanged(next)
                }
            }
            val btnMinus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setImageResource(R.drawable.ic_minus)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepSliderBy(-1) }
            }
            val btnPlus = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
                setImageResource(R.drawable.ic_plus_simple)
                setPadding(dp(6), dp(6), dp(6), dp(6))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setOnClickListener { stepSliderBy(1) }
            }
            sbRow.addView(btnMinus)
            sbRow.addView(sb)
            sbRow.addView(btnPlus)
            box.addView(sbRow)
            tuneCard.addView(box)

            val div = if (hasDivider) {
                View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1))
                }.also { tuneCard.addView(it) }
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
                sb.progress = clamped - minVal
                tvVal.text = "$clamped$suffix"
            }
        }

        setSnapStrengthSlider = addTuneSlider("Snap Strength", 0, 100, curGrid.snapStrength, "%", true) { v ->
            AppSettingsStore.update(context) { it.copy(defaultSnapStrength = v) }
            callbacks.onUpdateGrid(callbacks.getProject().grid.copy(snapStrength = v), false)
        }
        setMagneticFieldSlider = addTuneSlider("Magnetic Field", 2, 60, curGrid.magneticField, " px", false) { v ->
            AppSettingsStore.update(context) { it.copy(defaultMagneticField = v) }
            callbacks.onUpdateGrid(callbacks.getProject().grid.copy(magneticField = v), false)
        }
        root.addView(tuneCard)

        val btnResetSnap = makeActionButton("Reset to default", false, 0) {
            DialogUiHelpers.showConfirmDialog(
                context = context,
                title = "Confirmation :",
                message = "Are you sure you want to reset all Snap settings to default?",
                isNested = true
            ) {
                val defS = AppSettingsData()
                val defG = GridState()
                val updatedS = AppSettingsStore.update(context) {
                    it.copy(
                        snapEnabled = defS.snapEnabled,
                        artboardSnapEnabled = defS.artboardSnapEnabled,
                        rotationSnapEnabled = defS.rotationSnapEnabled,
                        positionSnapEnabled = defS.positionSnapEnabled,
                        defaultSnapStrength = defS.defaultSnapStrength,
                        defaultMagneticField = defS.defaultMagneticField
                    )
                }
                val nextG = callbacks.getProject().grid.copy(
                    snap = defG.snap,
                    artboardSnap = defG.artboardSnap,
                    snapStrength = defG.snapStrength,
                    magneticField = defG.magneticField
                )
                callbacks.onSettingsChanged(updatedS)
                callbacks.onUpdateGrid(nextG, true)
                Toast.makeText(context, "Restored default Snap settings", Toast.LENGTH_SHORT).show()
            }
        }
        root.addView(btnResetSnap)
    }

    val syncFromState: (AppSettingsData, GridState) -> Unit = { s, g ->
        swSnapGuides.setCheckedSilently(g.snap)
        swArtboardSnap.setCheckedSilently(g.artboardSnap)
        swRotationSnap.setCheckedSilently(s.rotationSnapEnabled)
        swPositionSnap.setCheckedSilently(s.positionSnapEnabled)
        setSnapStrengthSlider(g.snapStrength)
        setMagneticFieldSlider(g.magneticField)
    }

    return pageSnap to syncFromState
}
