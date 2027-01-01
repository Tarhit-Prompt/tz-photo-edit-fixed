package com.tzerone.tzphotoedit

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.model.AppSettingsData
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.BottomStripCallbacks
import com.tzerone.tzphotoedit.ui.BottomStripController
import com.tzerone.tzphotoedit.ui.LayersDrawerController
import com.tzerone.tzphotoedit.ui.OptionExpandController
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.model.BrushPackRepository
import java.io.File
import kotlin.math.roundToInt


internal fun MainActivity.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()


internal fun MainActivity.openImportProjectPicker(onImported: (ProjectState) -> Unit) = openImportProjectPickerImpl(onImported)

internal fun MainActivity.requestExportJson(suggestedName: String, content: String) = requestExportJsonImpl(suggestedName, content)

internal fun MainActivity.requestImportJson(onLoaded: (String) -> Unit) = requestImportJsonImpl(onLoaded)

internal fun MainActivity.requestImportCustomFonts(onImported: (List<FontEntry>) -> Unit) = requestImportCustomFontsImpl(onImported)

internal fun MainActivity.queryUriDisplayName(context: Context, uri: Uri): String? = queryUriDisplayNameImpl(context, uri)

internal fun MainActivity.writeBrushShareCacheFile(context: Context, fileName: String, bytes: ByteArray): File? = writeBrushShareCacheFileImpl(context, fileName, bytes)

internal fun MainActivity.shareBrushCacheFile(file: File, mimeType: String, title: String) = shareBrushCacheFileImpl(file, mimeType, title)

internal fun MainActivity.requestImportBrushFiles(onLoaded: (List<Pair<String, ByteArray>>) -> Unit) = requestImportBrushFilesImpl(onLoaded)

internal fun MainActivity.requestExportBrushFile(
    suggestedFileName: String,
    mimeType: String,
    bytes: ByteArray,
    onSaved: (Boolean) -> Unit
) = requestExportBrushFileImpl(suggestedFileName, mimeType, bytes, onSaved)

internal fun MainActivity.requestShareBrushBytes(fileName: String, mimeType: String, bytes: ByteArray) = requestShareBrushBytesImpl(fileName, mimeType, bytes)

internal fun MainActivity.handleImportedSvgUri(uri: Uri) = handleImportedSvgUriImpl(uri)

internal fun MainActivity.openUniversalDesignFilesPicker() = openUniversalDesignFilesPickerImpl()

internal fun MainActivity.openUniversalDesignUri(uri: Uri) = openUniversalDesignUriImpl(uri)

internal fun MainActivity.importSvgMarkupToCanvas(rawSvg: String, errorMsg: String = "Invalid or empty SVG markup") = importSvgMarkupToCanvasImpl(rawSvg, errorMsg)

internal fun MainActivity.applyImportedSvgResult(parsed: SvgVectorCodec.ParsedSvgResult) = applyImportedSvgResultImpl(parsed)

internal fun MainActivity.openPasteSvgDialog() = openPasteSvgDialogImpl()

internal fun MainActivity.openLayoutPresetsDialog() = openLayoutPresetsDialogImpl()

internal fun MainActivity.importMultipleLayerImages(uris: List<Uri>) = importMultipleLayerImagesImpl(uris)

internal fun MainActivity.applyPickedQuote(quote: String) = applyPickedQuoteImpl(quote)

internal fun MainActivity.createDefaultPresetProject(): ProjectState {
    return runCatching {
        AssetRepository.loadDefaultPreset(this)
    }.getOrNull() ?: createInitialProject()
}


internal fun MainActivity.createInitialProject(): ProjectState {
    val defaultText = TextLayer(
        id = "txt_default",
        name = "New Text",
        x = 640f,
        y = 640f,
        text = "New Text",
        fontSize = 112f
    )
    val (w, h) = TzPhotoEditRenderer.measureTextBounds(defaultText)
    return ProjectState(
        id = "proj_default",
        name = "Untitled Design",
        width = 1280,
        height = 1280,
        layers = listOf(defaultText.copy(width = w, height = h))
    )
}


internal fun MainActivity.setupCanvasStage() = setupCanvasStageImpl()

internal fun MainActivity.setupTopBar() = setupTopBarImpl()

internal fun MainActivity.setupStylesPopup() = setupStylesPopupImpl()

internal fun MainActivity.toggleStylesPopup() = toggleStylesPopupImpl()

internal fun MainActivity.hideStylesPopup() = hideStylesPopupImpl()

internal fun MainActivity.applySavedTextStyle(s: SavedTextStyle) = applySavedTextStyleImpl(s)

internal fun MainActivity.applyTemplateTextLayer(template: TextLayer) = applyTemplateTextLayerImpl(template)

internal fun MainActivity.applySavedShapeTemplate(t: SavedShapeTemplate) = applySavedShapeTemplateImpl(t)

internal fun MainActivity.setupWindowInsets() {
    ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
        val sysBars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        if (!isFullscreen) {
            binding.statusBarSpacer.visibility = if (sysBars.top > 0) View.VISIBLE else View.GONE
            binding.statusBarSpacer.updateLayoutParams { height = sysBars.top }
            binding.navBarSpacer.visibility = if (sysBars.bottom > 0) View.VISIBLE else View.GONE
            binding.navBarSpacer.updateLayoutParams { height = sysBars.bottom }
        }
        binding.root.setPadding(sysBars.left, 0, sysBars.right, 0)
        insets
    }
    ViewCompat.requestApplyInsets(binding.root)
}


internal fun MainActivity.setFullscreen(full: Boolean) {
    isFullscreen = full
    binding.topBar.visibility = if (full) View.GONE else View.VISIBLE
    binding.bottomDockContainer.visibility = if (full) View.GONE else View.VISIBLE
    binding.bottomControls.visibility = if (full) View.GONE else View.VISIBLE
    binding.statusBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
    binding.navBarSpacer.visibility = if (full) View.GONE else View.VISIBLE
    binding.zoomControlPill.visibility = if (full) View.GONE else View.VISIBLE
    binding.btnLayers.visibility = if (full) View.GONE else View.VISIBLE
    binding.historyHudPill.visibility = if (full) View.GONE else View.VISIBLE
    binding.canvasToolsHudPill.visibility = if (full) View.GONE else View.VISIBLE
    binding.btnExitFullscreen.visibility = if (full) View.VISIBLE else View.GONE
    val controller = WindowInsetsControllerCompat(window, window.decorView)
    if (full) {
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        hideStylesPopup()
        optionExpandController.closePanel(immediate = true)
        binding.layersDrawer.visibility = View.GONE
    } else {
        binding.bottomDockContainer.visibility = View.VISIBLE
        binding.bottomControls.visibility = View.VISIBLE
        binding.bottomControls.translationY = 0f
        binding.bottomControls.alpha = 1f
        applyMainToolsLayout()
        controller.show(WindowInsetsCompat.Type.systemBars())
        ViewCompat.requestApplyInsets(binding.root)
    }
    renderDocumentTabsBar()
    syncLayersButtonUi()
    syncFloatingGridBar()
}


internal fun MainActivity.duplicateSelectedLayer() = duplicateSelectedLayerImpl()

internal fun MainActivity.bringSelectedToFront() = bringSelectedToFrontImpl()

internal fun MainActivity.sendSelectedToBack() = sendSelectedToBackImpl()

internal fun MainActivity.moveSelectedLayerUp() = moveSelectedLayerUpImpl()

internal fun MainActivity.moveSelectedLayerDown() = moveSelectedLayerDownImpl()

internal fun MainActivity.fitSelectedLayerToArtboard() = fitSelectedLayerToArtboardImpl()

internal fun MainActivity.deleteSelectedLayer() = deleteSelectedLayerImpl()

internal fun MainActivity.performDeleteLayer(selId: String) = performDeleteLayerImpl(selId)

internal fun MainActivity.duplicateMultiSelectedLayers() = duplicateMultiSelectedLayersImpl()

internal fun MainActivity.deleteMultiSelectedLayers() = deleteMultiSelectedLayersImpl()

internal fun MainActivity.mergeMultiSelectedLayers() = mergeMultiSelectedLayersImpl()

internal fun MainActivity.toggleLockSelectedLayer() = toggleLockSelectedLayerImpl()

internal fun MainActivity.toggleHideSelectedLayer() = toggleHideSelectedLayerImpl()

internal fun MainActivity.deleteSelectedArtboard() = deleteSelectedArtboardImpl()

internal fun MainActivity.confirmAndCropToActiveArtboard() = confirmAndCropToActiveArtboardImpl()

internal fun MainActivity.executeArtboardCrop() = executeArtboardCropImpl()

internal fun MainActivity.dismissLayerQuickContextPopup() = dismissLayerQuickContextPopupImpl()

internal fun MainActivity.showLayerQuickContextPopup() = showLayerQuickContextPopupImpl()

internal fun MainActivity.setupTabs() = setupTabsImpl()

internal fun MainActivity.footerTabForToolId(toolId: String): Pair<StudioTab, View>? = footerTabForToolIdImpl(toolId)

internal fun MainActivity.rebuildFooterTabs(settings: AppSettingsData = AppSettingsStore.get(this)) = rebuildFooterTabsImpl(settings)

internal fun MainActivity.isTabVisibleInFooter(tab: StudioTab, settings: AppSettingsData): Boolean = isTabVisibleInFooterImpl(tab, settings)

internal fun MainActivity.fallbackVisibleFooterTab(settings: AppSettingsData, preferred: StudioTab? = null): StudioTab = fallbackVisibleFooterTabImpl(settings, preferred)

internal fun MainActivity.switchTab(tab: StudioTab) = switchTabImpl(tab)

internal fun MainActivity.syncTabHighlight() = syncTabHighlightImpl()

internal fun MainActivity.getBorderlessBgRes(): Int = getBorderlessBgResImpl()

internal fun MainActivity.renderBottomOptionsStrip() = renderBottomOptionsStripImpl()

internal fun MainActivity.openStickersDialog() = openStickersDialogImpl()

internal fun MainActivity.startNewBezier() = startNewBezierImpl()

internal fun MainActivity.openTextEditorFor(layer: TextLayer) = openTextEditorForImpl(layer)

internal fun MainActivity.openAdvanceImageSize() = openAdvanceImageSizeImpl()

internal fun MainActivity.openGridSnapSettings() = openGridSnapSettingsImpl()

internal fun MainActivity.setupFloatingGridBar() = setupFloatingGridBarImpl()

internal fun MainActivity.syncFloatingGridBar() = syncFloatingGridBarImpl()

internal fun MainActivity.showGuidePositionDialog() = showGuidePositionDialogImpl()

internal fun MainActivity.showGuideCountDialog() = showGuideCountDialogImpl()

internal fun MainActivity.applyAppSettings(settings: AppSettingsData) = applyAppSettingsImpl(settings)

internal fun MainActivity.syncGridOverlayState() = syncGridOverlayStateImpl()

internal fun MainActivity.openSettingsDialog() = openSettingsDialogImpl()

internal fun MainActivity.promptStoragePermissionIfNeeded() = promptStoragePermissionIfNeededImpl()

internal fun MainActivity.rasterizeSelectedLayer() = rasterizeSelectedLayerImpl()

internal fun MainActivity.hudCardBackground(dark: Boolean): GradientDrawable = hudCardBackgroundImpl(dark)

internal fun MainActivity.syncLayersButtonUi() = syncLayersButtonUiImpl()

internal fun MainActivity.applyAppTheme() = applyAppThemeImpl()

internal fun MainActivity.openProjectsManagerDialog() = openProjectsManagerDialogImpl()

internal fun MainActivity.openAutoSaveHistoryDialog() = openAutoSaveHistoryDialogImpl()

internal fun MainActivity.openAddArtboardDialog() = openAddArtboardDialogImpl()

internal fun MainActivity.preferredTabForLayer(layer: CanvasLayer): StudioTab = preferredTabForLayerImpl(layer)

internal fun MainActivity.routeTabForLayerSelection(layer: CanvasLayer, @Suppress("UNUSED_PARAMETER") forceSwitch: Boolean = false) = routeTabForLayerSelectionImpl(layer, forceSwitch)

internal fun MainActivity.setMultiSelection(ids: Set<String>, updateDrawer: Boolean) = setMultiSelectionImpl(ids, updateDrawer)

internal fun MainActivity.openShapeCreator() = openShapeCreatorImpl()

internal fun MainActivity.addNewText(initial: String) = addNewTextImpl(initial)

internal fun MainActivity.addLayer(layer: CanvasLayer) = addLayerImpl(layer)

internal fun MainActivity.universalCopySelectedLayer() = universalCopySelectedLayerImpl()

internal fun MainActivity.universalPasteLayer() = universalPasteLayerImpl()

internal fun MainActivity.selectLayer(id: String?) = selectLayerImpl(id)

internal fun MainActivity.getSelectedLayer(): CanvasLayer? = getSelectedLayerImpl()

internal fun MainActivity.mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) = mutateProjectImpl(pushToHistory, transform)

internal fun MainActivity.applyLoadedProject(
    nextProject: ProjectState,
    selectedId: String?,
    pushHistory: Boolean,
    resetToTextTab: Boolean = false
) = applyLoadedProjectImpl(nextProject, selectedId, pushHistory, resetToTextTab)

internal fun MainActivity.applyProjectLive(updated: ProjectState) = applyProjectLiveImpl(updated)

internal fun MainActivity.syncHandToolUi() = syncHandToolUiImpl()

internal fun MainActivity.syncHistoryButtons() = syncHistoryButtonsImpl()

internal fun MainActivity.syncUi() = syncUiImpl()

internal fun MainActivity.applyBackgroundImageToArtboardWithDims(path: String, dims: Pair<Int, Int>) = applyBackgroundImageToArtboardWithDimsImpl(path, dims)

internal fun MainActivity.saveAutoSave(immediate: Boolean = false) = saveAutoSaveImpl(immediate)

internal fun MainActivity.applyMainToolsLayout() = applyMainToolsLayoutImpl()

internal fun MainActivity.convertSelectedTextToShapes() = convertSelectedTextToShapesImpl()

internal fun MainActivity.isIncomingShareIntent(intent: Intent?): Boolean = isIncomingShareIntentImpl(intent)

internal fun MainActivity.extractSharedImageUris(intent: Intent): List<Uri> = extractSharedImageUrisImpl(intent)

internal fun MainActivity.handleIncomingShareIntent(intent: Intent?) = handleIncomingShareIntentImpl(intent)

internal fun MainActivity.importSharedImagesAsArtboards(uris: List<Uri>) = importSharedImagesAsArtboardsImpl(uris)

internal fun MainActivity.showStartupRecoveryDialog(candidate: RecoverableAutoSave) = showStartupRecoveryDialogImpl(candidate)
