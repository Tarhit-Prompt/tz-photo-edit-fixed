package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Typeface
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ShapeBuilderCutMode
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.RecognizedShaperKind
import com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine
import com.tzerone.tzphotoedit.engine.ShaperEngine
import com.tzerone.tzphotoedit.engine.PathfinderEngine
import com.tzerone.tzphotoedit.engine.PathfinderOp
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.max
import kotlin.math.roundToInt


internal fun ToolPanelHost.buildShapeShaperToolUi(body: LinearLayout): Boolean {
    canvasStage.toolMode = CanvasStageView.StageToolMode.SHAPER
    var shaperStatusTv: TextView? = null
    canvasStage.onShaperStrokeFinished = { pts ->
        val curProj = getProject()
        val res = ShaperEngine.executeShaperStroke(
            context = context,
            project = curProj,
            rawPoints = pts,
            defaultFillColor = canvasStage.shaperActiveFillColor,
            fillEnabledOverride = canvasStage.shaperActiveFillEnabled,
            strokeEnabledOverride = canvasStage.shaperActiveStrokeEnabled,
            strokeColorOverride = canvasStage.shaperActiveStrokeColor,
            strokeWidthOverride = canvasStage.shaperActiveStrokeWidth
        )
        if (res != null) {
            var nextProj = res.project
            if (canvasStage.mirrorEnabled && res.selectedLayerIds.isNotEmpty()) {
                val ab = nextProj.activeArtboard()
                val axisX = if (canvasStage.mirrorAxisInitialized) canvasStage.mirrorAxisX else ab.x + ab.width * 0.5f
                for (createdId in res.selectedLayerIds) {
                    val createdShape = nextProj.layers.firstOrNull { it.id == createdId } as? ShapeLayer
                    if (createdShape != null && !createdShape.name.contains("(Mirror")) {
                        val mirrored = MirrorAndVectorPaintEngine.mirrorShapeAcrossAxis(
                            context = context,
                            project = nextProj,
                            shape = createdShape,
                            axisX = axisX,
                            mergeCenter = false,
                            preferredGroupId = null,
                            autoGroup = true
                        )
                        if (mirrored != null) {
                            nextProj = mirrored.first
                            canvasStage.mirrorGroupId = nextProj.layers.firstOrNull { it.id == mirrored.second }?.groupId
                                ?: canvasStage.mirrorGroupId
                        }
                    }
                }
            }
            updateProjectLive(nextProj)
            if (res.selectedLayerIds.isNotEmpty()) {
                onSelectLayerIds(res.selectedLayerIds)
                onRestoreSelection(res.selectedLayerIds.first())
            } else {
                onSelectLayerIds(emptySet())
                onRestoreSelection(null)
            }
            shaperStatusTv?.let { tv ->
                val dNow = isDark()
                tv.text = "Auto-Detected: ${res.statusMessage}"
                tv.setTextColor(if (dNow) Color.parseColor("#A5F3FC") else Color.parseColor("#0F766E"))
            }
        } else {
            shaperStatusTv?.let { tv ->
                tv.text = "Try a clearer stroke to auto-detect"
                tv.setTextColor(ThemeManager.textSecondary(isDark()))
            }
        }
    }

    buildPopupShell(
        body = body,
        centerVertically = true,
        showActionCol = true,
        onReset = {
            canvasStage.shaperActiveFillColor = Color.WHITE
            canvasStage.shaperActiveFillEnabled = true
            canvasStage.shaperActiveStrokeEnabled = true
            canvasStage.shaperActiveStrokeColor = Color.BLACK
            canvasStage.shaperActiveStrokeWidth = 1f
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        headerRow.addView(TextView(context).apply {
            text = "Draw freehand"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
        })

        left.addView(headerRow)

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        bindScrollMemory("shaper_cards", hs)

        val cardsRow = object : LinearLayout(context) {
            override fun dispatchSetPressed(pressed: Boolean) {}
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isSoundEffectsEnabled = false
            setPadding(0, dp(2), 0, dp(2))
        }

        // Helper: red-slash None swatch matching Shape Builder's dual Fill & Stroke cards
        fun makeShaperNoneSlashDrawable(sizePx: Int, isStrokeRing: Boolean): android.graphics.drawable.Drawable {
            return object : android.graphics.drawable.Drawable() {
                private val bgPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
                private val linePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#EF4444")
                    strokeWidth = 2.2f * context.resources.displayMetrics.density
                    strokeCap = android.graphics.Paint.Cap.ROUND
                }
                override fun draw(c: android.graphics.Canvas) {
                    val b = bounds
                    val cx = b.exactCenterX()
                    val cy = b.exactCenterY()
                    val r = (minOf(b.width(), b.height()) * 0.5f) - 1.5f * context.resources.displayMetrics.density
                    bgPaint.style = android.graphics.Paint.Style.FILL
                    bgPaint.color = Color.WHITE
                    c.drawCircle(cx, cy, r, bgPaint)
                    bgPaint.style = android.graphics.Paint.Style.STROKE
                    bgPaint.strokeWidth = (if (isStrokeRing) 3.0f else 1.5f) * context.resources.displayMetrics.density
                    bgPaint.color = if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B")
                    c.drawCircle(cx, cy, r, bgPaint)
                    val off = r * 0.68f
                    c.drawLine(cx - off, cy + off, cx + off, cy - off, linePaint)
                }
                override fun setAlpha(alpha: Int) {}
                override fun setColorFilter(cf: android.graphics.ColorFilter?) {}
                @Deprecated("Deprecated in Java")
                override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
                override fun getIntrinsicWidth(): Int = sizePx
                override fun getIntrinsicHeight(): Int = sizePx
            }
        }

        fun makeShaperSubPill(label: String, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    setMargins(dp(4), dp(0), dp(4), dp(0))
                }
                setOnClickListener { onClick() }
            }
        }

        fun styleShaperSubPill(pill: TextView, active: Boolean) {
            val accent = ThemeManager.accentPrimary(d)
            pill.setTextColor(if (active) Color.WHITE else ThemeManager.textPrimary(d))
            pill.background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (active) accent else ThemeManager.cardElevatedBg(d))
                setStroke(dp(1), if (active) accent else ThemeManager.borderColor(d))
            }
        }

        var shaperInlinePanel = "none" // "none" | "fill" | "stroke"
        val shaperFillOptionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val shaperStrokeOptionsCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val shaperStrokePillsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
        }

        val fillSwatchDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                bottomMargin = dp(5)
            }
        }
        val strokeSwatchDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                bottomMargin = dp(5)
            }
        }

        lateinit var fillColorCard: LinearLayout
        lateinit var strokeColorCard: LinearLayout
        lateinit var shaperFillNonePill: TextView
        lateinit var shaperFillColorPill: TextView
        lateinit var shaperStrokeNonePill: TextView
        lateinit var shaperStrokeColorPill: TextView

        fun syncShaperStyleUi() {
            val fillOn = canvasStage.shaperActiveFillEnabled
            val stOn = canvasStage.shaperActiveStrokeEnabled
            styleProBoxyCard(fillColorCard, active = shaperInlinePanel == "fill")
            styleProBoxyCard(strokeColorCard, active = shaperInlinePanel == "stroke")

            shaperFillOptionsRow.visibility = if (shaperInlinePanel == "fill") View.VISIBLE else View.GONE
            shaperStrokeOptionsCol.visibility = if (shaperInlinePanel == "stroke") View.VISIBLE else View.GONE

            styleShaperSubPill(shaperFillNonePill, !fillOn)
            styleShaperSubPill(shaperFillColorPill, fillOn)
            styleShaperSubPill(shaperStrokeNonePill, !stOn)
            styleShaperSubPill(shaperStrokeColorPill, stOn)

            fillSwatchDot.background = if (fillOn) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(canvasStage.shaperActiveFillColor)
                    setStroke(dp(2), if (d) Color.parseColor("#94A3B8") else Color.parseColor("#64748B"))
                }
            } else {
                makeShaperNoneSlashDrawable(dp(22), isStrokeRing = false)
            }

            strokeSwatchDot.background = if (stOn) {
                GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.TRANSPARENT)
                    setStroke(dp(4), canvasStage.shaperActiveStrokeColor)
                }
            } else {
                makeShaperNoneSlashDrawable(dp(22), isStrokeRing = true)
            }
        }

        fillColorCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(8), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            addView(fillSwatchDot)
            addView(TextView(context).apply {
                text = "Fill"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            })
            setOnClickListener {
                shaperInlinePanel = if (shaperInlinePanel == "fill") "none" else "fill"
                syncShaperStyleUi()
            }
        }

        strokeColorCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(8), dp(6), dp(7))
            layoutParams = LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                setMargins(dp(3), dp(2), dp(3), dp(2))
            }
            addView(strokeSwatchDot)
            addView(TextView(context).apply {
                text = "Stroke"
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setTextColor(if (d) Color.WHITE else ThemeManager.textPrimary(false))
            })
            setOnClickListener {
                shaperInlinePanel = if (shaperInlinePanel == "stroke") "none" else "stroke"
                syncShaperStyleUi()
            }
        }

        shaperFillNonePill = makeShaperSubPill("None") {
            canvasStage.shaperActiveFillEnabled = false
            syncShaperStyleUi()
        }
        shaperFillColorPill = makeShaperSubPill("Color") {
            Dialogs.showColorPickerDialog(
                context = context,
                initialColor = canvasStage.shaperActiveFillColor,
                project = getProject(),
                allowImportExport = false
            ) { picked ->
                canvasStage.shaperActiveFillEnabled = true
                canvasStage.shaperActiveFillColor = picked
                syncShaperStyleUi()
            }
        }
        shaperFillOptionsRow.addView(shaperFillNonePill)
        shaperFillOptionsRow.addView(shaperFillColorPill)

        shaperStrokeNonePill = makeShaperSubPill("None") {
            canvasStage.shaperActiveStrokeEnabled = false
            syncShaperStyleUi()
        }
        shaperStrokeColorPill = makeShaperSubPill("Color") {
            Dialogs.showColorPickerDialog(
                context = context,
                initialColor = canvasStage.shaperActiveStrokeColor,
                project = getProject(),
                allowImportExport = false
            ) { picked ->
                canvasStage.shaperActiveStrokeEnabled = true
                canvasStage.shaperActiveStrokeColor = picked
                syncShaperStyleUi()
            }
        }
        shaperStrokePillsRow.addView(shaperStrokeNonePill)
        shaperStrokePillsRow.addView(shaperStrokeColorPill)
        shaperStrokeOptionsCol.addView(shaperStrokePillsRow)

        addTzPhotoEditSlider(
            parent = shaperStrokeOptionsCol,
            label = "Stroke Width",
            min = 1,
            max = 40,
            current = canvasStage.shaperActiveStrokeWidth.roundToInt().coerceIn(1, 40),
            formatValue = { "${it}px" }
        ) { v ->
            canvasStage.shaperActiveStrokeEnabled = true
            canvasStage.shaperActiveStrokeWidth = v.coerceIn(1, 40).toFloat()
            syncShaperStyleUi()
        }

        cardsRow.addView(fillColorCard)
        cardsRow.addView(strokeColorCard)
        syncShaperStyleUi()

        var shaperShowMore = false
        val primaryShapes = listOf(
            Triple(RecognizedShaperKind.LINE, R.drawable.ic_shaper_line, "Line"),
            Triple(RecognizedShaperKind.SQUARE, R.drawable.ic_mask_square, "Square"),
            Triple(RecognizedShaperKind.CIRCLE, R.drawable.ic_mask_circle, "Circle"),
            Triple(RecognizedShaperKind.ROUNDED_SQUARE, R.drawable.ic_mask_square, "Rnd Square"),
            Triple(RecognizedShaperKind.RECTANGLE, R.drawable.ic_mask_rect, "Rectangle"),
            Triple(RecognizedShaperKind.ROUNDED_RECTANGLE, R.drawable.ic_mask_rect, "Rnd Rect")
        )
        val extraShapes = listOf(
            Triple(RecognizedShaperKind.ELLIPSE, R.drawable.ic_mask_oval, "Ellipse"),
            Triple(RecognizedShaperKind.TRIANGLE, R.drawable.ic_mask_triangle, "Triangle"),
            Triple(RecognizedShaperKind.RIGHT_TRIANGLE, R.drawable.ic_shaper_right_triangle, "Right Tri"),
            Triple(RecognizedShaperKind.DIAMOND, R.drawable.ic_mask_diamond, "Diamond"),
            Triple(RecognizedShaperKind.PENTAGON, R.drawable.ic_shaper_pentagon, "Pentagon"),
            Triple(RecognizedShaperKind.HEXAGON, R.drawable.ic_mask_hexagon, "Hexagon"),
            Triple(RecognizedShaperKind.OCTAGON, R.drawable.ic_shaper_octagon, "Octagon"),
            Triple(RecognizedShaperKind.STAR, R.drawable.ic_mask_star, "Star"),
            Triple(RecognizedShaperKind.HEART, R.drawable.ic_mask_heart, "Heart"),
            Triple(RecognizedShaperKind.LIGHTNING, R.drawable.ic_shaper_lightning, "Lightning"),
            Triple(RecognizedShaperKind.DROPLET, R.drawable.ic_shaper_droplet, "Droplet"),
            Triple(RecognizedShaperKind.HALF_ARC, R.drawable.ic_shaper_half_arc, "Half Arc"),
            Triple(RecognizedShaperKind.ARROW, R.drawable.ic_arrow_tool, "Arrow"),
            Triple(RecognizedShaperKind.DOUBLE_ARROW, R.drawable.ic_shaper_double_arrow, "Dbl Arrow"),
            Triple(RecognizedShaperKind.VERTICAL_ARROW, R.drawable.ic_shaper_v_arrow, "V-Arrow"),
            Triple(RecognizedShaperKind.SPEECH_BUBBLE, R.drawable.ic_shaper_bubble, "Bubble"),
            Triple(RecognizedShaperKind.ROUND_BUBBLE, R.drawable.ic_shaper_round_bubble, "Rnd Bubble"),
            Triple(RecognizedShaperKind.THOUGHT_BUBBLE, R.drawable.ic_shaper_thought, "Thought"),
            Triple(RecognizedShaperKind.RIBBON_BANNER, R.drawable.ic_shaper_banner, "Banner"),
            Triple(RecognizedShaperKind.SIGNPOST, R.drawable.ic_shaper_signpost, "Signpost"),
            Triple(RecognizedShaperKind.CURVED_SIGN, R.drawable.ic_shaper_curved_sign, "Curved Sign")
        )

        fun addTemplateCard(kind: RecognizedShaperKind, iconRes: Int, label: String) {
            val card = createProBoxyCard(
                iconRes = iconRes,
                label = label,
                active = false,
                widthDp = 76,
                heightDp = 68
            ) {
                val res = ShaperEngine.insertTemplateShape(
                    project = getProject(),
                    kind = kind,
                    defaultFillColor = canvasStage.shaperActiveFillColor,
                    context = context,
                    fillEnabledOverride = canvasStage.shaperActiveFillEnabled,
                    strokeEnabledOverride = canvasStage.shaperActiveStrokeEnabled,
                    strokeColorOverride = canvasStage.shaperActiveStrokeColor,
                    strokeWidthOverride = canvasStage.shaperActiveStrokeWidth
                )
                updateProjectLive(res.project)
                if (res.selectedLayerIds.isNotEmpty()) {
                    onSelectLayerIds(res.selectedLayerIds)
                    onRestoreSelection(res.selectedLayerIds.first())
                }
                // No Toast popup when adding shapes from Shaper templates
            }
            cardsRow.addView(card)
        }

        fun rebuildShaperCards() {
            cardsRow.removeAllViews()
            cardsRow.addView(fillColorCard)
            cardsRow.addView(strokeColorCard)
            for ((kind, iconRes, label) in primaryShapes) {
                addTemplateCard(kind, iconRes, label)
            }
            if (shaperShowMore) {
                for ((kind, iconRes, label) in extraShapes) {
                    addTemplateCard(kind, iconRes, label)
                }
            }
            val toggleCard = createProBoxyCard(
                iconRes = if (shaperShowMore) R.drawable.ic_chevron_left else R.drawable.ic_chevron_right,
                label = if (shaperShowMore) "Show Less" else "Show More",
                active = shaperShowMore,
                widthDp = 82,
                heightDp = 68
            ) {
                shaperShowMore = !shaperShowMore
                rebuildShaperCards()
                if (!shaperShowMore) {
                    hs.post { hs.smoothScrollTo(0, 0) }
                }
            }
            cardsRow.addView(toggleCard)
        }

        rebuildShaperCards()
        hs.addView(cardsRow)
        left.addView(hs)
        left.addView(shaperFillOptionsRow)
        left.addView(shaperStrokeOptionsCol)
    }
    return true
}
