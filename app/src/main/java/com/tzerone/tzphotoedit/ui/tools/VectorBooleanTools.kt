package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.fitToScreen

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

internal fun resolveVectorTargets(
    proj: ProjectState,
    sel: CanvasLayer?,
    selectedIds: Set<String>
): List<CanvasLayer> {
    if (selectedIds.size >= 2) {
        val selectedGroupIds = proj.layers
            .filter { it.id in selectedIds }
            .mapNotNull { it.groupId }
            .toSet()
        val multi = proj.layers.filter {
            !it.hidden && VectorBooleanEngine.isBooleanSupported(it) &&
                (it.id in selectedIds || (it.groupId != null && it.groupId in selectedGroupIds))
        }
        if (multi.isNotEmpty()) return multi
    }
    if (sel != null && sel.groupId != null) {
        val groupMembers = proj.layers.filter {
            it.groupId == sel.groupId && !it.hidden && !it.locked && VectorBooleanEngine.isBooleanSupported(it)
        }
        if (groupMembers.size >= 2) return groupMembers
    }
    if (sel != null && VectorBooleanEngine.isBooleanSupported(sel)) {
        return VectorBooleanEngine.findOverlappingGroupForLayer(proj, sel)
    }
    return emptyList()
}

internal fun ToolPanelHost.populateVectorBooleanAndArtboardTool(
    toolId: String,
    body: LinearLayout,
    sel: CanvasLayer?,
    proj: ProjectState
): Boolean {
    when (toolId) {
        "shape_boolean" -> {
            buildPopupShell(
                body = body,
                centerVertically = true,
                showActionCol = true,
                onReset = null
            ) { left ->
                val d = isDark()
                val targets = resolveVectorTargets(getProject(), getSelectedLayer(), getSelectedLayerIds())

                val tvStatus = TextView(context).apply {
                    text = if (targets.size >= 2) {
                        "${targets.size} layers ready (Pathfinder)"
                    } else {
                        "Overlap or multi-select 2+ layers"
                    }
                    textSize = 13f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), dp(0), dp(2), dp(8))
                }
                left.addView(tvStatus)

                fun runOp(op: PathfinderOp) {
                    val curProj = getProject()
                    val curTargets = resolveVectorTargets(curProj, getSelectedLayer(), getSelectedLayerIds())
                    if (curTargets.size < 2) {
                        Toast.makeText(
                            context,
                            "Select or overlap at least 2 layers",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    val ids = curTargets.mapTo(LinkedHashSet()) { it.id }
                    val res = PathfinderEngine.execute(context, curProj, ids, op)
                    val newIds = res?.second
                    if (res == null || newIds == null || newIds.isEmpty()) {
                        Toast.makeText(
                            context,
                            "No overlapping area to create ${op.label}",
                            Toast.LENGTH_SHORT
                        ).show()
                        return
                    }
                    pushHistory(curProj)
                    updateProjectLive(res.first)
                    onSelectLayerIds(newIds)
                    onRestoreSelection(newIds.first())
                    refreshActiveTool()
                }

                fun addBoolCard(targetRow: LinearLayout, iconRes: Int, label: String, onClick: () -> Unit) {
                    val card = createProBoxyCard(
                        iconRes = iconRes,
                        label = label,
                        active = false,
                        widthDp = 68,
                        heightDp = 64,
                        onClick = onClick
                    ).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(68), dp(64)).apply {
                            setMargins(dp(4), dp(2), dp(4), dp(2))
                        }
                    }
                    targetRow.addView(card)
                }

                val scroll = HorizontalScrollView(context).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                bindScrollMemory("pathfinder_cards", scroll)

                // Single symmetrical horizontally-scrollable row (Trim, Crop, Merge & Minus Back removed)
                val opsRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                }
                addBoolCard(opsRow, R.drawable.ic_boolean_unite, "Unite") { runOp(PathfinderOp.UNITE) }
                addBoolCard(opsRow, R.drawable.ic_boolean_subtract, "Subtract") { runOp(PathfinderOp.MINUS_FRONT) }
                addBoolCard(opsRow, R.drawable.ic_boolean_intersect, "Intersect") { runOp(PathfinderOp.INTERSECT) }
                addBoolCard(opsRow, R.drawable.ic_boolean_exclude, "Exclude") { runOp(PathfinderOp.EXCLUDE) }
                addBoolCard(opsRow, R.drawable.ic_boolean_divide, "Divide") { runOp(PathfinderOp.DIVIDE) }
                addBoolCard(opsRow, R.drawable.ic_boolean_outline, "Outline") { runOp(PathfinderOp.OUTLINE) }

                scroll.addView(opsRow)
                left.addView(scroll)
            }
            return true
        }


        "shape_shaper" -> return buildShapeShaperToolUi(body)

        "shape_blend" -> {
            val baseProject = snapshotBeforeEdit ?: getProject()
            val selectedIds = getSelectedLayerIds()
            val blendTargets = baseProject.layers.filter {
                it.id in selectedIds && com.tzerone.tzphotoedit.engine.BlendToolEngine.isBlendSupported(it)
            }
            if (blendTargets.size < 2) {
                Toast.makeText(context, "Select 2 or more shapes/layers to use Blend Tool", Toast.LENGTH_SHORT).show()
                cancelCurrentTool()
                return true
            }
            var blendSteps = 16
            var blendDistancePx = 24
            var blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS
            var blendOrientation = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PAGE
            var blendReverseSpine = false

            fun applyBlendPreview() {
                val res = com.tzerone.tzphotoedit.engine.BlendToolEngine.generateBlend(
                    project = baseProject,
                    selectedIds = selectedIds,
                    steps = blendSteps,
                    mode = blendMode,
                    distancePx = blendDistancePx.toFloat(),
                    orientation = blendOrientation,
                    reverseSpine = blendReverseSpine
                )
                if (res != null) {
                    updateProjectLive(res.first)
                }
            }

            buildPopupShell(
                body = body,
                centerVertically = true,
                showActionCol = true,
                onReset = {
                    blendSteps = 16
                    blendDistancePx = 24
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS
                    blendOrientation = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PAGE
                    blendReverseSpine = false
                    updateProjectLive(baseProject)
                    applyBlendPreview()
                    refreshActiveTool()
                }
            ) { left ->
                val d = isDark()
                val tvHint = TextView(context).apply {
                    text = "Specified Steps: $blendSteps (${blendTargets.size} objects)"
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(ThemeManager.textSecondary(d))
                    setPadding(dp(2), 0, dp(2), dp(6))
                }
                left.addView(tvHint)

                val modeRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }
                lateinit var smoothBtn: LinearLayout
                lateinit var stepsBtn: LinearLayout
                lateinit var distBtn: LinearLayout
                lateinit var alignBtn: TextView
                lateinit var revBtn: TextView
                val presetValues = listOf(8, 12, 16, 20, 32)
                val presetChips = ArrayList<TextView>(presetValues.size)
                var stepsSliderRef: com.tzerone.tzphotoedit.ui.tools.SliderControl? = null
                var distSliderRef: com.tzerone.tzphotoedit.ui.tools.SliderControl? = null

                fun syncBlendModeUi() {
                    val bActFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
                    val bActStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
                    val bOffFill = if (d) Color.parseColor("#262628") else ThemeManager.cardBg(false)
                    val bOffStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
                    val bFg = if (d) Color.WHITE else ThemeManager.textPrimary(false)

                    styleProBoxyCard(smoothBtn, active = blendMode == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SMOOTH_COLOR)
                    styleProBoxyCard(stepsBtn, active = blendMode == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS)
                    styleProBoxyCard(distBtn, active = blendMode == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_DISTANCE)
                    tvHint.text = when (blendMode) {
                        com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SMOOTH_COLOR ->
                            "Smooth Color blend (${blendTargets.size} objects)"
                        com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS ->
                            "Specified Steps: $blendSteps (${blendTargets.size} objects)"
                        com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_DISTANCE ->
                            "Specified Distance: ${blendDistancePx}px (${blendTargets.size} objects)"
                    }
                    for (i in presetValues.indices) {
                        val isAct = blendMode == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS && blendSteps == presetValues[i]
                        presetChips[i].background = GradientDrawable().apply {
                            setColor(if (isAct) bActFill else bOffFill)
                            cornerRadius = dp(7).toFloat()
                            setStroke(dp(1), if (isAct) bActStroke else bOffStroke)
                        }
                        presetChips[i].setTextColor(bFg)
                    }
                    val isAlignPath = blendOrientation == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PATH
                    alignBtn.text = blendOrientation.label
                    alignBtn.background = GradientDrawable().apply {
                        setColor(if (isAlignPath) bActFill else bOffFill)
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), if (isAlignPath) bActStroke else bOffStroke)
                    }
                    alignBtn.setTextColor(bFg)
                    revBtn.text = if (blendReverseSpine) "Reverse Spine: ON" else "Reverse Spine"
                    revBtn.background = GradientDrawable().apply {
                        setColor(if (blendReverseSpine) bActFill else bOffFill)
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), if (blendReverseSpine) bActStroke else bOffStroke)
                    }
                    revBtn.setTextColor(bFg)
                }

                smoothBtn = createProBoxyCard(
                    iconRes = R.drawable.ic_blend_mode,
                    label = "Smooth Color",
                    active = false,
                    widthDp = 88,
                    heightDp = 60
                ) {
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SMOOTH_COLOR
                    applyBlendPreview()
                    syncBlendModeUi()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        leftMargin = 0
                        rightMargin = dp(3)
                        topMargin = dp(2)
                        bottomMargin = dp(2)
                    }
                }
                stepsBtn = createProBoxyCard(
                    iconRes = R.drawable.ic_sliders,
                    label = "Steps",
                    active = true,
                    widthDp = 88,
                    heightDp = 60
                ) {
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS
                    applyBlendPreview()
                    syncBlendModeUi()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        leftMargin = dp(3)
                        rightMargin = dp(3)
                        topMargin = dp(2)
                        bottomMargin = dp(2)
                    }
                }
                distBtn = createProBoxyCard(
                    iconRes = R.drawable.ic_position,
                    label = "Distance",
                    active = false,
                    widthDp = 88,
                    heightDp = 60
                ) {
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_DISTANCE
                    applyBlendPreview()
                    syncBlendModeUi()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(60), 1f).apply {
                        leftMargin = dp(3)
                        rightMargin = 0
                        topMargin = dp(2)
                        bottomMargin = dp(2)
                    }
                }
                modeRow.addView(smoothBtn)
                modeRow.addView(stepsBtn)
                modeRow.addView(distBtn)
                left.addView(modeRow)

                // Quick Adobe Illustrator step preset chips (8, 12, 16, 20, 32)
                val presetRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }
                for ((pIdx, preset) in presetValues.withIndex()) {
                    val chip = TextView(context).apply {
                        text = "$preset"
                        textSize = 11.5f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                            leftMargin = if (pIdx == 0) 0 else dp(2)
                            rightMargin = if (pIdx == presetValues.lastIndex) 0 else dp(2)
                        }
                        setOnClickListener {
                            blendSteps = preset
                            blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS
                            stepsSliderRef?.setValue(preset)
                            applyBlendPreview()
                            syncBlendModeUi()
                        }
                    }
                    presetChips.add(chip)
                    presetRow.addView(chip)
                }
                left.addView(presetRow)

                stepsSliderRef = addTzPhotoEditSlider(
                    parent = left,
                    label = "Steps",
                    min = 1,
                    max = 200,
                    current = blendSteps,
                    formatValue = { "$it steps" }
                ) { v ->
                    blendSteps = v.coerceIn(1, 200)
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_STEPS
                    applyBlendPreview()
                    syncBlendModeUi()
                }

                distSliderRef = addTzPhotoEditSlider(
                    parent = left,
                    label = "Distance",
                    min = 4,
                    max = 300,
                    current = blendDistancePx,
                    formatValue = { "${it}px" }
                ) { v ->
                    blendDistancePx = v.coerceIn(4, 300)
                    blendMode = com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendSpacingMode.SPECIFIED_DISTANCE
                    applyBlendPreview()
                    syncBlendModeUi()
                }

                // Orientation + Reverse Spine row
                val optRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(6) }
                }
                alignBtn = TextView(context).apply {
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginEnd = dp(4) }
                    setOnClickListener {
                        blendOrientation = if (blendOrientation == com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PAGE) {
                            com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PATH
                        } else {
                            com.tzerone.tzphotoedit.engine.BlendToolEngine.BlendOrientation.ALIGN_TO_PAGE
                        }
                        applyBlendPreview()
                        syncBlendModeUi()
                    }
                }
                revBtn = TextView(context).apply {
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply { marginStart = dp(4) }
                    setOnClickListener {
                        blendReverseSpine = !blendReverseSpine
                        applyBlendPreview()
                        syncBlendModeUi()
                    }
                }
                optRow.addView(alignBtn)
                optRow.addView(revBtn)
                left.addView(optRow)

                syncBlendModeUi()
                applyBlendPreview()
            }
            return true
        }

        "shape_builder" -> return buildShapeBuilderToolUi(body, sel, proj)

        "bg_select_artboard" -> {
            canvasStage.toolMode = CanvasStageView.StageToolMode.SELECT_ARTBOARD
            buildPopupShell(body, centerVertically = true, showActionCol = true) { left ->
                val d = isDark()
                val curProj = getProject()
                val artboards = curProj.effectiveArtboards()
                var activeAb = curProj.activeArtboard()
                val unlocked = canvasStage.artboardTransformUnlocked

                fun makeProportionalFrameIcon(w: Int, h: Int, strokeColor: Int): View {
                    val safeW = max(1, w).toFloat()
                    val safeH = max(1, h).toFloat()
                    val maxPx = dp(20).toFloat()
                    val scale = maxPx / max(safeW, safeH)
                    val boxW = max(dp(9), (safeW * scale).roundToInt())
                    val boxH = max(dp(9), (safeH * scale).roundToInt())
                    val container = LinearLayout(context).apply {
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
                            bottomMargin = dp(4)
                        }
                    }
                    container.addView(View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(boxW, boxH)
                        background = GradientDrawable().apply {
                            setColor(0x00000000)
                            cornerRadius = dp(3).toFloat()
                            setStroke(dp(2), strokeColor)
                        }
                    })
                    return container
                }

                // Header status line (centered, updated in-place to eliminate flicker)
                val statusTv = TextView(context).apply {
                    text = "${activeAb.name}  •  ${activeAb.width} × ${activeAb.height}px  •  ${if (unlocked) "Unlocked" else "Locked"}"
                    textSize = 11.5f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    setTextColor(ThemeManager.textSecondary(d))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    setPadding(dp(4), 0, dp(4), dp(8))
                }
                left.addView(statusTv)

                fun refreshStatusLine() {
                    val abNow = getProject().activeArtboard()
                    activeAb = abNow
                    val isUnl = canvasStage.artboardTransformUnlocked
                    statusTv.text = "${abNow.name}  •  ${abNow.width} × ${abNow.height}px  •  ${if (isUnl) "Unlocked" else "Locked"}"
                }

                // Row 1: Artboard selector cards -> Locked/Unlocked -> Duplicate -> Add (-> Delete if > 1)
                val abScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
                bindScrollMemory("artboard_selector", abScroll)
                val abRow = object : LinearLayout(context) {
                    override fun dispatchSetPressed(pressed: Boolean) {}
                }.apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isSoundEffectsEnabled = false
                    setPadding(0, dp(4), 0, dp(4))
                }

                val abCardMap = LinkedHashMap<String, LinearLayout>()
                val abSizeMap = LinkedHashMap<String, Pair<Int, Int>>()

                fun updateAbCardsActiveState() {
                    val activeId = getProject().activeArtboard().id
                    for ((id, c) in abCardMap) {
                        val isSel = id == activeId
                        val fg = if (isSel) ThemeManager.pillTextColor(d, true) else ThemeManager.textPrimary(d)
                        styleProBoxyCard(c, active = isSel)
                        val sz = abSizeMap[id] ?: (1080 to 1080)
                        c.removeViewAt(0)
                        c.addView(makeProportionalFrameIcon(sz.first, sz.second, fg), 0)
                        (c.getChildAt(1) as? TextView)?.setTextColor(fg)
                    }
                }

                for (ab in artboards) {
                    val isSel = ab.id == activeAb.id
                    val fg = if (isSel) ThemeManager.pillTextColor(d, true) else ThemeManager.textPrimary(d)
                    val card = createProBoxyCard(
                        iconRes = R.drawable.ic_select_artboard,
                        label = ab.name,
                        active = isSel,
                        widthDp = 82,
                        heightDp = 68
                    ) {
                        if (getProject().activeArtboard().id == ab.id) return@createProBoxyCard
                        canvasStage.suppressNextAutoFit = true
                        updateProjectLive(getProject().selectingArtboard(ab.id))
                        refreshStatusLine()
                        updateAbCardsActiveState()
                    }
                    card.removeViewAt(0)
                    card.addView(makeProportionalFrameIcon(ab.width, ab.height, fg), 0)
                    abCardMap[ab.id] = card
                    abSizeMap[ab.id] = ab.width to ab.height
                    abRow.addView(card)
                }

                // Order: Artboard(s) -> Add -> Duplicate -> (Delete if > 1) -> Locked/Unlocked (far right corner)
                abRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_plus_simple,
                        label = "Add",
                        active = false,
                        widthDp = 68,
                        heightDp = 68
                    ) {
                        onOpenAddArtboardDialog()
                    }
                )
                abRow.addView(
                    createProBoxyCard(
                        iconRes = R.drawable.ic_copy,
                        label = "Duplicate",
                        active = false,
                        widthDp = 76,
                        heightDp = 68
                    ) {
                        val cur = getProject()
                        val ab = cur.activeArtboard()
                        updateProjectLive(
                            cur.addingArtboard(
                                width = ab.width,
                                height = ab.height,
                                name = "${ab.name} Copy",
                                bg = ab.background
                            )
                        )
                        canvasStage.fitToScreen()
                        refreshActiveTool()
                    }
                )
                if (artboards.size > 1) {
                    val danger = ThemeManager.dangerColor(d)
                    val delCard = createProBoxyCard(
                        iconRes = R.drawable.ic_delete,
                        label = "Delete",
                        active = false,
                        widthDp = 70,
                        heightDp = 68
                    ) {
                        val cur = getProject()
                        val ab = cur.activeArtboard()
                        Dialogs.showConfirmDialog(
                            context = context,
                            title = "Delete Artboard",
                            message = "Are you sure you want to delete \"${ab.name}\" (${ab.width}×${ab.height}px)?",
                            confirmLabel = "Delete",
                            cancelLabel = "Cancel"
                        ) {
                            val latest = getProject()
                            if (latest.effectiveArtboards().size <= 1) return@showConfirmDialog
                            updateProjectLive(latest.deletingArtboard(ab.id))
                            canvasStage.fitToScreen()
                            refreshActiveTool()
                        }
                    }
                    (delCard.getChildAt(0) as? ImageView)?.setColorFilter(danger)
                    (delCard.getChildAt(1) as? TextView)?.setTextColor(danger)
                    delCard.background = GradientDrawable().apply {
                        setColor(ThemeManager.cardElevatedBg(d))
                        cornerRadius = dp(12).toFloat()
                        setStroke(dp(1), danger)
                    }
                    abRow.addView(delCard)
                }

                lateinit var lockCard: LinearLayout
                lockCard = createProBoxyCard(
                    iconRes = if (unlocked) R.drawable.ic_unlock else R.drawable.ic_lock,
                    label = if (unlocked) "Unlocked" else "Locked",
                    active = unlocked,
                    widthDp = 76,
                    heightDp = 68
                ) {
                    val nextUnl = !canvasStage.artboardTransformUnlocked
                    canvasStage.artboardTransformUnlocked = nextUnl
                    val fg = if (nextUnl) ThemeManager.pillTextColor(d, true) else ThemeManager.textPrimary(d)
                    styleProBoxyCard(lockCard, active = nextUnl)
                    (lockCard.getChildAt(0) as? ImageView)?.apply {
                        setImageResource(if (nextUnl) R.drawable.ic_unlock else R.drawable.ic_lock)
                        setColorFilter(fg)
                    }
                    (lockCard.getChildAt(1) as? TextView)?.apply {
                        text = if (nextUnl) "Unlocked" else "Locked"
                        setTextColor(fg)
                    }
                    refreshStatusLine()
                }
                abRow.addView(lockCard)

                val useSymmetricalFit = abRow.childCount <= 5
                if (useSymmetricalFit) {
                    abRow.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    )
                    for (ci in 0 until abRow.childCount) {
                        val child = abRow.getChildAt(ci)
                        child.layoutParams = LinearLayout.LayoutParams(0, dp(64), 1f).apply {
                            setMargins(dp(3), dp(2), dp(3), dp(2))
                        }
                    }
                    left.addView(abRow)
                } else {
                    abScroll.addView(abRow)
                    left.addView(abScroll)
                }
            }
            return true
        }
    }
    return false
}
