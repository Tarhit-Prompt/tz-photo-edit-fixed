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

class MainActivity : AppCompatActivity() {

    internal lateinit var binding: ActivityMainBinding
    internal val isBindingInitialized: Boolean get() = ::binding.isInitialized
    internal val isLayersDrawerInitialized: Boolean get() = ::layersDrawerController.isInitialized
    internal val isOptionExpandInitialized: Boolean get() = ::optionExpandController.isInitialized
    internal val isBottomStripInitialized: Boolean get() = ::bottomStripController.isInitialized
    internal var history = HistoryManager()
    internal val documentTabs = ArrayList<DocumentTabSession>()
    internal var activeDocumentTabId: String? = null
    internal val universalClipboardLayers = ArrayList<CanvasLayer>()

    internal var project: ProjectState = ProjectState(id = "proj_init")
    internal var selectedLayerId: String? = project.layers.firstOrNull()?.id
    internal var selectedLayerIds: Set<String> = emptySet()
    internal var activeTab: StudioTab = StudioTab.TEXT
    internal var lastNonEffectsTab: StudioTab = StudioTab.TEXT
    @set:JvmName("setIsFullscreenFlag")
    internal var isFullscreen: Boolean = false

    internal lateinit var layersDrawerController: LayersDrawerController
    internal lateinit var optionExpandController: OptionExpandController
    internal lateinit var bottomStripController: BottomStripController

    internal var reselectingImageLayerId: String? = null
    internal var pendingExportJson: String? = null
    internal var pendingImportCallback: ((String) -> Unit)? = null
    internal var pendingProjectImportCallback: ((ProjectState) -> Unit)? = null
    internal var cachedBorderlessBgRes: Int? = null
    internal var pendingStickerRefresh: (() -> Unit)? = null
    internal var pendingPaletteImageCallback: ((String) -> Unit)? = null
    internal var activeLayerQuickPopup: PopupWindow? = null
    internal var lastFooterTabWidth: Int = -1
    internal var artboardCropGen: Int = 0

    internal class PickSingleRasterImageContract : ActivityResultContract<Unit, Uri?>() {
        private val photoPicker = ActivityResultContracts.PickVisualMedia()
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPicker.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }

    internal class PickMultipleRasterImagesContract(maxItems: Int = 20) : ActivityResultContract<Unit, List<Uri>>() {
        private val photoPickerMulti = ActivityResultContracts.PickMultipleVisualMedia(maxItems)
        override fun createIntent(context: Context, input: Unit): Intent {
            return if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                photoPickerMulti.createIntent(
                    context,
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            } else {
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/jpeg"
                    putExtra(Intent.EXTRA_MIME_TYPES, MediaImportHelper.RASTER_MIME_TYPES)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                }
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): List<Uri> {
            if (resultCode != Activity.RESULT_OK || intent == null) return emptyList()
            val out = LinkedHashSet<Uri>()
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { out.add(it) }
                }
            }
            intent.data?.let { out.add(it) }
            return out.toList()
        }
    }

    internal class PickSvgFromGalleryContract : ActivityResultContract<Unit, Uri?>() {
        override fun createIntent(context: Context, input: Unit): Intent {
            return Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/svg+xml"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/svg+xml"))
            }
        }
        override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
            if (resultCode != Activity.RESULT_OK || intent == null) return null
            return intent.data
        }
    }
    internal var pendingFontImportCallback: ((List<FontEntry>) -> Unit)? = null
    internal var pendingBrushImportCallback: ((List<Pair<String, ByteArray>>) -> Unit)? = null
    internal var pendingExportBrushBytes: ByteArray? = null
    internal var pendingExportBrushName: String = "brushes.brushpack"
    internal var pendingExportBrushMime: String = "application/octet-stream"
    internal var pendingExportBrushCallback: ((Boolean) -> Unit)? = null
    internal var waitingForStorageGrant: Boolean = false
    internal var recoveryPromptPending: Boolean = false
    internal var hasUnsavedAutoSaveChanges: Boolean = false

    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val liveDrawerRefreshRunnable = Runnable {
        if (isDestroyed || isFinishing) return@Runnable
        if (::layersDrawerController.isInitialized && layersDrawerController.isDrawerOpen()) {
            layersDrawerController.refresh()
        }
    }
    internal val autosaveExecutor = java.util.concurrent.Executors.newSingleThreadExecutor()
    internal val autosaveRunnable = Runnable {
        if (recoveryPromptPending) return@Runnable
        val snapshotProject = project
        val appCtx = applicationContext
        hasUnsavedAutoSaveChanges = false
        runCatching {
            autosaveExecutor.execute {
                try {
                    AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = false)
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
            }
        }
    }
    internal val periodicAutosaveRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed || isFinishing) return
            if (!recoveryPromptPending && (hasUnsavedAutoSaveChanges || AppStorageManager.hasPendingAutoSaveHistory())) {
                val snapshotProject = project
                val appCtx = applicationContext
                hasUnsavedAutoSaveChanges = false
                runCatching {
                    autosaveExecutor.execute {
                        try {
                            AppStorageManager.writeAutoSaveSnapshot(appCtx, snapshotProject, forceHistory = false)
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
                    }
                }
            }
            mainHandler.postDelayed(this, PERIODIC_AUTOSAVE_INTERVAL_MS)
        }
    }

    internal val requestLegacyStoragePermLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        if (::bottomStripController.isInitialized) {
                            bottomStripController.invalidateThemesCache()
                        }
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
            }
        }

    internal val importProjectLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            val cb = pendingProjectImportCallback
            pendingProjectImportCallback = null
            if (uri != null) {
                val appCtx = applicationContext
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val result = runCatching {
                            val streamed = streamUriToTempFile(appCtx, uri, 64L * 1024L * 1024L)
                            try {
                                AppStorageManager.importProjectFromFile(appCtx, streamed.file, streamed.displayName)
                            } finally {
                                streamed.file.delete()
                            }
                        }
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            result.onSuccess { imported ->
                                if (::bottomStripController.isInitialized) {
                                    bottomStripController.invalidateThemesCache()
                                }
                                if (cb != null) {
                                    cb(imported)
                                } else {
                                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
                                    val preferredId = imported.layers.lastOrNull {
                                        it is ShapeLayer || it is BezierLayer || it is ArrowLayer
                                    }?.id ?: imported.layers.lastOrNull()?.id
                                    applyLoadedProject(
                                        nextProject = imported,
                                        selectedId = preferredId,
                                        pushHistory = true
                                    )
                                }
                                Toast.makeText(this, "Imported project: ${imported.name}", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(this, it.message?.takeIf { m -> m.isNotBlank() } ?: "Invalid .tz / .psd project file", Toast.LENGTH_SHORT).show()
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                    } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
                }
            }
        }


    internal val exportJsonLauncher = createExportJsonLauncher()
    internal val importJsonLauncher = createImportJsonLauncher()
    internal val importCustomFontsLauncher = createImportCustomFontsLauncher()
    internal val importBrushFilesLauncher = createImportBrushFilesLauncher()
    internal val exportBrushFileLauncher = createExportBrushFileLauncher()
    internal val pickLayerImageLauncher = createPickLayerImageLauncher()
    internal val pickMultipleLayerImagesLauncher = createPickMultipleLayerImagesLauncher()
    internal val importSvgGalleryLauncher = createImportSvgGalleryLauncher()
    internal val importSvgFilesLauncher = createImportSvgFilesLauncher()
    internal val openUniversalFilesLauncher = createOpenUniversalFilesLauncher()
    internal val pickCustomStickersLauncher = createPickCustomStickersLauncher()
    internal val pickBgImageLauncher = createPickBgImageLauncher()
    internal val pickBgPresetImageLauncher = createPickBgPresetImageLauncher()
    internal val quotesLauncher = createQuotesLauncher()
    internal val pickTextureLauncher = createPickTextureLauncher()
    internal val pickPaletteAnalyzeLauncher = createPickPaletteAnalyzeLauncher()

    internal fun requestHighRefreshRate() {
        val display = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { display }.getOrNull()
        } else {
            null
        }) ?: androidx.core.hardware.display.DisplayManagerCompat.getInstance(this)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY) ?: return
        val supported = display.supportedModes
        val active = display.mode
        val bestMode = supported
            .filter { it.physicalWidth == active.physicalWidth && it.physicalHeight == active.physicalHeight }
            .maxByOrNull { it.refreshRate }
        if (bestMode != null) {
            window.attributes = window.attributes.apply {
                if (bestMode.modeId != active.modeId) {
                    preferredDisplayModeId = bestMode.modeId
                }
                preferredRefreshRate = bestMode.refreshRate
            }
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.BLACK
            window.navigationBarColor = Color.BLACK
        }
        requestHighRefreshRate()
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }

        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupWindowInsets()

        AppStorageManager.JsonBridge.requestSystemImportJson = { cb -> requestImportJson(cb) }
        AppStorageManager.JsonBridge.requestSystemExportJson = { name, json -> requestExportJson(name, json) }
        AppStorageManager.FontBridge.requestSystemImportFonts = { cb -> requestImportCustomFonts(cb) }
        AppStorageManager.BrushBridge.requestImportBrushFiles = { cb -> requestImportBrushFiles(cb) }
        AppStorageManager.BrushBridge.requestExportBrushFile = { name, mime, bytes, cb ->
            requestExportBrushFile(name, mime, bytes, cb)
        }
        AppStorageManager.BrushBridge.requestShareBrushFile = { name, mime, bytes ->
            requestShareBrushBytes(name, mime, bytes)
        }
        val appCtxInit = applicationContext
        runCatching {
            RenderCacheManager.ioExecutor.execute {
                runCatching { BrushPackRepository.ensureLoaded(appCtxInit) }
                runCatching { AssetRepository.loadQuotes(appCtxInit, "en") }
            }
        }
        AssetRepository.prewarmFontsAsync(appCtxInit, 40)

        val launchHasShare = savedInstanceState == null && isIncomingShareIntent(intent)
        val hasRecoverableFile = savedInstanceState == null &&
            !launchHasShare &&
            AppStorageManager.hasLatestAutosaveFile(this)
        if (hasRecoverableFile) {
            recoveryPromptPending = true
        }
        val initSettings = AppSettingsStore.get(this)
        project = createDefaultPresetProject().let {
            it.copy(
                grid = it.grid.copy(
                    snap = initSettings.snapEnabled,
                    artboardSnap = initSettings.artboardSnapEnabled
                )
            )
        }
        selectedLayerId = project.layers.firstOrNull()?.id
        if (savedInstanceState != null) {
            savedInstanceState.getString(STATE_ACTIVE_TAB)?.let { tabName ->
                runCatching { StudioTab.valueOf(tabName) }.getOrNull()?.let { activeTab = it }
            }
            val savedSel = savedInstanceState.getString(STATE_SELECTED_LAYER_ID)
            if (savedSel != null && project.layers.any { it.id == savedSel }) {
                selectedLayerId = savedSel
            }
        }

        layersDrawerController = LayersDrawerController(
            context = this,
            binding = binding,
            getProject = { project },
            getSelectedId = { selectedLayerId },
            onSelectLayer = { id ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                binding.canvasStage.activeEnteredGroupId =
                    project.layers.firstOrNull { it.id == id }?.groupId
                selectedLayerIds = emptySet()
                selectLayer(id)
            },
            onMutateProject = { transform -> mutateProject(pushToHistory = true, transform = transform) },
            onUpdateProjectLive = { updated -> applyProjectLive(updated) },
            onPushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            onMultiSelectChanged = { ids ->
                setMultiSelection(ids, updateDrawer = false)
            },
            onLaunchShapeBuilder = { layers ->
                if (layers.isNotEmpty()) {
                    setMultiSelection(layers.mapTo(LinkedHashSet()) { it.id }, updateDrawer = false)
                    optionExpandController.openTool("shape_builder", "Shape Builder")
                }
            },
            onSelectLayerGroup = { groupId ->
                if (optionExpandController.isOpen()) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                val gMap = project.groupMap()
                val ids = project.collectLayerIdsInGroup(groupId).filterTo(LinkedHashSet()) { lid ->
                    val l = project.layers.firstOrNull { it.id == lid }
                    l != null && !project.isLayerEffectivelyHidden(l, gMap) && !project.isLayerEffectivelyLocked(l, gMap)
                }
                binding.canvasStage.activeEnteredGroupId = null
                if (ids.size >= 2) {
                    setMultiSelection(ids, updateDrawer = false)
                } else if (ids.size == 1) {
                    selectedLayerIds = emptySet()
                    selectLayer(ids.first())
                } else {
                    Toast.makeText(this, "Folder has no unlocked visible layers", Toast.LENGTH_SHORT).show()
                }
            },
            onEnterLayerGroup = { gid ->
                binding.canvasStage.activeEnteredGroupId = gid
            },
            getSelectedGroupLayerIds = { selectedLayerIds },
            isMirrorEnabled = { binding.canvasStage.mirrorEnabled },
            getMirrorAxisX = {
                val ab = project.activeArtboard()
                if (binding.canvasStage.mirrorAxisInitialized) binding.canvasStage.mirrorAxisX else ab.x + ab.width * 0.5f
            }
        ).also { controller ->
            controller.onDrawerVisibilityChanged = { syncLayersButtonUi() }
            controller.setMarkToSelectEnabled(AppSettingsStore.get(this).markToSelectEnabled)
        }

        optionExpandController = OptionExpandController(
            context = this,
            binding = binding,
            canvasStage = binding.canvasStage,
            getProject = { project },
            getSelectedLayer = { getSelectedLayer() },
            pushHistory = { snapshot ->
                history.push(snapshot)
                syncHistoryButtons()
            },
            updateProjectLive = { updated -> applyProjectLive(updated) },
            updateSelectedLayerLive = { updatedLayer ->
                var nextProj = project.copy(layers = project.layers.map { if (it.id == updatedLayer.id) updatedLayer else it })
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
                applyProjectLive(nextProj)
            },
            addLayer = { layer -> addLayer(layer) },
            onPickBgImage = { pickBgImageLauncher.launch(Unit) },
            onPickBgPresetImage = { pickBgPresetImageLauncher.launch(Unit) },
            onPickTextureImage = { pickTextureLauncher.launch(Unit) },
            onRequestImportJson = { cb -> requestImportJson(cb) },
            onRequestExportJson = { name, json -> requestExportJson(name, json) },
            onToolClosed = {
                renderBottomOptionsStrip()
                if (::layersDrawerController.isInitialized) {
                    mainHandler.removeCallbacks(liveDrawerRefreshRunnable)
                    if (layersDrawerController.isDrawerOpen()) {
                        layersDrawerController.refresh()
                    } else {
                        layersDrawerController.prewarmThumbnails(project)
                    }
                }
            },
            onRestoreSelection = { prevSelId ->
                selectedLayerId = prevSelId
                syncUi()
            },
            addLayerKeepSelection = { layer ->
                mutateProject(pushToHistory = true) { p -> p.copy(layers = p.layers + layer) }
            },
            getSelectedLayerIds = { selectedLayerIds },
            onSelectLayerIds = { ids -> setMultiSelection(ids, updateDrawer = true) },
            onOpenAddArtboardDialog = { openAddArtboardDialog() },
            onPickPaletteAnalyzeImage = { cb ->
                pendingPaletteImageCallback = cb
                pickPaletteAnalyzeLauncher.launch(Unit)
            }
        )
        optionExpandController.onFloatingToolVisibilityChanged = {
            syncFloatingGridBar()
            syncHistoryButtons()
        }
        optionExpandController.onCutoutHistoryChanged = {
            syncHistoryButtons()
        }
        optionExpandController.onToolOpened = {
            dismissLayerQuickContextPopup()
            syncHistoryButtons()
        }

        bottomStripController = BottomStripController(
            context = this,
            binding = binding,
            optionExpandController = optionExpandController,
            callbacks = object : BottomStripCallbacks {
                override fun isUiAlive(): Boolean = !isDestroyed && !isFinishing
                override fun getActiveTab(): StudioTab = activeTab
                override fun getProject(): ProjectState = project
                override fun getSelectedLayer(): CanvasLayer? = this@MainActivity.getSelectedLayer()
                override fun getSelectedLayerIds(): Set<String> = selectedLayerIds
                override fun onSelectLayerIds(ids: Set<String>) = this@MainActivity.setMultiSelection(ids, updateDrawer = true)
                override fun selectLayer(id: String?) = this@MainActivity.selectLayer(id)
                override fun setActiveTab(tab: StudioTab) { activeTab = tab }
                override fun pushHistory(snapshot: ProjectState) { history.push(snapshot) }
                override fun setProjectAndSync(project: ProjectState, selectedId: String?) {
                    applyLoadedProject(
                        nextProject = project,
                        selectedId = selectedId,
                        pushHistory = false
                    )
                }
                override fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState) {
                    this@MainActivity.mutateProject(pushToHistory, transform)
                }
                override fun addLayer(layer: CanvasLayer) = this@MainActivity.addLayer(layer)
                override fun duplicateSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.duplicateMultiSelectedLayers()
                    } else {
                        this@MainActivity.duplicateSelectedLayer()
                    }
                }
                override fun hasMultipleTabs(): Boolean = documentTabs.size >= 2
                override fun hasUniversalClipboard(): Boolean = universalClipboardLayers.isNotEmpty()
                override fun universalCopySelectedLayer() = this@MainActivity.universalCopySelectedLayer()
                override fun universalPasteLayer() = this@MainActivity.universalPasteLayer()
                override fun bringSelectedToFront() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val unselected = p.layers.filterNot { it.id in ids }
                            val selected = p.layers.filter { it.id in ids }
                            p.copy(layers = unselected + selected)
                        }
                    } else {
                        this@MainActivity.bringSelectedToFront()
                    }
                }
                override fun sendSelectedToBack() {
                    if (selectedLayerIds.size >= 2) {
                        val ids = selectedLayerIds
                        this@MainActivity.mutateProject(pushToHistory = true) { p ->
                            val selected = p.layers.filter { it.id in ids }
                            val unselected = p.layers.filterNot { it.id in ids }
                            p.copy(layers = selected + unselected)
                        }
                    } else {
                        this@MainActivity.sendSelectedToBack()
                    }
                }
                override fun moveSelectedLayerUp() = this@MainActivity.moveSelectedLayerUp()
                override fun moveSelectedLayerDown() = this@MainActivity.moveSelectedLayerDown()
                override fun deleteSelectedLayer() {
                    if (selectedLayerIds.size >= 2) {
                        this@MainActivity.deleteMultiSelectedLayers()
                    } else {
                        this@MainActivity.deleteSelectedLayer()
                    }
                }
                override fun rasterizeSelectedLayer() = this@MainActivity.rasterizeSelectedLayer()
                override fun openTextEditorFor(layer: TextLayer) = this@MainActivity.openTextEditorFor(layer)
                override fun addNewText(initial: String) = this@MainActivity.addNewText(initial)
                override fun openQuotesActivity() = com.tzerone.tzphotoedit.ui.dialogs.QuotesPopupDialog.showQuotesDialog(this@MainActivity) { quote -> applyPickedQuote(quote) }
                override fun openStickersDialog() = this@MainActivity.openStickersDialog()
                override fun openShapeCreator() = this@MainActivity.openShapeCreator()
                override fun startNewBezier() = this@MainActivity.startNewBezier()
                override fun openAdvanceImageSize() = this@MainActivity.openAdvanceImageSize()
                override fun openImportProjectPicker(onImported: (ProjectState) -> Unit) =
                    this@MainActivity.openImportProjectPicker(onImported)
                override fun launchReselectImage(layerId: String) {
                    reselectingImageLayerId = layerId
                    pickLayerImageLauncher.launch(Unit)
                }
                override fun launchPickMultipleImages() {
                    reselectingImageLayerId = null
                    pickMultipleLayerImagesLauncher.launch(Unit)
                }
                override fun launchPickBgImage() = pickBgImageLauncher.launch(Unit)
                override fun fitSelectedLayerToArtboard() = this@MainActivity.fitSelectedLayerToArtboard()
                override fun openAddArtboardDialog() = this@MainActivity.openAddArtboardDialog()
                override fun launchImportSvgFromGallery() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgGalleryLauncher.launch(Unit)
                }
                override fun launchImportSvgFromFiles() {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                    importSvgFilesLauncher.launch(
                        arrayOf("image/svg+xml", "text/xml", "application/xml", "text/plain", "*/*")
                    )
                }
                override fun openPasteSvgDialog() = this@MainActivity.openPasteSvgDialog()
                override fun openLayoutPresetsDialog() = this@MainActivity.openLayoutPresetsDialog()
                override fun cropArtboardToBounds() = this@MainActivity.confirmAndCropToActiveArtboard()
                override fun toggleLockSelectedLayer() = this@MainActivity.toggleLockSelectedLayer()
                override fun toggleHideSelectedLayer() = this@MainActivity.toggleHideSelectedLayer()
                override fun deleteSelectedArtboard() = this@MainActivity.deleteSelectedArtboard()
                override fun toggleStylesPopup() = this@MainActivity.toggleStylesPopup()
                override fun hideStylesPopup() = this@MainActivity.hideStylesPopup()
                override fun syncUi() = this@MainActivity.syncUi()
                override fun mergeMultiSelectedLayers() = this@MainActivity.mergeMultiSelectedLayers()
                override fun convertSelectedTextToShapes() = this@MainActivity.convertSelectedTextToShapes()
            }
        )

        setupCanvasStage()
        setupTopBar()
        ensureInitialDocumentTab()
        setupFloatingGridBar()
        setupStylesPopup()
        setupTabs()

        applyAppSettings(AppSettingsStore.get(this))
        applyAppTheme()
        syncUi()

        RenderCacheManager.ioExecutor.execute {
            runCatching {
                AppStorageManager.ensureAllFolders(applicationContext)
                AppStorageManager.migrateLegacyFilesIfNeeded(applicationContext)
            }
            val asyncCandidate = if (hasRecoverableFile) loadRecoverableAutoSaveCandidate() else null
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (asyncCandidate != null && !hasUnsavedAutoSaveChanges) {
                    showStartupRecoveryDialog(asyncCandidate)
                } else {
                    recoveryPromptPending = false
                    promptStoragePermissionIfNeeded()
                }
            }
        }
        if (launchHasShare) {
            handleIncomingShareIntent(intent)
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    activeLayerQuickPopup?.isShowing == true -> dismissLayerQuickContextPopup()
                    binding.stylesPopup.visibility == View.VISIBLE -> hideStylesPopup()
                    isFullscreen -> setFullscreen(false)
                    ::layersDrawerController.isInitialized && layersDrawerController.isDrawerOpen() ->
                        layersDrawerController.closeDrawer()
                    ::optionExpandController.isInitialized && optionExpandController.isOpen() ->
                        optionExpandController.cancelCurrentTool()
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                        isEnabled = true
                    }
                }
            }
        })

        val appCtx = applicationContext
        runCatching {
            RenderCacheManager.ioExecutor.execute {
                runCatching { AssetRepository.loadFonts(appCtx) }
                mainHandler.post {
                    if (!isDestroyed && !isFinishing) {
                        TzPhotoEditRenderer.invalidateFontCaches()
                        binding.canvasStage.invalidate()
                        if (::layersDrawerController.isInitialized) {
                            layersDrawerController.invalidateAllPreviews(clearCache = true, refreshNow = true)
                        }
                    }
                }
                runCatching {
                    val presets = AssetRepository.loadPresets(appCtx)
                    for (preset in presets) {
                        val uri = preset.thumbUri ?: continue
                        if (AppStorageManager.getCachedPresetThumb(uri) == null) {
                            TzPhotoEditRenderer.loadBitmap(appCtx, uri)?.let {
                                AppStorageManager.putCachedPresetThumb(uri, it)
                            }
                        }
                    }
                }
                runCatching {
                    com.tzerone.tzphotoedit.ui.dialogs.StylesBrowserDialog.prewarmAll(appCtx)
                }
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (ThemeManager.getThemeMode(this) == ThemeManager.ThemeMode.SYSTEM) {
            if (::bottomStripController.isInitialized) {
                bottomStripController.invalidateThemesCache()
            }
            applyAppTheme()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_ACTIVE_TAB, activeTab.name)
        outState.putString(STATE_SELECTED_LAYER_ID, selectedLayerId)
    }

    override fun onResume() {
        super.onResume()
        requestHighRefreshRate()
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.postDelayed(periodicAutosaveRunnable, PERIODIC_AUTOSAVE_INTERVAL_MS)
        if (waitingForStorageGrant) {
            waitingForStorageGrant = false
            AppStorageManager.invalidateRootDirCache()
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AppStorageManager.migrateLegacyFilesIfNeeded(appCtx)
                    AssetRepository.syncCustomFontsIfChanged(appCtx)
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        if (::bottomStripController.isInitialized) {
                            bottomStripController.invalidateThemesCache()
                        }
                        if (activeTab == StudioTab.THEMES && !optionExpandController.isOpen()) {
                            renderBottomOptionsStrip()
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
            }
        } else {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.ensureAllFolders(appCtx)
                    AssetRepository.syncCustomFontsIfChanged(appCtx)
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivity.kt", t)
}
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (isIncomingShareIntent(intent)) {
            handleIncomingShareIntent(intent)
        }
    }

    override fun onPause() {
        super.onPause()
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.removeCallbacks(autosaveRunnable)
        if (hasUnsavedAutoSaveChanges) {
            saveAutoSave(immediate = true)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        TzPhotoEditRenderer.trimMemory(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        TzPhotoEditRenderer.clearCache()
    }

    override fun onDestroy() {
        activeLayerQuickPopup?.dismiss()
        activeLayerQuickPopup = null
        AppStorageManager.JsonBridge.requestSystemImportJson = null
        AppStorageManager.JsonBridge.requestSystemExportJson = null
        AppStorageManager.FontBridge.requestSystemImportFonts = null
        AppStorageManager.BrushBridge.requestImportBrushFiles = null
        AppStorageManager.BrushBridge.requestExportBrushFile = null
        AppStorageManager.BrushBridge.requestShareBrushFile = null
        mainHandler.removeCallbacks(periodicAutosaveRunnable)
        mainHandler.removeCallbacks(autosaveRunnable)
        mainHandler.removeCallbacksAndMessages(null)
        autosaveExecutor.shutdown()
        RenderCacheManager.endInteractiveDragImmediate()
        if (::optionExpandController.isInitialized) {
            optionExpandController.destroy()
        }
        if (::layersDrawerController.isInitialized) {
            layersDrawerController.destroy()
        }
        super.onDestroy()
    }

    companion object {
        private const val STATE_ACTIVE_TAB = "tz_state_active_tab"
        private const val STATE_SELECTED_LAYER_ID = "tz_state_selected_layer_id"
        private const val PERIODIC_AUTOSAVE_INTERVAL_MS = 5_000L
    }

}
