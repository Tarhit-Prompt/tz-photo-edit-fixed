package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.clearVectorHistory
import com.tzerone.tzphotoedit.view.hideBrushCenterPreview
import com.tzerone.tzphotoedit.view.showBrushCenterPreview

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.ui.AdvanceDialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.roundToInt

/**
 * Image Eraser tool matched to the clean Shape Eraser layout:
 * - No extra header badge, Undo/Reset chips, or dropdown chevron arrow
 * - Full-width Brush Picker selector (44dp height) with compact stroke preview (44x22dp)
 * - Symmetrical Size, Hardness, Opacity, and Flow sliders with live center preview
 * - Undo/Redo is routed through the main toolbar buttons identically to Shape Paint/Eraser
 */
internal fun ToolPanelHost.buildImageEraserToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    if (sel !is ImageLayer) return true
    val eraserCfg = canvasStage.imageEraserConfig
    eraserCfg.eraser = true
    canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER

    buildPopupShell(
        body = body,
        centerVertically = true,
        onReset = {
            (getSelectedLayer() as? ImageLayer)?.let {
                updateSelectedLayerLive(it.copy(eraserStrokes = emptyList()))
            }
            canvasStage.clearVectorHistory()
            canvasStage.hideBrushCenterPreview()
        }
    ) { left ->
        val d = isDark()
        val cardBgCol = ThemeManager.cardBg(d)
        val borderCol = ThemeManager.borderColor(d)
        val txtPri = ThemeManager.textPrimary(d)
        val accentEraser = Color.parseColor("#EF4444")
        val curPreset = BrushEngine.presetOf(eraserCfg.presetId)

        // Clean full-width Brush Picker selector matching Shape Eraser layout (no header bar, no chevron arrow)
        val brushRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8))
        }

        val presetBtn = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            contentDescription = "Select Brush"
            background = GradientDrawable().apply {
                setColor(cardBgCol)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), borderCol)
            }
            setPadding(dp(10), dp(4), dp(10), dp(4))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44))
        }
        val ivPresetPreview = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(22)).apply { marginEnd = dp(8) }
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageBitmap(BrushEngine.drawBrushStrokePreview(dp(44), dp(22), curPreset, accentEraser, eraserCfg.hardness))
        }
        val tvPresetName = TextView(context).apply {
            text = curPreset.name
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(txtPri)
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        presetBtn.addView(ivPresetPreview)
        presetBtn.addView(tvPresetName)
        brushRow.addView(presetBtn)
        left.addView(brushRow)

        lateinit var hardnessCtrl: SliderControl

        fun updateEraserVisuals() {
            val activePreset = BrushEngine.presetOf(eraserCfg.presetId)
            ivPresetPreview.setImageBitmap(
                BrushEngine.drawBrushStrokePreview(dp(44), dp(22), activePreset, accentEraser, eraserCfg.hardness)
            )
            tvPresetName.text = activePreset.name
        }

        fun showLiveEraserPreview(label: String = "${eraserCfg.width.roundToInt()} px") {
            cancelHideBrushPreview()
            canvasStage.showBrushCenterPreview(eraserCfg.width, label)
            scheduleHideBrushPreview()
        }

        presetBtn.setOnClickListener {
            AdvanceDialogs.showBrushPickerDialog(context, eraserCfg.presetId, accentEraser) { picked ->
                eraserCfg.presetId = picked.id
                eraserCfg.hardness = picked.defaultHardness
                eraserCfg.eraser = true
                hardnessCtrl.setValue(picked.defaultHardness)
                canvasStage.toolMode = CanvasStageView.StageToolMode.BITMAP_ERASER
                updateEraserVisuals()
            }
        }

        addTzPhotoEditSlider(
            parent = left,
            label = "size",
            min = 1,
            max = 400,
            current = eraserCfg.width.roundToInt().coerceIn(1, 400),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.width = v.toFloat()
            showLiveEraserPreview()
        }
        hardnessCtrl = addTzPhotoEditSlider(
            parent = left,
            label = "hardness",
            min = 0,
            max = 100,
            current = eraserCfg.hardness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.hardness = v
            updateEraserVisuals()
            showLiveEraserPreview("Hardness $v%")
        }
        addTzPhotoEditSlider(
            parent = left,
            label = "opacity",
            min = 1,
            max = 100,
            current = eraserCfg.opacity,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.opacity = v
            showLiveEraserPreview("Opacity $v%")
        }
        addTzPhotoEditSlider(
            parent = left,
            label = "flow",
            min = 1,
            max = 100,
            current = eraserCfg.flow,
            formatValue = { "$it%" },
            onStopTracking = { scheduleHideBrushPreview() }
        ) { v ->
            eraserCfg.flow = v
            showLiveEraserPreview("Flow $v%")
        }
    }
    return true
}
