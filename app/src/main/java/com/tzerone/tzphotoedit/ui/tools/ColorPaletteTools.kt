package com.tzerone.tzphotoedit.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.ColorPaletteAnalyzer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GradientStop
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.palette.ColorPaletteCardFactory
import java.io.File
import java.util.Locale
import kotlin.math.min
import kotlin.math.roundToInt

internal fun ToolPanelHost.populateColorPaletteTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    if (toolId != "color_palette") return false

    val targetLayer = getTargetLayers().firstOrNull() ?: sel
    if (savedPaletteSource == PaletteSource.ELEMENT && targetLayer == null) {
        savedPaletteSource = PaletteSource.CANVAS
    }
    if (savedPaletteSource == PaletteSource.EXTERNAL && savedExternalImagePath.isNullOrBlank()) {
        savedPaletteSource = if (targetLayer != null) PaletteSource.ELEMENT else PaletteSource.CANVAS
    }
    if (targetLayer == null) {
        savedPaletteApplyTarget = PaletteApplyTarget.CANVAS_BG
    }

    var currentApplyTarget = if (targetLayer == null) PaletteApplyTarget.CANVAS_BG else savedPaletteApplyTarget

    fun applySolidColorToTarget(color: Int) = applyPaletteSolidColor(currentApplyTarget, color)
    fun applyGradientToTarget(g: GradientFill) = applyPaletteGradient(currentApplyTarget, g)

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            snapshotBeforeEdit?.let { prev ->
                updateProjectLive(prev)
            }
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        var currentTab = savedPaletteTab
        var currentSource = savedPaletteSource
        var currentResult: ColorPaletteAnalyzer.PaletteAnalysisResult? = null
        var activeColorSelected: Int? = when (val cur = getTargetLayers().firstOrNull() ?: sel) {
            is TextLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.COLOR) cur.color else null
            is ShapeLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.COLOR) cur.color else null
            is ArrowLayer -> if (cur.fillType == FillType.COLOR) cur.color else null
            is BezierLayer -> if (cur.fillEnabled && cur.fillType == FillType.COLOR) cur.color else null
            is ImageLayer -> if (cur.colorOverlayEnabled && cur.colorOverlayFillType == FillType.COLOR) cur.colorOverlay else null
            else -> {
                val bg = getProject().activeArtboard().background
                if (bg.type == BackgroundType.COLOR) bg.color else null
            }
        }
        var activeGradSelected: GradientFill? = when (val cur = getTargetLayers().firstOrNull() ?: sel) {
            is TextLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.GRADIENT) cur.gradient else null
            is ShapeLayer -> if (cur.colorEnabled && cur.effectiveFillType() == FillType.GRADIENT) cur.gradient else null
            is ArrowLayer -> if (cur.fillType == FillType.GRADIENT) cur.gradient else null
            is BezierLayer -> if (cur.fillEnabled && cur.fillType == FillType.GRADIENT) cur.gradient else null
            is ImageLayer -> if (cur.colorOverlayEnabled && cur.colorOverlayFillType == FillType.GRADIENT) cur.colorOverlayGradient else null
            else -> {
                val bg = getProject().activeArtboard().background
                if (bg.type == BackgroundType.GRADIENT) bg.gradient else null
            }
        }
        var harmonySeedOverride: Int? = null
        var loadGeneration = 0

        // Match buildPopupShell's exact dp(12) horizontal padding (same as 3D Shadow's Shape & Depth card)
        left.setPadding(dp(12), dp(4), dp(12), dp(10))

        // Uncluttered single-row pinned header: ONLY the 3 main mode tabs (Colors | Gradients | Harmony)
        val headerBar = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // Zero horizontal padding when pinned inside `left` (which already applies dp(12) left/right)
            setPadding(0, dp(2), 0, dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tabBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val btnTabColors = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Colors", R.drawable.ic_color_palette, currentTab == PaletteTab.COLORS
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        }
        val btnTabGrads = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Gradients", R.drawable.ic_color_fill, currentTab == PaletteTab.GRADIENTS
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        }
        val btnTabHarmonies = ColorPaletteCardFactory.createModeTabCard(
            context, d, "Harmony", R.drawable.ic_palette_harmony, currentTab == PaletteTab.HARMONIES
        ) {}.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
        }
        tabBox.addView(btnTabColors)
        tabBox.addView(btnTabGrads)
        tabBox.addView(btnTabHarmonies)
        headerBar.addView(tabBox)

        // Exact 3D Shadow "Shape & Depth" symmetrical boxy section card geometry & spacing
        fun makeSectionCard(title: String, badge: String? = null, bottomMarginDp: Int = 6): LinearLayout {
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
                    setMargins(0, dp(4), 0, dp(bottomMarginDp))
                }
            }
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(2), 0, dp(6))
            }
            titleRow.addView(TextView(context).apply {
                text = title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ThemeManager.textPrimary(d))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            })
            if (!badge.isNullOrBlank()) {
                titleRow.addView(TextView(context).apply {
                    text = badge
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    setTextColor(ThemeManager.textSecondary(d))
                    background = GradientDrawable().apply {
                        setColor(ThemeManager.cardBg(d))
                        cornerRadius = dp(6).toFloat()
                        setStroke(dp(1), ThemeManager.borderColor(d))
                    }
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                })
            }
            card.addView(titleRow)
            return card
        }

        // Source & Target organized neatly inside a single symmetrical boxy card in the scroll body
        val controlsCard = makeSectionCard("Source & Target", bottomMarginDp = 6)
        val srcRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(2)
            }
        }
        controlsCard.addView(srcRow)

        val targetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        controlsCard.addView(targetRow)

        fun makeHeaderActionPill(label: String, active: Boolean, iconRes: Int? = null, onClick: () -> Unit): LinearLayout {
            return ColorPaletteCardFactory.createBoxyActionTile(context, d, label, active, iconRes, onClick)
        }

        fun makeMiniActionChip(
            label: String,
            active: Boolean = false,
            textColorOverride: Int? = null,
            bgColorOverride: Int? = null,
            onClick: () -> Unit
        ): TextView {
            return ColorPaletteCardFactory.createBoxyChip(
                context, d, label, active, textColorOverride, bgColorOverride, onClick
            )
        }

        val contentHost = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun styleTabs() {
            fun styleTab(card: LinearLayout, selected: Boolean, leftInsetDp: Int, rightInsetDp: Int) {
                val fg = if (selected) ColorPaletteCardFactory.boxyActiveFg(d) else ThemeManager.textSecondary(d)
                val gd = GradientDrawable().apply {
                    setColor(if (selected) ColorPaletteCardFactory.boxyActiveFill(d) else ColorPaletteCardFactory.boxyInactiveFill(d))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), if (selected) ColorPaletteCardFactory.boxyActiveStroke(d) else ColorPaletteCardFactory.boxyInactiveStroke(d))
                }
                card.background = android.graphics.drawable.InsetDrawable(
                    gd, dp(leftInsetDp), dp(5), dp(rightInsetDp), dp(5)
                )
                (card.getChildAt(0) as? ImageView)?.setColorFilter(fg)
                (card.getChildAt(1) as? TextView)?.setTextColor(fg)
            }
            // Equal visual widths (W/3 - 4dp each), equal 6dp gaps, outer edges 0dp flush with section cards below
            styleTab(btnTabColors, currentTab == PaletteTab.COLORS, leftInsetDp = 0, rightInsetDp = 4)
            styleTab(btnTabGrads, currentTab == PaletteTab.GRADIENTS, leftInsetDp = 2, rightInsetDp = 2)
            styleTab(btnTabHarmonies, currentTab == PaletteTab.HARMONIES, leftInsetDp = 4, rightInsetDp = 0)
        }

        fun rebuildTargetRow(onRefresh: () -> Unit) {
            targetRow.removeAllViews()
            val availableTargets = if (targetLayer != null) {
                PaletteApplyTarget.values().toList()
            } else {
                listOf(PaletteApplyTarget.CANVAS_BG)
            }
            for (t in availableTargets) {
                val chip = makeMiniActionChip(t.label, active = currentApplyTarget == t) {
                    currentApplyTarget = t
                    savedPaletteApplyTarget = t
                    rebuildTargetRow(onRefresh)
                    onRefresh()
                }.apply {
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                    layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                        marginStart = 0
                        marginEnd = 0
                    }
                }
                targetRow.addView(chip)
            }
        }

        fun addCategoryHeader(title: String, badge: String? = null) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(2), dp(8), dp(2), dp(4))
            }
            row.addView(TextView(context).apply {
                text = title
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ThemeManager.textSecondary(d))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(8)
                }
            })
            if (!badge.isNullOrBlank()) {
                row.addView(TextView(context).apply {
                    text = badge
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    isSingleLine = true
                    setTextColor(ThemeManager.textSecondary(d))
                    background = GradientDrawable().apply {
                        setColor(ThemeManager.panelSecondaryBg(d))
                        cornerRadius = dp(6).toFloat()
                    }
                    setPadding(dp(6), dp(2), dp(6), dp(2))
                })
            }
            contentHost.addView(row)
        }


        fun createGradientSwatchCard(g: GradientFill, isSel: Boolean, onTap: () -> Unit): LinearLayout {
            return LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumWidth = dp(48)
                minimumHeight = dp(48)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                layoutParams = LinearLayout.LayoutParams(
                    dp(52),
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(2), 0, dp(2), 0) }
                val dot = object : View(context) {
                    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
                    override fun onDraw(canvas: Canvas) {
                        val cx = width / 2f
                        val cy = height / 2f
                        val sw = dp(if (isSel) 2 else 1).toFloat()
                        val r = (min(width, height) / 2f - sw).coerceAtLeast(1f)
                        val s = r * 2f
                        paint.shader = ShapePathBuilder.createShader(g, cx - r, cy - r, s, s)
                        canvas.drawCircle(cx, cy, r, paint)
                        paint.shader = null
                        strokePaint.strokeWidth = sw
                        strokePaint.color = if (isSel) Color.WHITE else ThemeManager.borderColor(d)
                        canvas.drawCircle(cx, cy, r, strokePaint)
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                }
                addView(dot)
                addView(TextView(context).apply {
                    text = formatGradAngleBadge(g)
                    textSize = 9.5f
                    isSingleLine = true
                    setTextColor(if (isSel) accentBlue() else ThemeManager.textSecondary(d))
                    gravity = Gravity.CENTER
                    setPadding(0, dp(2), 0, 0)
                })
                setOnClickListener { onTap() }
            }
        }

        fun resolveBackdropComparisonColor(): Int {
            val curLayer = getTargetLayers().firstOrNull() ?: sel
            if (currentApplyTarget == PaletteApplyTarget.STROKE || currentApplyTarget == PaletteApplyTarget.SHADOW) {
                when (curLayer) {
                    is TextLayer -> if (curLayer.colorEnabled) return curLayer.color
                    is ShapeLayer -> if (curLayer.colorEnabled) return curLayer.color
                    is ArrowLayer -> return curLayer.color
                    is BezierLayer -> if (curLayer.fillEnabled) return curLayer.color
                    else -> {}
                }
            }
            val bg = getProject().activeArtboard().background
            return when (bg.type) {
                BackgroundType.GRADIENT -> bg.gradient.stops.firstOrNull()?.color ?: bg.color
                BackgroundType.COLOR -> bg.color
                else -> Color.WHITE
            }
        }

        fun addSolidPaletteGroup(
            label: String,
            colors: List<Int>,
            scrollKey: String,
            badgeText: String? = null,
            onPick: ((Int) -> Unit)? = null,
            onRefresh: () -> Unit
        ) {
            if (colors.isEmpty()) return
            val sectionCard = makeSectionCard(label, badgeText ?: "${colors.size}")
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            bindScrollMemory(scrollKey, hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (c in colors) {
                val isSel = activeColorSelected == c
                val dot = ColorPaletteCardFactory.createLargeSwatchView(context, d, c, isSel) {
                    if (onPick != null) {
                        onPick(c)
                    } else {
                        activeColorSelected = c
                        activeGradSelected = null
                        harmonySeedOverride = c
                        applySolidColorToTarget(c)
                    }
                    onRefresh()
                }
                row.addView(dot)
            }
            hs.addView(row)
            sectionCard.addView(hs)
            contentHost.addView(sectionCard)
        }

        fun addGradientPaletteGroup(
            label: String,
            badge: String?,
            gradients: List<GradientFill>,
            scrollKey: String,
            onRefresh: () -> Unit
        ) {
            if (gradients.isEmpty()) return
            val sectionCard = makeSectionCard(label, badge)
            val hs = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            bindScrollMemory(scrollKey, hs)
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (g in gradients) {
                val isSel = activeGradSelected == g
                row.addView(createGradientSwatchCard(g, isSel) {
                    activeGradSelected = g
                    activeColorSelected = null
                    applyGradientToTarget(g)
                    onRefresh()
                })
            }
            hs.addView(row)
            sectionCard.addView(hs)
            contentHost.addView(sectionCard)
        }

        fun addInspectorStrip(
            res: ColorPaletteAnalyzer.PaletteAnalysisResult,
            onRefresh: () -> Unit
        ) {
            // Symmetrical full-width inspector box: preview | hex + Copy | contrast | (gradient remix) | Save Swatch
            val inspectScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                isFillViewport = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    setMargins(0, dp(4), 0, dp(6))
                }
            }
            bindScrollMemory("color_palette_inspector", inspectScroll)
            val inspectRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(8), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(d))
                    cornerRadius = dp(14).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            }

            val inspectedColor = activeColorSelected
                ?: activeGradSelected?.stops?.firstOrNull()?.color
                ?: res.primaryColors.firstOrNull()
                ?: Color.parseColor("#3B82F6")
            val hexCode = ColorPaletteAnalyzer.toHex(inspectedColor)
            val backdropColor = resolveBackdropComparisonColor()
            val ratio = ColorPaletteAnalyzer.contrastRatio(inspectedColor, backdropColor)
            val rating = ColorPaletteAnalyzer.wcagRating(ratio)
            val ratioStr = String.format(Locale.US, "%.1f:1 %s", ratio, rating)
            val ratingColor = when {
                ratio >= 4.5 -> Color.parseColor("#10B981")
                ratio >= 3.0 -> Color.parseColor("#F59E0B")
                else -> Color.parseColor("#EF4444")
            }

            // Color preview circle
            inspectRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(inspectedColor)
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            })

            // Hex + Copy action
            inspectRow.addView(
                makeMiniActionChip(
                    label = "$hexCode  Copy",
                    active = false,
                    textColorOverride = ThemeManager.textPrimary(d)
                ) {
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("Color HEX", hexCode))
                    Toast.makeText(context, "Copied $hexCode", Toast.LENGTH_SHORT).show()
                }
            )

            // Contrast badge
            inspectRow.addView(TextView(context).apply {
                text = "Contrast $ratioStr"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                setTextColor(ratingColor)
                setPadding(dp(4), 0, dp(8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            })

            // Gradient remix controls when on Gradients tab
            if (currentTab == PaletteTab.GRADIENTS) {
                val curGrad = activeGradSelected ?: res.primaryGradients.firstOrNull()
                if (curGrad != null) {
                    inspectRow.addView(makeMiniActionChip("Reverse") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, reverseStops = true)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                    inspectRow.addView(makeMiniActionChip("+45°") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, rotateAngleDelta = 45f)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                    val isRadial = curGrad.type == GradientDirection.RADIAL
                    inspectRow.addView(makeMiniActionChip(if (isRadial) "To Linear" else "To Radial") {
                        val nextGrad = ColorPaletteAnalyzer.remixGradient(curGrad, forceRadial = !isRadial)
                        activeGradSelected = nextGrad
                        activeColorSelected = null
                        applyGradientToTarget(nextGrad)
                        onRefresh()
                    })
                }
            }

            // Flexible spacer so trailing Save Swatch stays symmetrically right-aligned across full width
            inspectRow.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
            })

            // 1-tap Save current swatch/gradient
            inspectRow.addView(makeMiniActionChip("Save Swatch") {
                val g = if (currentTab == PaletteTab.GRADIENTS) activeGradSelected else null
                if (g != null) {
                    JsonPresetCodec.saveCustomGradient(context, g)
                    Toast.makeText(context, "Saved gradient preset", Toast.LENGTH_SHORT).show()
                } else {
                    JsonPresetCodec.saveCustomColor(context, inspectedColor)
                    Toast.makeText(context, "Saved $hexCode to presets", Toast.LENGTH_SHORT).show()
                }
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(48)
                ).apply { marginEnd = 0 }
            })

            inspectScroll.addView(inspectRow)
            contentHost.addView(inspectScroll)
        }

        fun renderResultUi() {
            styleTabs()
            rebuildTargetRow { renderResultUi() }
            contentHost.removeAllViews()
            val res = currentResult
            if (res == null) {
                val loadBox = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                }
                loadBox.addView(ProgressBar(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(8) }
                })
                loadBox.addView(TextView(context).apply {
                    text = "Analyzing colors & gradient alignment..."
                    textSize = 11.5f
                    setTextColor(ThemeManager.textSecondary(d))
                })
                contentHost.addView(loadBox)
                refreshPanelScroll(left)
                return
            }

            addInspectorStrip(res) { renderResultUi() }

            when (currentTab) {
                PaletteTab.COLORS -> {
                    addSolidPaletteGroup("Primary Colors", res.primaryColors, "cp_primary") { renderResultUi() }
                    addSolidPaletteGroup("Highlights", res.highlightColors, "cp_highlights") { renderResultUi() }
                    addSolidPaletteGroup("Shadows / Shaders", res.shadowColors, "cp_shadows") { renderResultUi() }
                    addSolidPaletteGroup("Secondary Tones", res.secondaryColors, "cp_secondary") { renderResultUi() }
                }
                PaletteTab.GRADIENTS -> {
                    val alignLabel = when (res.detectedDirection) {
                        GradientDirection.RADIAL -> "Auto: Radial"
                        else -> "Auto: ${res.detectedAngle.roundToInt()}° • Pos Captured"
                    }
                    addGradientPaletteGroup(
                        label = "Primary Gradients",
                        badge = alignLabel,
                        gradients = res.primaryGradients,
                        scrollKey = "cp_grad_primary"
                    ) { renderResultUi() }
                    addGradientPaletteGroup(
                        label = "Secondary Gradients",
                        badge = "${res.secondaryGradients.size} presets",
                        gradients = res.secondaryGradients,
                        scrollKey = "cp_grad_secondary"
                    ) { renderResultUi() }
                }
                PaletteTab.HARMONIES -> {
                    val seedCandidates = (listOfNotNull(activeColorSelected) + res.primaryColors + res.highlightColors).distinct().take(8)
                    val seedColor = harmonySeedOverride
                        ?: activeColorSelected
                        ?: activeGradSelected?.stops?.firstOrNull()?.color
                        ?: res.primaryColors.firstOrNull()
                        ?: Color.parseColor("#3B82F6")
                    val harmony = ColorPaletteAnalyzer.buildHarmonySet(seedColor)

                    if (seedCandidates.isNotEmpty()) {
                        addSolidPaletteGroup(
                            label = "Seed Color",
                            colors = seedCandidates,
                            scrollKey = "cp_harm_seeds",
                            badgeText = ColorPaletteAnalyzer.toHex(seedColor),
                            onPick = { pickedSeed ->
                                harmonySeedOverride = pickedSeed
                                activeColorSelected = pickedSeed
                                activeGradSelected = null
                                applySolidColorToTarget(pickedSeed)
                            }
                        ) { renderResultUi() }
                    }

                    // High-contrast suggested text color pair
                    val textPairRatio = ColorPaletteAnalyzer.contrastRatio(harmony.suggestedTextColor, harmony.baseColor)
                    val pairBadge = String.format(
                        Locale.US,
                        "%s • %.1f:1 %s",
                        ColorPaletteAnalyzer.toHex(harmony.suggestedTextColor),
                        textPairRatio,
                        ColorPaletteAnalyzer.wcagRating(textPairRatio)
                    )
                    val inkCard = makeSectionCard("Suggested Readable Ink", pairBadge)
                    val pairRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(0, 0, 0, 0)
                    }
                    pairRow.addView(
                        makeMiniActionChip(
                            label = "Apply Ink",
                            textColorOverride = harmony.suggestedTextColor,
                            bgColorOverride = harmony.baseColor
                        ) {
                            activeColorSelected = harmony.suggestedTextColor
                            activeGradSelected = null
                            applySolidColorToTarget(harmony.suggestedTextColor)
                            renderResultUi()
                        }
                    )
                    inkCard.addView(pairRow)
                    contentHost.addView(inkCard)

                    addSolidPaletteGroup("Tints & Shades", harmony.tintsAndShades, "cp_harm_tints") { renderResultUi() }
                    addSolidPaletteGroup("Complementary", harmony.complementary, "cp_harm_comp") { renderResultUi() }
                    addSolidPaletteGroup("Analogous", harmony.analogous, "cp_harm_ana") { renderResultUi() }
                    addSolidPaletteGroup("Triadic", harmony.triadic, "cp_harm_tri") { renderResultUi() }
                    addSolidPaletteGroup("Split-Complementary", harmony.splitComplementary, "cp_harm_split") { renderResultUi() }
                    addSolidPaletteGroup("Tetradic", harmony.tetradic, "cp_harm_tet") { renderResultUi() }

                    val harmGradients = buildList {
                        if (harmony.complementary.size >= 2) {
                            add(
                                GradientFill(
                                    type = GradientDirection.LINEAR_DIAG,
                                    angle = 135f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.baseColor),
                                        GradientStop(1f, harmony.complementary[1])
                                    )
                                )
                            )
                        }
                        if (harmony.analogous.size >= 3) {
                            add(
                                GradientFill(
                                    type = GradientDirection.LINEAR_H,
                                    angle = 90f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.analogous[0]),
                                        GradientStop(0.5f, harmony.baseColor),
                                        GradientStop(1f, harmony.analogous[2])
                                    )
                                )
                            )
                        }
                        if (harmony.triadic.size >= 3) {
                            add(
                                GradientFill(
                                    type = GradientDirection.RADIAL,
                                    angle = 0f,
                                    stops = listOf(
                                        GradientStop(0f, harmony.tintsAndShades.getOrElse(1) { harmony.baseColor }),
                                        GradientStop(0.55f, harmony.triadic[1]),
                                        GradientStop(1f, harmony.triadic[2])
                                    ),
                                    startX = 0.5f,
                                    startY = 0.5f,
                                    endX = 0.96f,
                                    endY = 0.96f
                                )
                            )
                        }
                    }.map { ColorPaletteAnalyzer.normalizeGradientAlignment(it) }
                    addGradientPaletteGroup(
                        label = "Harmony Gradients",
                        badge = "${harmGradients.size} generated",
                        gradients = harmGradients,
                        scrollKey = "cp_harm_grads"
                    ) { renderResultUi() }
                }
            }
            refreshPanelScroll(left)
        }

        fun triggerAnalysis(forceReload: Boolean = false) {
            val ab = getProject().activeArtboard()
            val activeLayer = getTargetLayers().firstOrNull() ?: sel
            val cacheKey = when (currentSource) {
                PaletteSource.ELEMENT -> when (activeLayer) {
                    is ImageLayer -> "img_${activeLayer.uriString}_${activeLayer.cropLeft}_${activeLayer.cropTop}_${activeLayer.cropRight}_${activeLayer.cropBottom}"
                    is ShapeLayer -> "shp_${activeLayer.id}_${activeLayer.effectiveFillType()}_${activeLayer.color}_${activeLayer.gradient.hashCode()}_${activeLayer.textureUri}"
                    is TextLayer -> "txt_${activeLayer.id}_${activeLayer.effectiveFillType()}_${activeLayer.color}_${activeLayer.gradient.hashCode()}_${activeLayer.textureUri}"
                    is ArrowLayer -> "arr_${activeLayer.id}_${activeLayer.fillType}_${activeLayer.color}_${activeLayer.gradient.hashCode()}"
                    is BezierLayer -> "bez_${activeLayer.id}_${activeLayer.fillType}_${activeLayer.color}_${activeLayer.gradient.hashCode()}"
                    else -> "canvas_${ab.id}_${getProject().layers.size}"
                }
                PaletteSource.CANVAS -> "canvas_${ab.id}_${getProject().layers.size}_${ab.background.type}_${ab.background.color}_${ab.background.gradient.hashCode()}_${ab.background.imageUri}"
                PaletteSource.EXTERNAL -> "ext_${savedExternalImagePath ?: ""}"
            }

            if (!forceReload) {
                paletteAnalysisCache[cacheKey]?.let { cached ->
                    currentResult = cached
                    renderResultUi()
                    return
                }
            }

            currentResult = null
            renderResultUi()
            val gen = ++loadGeneration
            val appCtx = context.applicationContext
            val snapshotProj = getProject()

            RenderCacheManager.ioExecutor.execute {
                try {
                    val computed = runCatching {
                        when (currentSource) {
                            PaletteSource.EXTERNAL -> {
                                val path = savedExternalImagePath
                                val bmp = if (!path.isNullOrBlank() && File(path).exists()) {
                                    decodeSampledBitmapForPalette(path, 220)
                                } else null
                                if (bmp != null) {
                                    try {
                                        bitmapToAnalysis(bmp)
                                    } finally {
                                        if (!bmp.isRecycled) bmp.recycle()
                                    }
                                } else {
                                    ColorPaletteAnalyzer.analyzeSolidColor(Color.parseColor("#3B82F6"))
                                }
                            }
                            PaletteSource.ELEMENT -> {
                                when {
                                    activeLayer is ImageLayer && activeLayer.uriString.isNotBlank() -> {
                                        val bmp = TzPhotoEditRenderer.loadHighResBitmap(appCtx, activeLayer.uriString, 220)
                                            ?: decodeSampledBitmapForPalette(activeLayer.uriString, 220)
                                        if (bmp != null) {
                                            try {
                                                bitmapToAnalysis(bmp)
                                            } finally {
                                                if (!bmp.isRecycled) bmp.recycle()
                                            }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.colorOverlay)
                                        }
                                    }
                                    activeLayer is ShapeLayer && !activeLayer.textureUri.isNullOrBlank() -> {
                                        val bmp = activeLayer.textureUri?.let { decodeSampledBitmapForPalette(it, 220) }
                                        if (bmp != null) {
                                            try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                        }
                                    }
                                    activeLayer is TextLayer && !activeLayer.textureUri.isNullOrBlank() -> {
                                        val bmp = activeLayer.textureUri?.let { decodeSampledBitmapForPalette(it, 220) }
                                        if (bmp != null) {
                                            try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                        } else {
                                            ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                        }
                                    }
                                    activeLayer is ShapeLayer && activeLayer.effectiveFillType() == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is TextLayer && activeLayer.effectiveFillType() == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is ArrowLayer && activeLayer.fillType == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is BezierLayer && activeLayer.fillEnabled && activeLayer.fillType == FillType.GRADIENT ->
                                        ColorPaletteAnalyzer.analyzeGradient(activeLayer.gradient)
                                    activeLayer is ShapeLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                    activeLayer is TextLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.effectiveFillColor())
                                    activeLayer is ArrowLayer -> ColorPaletteAnalyzer.analyzeSolidColor(activeLayer.color)
                                    activeLayer is BezierLayer -> ColorPaletteAnalyzer.analyzeSolidColor(
                                        if (activeLayer.fillEnabled) activeLayer.color else activeLayer.stroke.color
                                    )
                                    else -> {
                                        val aspect = ab.width.coerceAtLeast(1).toFloat() / ab.height.coerceAtLeast(1).toFloat()
                                        val sw = if (aspect >= 1f) 200 else (200f * aspect).roundToInt().coerceAtLeast(64)
                                        val sh = if (aspect < 1f) 200 else (200f / aspect).roundToInt().coerceAtLeast(64)
                                        val bmp = TzPhotoEditRenderer.exportArtboardToBitmap(appCtx, snapshotProj, ab, sw, sh, includeBackground = true)
                                        try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                                    }
                                }
                            }
                            PaletteSource.CANVAS -> {
                                val aspect = ab.width.coerceAtLeast(1).toFloat() / ab.height.coerceAtLeast(1).toFloat()
                                val sw = if (aspect >= 1f) 200 else (200f * aspect).roundToInt().coerceAtLeast(64)
                                val sh = if (aspect < 1f) 200 else (200f / aspect).roundToInt().coerceAtLeast(64)
                                val bmp = TzPhotoEditRenderer.exportArtboardToBitmap(appCtx, snapshotProj, ab, sw, sh, includeBackground = true)
                                try { bitmapToAnalysis(bmp) } finally { if (!bmp.isRecycled) bmp.recycle() }
                            }
                        }
                    }.getOrElse {
                        ColorPaletteAnalyzer.analyzeSolidColor(Color.parseColor("#3B82F6"))
                    }

                    RenderCacheManager.postMain {
                        if (!left.isAttachedToWindow || gen != loadGeneration) return@postMain
                        paletteAnalysisCache[cacheKey] = computed
                        currentResult = computed
                        renderResultUi()
                    }
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in ColorPaletteTools.kt", t)
}
            }
        }

        fun rebuildSourceRow() {
            srcRow.removeAllViews()
            if (targetLayer != null) {
                srcRow.addView(makeHeaderActionPill("Element", currentSource == PaletteSource.ELEMENT, R.drawable.ic_palette_element) {
                    currentSource = PaletteSource.ELEMENT
                    savedPaletteSource = currentSource
                    rebuildSourceRow()
                    triggerAnalysis()
                })
            }
            srcRow.addView(makeHeaderActionPill("Canvas", currentSource == PaletteSource.CANVAS, R.drawable.ic_palette_canvas) {
                currentSource = PaletteSource.CANVAS
                savedPaletteSource = currentSource
                rebuildSourceRow()
                triggerAnalysis()
            })
            srcRow.addView(makeHeaderActionPill("Pick Image", currentSource == PaletteSource.EXTERNAL, R.drawable.ic_import_image) {
                onPickPaletteAnalyzeImage { pickedPath ->
                    if (pickedPath.isNotBlank()) {
                        savedExternalImagePath = pickedPath
                        currentSource = PaletteSource.EXTERNAL
                        savedPaletteSource = PaletteSource.EXTERNAL
                        rebuildSourceRow()
                        triggerAnalysis(forceReload = true)
                    }
                }
            })
            srcRow.addView(makeHeaderActionPill("Save All", active = false, iconRes = R.drawable.ic_save) {
                val res = currentResult ?: return@makeHeaderActionPill
                val harmonyExtra = if (currentTab == PaletteTab.HARMONIES) {
                    val seedColor = harmonySeedOverride
                        ?: activeColorSelected
                        ?: res.primaryColors.firstOrNull()
                        ?: Color.parseColor("#3B82F6")
                    ColorPaletteAnalyzer.buildHarmonySet(seedColor).allHarmonyColors
                } else emptyList()
                val colorsToSave = (res.allSolidColors + harmonyExtra).distinct()
                JsonPresetCodec.saveCustomColors(context, colorsToSave)
                JsonPresetCodec.saveCustomGradients(context, res.allGradients)
                Toast.makeText(
                    context,
                    "Saved ${colorsToSave.size} colors & ${res.allGradients.size} gradients",
                    Toast.LENGTH_SHORT
                ).show()
            })
        }

        btnTabColors.setOnClickListener {
            if (currentTab != PaletteTab.COLORS) {
                currentTab = PaletteTab.COLORS
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }
        btnTabGrads.setOnClickListener {
            if (currentTab != PaletteTab.GRADIENTS) {
                currentTab = PaletteTab.GRADIENTS
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }
        btnTabHarmonies.setOnClickListener {
            if (currentTab != PaletteTab.HARMONIES) {
                currentTab = PaletteTab.HARMONIES
                savedPaletteTab = currentTab
                renderResultUi()
            }
        }

        // Pin headerBar (Main tabs, Source actions, Target tabs) directly above the ScrollView
        // inside buildPopupShell's leftPane so only the content below scrolls.
        val parentScroll = left.parent as? ScrollView
        val parentLeftPane = parentScroll?.parent as? LinearLayout
        if (parentLeftPane != null && parentLeftPane.orientation == LinearLayout.VERTICAL) {
            headerBar.setPadding(dp(12), dp(6), dp(12), dp(2))
            parentLeftPane.addView(headerBar, 0)
        } else {
            headerBar.setPadding(0, dp(2), 0, dp(2))
            pinHeaderRow(left, headerBar)
        }
        left.addView(contentHost)
        left.addView(controlsCard)

        rebuildSourceRow()
        rebuildTargetRow { renderResultUi() }
        triggerAnalysis()
    }
    return true
}
