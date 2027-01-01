package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.LayerContainerKind
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.abs

/**
 * Adobe Illustrator-grade Offset Path tool (Object -> Path -> Offset Path).
 * - Supports single Shape, Text, Bezier, Arrow, SVG, Shape Builder results, Groups & Multi-Select.
 * - Controlled range: -50 px (shrink/inset) to +50 px (expand/outset) with true solid filled vector output.
 * - Positive offset renders cleanly behind the subject; negative offset renders cleanly on top so shrinking
 *   is always visually immediate and never inverted or distorted.
 * - Always derives paths from the clean baseSnapshot so dragging across 0 never compounds or explodes.
 */
internal fun ToolPanelHost.buildOffsetPathToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val baseSnapshot: ProjectState = snapshotBeforeEdit ?: getProject()
    val rawSelectedIds = getSelectedLayerIds()
    val primarySel = sel ?: getSelectedLayer()

    // Gather all target vector layers (multi-select, group siblings, or single selection)
    val initialGroupIds = baseSnapshot.layers
        .filter { (it.id in rawSelectedIds || it.id == primarySel?.id) && it.groupId != null }
        .mapNotNull { it.groupId }
        .toSet()

    val initialTargets = baseSnapshot.layers.filter { layer ->
        !layer.hidden &&
            VectorBooleanEngine.isBooleanSupported(layer) &&
            (layer.id in rawSelectedIds ||
                layer.id == primarySel?.id ||
                (layer.groupId != null && layer.groupId in initialGroupIds))
    }

    if (initialTargets.isEmpty()) {
        buildPopupShell(body = body, centerVertically = true, onReset = null) { left ->
            left.addView(TextView(context).apply {
                text = "Select a Text, Shape, Bezier, Arrow, Group, or SVG layer to use Offset Path."
                textSize = 13f
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(isDark()))
                setPadding(dp(12), dp(16), dp(12), dp(16))
            })
        }
        return true
    }

    val targetIds = initialTargets.mapTo(LinkedHashSet()) { it.id }
    val primaryTarget = primarySel?.takeIf { it.id in targetIds } ?: initialTargets.first()
    val sessionTs = System.currentTimeMillis()
    val sharedGroupId = primaryTarget.groupId
        ?: initialTargets.firstNotNullOfOrNull { it.groupId }
        ?: "grp_offset_${sessionTs}_${MediaImportHelper.nextSequenceId()}"
    val sharedLinkId = primaryTarget.linkGroupId
        ?: initialTargets.firstNotNullOfOrNull { it.linkGroupId }
        ?: "lnk_offset_${sessionTs}_${MediaImportHelper.nextSequenceId()}"
    val needsNewGroup = baseSnapshot.layerGroups.none { it.id == sharedGroupId }
    val createdIds = mutableSetOf<String>()

    var offsetEnabled = true
    var offsetPx = 10 // Clean, controlled default within -50..+50
    var joinStyle = 0 // 0=Round (default), 1=Bevel, 2=Miter
    var miterLimit = 4
    var offsetColor = Color.BLACK

    // Build combined clean world vector path ONCE from baseSnapshot targets (zero compounding/drift!)
    fun buildCleanBasePath(): Path? {
        val sources = baseSnapshot.layers.filter { it.id in targetIds && !it.hidden }
        if (sources.isEmpty()) return null
        val combined = Path()
        combined.fillType = Path.FillType.WINDING
        for (item in sources) {
            val raw = VectorBooleanEngine.extractWorldVectorPath(context, item)
            if (raw.isEmpty) continue
            raw.fillType = Path.FillType.WINDING
            val cleaned = VectorBooleanEngine.sanitizePath(raw, flatStepPx = 0.4f)
                .takeIf { !it.isEmpty && VectorBooleanEngine.hasNonEmptyArea(it) }
                ?: raw
            cleaned.fillType = Path.FillType.WINDING
            if (combined.isEmpty) {
                combined.set(cleaned)
            } else {
                val merged = Path()
                if (merged.op(combined, cleaned, Path.Op.UNION) && !merged.isEmpty) {
                    merged.fillType = Path.FillType.WINDING
                    combined.set(merged)
                } else {
                    combined.addPath(cleaned)
                }
            }
        }
        if (combined.isEmpty || !VectorBooleanEngine.hasNonEmptyArea(combined)) return null
        combined.fillType = Path.FillType.WINDING
        return combined
    }

    val cachedBasePath = buildCleanBasePath()
    val cachedBaseBounds = RectF()
    cachedBasePath?.computeBounds(cachedBaseBounds, true)

    fun buildTrueOffsetShapeLayer(
        off: Int,
        join: Int,
        miter: Int,
        col: Int,
        groupId: String,
        linkId: String
    ): ShapeLayer? {
        if (off == 0) return null
        val basePath = cachedBasePath?.let { Path(it).apply { fillType = Path.FillType.WINDING } } ?: return null
        val clampedOff = off.coerceIn(-50, 50)
        val absOff = abs(clampedOff).toFloat()

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = absOff * 2f
            strokeJoin = when (join) {
                0 -> Paint.Join.ROUND
                1 -> Paint.Join.BEVEL
                else -> Paint.Join.MITER
            }
            strokeCap = when (join) {
                0 -> Paint.Cap.ROUND
                1 -> Paint.Cap.BUTT
                else -> Paint.Cap.SQUARE
            }
            strokeMiter = miter.toFloat().coerceIn(1f, 100f)
        }

        val bandPath = Path()
        strokePaint.getFillPath(basePath, bandPath)
        bandPath.fillType = Path.FillType.WINDING

        val resultPath = Path()
        val opSucceeded = if (clampedOff > 0) {
            resultPath.op(basePath, bandPath, Path.Op.UNION)
        } else {
            // Inset: subtract the inner/outer stroke band from basePath to shrink strictly inward
            resultPath.op(basePath, bandPath, Path.Op.DIFFERENCE)
        }
        if (!opSucceeded || resultPath.isEmpty) return null
        resultPath.fillType = Path.FillType.WINDING

        val bounds = RectF()
        resultPath.computeBounds(bounds, true)
        if (bounds.width() < 2f || bounds.height() < 2f) return null
        // Guard against inverted SVG winding causing a negative offset to ever expand bigger than base
        if (clampedOff < 0) {
            if (bounds.width() > cachedBaseBounds.width() + 1.5f ||
                bounds.height() > cachedBaseBounds.height() + 1.5f
            ) {
                return null
            }
        }
        if (!VectorBooleanEngine.hasNonEmptyArea(resultPath)) return null

        val cvp = VectorBooleanEngine.serializePathToNormalizedCvp(
            worldPath = resultPath,
            bounds = bounds,
            flatStepPx = 0.35f
        ) ?: return null

        val newId = "offset_path_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val labelName = if (initialTargets.size > 1) "Group Offset" else "${primaryTarget.name} Offset"
        return ShapeLayer(
            id = newId,
            name = labelName,
            x = bounds.centerX(),
            y = bounds.centerY(),
            width = bounds.width(),
            height = bounds.height(),
            rotation = 0f,
            rotX = 0f,
            rotY = 0f,
            opacity = primaryTarget.opacity,
            locked = false,
            hidden = primaryTarget.hidden,
            groupId = groupId,
            linkGroupId = linkId,
            blendMode = primaryTarget.blendMode,
            shapeLabel = BoundedShapeLabel.CUSTOM_PATH,
            cornerRadius = 0,
            cornerRadii = null,
            fillType = FillType.COLOR,
            colorEnabled = true,
            color = col,
            fillOpacity = 100,
            stroke = StrokeConfig(enabled = false),
            maskEnabled = false,
            perspectiveEnabled = false,
            customVectorPath = cvp
        )
    }

    fun applyPreview() {
        val liveProj = getProject()
        val baseLayers = baseSnapshot.layers.filterNot { it.id in createdIds }
        createdIds.clear()

        if (!offsetEnabled || offsetPx == 0) {
            updateProjectLive(liveProj.copy(layers = baseLayers, layerGroups = baseSnapshot.layerGroups))
            return
        }

        val firstIdx = baseLayers.indexOfFirst { it.id in targetIds }
        val lastIdx = baseLayers.indexOfLast { it.id in targetIds }
        if (firstIdx < 0 || lastIdx < 0) return

        val offsetLayer = buildTrueOffsetShapeLayer(
            off = offsetPx,
            join = joinStyle,
            miter = miterLimit,
            col = offsetColor,
            groupId = sharedGroupId,
            linkId = sharedLinkId
        )
        if (offsetLayer == null) {
            updateProjectLive(liveProj.copy(layers = baseLayers, layerGroups = baseSnapshot.layerGroups))
            return
        }
        createdIds.add(offsetLayer.id)

        // Bind target layers to the shared group & linkGroupId so everything moves together immediately
        val linkedBase = baseLayers.map { l ->
            if (l.id in targetIds && (l.groupId != sharedGroupId || l.linkGroupId != sharedLinkId)) {
                l.copyBase(groupId = sharedGroupId, linkGroupId = sharedLinkId)
            } else {
                l
            }
        }
        val updatedGroups = if (needsNewGroup && liveProj.layerGroups.none { it.id == sharedGroupId }) {
            liveProj.layerGroups + LayerGroup(
                id = sharedGroupId,
                name = if (initialTargets.size > 1) "Offset Group" else "${primaryTarget.name} Group",
                parentGroupId = null,
                expanded = true,
                hidden = false,
                locked = false,
                kind = LayerContainerKind.GROUP
            )
        } else {
            liveProj.layerGroups
        }

        // Positive (+): render offset BEHIND target layers.
        // Negative (-): render inset offset ON TOP of target layers so shrinking is always clearly visible.
        val merged = ArrayList<CanvasLayer>(linkedBase.size + 1)
        if (offsetPx > 0) {
            merged.addAll(linkedBase.subList(0, firstIdx))
            merged.add(offsetLayer)
            merged.addAll(linkedBase.subList(firstIdx, linkedBase.size))
        } else {
            val insertPos = (lastIdx + 1).coerceAtMost(linkedBase.size)
            merged.addAll(linkedBase.subList(0, insertPos))
            merged.add(offsetLayer)
            if (insertPos < linkedBase.size) {
                merged.addAll(linkedBase.subList(insertPos, linkedBase.size))
            }
        }
        updateProjectLive(liveProj.copy(layers = merged, layerGroups = updatedGroups))
    }

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            offsetEnabled = false
            offsetPx = 0
            joinStyle = 0
            miterLimit = 4
            applyPreview()
            refreshActiveTool()
        }
    ) { left ->
        val d = isDark()
        val contentBox = addEnabledSection(left, initialEnabled = offsetEnabled) { checked ->
            offsetEnabled = checked
            applyPreview()
        }

        // Strictly capped -50 px to +50 px range for clean, controlled geometry without blowing off canvas
        addTzPhotoEditSlider(contentBox, "offset", -50, 50, offsetPx, { "${if (it > 0) "+" else ""}${it}px" }) { v ->
            offsetPx = v.coerceIn(-50, 50)
            applyPreview()
        }

        contentBox.addView(TextView(context).apply {
            text = "Joins"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textSecondary(d))
            includeFontPadding = false
            setPadding(dp(2), dp(8), dp(2), dp(6))
        })

        val joinRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }
        val joinLabels = listOf("Round" to 0, "Bevel" to 1, "Miter" to 2)
        val joinBtns = ArrayList<TextView>(3)
        fun syncJoins() {
            for (i in joinLabels.indices) {
                val act = joinLabels[i].second == joinStyle
                joinBtns[i].background = ThemeManager.pillDrawable(context, d, active = act, radiusDp = 10)
                joinBtns[i].setTextColor(ThemeManager.pillTextColor(d, act))
            }
        }
        for ((idx, pair) in joinLabels.withIndex()) {
            val (label, modeVal) = pair
            val btn = TextView(context).apply {
                text = label
                textSize = 12f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                includeFontPadding = false
                gravity = Gravity.CENTER
                minimumHeight = dp(38)
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    if (idx < joinLabels.lastIndex) marginEnd = dp(6)
                }
                setOnClickListener {
                    joinStyle = modeVal
                    syncJoins()
                    applyPreview()
                }
            }
            joinBtns.add(btn)
            joinRow.addView(btn)
        }
        syncJoins()
        contentBox.addView(joinRow)

        addTzPhotoEditSlider(contentBox, "miter limit", 1, 20, miterLimit, { "$it" }) { v ->
            miterLimit = v
            if (joinStyle != 2) {
                joinStyle = 2
                syncJoins()
            }
            applyPreview()
        }

        addUnifiedColorSection(
            parent = contentBox,
            sectionKey = "offset_path_fill",
            showEnableToggle = false,
            title = "Fill Color",
            supportsGradient = false,
            currentColor = { offsetColor },
            onPickColor = { chosen ->
                offsetColor = chosen
                applyPreview()
            }
        )
    }

    // Show immediately when the tool opens
    applyPreview()
    return true
}
