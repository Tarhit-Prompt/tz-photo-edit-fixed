package com.tzerone.tzphotoedit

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

internal fun MainActivity.duplicateSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    val ab = project.activeArtboard()
    val z = binding.canvasStage.zoom.coerceAtLeast(0.25f)
    val step = (24f / z).coerceIn(8f, 40f)
    val targetX = sel.x + step
    val targetY = sel.y + step
    val newId = "copy_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
    if (sel is ShapeLayer && binding.canvasStage.mirrorEnabled) {
        val axisX = if (binding.canvasStage.mirrorAxisInitialized) {
            binding.canvasStage.mirrorAxisX
        } else {
            ab.x + ab.width * 0.5f
        }
        history.push(project)
        val (updatedProj, cloneId) = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.duplicateWithMirrorPair(
            project = project,
            source = sel,
            newId = newId,
            offsetX = targetX - sel.x,
            offsetY = targetY - sel.y,
            mirrorAxisX = axisX
        )
        project = updatedProj
        selectedLayerIds = emptySet()
        selectedLayerId = cloneId
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
        }
        syncUi()
        hasUnsavedAutoSaveChanges = true
        saveAutoSave(immediate = true)
        return
    }
    val clone = LayerCopyHelper.duplicateAsUnlocked(
        source = sel,
        newId = newId,
        offsetX = targetX - sel.x,
        offsetY = targetY - sel.y
    )
    addLayer(clone)
}

internal fun MainActivity.universalCopySelectedLayerImpl() {
    val sources = if (selectedLayerIds.size >= 2) {
        project.layers.filter { it.id in selectedLayerIds }
    } else {
        listOfNotNull(getSelectedLayer())
    }
    val supported = sources.filter {
        it is TextLayer || it is ImageLayer || it is ShapeLayer || it is BezierLayer || it is ArrowLayer
    }
    if (supported.isEmpty()) {
        Toast.makeText(this, "Select a Text, Image, or Shape layer to U Copy", Toast.LENGTH_SHORT).show()
        return
    }
    universalClipboardLayers.clear()
    for (layer in supported) {
        universalClipboardLayers.add(
            layer.copyBase(
                locked = false,
                linkGroupId = null
            )
        )
    }
    renderBottomOptionsStrip()
    val msg = if (supported.size == 1) {
        "Copied '${supported.first().name}' (U Copy)"
    } else {
        "Copied ${supported.size} layers (U Copy)"
    }
    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.universalPasteLayerImpl() {
    if (universalClipboardLayers.isEmpty()) {
        Toast.makeText(this, "Universal Clipboard is empty — use U Copy first", Toast.LENGTH_SHORT).show()
        return
    }
    val ab = project.activeArtboard()
    val abCx = ab.x + ab.width * 0.5f
    val abCy = ab.y + ab.height * 0.5f
    val stamp = System.currentTimeMillis()

    // Compute group center so multi-layer universal paste preserves relative layout on the target artboard
    var minX = Float.MAX_VALUE
    var maxX = -Float.MAX_VALUE
    var minY = Float.MAX_VALUE
    var maxY = -Float.MAX_VALUE
    for (src in universalClipboardLayers) {
        if (src.x < minX) minX = src.x
        if (src.x > maxX) maxX = src.x
        if (src.y < minY) minY = src.y
        if (src.y > maxY) maxY = src.y
    }
    val groupCx = (minX + maxX) * 0.5f
    val groupCy = (minY + maxY) * 0.5f
    val insideTarget = groupCx in ab.x..(ab.x + ab.width) && groupCy in ab.y..(ab.y + ab.height)
    val dx = if (insideTarget) 24f else (abCx - groupCx)
    val dy = if (insideTarget) 24f else (abCy - groupCy)

    val pasted = universalClipboardLayers.mapIndexed { idx, src ->
        val newId = "ucopy_${stamp}_${MediaImportHelper.nextSequenceId()}_$idx"
        val nx = (src.x + dx).coerceIn(ab.x + 12f, ab.x + ab.width - 12f)
        val ny = (src.y + dy).coerceIn(ab.y + 12f, ab.y + ab.height - 12f)
        src.copyBase(
            id = newId,
            x = nx,
            y = ny,
            locked = false,
            linkGroupId = null
        )
    }

    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers + pasted)
    }
    if (pasted.size == 1) {
        selectedLayerIds = emptySet()
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        selectLayer(pasted.first().id)
    } else {
        val ids = pasted.mapTo(LinkedHashSet()) { it.id }
        setMultiSelection(ids, updateDrawer = true)
    }
    Toast.makeText(
        this,
        if (pasted.size == 1) "Pasted '${pasted.first().name}' (U Paste)" else "Pasted ${pasted.size} layers (U Paste)",
        Toast.LENGTH_SHORT
    ).show()
}

internal fun MainActivity.bringSelectedToFrontImpl() {
    val selId = selectedLayerId ?: return
    mutateProject(pushToHistory = true) { p ->
        val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
        p.copy(layers = p.layers.filterNot { it.id == selId } + target)
    }
}

internal fun MainActivity.sendSelectedToBackImpl() {
    val selId = selectedLayerId ?: return
    mutateProject(pushToHistory = true) { p ->
        val target = p.layers.firstOrNull { it.id == selId } ?: return@mutateProject p
        p.copy(layers = listOf(target) + p.layers.filterNot { it.id == selId })
    }
}

internal fun MainActivity.moveSelectedLayerUpImpl() {
    val ids = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    if (MultiSelectAndArtboardMath.stepLayersUp(project.layers, ids) == null) return
    mutateProject(pushToHistory = true) { p ->
        val reordered = MultiSelectAndArtboardMath.stepLayersUp(p.layers, ids) ?: return@mutateProject p
        p.copy(layers = reordered)
    }
}

internal fun MainActivity.moveSelectedLayerDownImpl() {
    val ids = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    if (MultiSelectAndArtboardMath.stepLayersDown(project.layers, ids) == null) return
    mutateProject(pushToHistory = true) { p ->
        val reordered = MultiSelectAndArtboardMath.stepLayersDown(p.layers, ids) ?: return@mutateProject p
        p.copy(layers = reordered)
    }
}

internal fun MainActivity.fitSelectedLayerToArtboardImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val ab = project.activeArtboard()
    val abW = ab.width.toFloat().coerceAtLeast(1f)
    val abH = ab.height.toFloat().coerceAtLeast(1f)
    val abCx = ab.x + abW / 2f
    val abCy = ab.y + abH / 2f

    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds.toSet()
    } else {
        val selId = selectedLayerId ?: return
        setOf(selId)
    }
    val gMap = project.groupMap()
    val targets = project.layers.filter { it.id in targetIds && !project.isLayerEffectivelyLocked(it, gMap) }
    if (targets.isEmpty()) return

    fun scaleLayerUniform(layer: CanvasLayer, scale: Float, newX: Float, newY: Float): CanvasLayer {
        val safeW = (layer.width * scale).coerceAtLeast(1f)
        val safeH = (layer.height * scale).coerceAtLeast(1f)
        return if (layer is TextLayer) {
            val scaledFont = (layer.fontSize * scale).coerceIn(6f, 2400f)
            val updated = layer.copy(
                x = newX,
                y = newY,
                width = safeW,
                height = safeH,
                fontSize = scaledFont
            )
            if (kotlin.math.abs(layer.effectiveCurve()) <= 0.001f) {
                TzPhotoEditRenderer.remeasureTextLayer(updated, layer, this)
                    .copy(x = newX, y = newY)
            } else {
                updated
            }
        } else {
            layer.copyBase(x = newX, y = newY, width = safeW, height = safeH)
        }
    }

    if (targets.size == 1) {
        val target = targets.first()
        val tw = target.width.coerceAtLeast(1f)
        val th = target.height.coerceAtLeast(1f)
        val scale = min(abW / tw, abH / th)
        if (!scale.isFinite() || scale <= 0f) return
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l.id == target.id) scaleLayerUniform(l, scale, abCx, abCy) else l
            })
        }
    } else {
        val union = MultiSelectAndArtboardMath.computeLayersUnionBounds(targets) ?: return
        if (union.width <= 0.01f || union.height <= 0.01f) return
        val scale = min(abW / union.width, abH / union.height)
        if (!scale.isFinite() || scale <= 0f) return
        val uCx = union.centerX
        val uCy = union.centerY
        val unlockedIds = targets.mapTo(HashSet()) { it.id }
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l.id in unlockedIds) {
                    val nx = abCx + (l.x - uCx) * scale
                    val ny = abCy + (l.y - uCy) * scale
                    scaleLayerUniform(l, scale, nx, ny)
                } else l
            })
        }
    }
}

internal fun MainActivity.deleteSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
        Dialogs.showConfirmDialog(
            context = this,
            title = "Delete Layer",
            message = "Are you sure you want to delete \"${sel.name.ifBlank { "this layer" }}\"?"
        ) {
            performDeleteLayer(sel.id)
        }
    } else {
        performDeleteLayer(sel.id)
    }
}

internal fun MainActivity.performDeleteLayerImpl(selId: String) {
    val mirrorOn = binding.canvasStage.mirrorEnabled
    val partnerId = if (mirrorOn) {
        com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.findMirrorPartner(project, selId)?.id
    } else null
    mutateProject(pushToHistory = true) { p ->
        if (mirrorOn) {
            com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorDelete(p, selId)
        } else {
            MultiSelectAndArtboardMath.pruneEmptyFolders(
                p.copy(layers = p.layers.filterNot { it.id == selId })
            )
        }
    }
    val removedIds = if (partnerId != null) setOf(selId, partnerId) else setOf(selId)
    val remainingMulti = selectedLayerIds - removedIds
    selectedLayerIds = if (remainingMulti.size >= 2) remainingMulti else emptySet()
    selectedLayerId = if (remainingMulti.size == 1) remainingMulti.firstOrNull() else null
    if (isLayersDrawerInitialized) {
        layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
    }
    syncUi()
}

internal fun MainActivity.duplicateMultiSelectedLayersImpl() {
    val gMap = project.groupMap()
    val targets = project.layers.filter {
        it.id in selectedLayerIds && !project.isLayerEffectivelyLocked(it, gMap)
    }
    if (targets.isEmpty()) {
        duplicateSelectedLayer()
        return
    }
    val baseTs = System.currentTimeMillis()
    val newIds = LinkedHashSet<String>()
    if (binding.canvasStage.mirrorEnabled) {
        val ab = project.activeArtboard()
        val axisX = if (binding.canvasStage.mirrorAxisInitialized) {
            binding.canvasStage.mirrorAxisX
        } else {
            ab.x + ab.width * 0.5f
        }
        val handledPartnerIds = HashSet<String>()
        mutateProject(pushToHistory = true) { p ->
            var cur = p
            targets.forEachIndexed { idx, src ->
                if (src.id in handledPartnerIds) return@forEachIndexed
                val copyId = "copy_${baseTs}_${idx}_${MediaImportHelper.nextSequenceId()}"
                if (src is ShapeLayer) {
                    val partner = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.findMirrorPartner(cur, src.id)
                    if (partner != null) handledPartnerIds.add(partner.id)
                    val (nextProj, cloneId) = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.duplicateWithMirrorPair(
                        project = cur,
                        source = src,
                        newId = copyId,
                        offsetX = 40f,
                        offsetY = 40f,
                        mirrorAxisX = axisX
                    )
                    cur = nextProj
                    newIds.add(cloneId)
                } else {
                    val clone = LayerCopyHelper.duplicateAsUnlocked(
                        source = src,
                        newId = copyId,
                        offsetX = 40f,
                        offsetY = 40f
                    )
                    cur = cur.copy(layers = cur.layers + clone)
                    newIds.add(clone.id)
                }
            }
            cur
        }
    } else {
        val copies = targets.mapIndexed { idx, src ->
            LayerCopyHelper.duplicateAsUnlocked(
                source = src,
                newId = "copy_${baseTs}_${idx}_${MediaImportHelper.nextSequenceId()}",
                offsetX = 40f,
                offsetY = 40f
            )
        }
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers + copies)
        }
        copies.forEach { newIds.add(it.id) }
    }
    if (newIds.size >= 2) {
        setMultiSelection(newIds, updateDrawer = true)
    } else if (newIds.size == 1) {
        selectedLayerIds = emptySet()
        selectLayer(newIds.first())
    }
}

internal fun MainActivity.deleteMultiSelectedLayersImpl() {
    val targetIds = selectedLayerIds.toHashSet()
    if (targetIds.isEmpty()) {
        deleteSelectedLayer()
        return
    }
    val runDelete = {
        val mirrorOn = binding.canvasStage.mirrorEnabled
        mutateProject(pushToHistory = true) { p ->
            if (mirrorOn) {
                com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorDeleteMultiple(p, targetIds)
            } else {
                MultiSelectAndArtboardMath.pruneEmptyFolders(
                    p.copy(layers = p.layers.filterNot { it.id in targetIds })
                )
            }
        }
        selectedLayerIds = emptySet()
        selectedLayerId = null
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        syncUi()
    }
    if (AppSettingsStore.get(this).confirmBeforeDeleteLayer) {
        Dialogs.showConfirmDialog(
            context = this,
            title = "Delete Layers",
            message = "Are you sure you want to delete ${targetIds.size} selected layers?"
        ) { runDelete() }
    } else {
        runDelete()
    }
}

internal fun MainActivity.mergeMultiSelectedLayersImpl() {
    val mergeIds = LinkedHashSet(selectedLayerIds)
    if (mergeIds.size < 2) {
        Toast.makeText(this, "Select 2 or more layers to merge", Toast.LENGTH_SHORT).show()
        return
    }
    val curProject = project
    val selectedLayers = curProject.layers.filter { it.id in mergeIds }
    if (selectedLayers.size < 2) return
    val appCtx = applicationContext
    RenderCacheManager.renderExecutor.execute {
        try {
            val mergedLayer = try {
                TzPhotoEditRenderer.mergeLayersToTightImage(appCtx, selectedLayers)
            } catch (_: OutOfMemoryError) {
                TzPhotoEditRenderer.trimMemoryCritical()
                null
            } catch (_: Throwable) {
                null
            }

            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (mergedLayer == null) {
                    Toast.makeText(this, "Failed to merge layers", Toast.LENGTH_SHORT).show()
                    return@postMain
                }
                mutateProject(pushToHistory = true) { p ->
                    val topIdx = p.layers.indexOfLast { it.id in mergeIds }
                    val beforeCount = if (topIdx >= 0) {
                        p.layers.subList(0, topIdx + 1).count { it.id !in mergeIds }
                    } else {
                        p.layers.count { it.id !in mergeIds }
                    }
                    val remaining = p.layers.filterNot { it.id in mergeIds }.toMutableList()
                    remaining.add(beforeCount.coerceIn(0, remaining.size), mergedLayer)
                    MultiSelectAndArtboardMath.pruneEmptyFolders(p.copy(layers = remaining))
                }
                selectedLayerIds = emptySet()
                if (isLayersDrawerInitialized) {
                    layersDrawerController.setExternalSelection(emptySet())
                }
                selectLayer(mergedLayer.id)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityLayerActions.kt", t)
}
    }
}

internal fun MainActivity.toggleLockSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    dismissLayerQuickContextPopup()
    val willLock = !sel.locked
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map {
            if (it.id == sel.id) it.copyBase(locked = willLock) else it
        })
    }
    if (willLock && selectedLayerId == sel.id) {
        selectedLayerId = null
        syncUi()
    }
    Toast.makeText(this, if (willLock) "Layer locked" else "Layer unlocked", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.toggleHideSelectedLayerImpl() {
    val sel = getSelectedLayer() ?: return
    dismissLayerQuickContextPopup()
    val willHide = !sel.hidden
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map {
            if (it.id == sel.id) it.copyBase(hidden = willHide) else it
        })
    }
    if (willHide && selectedLayerId == sel.id) {
        selectedLayerId = null
        syncUi()
    }
    Toast.makeText(this, if (willHide) "Layer hidden" else "Layer visible", Toast.LENGTH_SHORT).show()
}

internal fun MainActivity.deleteSelectedArtboardImpl() {
    val artboards = project.effectiveArtboards()
    if (artboards.size <= 1) {
        Toast.makeText(this, "Cannot delete the last remaining artboard", Toast.LENGTH_SHORT).show()
        return
    }
    val activeAb = project.activeArtboard()
    Dialogs.showConfirmDialog(
        context = this,
        title = "Delete Artboard",
        message = "Are you sure you want to delete \"${activeAb.name}\" (${activeAb.width}×${activeAb.height}px)?",
        confirmLabel = "Delete",
        cancelLabel = "Cancel"
    ) {
        val current = project.effectiveArtboards()
        if (current.size <= 1) {
            Toast.makeText(this, "Cannot delete the last remaining artboard", Toast.LENGTH_SHORT).show()
            return@showConfirmDialog
        }
        dismissLayerQuickContextPopup()
        mutateProject(pushToHistory = true) { p -> p.deletingArtboard(activeAb.id) }
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }
}

internal fun MainActivity.confirmAndCropToActiveArtboardImpl() {
    val activeAb = project.activeArtboard()
    val msg = "Crop all elements to match \"${activeAb.name}\" (${activeAb.width}×${activeAb.height})?\n\n" +
        "• Elements completely outside the artboard will be removed.\n" +
        "• Partially outside elements will be cropped cleanly to the artboard edge while preserving their original type (Text, Image, Shape)."
    Dialogs.showConfirmDialog(
        context = this,
        title = "Crop to Artboard",
        message = msg,
        confirmLabel = "CROP",
        cancelLabel = "CANCEL"
    ) {
        executeArtboardCrop()
    }
}

