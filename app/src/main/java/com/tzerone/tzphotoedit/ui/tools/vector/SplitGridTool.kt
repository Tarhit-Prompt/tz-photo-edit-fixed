package com.tzerone.tzphotoedit.ui.tools.vector

import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.engine.SplitGridEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addEnabledSection
import com.tzerone.tzphotoedit.ui.tools.addTzPhotoEditSlider
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.cardPillDrawable
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark

/**
 * Refactored Split Into Grid sub-tool (shown inside selected Shape tools).
 * - Zero separate preview box: updates the selected shape LIVE directly on the artboard.
 * - Top On/Off toggle switch (no Apply button, no Builder header).
 * - 3 toggle pills directly above the sliders: Add Guides, Fill, Stroke.
 * - Clean Rows, Columns, Gutter X, and Gutter Y sliders below.
 * - Standard popup shell Tick (apply/keep), Cross (cancel/revert), and Reset controls.
 */
internal fun ToolPanelHost.populateSplitGridTool(
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
) {
    val d = isDark()
    val fg = ThemeManager.textPrimary(d)
    val baseProject = proj
    val sourceShape = sel as? ShapeLayer

    var splitOn = false
    var options = SplitGridEngine.SplitOptions(rows = 4, cols = 4, gutterX = 0f, gutterY = 0f, strokeWidth = 1f)

    fun applyLivePreview() {
        if (splitOn) {
            val (previewProj, _) = SplitGridEngine.applySplit(baseProject, sourceShape, options)
            updateProjectLive(previewProj)
        } else {
            updateProjectLive(baseProject)
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            options = SplitGridEngine.SplitOptions(rows = 4, cols = 4, gutterX = 0f, gutterY = 0f, strokeWidth = 1f)
            applyLivePreview()
            refreshActiveTool()
        }
    ) { left ->
        lateinit var controlsContainer: LinearLayout
        var fillPill: TextView? = null
        var strokePill: TextView? = null

        fun syncToggle(tv: TextView?, label: String, active: Boolean) {
            tv ?: return
            tv.text = label
            tv.background = cardPillDrawable(active)
            tv.setTextColor(if (active) Color.WHITE else fg)
        }

        // Top On/Off toggle (no Apply button, no Builder title)
        controlsContainer = addEnabledSection(
            parent = left,
            initialEnabled = splitOn
        ) { enabled ->
            splitOn = enabled
            applyLivePreview()
        }

        // Top 3 toggle buttons ABOVE the sliders: Add Guides | Fill | Stroke
        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(8)
            }
        }

        fillPill = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5)
            }
            setOnClickListener {
                options = options.copy(fillEnabled = !options.fillEnabled)
                syncToggle(fillPill, "Fill", options.fillEnabled)
                applyLivePreview()
            }
        }

        strokePill = TextView(context).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5)
            }
            setOnClickListener {
                options = options.copy(strokeEnabled = !options.strokeEnabled)
                syncToggle(strokePill, "Stroke", options.strokeEnabled)
                applyLivePreview()
            }
        }

        toggleRow.addView(fillPill)
        toggleRow.addView(strokePill)
        controlsContainer.addView(toggleRow)

        syncToggle(fillPill, "Fill", options.fillEnabled)
        syncToggle(strokePill, "Stroke", options.strokeEnabled)

        // Sliders below the 3 buttons (live in-artboard updates!)
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Rows",
            min = 1,
            max = 16,
            current = options.rows,
            formatValue = { "$it" }
        ) { v ->
            options = options.copy(rows = v.coerceIn(1, 16))
            applyLivePreview()
        }

        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Columns",
            min = 1,
            max = 16,
            current = options.cols,
            formatValue = { "$it" }
        ) { v ->
            options = options.copy(cols = v.coerceIn(1, 16))
            applyLivePreview()
        }

        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Row Gutter",
            min = 0,
            max = 60,
            current = options.gutterY.toInt(),
            formatValue = { "${it}px" }
        ) { v ->
            options = options.copy(gutterY = v.toFloat().coerceIn(0f, 60f))
            applyLivePreview()
        }

        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Column Gutter",
            min = 0,
            max = 60,
            current = options.gutterX.toInt(),
            formatValue = { "${it}px" }
        ) { v ->
            options = options.copy(gutterX = v.toFloat().coerceIn(0f, 60f))
            applyLivePreview()
        }
    }
}
