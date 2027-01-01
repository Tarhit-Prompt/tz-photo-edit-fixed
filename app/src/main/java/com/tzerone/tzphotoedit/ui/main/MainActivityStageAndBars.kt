package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.canRedoCutout
import com.tzerone.tzphotoedit.view.canRedoDrawStroke
import com.tzerone.tzphotoedit.view.canUndoCutout
import com.tzerone.tzphotoedit.view.canUndoDrawStroke
import com.tzerone.tzphotoedit.view.canUndoShapeBuilder
import com.tzerone.tzphotoedit.view.fitToScreen
import com.tzerone.tzphotoedit.view.popVectorRedo
import com.tzerone.tzphotoedit.view.popVectorUndo
import com.tzerone.tzphotoedit.view.redoCutoutStep
import com.tzerone.tzphotoedit.view.redoPendingStroke
import com.tzerone.tzphotoedit.view.resetViewportAndTransientState
import com.tzerone.tzphotoedit.view.resetZoomToFit
import com.tzerone.tzphotoedit.view.undoCutoutStep
import com.tzerone.tzphotoedit.view.undoPendingStroke
import com.tzerone.tzphotoedit.view.undoShapeBuilder
import com.tzerone.tzphotoedit.view.zoomIn
import com.tzerone.tzphotoedit.view.zoomOut

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.ShapeTemplateCodec
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import android.text.TextUtils
import com.tzerone.tzphotoedit.MainActivity
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.ui.dialogs.ArtboardDialogs

internal fun MainActivity.setupCanvasStageImpl() {
    binding.canvasStage.project = project
    binding.canvasStage.selectedLayerId = selectedLayerId
    binding.canvasStage.selectedLayerIds = selectedLayerIds
    binding.canvasStage.grid = project.grid
    binding.canvasStage.isDarkTheme = ThemeManager.isDark(this)

    binding.canvasStage.onViewportOrGridChanged = {
        syncGridOverlayState()
    }
    binding.canvasStage.onActiveSnapGuidesChanged = { gx, gy ->
        binding.gridOverlayView.setActiveSnapGuides(gx, gy)
    }
    binding.canvasStage.onGridChanged = { g ->
        project = project.copy(grid = g)
        binding.canvasStage.project = project
        syncFloatingGridBar()
        syncGridOverlayState()
        saveAutoSave()
    }
    binding.canvasStage.onGuideSelected = { _, _, _ ->
        syncFloatingGridBar()
    }

    binding.canvasStage.onEnteredGroupChanged = { _ ->
        if (isLayersDrawerInitialized) {
            layersDrawerController.refresh()
        }
    }
    binding.canvasStage.onLayerSelected = { id ->
        hideStylesPopup()
        if (!(isOptionExpandInitialized &&
                optionExpandController.isOpen() &&
                optionExpandController.activeToolId != null &&
                binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL)
        ) {
            val wasSameSingle = (id != null && selectedLayerId == id && selectedLayerIds.isEmpty())
            if (id == null) {
                dismissLayerQuickContextPopup()
                binding.canvasStage.activeEnteredGroupId = null
                selectedLayerIds = emptySet()
                selectedLayerId = null
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                syncUi()
            } else {
                selectedLayerIds = emptySet()
                layersDrawerController.setExternalSelection(emptySet(), refreshList = false)
                if (!wasSameSingle) {
                    selectLayer(id)
                    if (binding.layersDrawer.visibility == View.VISIBLE) {
                        binding.layersRecycler.post {
                            if (!isDestroyed && !isFinishing && isLayersDrawerInitialized) {
                                layersDrawerController.scrollToSelectedLayer(smooth = true)
                            }
                        }
                    }
                } else {
                    binding.canvasStage.selectedLayerId = id
                    binding.canvasStage.selectedLayerIds = emptySet()
                    binding.canvasStage.invalidate()
                }
            }
        }
    }
    binding.canvasStage.onMultiLayerSelected = { ids ->
        hideStylesPopup()
        if (!(isOptionExpandInitialized &&
                optionExpandController.isOpen() &&
                optionExpandController.activeToolId != null &&
                binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL)
        ) {
            if (ids == selectedLayerIds && !(ids.isEmpty() && selectedLayerId != null)) {
                binding.canvasStage.invalidate()
            } else {
                setMultiSelection(ids, updateDrawer = true)
                if (ids.isEmpty()) {
                    dismissLayerQuickContextPopup()
                } else if (binding.layersDrawer.visibility == View.VISIBLE) {
                    binding.layersRecycler.post {
                        if (!isDestroyed && !isFinishing && isLayersDrawerInitialized) {
                            layersDrawerController.scrollToSelectedLayer(smooth = true)
                        }
                    }
                }
            }
        }
    }
    binding.canvasStage.onMultiLayersMoved = { moves ->
        var nextProj = project.copy(
            layers = project.layers.map { l ->
                val pos = moves[l.id]
                if (pos != null) l.copyBase(x = pos.first, y = pos.second) else l
            }
        )
        if (binding.canvasStage.mirrorEnabled && moves.isNotEmpty()) {
            val ab = nextProj.activeArtboard()
            val axisX = if (binding.canvasStage.mirrorAxisInitialized) {
                binding.canvasStage.mirrorAxisX
            } else {
                ab.x + ab.width * 0.5f
            }
            nextProj = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorBatchTransforms(
                project = nextProj,
                updatedIds = moves.keys,
                mirrorAxisX = axisX
            )
        }
        project = nextProj
        binding.canvasStage.project = project
    }
    binding.canvasStage.onMultiLayersTransformed = { updatedLayers ->
        val oldById = project.layers.associateBy { it.id }
        val changedIds = updatedLayers.filter { oldById[it.id] != it }.mapTo(LinkedHashSet()) { it.id }
        var nextProj = project.copy(layers = updatedLayers)
        if (binding.canvasStage.mirrorEnabled && changedIds.isNotEmpty()) {
            val ab = nextProj.activeArtboard()
            val axisX = if (binding.canvasStage.mirrorAxisInitialized) {
                binding.canvasStage.mirrorAxisX
            } else {
                ab.x + ab.width * 0.5f
            }
            nextProj = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorBatchTransforms(
                project = nextProj,
                updatedIds = changedIds,
                mirrorAxisX = axisX
            )
        }
        project = nextProj
        binding.canvasStage.project = project
    }
    binding.canvasStage.onArtboardSelected = { abId ->
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        project = project.selectingArtboard(abId)
        syncUi()
        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
            optionExpandController.refreshActiveTool()
        }
    }
    binding.canvasStage.onArtboardMoved = { abId, nx, ny, containedIds ->
        project = project.movingArtboard(
            artboardId = abId,
            newX = nx,
            newY = ny,
            moveContainedLayers = true,
            precomputedContainedIds = containedIds
        )
        binding.canvasStage.project = project
    }
    binding.canvasStage.onArtboardBoundsChanged = { abId, nx, ny, nw, nh ->
        project = project.resizingArtboardBounds(abId, nx, ny, nw, nh)
        binding.canvasStage.project = project
    }
    binding.canvasStage.onBeforeTransform = {
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        if (isOptionExpandInitialized &&
            optionExpandController.isOpen() &&
            binding.canvasStage.toolMode == CanvasStageView.StageToolMode.NORMAL
        ) {
            optionExpandController.flushPendingSnapshotBeforeExternalTransform()
        }
        history.push(project)
        syncHistoryButtons()
    }
    binding.canvasStage.onLayerTransform = { updatedLayer ->
        var nextProj = project.copy(
            layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it }
        )
        if (updatedLayer is ShapeLayer && binding.canvasStage.mirrorEnabled) {
            val ab = nextProj.activeArtboard()
            val axisX = if (binding.canvasStage.mirrorAxisInitialized) {
                binding.canvasStage.mirrorAxisX
            } else {
                ab.x + ab.width * 0.5f
            }
            nextProj = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorTransform(
                project = nextProj,
                updatedLayer = updatedLayer,
                mirrorAxisX = axisX
            )
        }
        project = nextProj
        binding.canvasStage.project = project
        if (optionExpandController.isOpen()) {
            optionExpandController.transformLiveSyncHook?.invoke(updatedLayer)
        }
    }
    binding.canvasStage.onMirrorAxisChanged = { oldAx, newAx ->
        if (binding.canvasStage.mirrorEnabled) {
            val synced = com.tzerone.tzphotoedit.engine.MirrorAndVectorPaintEngine.syncMirrorAxisChange(
                project = project,
                oldAxisX = oldAx,
                newAxisX = newAx
            )
            if (synced !== project) {
                project = synced
                binding.canvasStage.project = project
            }
        }
    }
    binding.canvasStage.onTransformEnd = {
        saveAutoSave()
        layersDrawerController.refresh()
        if (!layersDrawerController.isDrawerOpen()) {
            layersDrawerController.prewarmThumbnails(project)
        }
        if (optionExpandController.isOpen() && optionExpandController.activeToolId in setOf(
                "bg_select_artboard",
                "rel_size",
                "rotate",
                "position"
            )
        ) {
            optionExpandController.refreshActiveTool()
        }
    }
    binding.canvasStage.onDoubleTapText = { textLayer ->
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        openTextEditorFor(textLayer)
    }
    binding.canvasStage.onLayerLongPressContextMenu = { _, _ ->
        hideStylesPopup()
        binding.canvasStage.post { showLayerQuickContextPopup() }
    }
    binding.canvasStage.onZoomChanged = { pct, _ ->
        dismissLayerQuickContextPopup()
        binding.zoomIndicatorPill.text = "$pct%"
    }
    binding.btnZoomOut.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.zoomOut()
    }
    binding.zoomIndicatorPill.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.resetZoomToFit()
    }
    binding.btnZoomIn.setOnClickListener {
        hideStylesPopup()
        binding.canvasStage.zoomIn()
    }
}

internal fun MainActivity.setupTopBarImpl() {
    binding.btnHeaderAdd.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = listOf(
            CompactDropdown.ActionItem("new_tab", "New Tab"),
            CompactDropdown.ActionItem("open_files", "Open Files"),
            CompactDropdown.ActionItem("import_image", "Import Image")
        )
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, _ ->
            when (item.id) {
                "new_tab" -> showNewTabDialog()
                "open_files" -> openUniversalDesignFilesPicker()
                "import_image" -> {
                    reselectingImageLayerId = null
                    pickMultipleLayerImagesLauncher.launch(Unit)
                }
            }
        }
    }

    binding.btnSave.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = buildList {
            add(CompactDropdown.ActionItem("1", getString(R.string.save_project)))
            add(CompactDropdown.ActionItem("save_file", "Save as File"))
            add(CompactDropdown.ActionItem("2", getString(R.string.save_image)))
            if (project.effectiveArtboards().size > 1) {
                add(CompactDropdown.ActionItem("5", "Export All Artboards (Images)"))
                add(CompactDropdown.ActionItem("6", "Export All as ZIP"))
            }
        }
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, _ ->
            when (item.id) {
                "1" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                    project = project.copy(name = name)
                    renderDocumentTabsBar()
                    bottomStripController.invalidateThemesCache()
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
                "save_file" -> Dialogs.showSaveAsFileDialog(this, project)
                "2" -> Dialogs.showExportDialog(this, project, initialExportScope = 0) { adv ->
                    project = project.copy(advanceSize = adv)
                }
                "5" -> Dialogs.showExportDialog(this, project, initialExportScope = 1) { adv ->
                    project = project.copy(advanceSize = adv)
                }
                "6" -> Dialogs.showExportDialog(this, project, initialExportScope = 2) { adv ->
                    project = project.copy(advanceSize = adv)
                }
            }
        }
    }

    syncHandToolUi()
    binding.btnHandTool.setOnClickListener {
        hideStylesPopup()
        val next = !binding.canvasStage.zoomModeEnabled
        binding.canvasStage.zoomModeEnabled = next
        syncHandToolUi()
    }

    binding.btnMore.setOnClickListener { anchor ->
        hideStylesPopup()
        val items = listOf(
            CompactDropdown.ActionItem("10", "Settings"),
            CompactDropdown.ActionItem("theme", "Dark Mode", isSwitch = true, isChecked = ThemeManager.isDark(this)),
            CompactDropdown.ActionItem("1", "Image Size"),
            CompactDropdown.ActionItem("2", "Advance Image Size"),
            CompactDropdown.ActionItem("3", "Grid & Snap"),
            CompactDropdown.ActionItem("5", getString(R.string.save_project)),
            CompactDropdown.ActionItem("6", getString(R.string.my_projects)),
            CompactDropdown.ActionItem("11", getString(R.string.auto_save_history)),
            CompactDropdown.ActionItem("7", "Fullscreen"),
            CompactDropdown.ActionItem("8", "Reset Canvas")
        )
        CompactDropdown.showActionMenu(
            context = this,
            anchor = anchor,
            items = items,
            align = CompactDropdown.PopupAlign.END
        ) { item, nextChecked ->
            when (item.id) {
                "10" -> openSettingsDialog()
                "theme" -> {
                    ThemeManager.setDark(this, nextChecked)
                    bottomStripController.invalidateThemesCache()
                    applyAppTheme()
                }
                "1" -> {
                    val ab = project.activeArtboard()
                    Dialogs.showImageSizeDialog(this, ab.width, ab.height) { nw, nh ->
                        mutateProject(pushToHistory = true) { p ->
                            p.resizingArtboard(p.activeArtboard().id, nw, nh)
                        }
                        binding.canvasStage.fitToScreen()
                    }
                }
                "2" -> openAdvanceImageSize()
                "3" -> openGridSnapSettings()
                "5" -> Dialogs.showSaveProjectDialog(this, project) { name ->
                    project = project.copy(name = name)
                    bottomStripController.invalidateThemesCache()
                    if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                        renderBottomOptionsStrip()
                    }
                }
                "6" -> openProjectsManagerDialog()
                "11" -> openAutoSaveHistoryDialog()
                "7" -> setFullscreen(true)
                "8" -> {
                    Dialogs.showConfirmDialog(
                        context = this,
                        title = "Confirmation :",
                        message = "Are you sure you want to reset the canvas? All unsaved edits will be lost."
                    ) {
                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                        val resetSettings = AppSettingsStore.get(this)
                        val defaultProj = createDefaultPresetProject().let {
                            it.copy(
                                grid = it.grid.copy(
                                    snap = resetSettings.snapEnabled,
                                    artboardSnap = resetSettings.artboardSnapEnabled
                                )
                            )
                        }
                        binding.layersDrawer.visibility = View.GONE
                        history.clear()
                        applyLoadedProject(
                            nextProject = defaultProj,
                            selectedId = defaultProj.layers.firstOrNull()?.id,
                            pushHistory = false,
                            resetToTextTab = true
                        )
                        syncHistoryButtons()
                        syncLayersButtonUi()
                        saveAutoSave(immediate = true)
                    }
                }
            }
        }
    }

    binding.canvasStage.onDrawStrokeCountChanged = { syncHistoryButtons() }

    binding.btnUndo.setOnClickListener {
        hideStylesPopup()
        if (optionExpandController.activeToolId == "img_cutout" || optionExpandController.activeToolId == "img_auto_bg") {
            if (binding.canvasStage.canUndoCutout()) {
                binding.canvasStage.undoCutoutStep()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        if (optionExpandController.activeToolId == "shape_builder" && binding.canvasStage.canUndoShapeBuilder()) {
            if (binding.canvasStage.undoShapeBuilder()) {
                optionExpandController.refreshActiveTool()
                syncHistoryButtons()
                return@setOnClickListener
            }
        }
        if (optionExpandController.activeToolId == "draw" || optionExpandController.activeToolId == "draw_eraser") {
            if (binding.canvasStage.canUndoDrawStroke()) {
                binding.canvasStage.undoPendingStroke()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        if (optionExpandController.activeToolId == "shape_vector_paint" || optionExpandController.activeToolId == "shape_vector_eraser" || optionExpandController.activeToolId == "img_eraser") {
            val prevVec = binding.canvasStage.popVectorUndo(project)
            if (prevVec != null) {
                project = prevVec
                binding.canvasStage.project = prevVec
                val validIds = prevVec.layers.mapTo(HashSet()) { it.id }
                selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
                if (selectedLayerId !in validIds) selectedLayerId = prevVec.layers.lastOrNull()?.id
                binding.canvasStage.selectedLayerId = selectedLayerId
                binding.canvasStage.selectedLayerIds = selectedLayerIds
                binding.canvasStage.invalidate()
                saveAutoSave()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val prev = history.undo(project)
        if (prev != null) {
            val projectChanged = prev.id != project.id
            if (projectChanged) {
                TzPhotoEditRenderer.clearCache()
            }
            project = com.tzerone.tzphotoedit.engine.BezierSessionGuard.stripEmptyBezierLayers(prev)
            if (project.layers.none { it.id == selectedLayerId }) {
                selectedLayerId = project.layers.lastOrNull()?.id
            }
            val validIds = project.layers.mapTo(HashSet()) { it.id }
            selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
            if (isLayersDrawerInitialized) {
                layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
            }
            if (projectChanged) {
                binding.canvasStage.resetViewportAndTransientState(fitToCanvas = true)
                syncHandToolUi()
            }
            syncUi()
            saveAutoSave()
        } else {
            Toast.makeText(this, "Nothing to undo", Toast.LENGTH_SHORT).show()
        }
    }

    binding.btnRedo.setOnClickListener {
        hideStylesPopup()
        if (optionExpandController.activeToolId == "img_cutout" || optionExpandController.activeToolId == "img_auto_bg") {
            if (binding.canvasStage.canRedoCutout()) {
                binding.canvasStage.redoCutoutStep()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        if (optionExpandController.activeToolId == "draw" || optionExpandController.activeToolId == "draw_eraser") {
            if (binding.canvasStage.canRedoDrawStroke()) {
                binding.canvasStage.redoPendingStroke()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        if (optionExpandController.activeToolId == "shape_vector_paint" || optionExpandController.activeToolId == "shape_vector_eraser" || optionExpandController.activeToolId == "img_eraser") {
            val nextVec = binding.canvasStage.popVectorRedo(project)
            if (nextVec != null) {
                project = nextVec
                binding.canvasStage.project = nextVec
                val validIds = nextVec.layers.mapTo(HashSet()) { it.id }
                selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
                if (selectedLayerId !in validIds) selectedLayerId = nextVec.layers.lastOrNull()?.id
                binding.canvasStage.selectedLayerId = selectedLayerId
                binding.canvasStage.selectedLayerIds = selectedLayerIds
                binding.canvasStage.invalidate()
                saveAutoSave()
            }
            syncHistoryButtons()
            return@setOnClickListener
        }
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
        val next = history.redo(project)
        if (next != null) {
            val projectChanged = next.id != project.id
            if (projectChanged) {
                TzPhotoEditRenderer.clearCache()
            }
            project = com.tzerone.tzphotoedit.engine.BezierSessionGuard.stripEmptyBezierLayers(next)
            if (project.layers.none { it.id == selectedLayerId }) {
                selectedLayerId = project.layers.lastOrNull()?.id
            }
            val validIds = project.layers.mapTo(HashSet()) { it.id }
            selectedLayerIds = selectedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
            if (isLayersDrawerInitialized) {
                layersDrawerController.setExternalSelection(selectedLayerIds, refreshList = false)
            }
            if (projectChanged) {
                binding.canvasStage.resetViewportAndTransientState(fitToCanvas = true)
                syncHandToolUi()
            }
            syncUi()
            saveAutoSave()
        } else {
            Toast.makeText(this, "Nothing to redo", Toast.LENGTH_SHORT).show()
        }
    }

    binding.btnGrid.setOnClickListener {
        hideStylesPopup()
        val nextGrid = project.grid.copy(enabled = !project.grid.enabled)
        project = project.copy(grid = nextGrid)
        binding.canvasStage.project = project
        binding.canvasStage.grid = nextGrid
        if (!nextGrid.enabled) {
            binding.canvasStage.gridEditMode = false
        }
        syncFloatingGridBar()
        saveAutoSave()
    }

    binding.btnExitFullscreen.setOnClickListener {
        setFullscreen(false)
    }

    binding.btnLayers.setOnClickListener {
        dismissLayerQuickContextPopup()
        hideStylesPopup()
        layersDrawerController.toggleDrawer()
    }
}

