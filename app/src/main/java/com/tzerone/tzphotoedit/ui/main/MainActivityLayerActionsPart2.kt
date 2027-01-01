package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.computeSelectionViewBoundsRect

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.LayerCopyHelper
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import java.io.FileOutputStream
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

internal fun MainActivity.executeArtboardCropImpl() {
    val cropGen = ++artboardCropGen
    val projSnap = project
    val ab = projSnap.activeArtboard()
    val abL = ab.x
    val abT = ab.y
    val abR = ab.x + ab.width.toFloat().coerceAtLeast(1f)
    val abB = ab.y + ab.height.toFloat().coerceAtLeast(1f)
    val allArtboards = projSnap.effectiveArtboards()
    val otherArtboards = allArtboards.filter { it.id != ab.id }
    val appCtx = applicationContext
    val mediaDir = java.io.File(filesDir, "media")

    fun layerWorldAabb(layer: CanvasLayer): FloatArray {
        val hw = layer.width.coerceAtLeast(1f) * 0.5f
        val hh = layer.height.coerceAtLeast(1f) * 0.5f
        val rad = Math.toRadians(layer.rotation.toDouble())
        val cosR = kotlin.math.cos(rad).toFloat()
        val sinR = kotlin.math.sin(rad).toFloat()
        val ex = kotlin.math.abs(hw * cosR) + kotlin.math.abs(hh * sinR)
        val ey = kotlin.math.abs(hw * sinR) + kotlin.math.abs(hh * cosR)
        return floatArrayOf(layer.x - ex, layer.y - ey, layer.x + ex, layer.y + ey)
    }

    fun overlapsRect(aabb: FloatArray, l: Float, t: Float, r: Float, b: Float): Boolean {
        return aabb[2] > l + 0.5f && aabb[0] < r - 0.5f && aabb[3] > t + 0.5f && aabb[1] < b - 0.5f
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            if (cropGen != artboardCropGen) return@execute
            var removedCount = 0
            var croppedCount = 0
            val removedIds = HashSet<String>()
            val invalidatedLayers = ArrayList<Pair<String, String>>()

            val nextLayers = ArrayList<CanvasLayer>(projSnap.layers.size)
            for (layer in projSnap.layers) {
                if (cropGen != artboardCropGen) return@execute
                val aabb = layerWorldAabb(layer)
                val hitsActive = overlapsRect(aabb, abL, abT, abR, abB)
                if (!hitsActive) {
                    val hitsOther = otherArtboards.any { o ->
                        overlapsRect(aabb, o.x, o.y, o.x + o.width, o.y + o.height)
                    }
                    if (hitsOther) {
                        nextLayers.add(layer)
                    } else {
                        removedIds.add(layer.id)
                        removedCount++
                    }
                    continue
                }

                val completelyInside =
                    aabb[0] >= abL - 0.5f && aabb[1] >= abT - 0.5f &&
                        aabb[2] <= abR + 0.5f && aabb[3] <= abB + 0.5f
                if (completelyInside) {
                    nextLayers.add(layer)
                    continue
                }

                val safeW = layer.width.coerceAtLeast(1f)
                val safeH = layer.height.coerceAtLeast(1f)
                val normRot = ((layer.rotation % 360f) + 360f) % 360f
                val isAxisAligned = normRot < 0.1f || normRot > 359.9f

                val croppedLayer: CanvasLayer = when (layer) {
                    is TextLayer, is ShapeLayer, is ImageLayer -> {
                        if (isAxisAligned) {
                            val lL = layer.x - safeW * 0.5f
                            val lT = layer.y - safeH * 0.5f
                            val lR = layer.x + safeW * 0.5f
                            val lB = layer.y + safeH * 0.5f
                            val ixL = kotlin.math.max(lL, abL)
                            val ixT = kotlin.math.max(lT, abT)
                            val ixR = kotlin.math.min(lR, abR)
                            val ixB = kotlin.math.min(lB, abB)
                            val ixW = (ixR - ixL).coerceAtLeast(1f)
                            val ixH = (ixB - ixT).coerceAtLeast(1f)
                            val newMask = com.tzerone.tzphotoedit.model.ShapeMaskConfig(
                                enabled = true,
                                shape = com.tzerone.tzphotoedit.model.MaskOverlayShape.RECTANGLE,
                                centerX = (((ixL + ixR) * 0.5f) - lL) / safeW,
                                centerY = (((ixT + ixB) * 0.5f) - lT) / safeH,
                                widthRatio = (ixW / safeW).coerceIn(0.01f, 2f),
                                heightRatio = (ixH / safeH).coerceIn(0.01f, 2f),
                                cornerRadius = 0,
                                invert = false
                            )
                            croppedCount++
                            when (layer) {
                                is TextLayer -> layer.copy(shapeMask = newMask)
                                is ShapeLayer -> layer.copy(shapeMask = newMask)
                                is ImageLayer -> {
                                    // Physically crop axis-aligned image bitmap off UI thread so its bounding box & handles match exact cropped area
                                    val croppedFilePath = runCatching {
                                        val srcBmp = TzPhotoEditRenderer.loadBitmap(appCtx, layer.uriString)
                                            ?.takeIf { !it.isRecycled }
                                            ?: return@runCatching null
                                        val u0 = ((ixL - lL) / safeW).coerceIn(0f, 1f)
                                        val v0 = ((ixT - lT) / safeH).coerceIn(0f, 1f)
                                        val u1 = ((ixR - lL) / safeW).coerceIn(u0, 1f)
                                        val v1 = ((ixB - lT) / safeH).coerceIn(v0, 1f)
                                        val effU0 = if (layer.flipH) 1f - u1 else u0
                                        val effU1 = if (layer.flipH) 1f - u0 else u1
                                        val effV0 = if (layer.flipV) 1f - v1 else v0
                                        val effV1 = if (layer.flipV) 1f - v0 else v1
                                        val pxL = (effU0 * srcBmp.width).roundToInt().coerceIn(0, (srcBmp.width - 1).coerceAtLeast(0))
                                        val pxT = (effV0 * srcBmp.height).roundToInt().coerceIn(0, (srcBmp.height - 1).coerceAtLeast(0))
                                        val pxR = (effU1 * srcBmp.width).roundToInt().coerceIn(pxL + 1, srcBmp.width.coerceAtLeast(1))
                                        val pxB = (effV1 * srcBmp.height).roundToInt().coerceIn(pxT + 1, srcBmp.height.coerceAtLeast(1))
                                        val subBmp = android.graphics.Bitmap.createBitmap(srcBmp, pxL, pxT, pxR - pxL, pxB - pxT)
                                        mediaDir.mkdirs()
                                        val outFile = java.io.File(
                                            mediaDir,
                                            "artcrop_${System.currentTimeMillis()}_${com.tzerone.tzphotoedit.model.MediaImportHelper.nextSequenceId()}.png"
                                        )
                                        java.io.FileOutputStream(outFile).use { fos ->
                                            subBmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fos)
                                        }
                                        if (subBmp !== srcBmp && !subBmp.isRecycled) subBmp.recycle()
                                        outFile.absolutePath
                                    }.getOrNull()
                                    if (croppedFilePath != null) {
                                        invalidatedLayers.add(layer.id to layer.uriString)
                                        layer.copy(
                                            uriString = croppedFilePath,
                                            x = (ixL + ixR) * 0.5f,
                                            y = (ixT + ixB) * 0.5f,
                                            width = ixW,
                                            height = ixH,
                                            shapeMask = com.tzerone.tzphotoedit.model.ShapeMaskConfig()
                                        )
                                    } else {
                                        layer.copy(shapeMask = newMask)
                                    }
                                }
                                else -> layer
                            }
                        } else {
                            // Transform the 4 artboard corners into rotated layer normalized local space
                            val rad = Math.toRadians(-layer.rotation.toDouble())
                            val cosR = kotlin.math.cos(rad).toFloat()
                            val sinR = kotlin.math.sin(rad).toFloat()
                            val abCorners = arrayOf(
                                abL to abT,
                                abR to abT,
                                abR to abB,
                                abL to abB
                            )
                            val localPts = abCorners.map { (wx, wy) ->
                                val dx = wx - layer.x
                                val dy = wy - layer.y
                                val lx = dx * cosR - dy * sinR
                                val ly = dx * sinR + dy * cosR
                                com.tzerone.tzphotoedit.model.DrawPoint(
                                    x = lx / safeW + 0.5f,
                                    y = ly / safeH + 0.5f
                                )
                            }
                            croppedCount++
                            when (layer) {
                                is TextLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                is ShapeLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                is ImageLayer -> layer.copy(maskEnabled = true, maskInvert = false, maskPoints = localPts)
                                else -> layer
                            }
                        }
                    }
                    else -> layer
                }
                nextLayers.add(croppedLayer)
            }

            mainHandler.post {
                if (isDestroyed || isFinishing || cropGen != artboardCropGen) return@post
                if (removedCount == 0 && croppedCount == 0) {
                    Toast.makeText(this@executeArtboardCropImpl, "Everything is already inside the artboard", Toast.LENGTH_SHORT).show()
                    return@post
                }

                for ((lid, oldUri) in invalidatedLayers) {
                    TzPhotoEditRenderer.invalidateLayer(lid, oldUri)
                }
                dismissLayerQuickContextPopup()
                mutateProject(pushToHistory = true) { p ->
                    if (p === projSnap) {
                        p.copy(layers = nextLayers)
                    } else {
                        val byId = nextLayers.associateBy { it.id }
                        p.copy(layers = p.layers.mapNotNull { cur ->
                            if (cur.id in removedIds) null else byId[cur.id] ?: cur
                        })
                    }
                }
                if (removedIds.isNotEmpty()) {
                    selectedLayerIds = selectedLayerIds - removedIds
                    if (selectedLayerId in removedIds) {
                        selectedLayerId = selectedLayerIds.firstOrNull()
                    }
                    binding.canvasStage.selectedLayerId = selectedLayerId
                    binding.canvasStage.selectedLayerIds = LinkedHashSet(selectedLayerIds)
                    if (isLayersDrawerInitialized) {
                        layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
                    }
                    syncUi()
                }
                val summary = buildString {
                    if (croppedCount > 0) append("Cropped $croppedCount element(s)")
                    if (croppedCount > 0 && removedCount > 0) append(" • ")
                    if (removedCount > 0) append("Removed $removedCount outside")
                }
                Toast.makeText(this@executeArtboardCropImpl, summary, Toast.LENGTH_SHORT).show()
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityLayerActions.kt", t)
}
    }
}

internal fun MainActivity.dismissLayerQuickContextPopupImpl() {
    val popup = activeLayerQuickPopup ?: return
    popup.dismiss()
    activeLayerQuickPopup = null
}

internal fun MainActivity.showLayerQuickContextPopupImpl() {
    if (isDestroyed || isFinishing || isFullscreen) return
    dismissLayerQuickContextPopup()
    if (binding.canvasStage.toolMode != CanvasStageView.StageToolMode.NORMAL) return
    if (optionExpandController.isOpen()) return
    if (binding.layersDrawer.visibility == View.VISIBLE) return

    val viewBounds = binding.canvasStage.computeSelectionViewBoundsRect() ?: return

    val isMulti = selectedLayerIds.size >= 2
    val singleSel = getSelectedLayer()
    if (!isMulti && singleSel == null) return

    val targetIds = if (isMulti) LinkedHashSet(selectedLayerIds) else setOfNotNull(singleSel?.id)
    val gMap = project.groupMap()
    val selectedLayers = project.layers.filter { it.id in targetIds }
    val commonContainerGroup = run {
        val gids = selectedLayers.map { it.groupId }.distinct()
        if (gids.size == 1) {
            gids.first()?.let { gid ->
                gMap[gid]?.takeIf {
                    it.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                }
            }
        } else null
    }

    val dark = ThemeManager.isDark(this)
    val borderlessRes = getBorderlessBgRes()

    fun makeVerticalDivider() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(20)).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }
        setBackgroundColor(ThemeManager.dividerColor(dark))
    }

    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = ThemeManager.floatingBarDrawable(this@showLayerQuickContextPopupImpl, dark, radiusDp = 12)
        elevation = dp(10).toFloat()
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    val btnCopy = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
        if (borderlessRes != 0) setBackgroundResource(borderlessRes)
        setImageResource(R.drawable.ic_copy)
        setColorFilter(ThemeManager.textPrimary(dark))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = "Copy"
    }

    val btnGroupOrUngroup: ImageButton? = when {
        commonContainerGroup != null -> ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_ungroup)
            setColorFilter(ThemeManager.accentBlue(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Ungroup"
        }
        isMulti -> ImageButton(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
            if (borderlessRes != 0) setBackgroundResource(borderlessRes)
            setImageResource(R.drawable.ic_group)
            setColorFilter(ThemeManager.accentBlue(dark))
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(8), dp(8), dp(8), dp(8))
            contentDescription = "Group"
        }
        else -> null
    }

    val btnDelete = ImageButton(this).apply {
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
        if (borderlessRes != 0) setBackgroundResource(borderlessRes)
        setImageResource(R.drawable.ic_delete)
        setColorFilter(ThemeManager.dangerColor(dark))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8), dp(8), dp(8), dp(8))
        contentDescription = "Delete"
    }

    card.addView(btnCopy)
    if (btnGroupOrUngroup != null) {
        card.addView(makeVerticalDivider())
        card.addView(btnGroupOrUngroup)
    }
    card.addView(makeVerticalDivider())
    card.addView(btnDelete)

    card.measure(
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
    )
    val popW = card.measuredWidth.coerceAtLeast(dp(96))
    val popH = card.measuredHeight.coerceAtLeast(dp(44))

    val popup = PopupWindow(card, popW, popH, false).apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        isOutsideTouchable = false
        elevation = dp(10).toFloat()
        setOnDismissListener {
            if (activeLayerQuickPopup === this) activeLayerQuickPopup = null
        }
    }
    activeLayerQuickPopup = popup

    btnCopy.setOnClickListener {
        popup.dismiss()
        if (selectedLayerIds.size >= 2) {
            duplicateMultiSelectedLayers()
        } else {
            duplicateSelectedLayer()
        }
    }
    btnGroupOrUngroup?.setOnClickListener {
        popup.dismiss()
        if (commonContainerGroup != null) {
            val memberIds = project.collectLayerIdsInGroup(commonContainerGroup.id)
            mutateProject(pushToHistory = true) { p ->
                MultiSelectAndArtboardMath.ungroupFolder(p, commonContainerGroup.id)
            }
            val survivingIds = memberIds.filterTo(LinkedHashSet()) { id -> project.layers.any { it.id == id } }
            if (survivingIds.size >= 2) {
                setMultiSelection(survivingIds, updateDrawer = true)
            } else {
                selectedLayerIds = emptySet()
                if (isLayersDrawerInitialized) {
                    layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                }
                selectLayer(survivingIds.firstOrNull())
            }
            Toast.makeText(this, "Ungrouped \"${commonContainerGroup.name}\"", Toast.LENGTH_SHORT).show()
        } else if (targetIds.size >= 2) {
            val groupCount = project.layerGroups.count {
                it.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
            }
            val groupName = "Group ${groupCount + 1}"
            val groupId = "grp_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
            val commonParentFolder = selectedLayers
                .map { it.groupId }
                .distinct()
                .singleOrNull()
                ?.takeIf { gid ->
                    gMap[gid]?.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.FOLDER
                }
            val mirrorOn = binding.canvasStage.mirrorEnabled
            mutateProject(pushToHistory = true) { p ->
                val effectiveIds = if (mirrorOn) {
                    com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.expandWithMirrorPartners(p, targetIds)
                } else {
                    targetIds
                }
                MultiSelectAndArtboardMath.groupLayers(
                    project = p,
                    layerIds = effectiveIds,
                    groupId = groupId,
                    groupName = groupName,
                    parentGroupId = commonParentFolder,
                    kind = com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                )
            }
            val groupedIds = project.collectLayerIdsInGroup(groupId)
            if (groupedIds.size >= 2) {
                setMultiSelection(groupedIds, updateDrawer = true)
            }
            Toast.makeText(this, "Grouped \"$groupName\"", Toast.LENGTH_SHORT).show()
        }
    }
    btnDelete.setOnClickListener {
        popup.dismiss()
        if (selectedLayerIds.size >= 2) {
            deleteMultiSelectedLayers()
        } else {
            deleteSelectedLayer()
        }
    }

    val stageLoc = IntArray(2)
    binding.canvasStage.getLocationInWindow(stageLoc)
    val rootW = (binding.root.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels).toFloat()
    val rootH = (binding.root.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels).toFloat()
    val margin = dp(10).toFloat()
    val minTop = (stageLoc[1] + dp(8)).toFloat()
    val elemBounds = MultiSelectAndArtboardMath.BoundsRect(
        left = stageLoc[0] + viewBounds.left,
        top = stageLoc[1] + viewBounds.top - (minTop - margin),
        right = stageLoc[0] + viewBounds.right,
        bottom = stageLoc[1] + viewBounds.bottom - (minTop - margin)
    )
    val rawOffset = MultiSelectAndArtboardMath.computeAboveElementPopupPosition(
        elementBounds = elemBounds,
        popupWidth = popW.toFloat(),
        popupHeight = popH.toFloat(),
        viewportWidth = rootW,
        viewportHeight = (rootH - (minTop - margin)).coerceAtLeast(popH.toFloat() + margin * 2f),
        gapPx = dp(8).toFloat(),
        edgeMarginPx = margin
    )
    val popX = rawOffset.x.roundToInt()
    val popY = (rawOffset.y + (minTop - margin)).roundToInt()
    if (isDestroyed || isFinishing || !binding.canvasStage.isAttachedToWindow) return
    popup.showAtLocation(binding.canvasStage, Gravity.NO_GRAVITY, popX, popY)
}

