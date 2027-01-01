package com.tzerone.tzphotoedit.ui.tools.vector

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.LogoGridEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addTzPhotoEditSlider
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.cardPillDrawable
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark
import com.tzerone.tzphotoedit.ui.tools.tealColor
import java.util.concurrent.atomic.AtomicInteger

/**
 * Adobe Illustrator "Scripts -> Logo Grid Lines" panel.
 * Generates geometric construction lines (orthogonal, diagonal, center axes),
 * anchor point rings, and curve circumcircles automatically from selected vector shapes.
 */
internal fun ToolPanelHost.populateLogoGridTool(
    body: LinearLayout,
    @Suppress("UNUSED_PARAMETER") sel: CanvasLayer?,
    @Suppress("UNUSED_PARAMETER") proj: ProjectState
) {
    val d = isDark()
    val fg = ThemeManager.textPrimary(d)
    val sub = ThemeManager.textSecondary(d)
    val mainHandler = Handler(Looper.getMainLooper())
    val genSeq = AtomicInteger(0)

    val targets = getTargetLayers().filter { VectorBooleanEngine.isBooleanSupported(it) }
    var options = LogoGridEngine.GridOptions()
    var lastGrid: LogoGridEngine.ConstructionGrid? = null
    var previewBmp: Bitmap? = null

    fun recyclePreview() {
        val old = previewBmp
        previewBmp = null
        if (old != null && !old.isRecycled) runCatching { old.recycle() }
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            options = LogoGridEngine.GridOptions()
            refreshActiveTool()
        }
    ) { left ->
        var previewIv: ImageView? = null
        var statsTv: TextView? = null
        var applyBtn: TextView? = null

        var orthoPill: TextView? = null
        var diagPill: TextView? = null
        var anchorPill: TextView? = null
        var curvePill: TextView? = null
        var axisPill: TextView? = null
        val colorPills = LinkedHashMap<Int, TextView>()

        fun syncToggle(tv: TextView?, label: String, active: Boolean) {
            tv ?: return
            tv.text = label
            tv.background = cardPillDrawable(active)
            tv.setTextColor(if (active) Color.WHITE else fg)
        }

        fun syncUi() {
            syncToggle(orthoPill, "H / V Lines", options.showOrthogonal)
            syncToggle(diagPill, "Diagonals", options.showDiagonals)
            syncToggle(anchorPill, "Anchors", options.showAnchors)
            syncToggle(curvePill, "Curves", options.showCurves)
            syncToggle(axisPill, "Axes", options.showCenterAxes)
            colorPills.forEach { (col, view) ->
                val active = options.strokeColor == col
                view.background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(col)
                    setStroke(if (active) dp(3) else dp(1), if (active) tealColor() else ThemeManager.borderColor(d))
                }
            }
        }

        fun scheduleGenerate() {
            if (targets.isEmpty()) {
                statsTv?.text = "Select one or more vector shapes first"
                applyBtn?.isEnabled = false
                applyBtn?.alpha = 0.45f
                return
            }
            val mySeq = genSeq.incrementAndGet()
            val optSnap = options
            statsTv?.text = "Generating logo grid..."
            RenderCacheManager.ioExecutor.execute {
                val g = runCatching { LogoGridEngine.generateGrid(context, targets, optSnap) }.getOrNull()
                val bmp = if (g != null) {
                    runCatching { LogoGridEngine.renderPreviewBitmap(g, 480, 220, optSnap, d) }.getOrNull()
                } else null
                mainHandler.post {
                    if (mySeq != genSeq.get()) {
                        if (bmp != null && !bmp.isRecycled) runCatching { bmp.recycle() }
                        return@post
                    }
                    lastGrid = g
                    if (g != null && bmp != null) {
                        previewIv?.setImageBitmap(bmp)
                        recyclePreview()
                        previewBmp = bmp
                        val linesCount = g.orthoLines.size + g.diagonalLines.size + g.axisLines.size
                        statsTv?.text = "$linesCount lines · ${g.anchors.size} anchors · ${g.curveCircles.size} curves"
                        applyBtn?.isEnabled = true
                        applyBtn?.alpha = 1f
                    } else {
                        statsTv?.text = "No geometry found for selected layer(s)"
                        applyBtn?.isEnabled = false
                        applyBtn?.alpha = 0.45f
                    }
                }
            }
        }

        // Apply button
        applyBtn = TextView(context).apply {
            text = "Apply Logo Grid"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = GradientDrawable().apply {
                setColor(tealColor())
                cornerRadius = dp(10).toFloat()
            }
            isEnabled = false
            alpha = 0.45f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
            setOnClickListener {
                val grid = lastGrid ?: return@setOnClickListener
                val curProj = getProject()
                pushHistory(curProj)
                val (updated, _) = LogoGridEngine.applyGridToProject(curProj, grid, options)
                updateProjectLive(updated)
                Toast.makeText(context, "Logo grid added to Layers", Toast.LENGTH_SHORT).show()
                commitCurrentTool()
            }
        }
        left.addView(applyBtn)

        // Preview frame
        val previewBox = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(126)
            ).apply { bottomMargin = dp(4) }
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#1B1B1E") else Color.parseColor("#F3F6F5"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
        }
        previewIv = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        previewBox.addView(previewIv)
        left.addView(previewBox)

        statsTv = TextView(context).apply {
            textSize = 10.5f
            setTextColor(sub)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        left.addView(statsTv)

        // Toggle row 1
        val row1 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(5) }
        }
        orthoPill = TextView(context).apply {
            textSize = 10.6f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) }
            setOnClickListener { options = options.copy(showOrthogonal = !options.showOrthogonal); syncUi(); scheduleGenerate() }
        }
        diagPill = TextView(context).apply {
            textSize = 10.6f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(2) }
            setOnClickListener { options = options.copy(showDiagonals = !options.showDiagonals); syncUi(); scheduleGenerate() }
        }
        anchorPill = TextView(context).apply {
            textSize = 10.6f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(3) }
            setOnClickListener { options = options.copy(showAnchors = !options.showAnchors); syncUi(); scheduleGenerate() }
        }
        row1.addView(orthoPill); row1.addView(diagPill); row1.addView(anchorPill)
        left.addView(row1)

        // Toggle row 2 + line colors
        val row2 = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        curvePill = TextView(context).apply {
            textSize = 10.6f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(3) }
            setOnClickListener { options = options.copy(showCurves = !options.showCurves); syncUi(); scheduleGenerate() }
        }
        axisPill = TextView(context).apply {
            textSize = 10.6f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
            setPadding(dp(6), dp(7), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(2); marginEnd = dp(6) }
            setOnClickListener { options = options.copy(showCenterAxes = !options.showCenterAxes); syncUi(); scheduleGenerate() }
        }
        row2.addView(curvePill); row2.addView(axisPill)

        val swatchColors = listOf(
            Color.parseColor("#64748B"),
            Color.parseColor("#06B6D4"),
            Color.parseColor("#111827"),
            Color.parseColor("#EF4444")
        )
        for (col in swatchColors) {
            val dot = TextView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginStart = dp(4) }
                setOnClickListener {
                    options = options.copy(strokeColor = col)
                    syncUi()
                    scheduleGenerate()
                }
            }
            colorPills[col] = dot
            row2.addView(dot)
        }
        left.addView(row2)

        addTzPhotoEditSlider(
            parent = left,
            label = "Line Weight",
            min = 1,
            max = 8,
            current = options.strokeWidth.toInt().coerceIn(1, 8),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleGenerate() }
        ) { v ->
            options = options.copy(strokeWidth = v.toFloat())
        }

        addTzPhotoEditSlider(
            parent = left,
            label = "Extend Margin",
            min = 10,
            max = 220,
            current = options.extendMargin.toInt().coerceIn(10, 220),
            formatValue = { "${it}px" },
            onStopTracking = { scheduleGenerate() }
        ) { v ->
            options = options.copy(extendMargin = v.toFloat())
        }

        addTzPhotoEditSlider(
            parent = left,
            label = "Angle Tol",
            min = 1,
            max = 15,
            current = options.angleTolDeg.toInt().coerceIn(1, 15),
            formatValue = { "${it}°" },
            onStopTracking = { scheduleGenerate() }
        ) { v ->
            options = options.copy(angleTolDeg = v.toFloat())
        }

        syncUi()
        scheduleGenerate()
    }
}
