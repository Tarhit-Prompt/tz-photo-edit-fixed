package com.tzerone.tzphotoedit

import com.tzerone.tzphotoedit.view.fitToScreen

import com.tzerone.tzphotoedit.MainActivity.PickSingleRasterImageContract
import com.tzerone.tzphotoedit.MainActivity.PickMultipleRasterImagesContract
import com.tzerone.tzphotoedit.MainActivity.PickSvgFromGalleryContract

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.SvgVectorCodec
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FontEntry
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedBackgroundPreset
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StickerRepository
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.dialogs.LayoutPresetDialog
import com.tzerone.tzphotoedit.ui.dialogs.SvgInputDialogs
import com.google.android.material.snackbar.Snackbar
import android.webkit.MimeTypeMap
import com.tzerone.tzphotoedit.engine.BrushPackCodec
import com.tzerone.tzphotoedit.engine.adobe.PsdCodec
import java.util.Locale
import com.tzerone.tzphotoedit.model.BrushPackRepository
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

internal fun MainActivity.openUniversalDesignUriImpl(uri: Uri) {
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val streamed = streamUriToTempFile(appCtx, uri, BrushPackCodec.MAX_INPUT_BYTES.toLong())
            try {
                val displayName = streamed.displayName
                val lowerName = displayName?.lowercase(Locale.US).orEmpty()
                val mime = streamed.mime
                val head = streamed.headerBytes
                val safeName = displayName?.takeIf { it.isNotBlank() } ?: "Opened Design"

                val isRasterMagic = (head.size >= 8 && head[0] == 0x89.toByte() && head[1] == 0x50.toByte() && head[2] == 0x4E.toByte() && head[3] == 0x47.toByte()) ||
                    (head.size >= 3 && head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() && head[2] == 0xFF.toByte()) ||
                    (head.size >= 6 && head[0] == 0x47.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x38.toByte()) ||
                    (head.size >= 2 && head[0] == 0x42.toByte() && head[1] == 0x4D.toByte()) ||
                    (head.size >= 12 && head[0] == 0x52.toByte() && head[1] == 0x49.toByte() && head[2] == 0x46.toByte() && head[3] == 0x46.toByte() && head[8] == 0x57.toByte() && head[9] == 0x45.toByte())
                val isRasterExt = lowerName.endsWith(".png") || lowerName.endsWith(".jpg") || lowerName.endsWith(".jpeg") ||
                    lowerName.endsWith(".webp") || lowerName.endsWith(".bmp") || lowerName.endsWith(".gif") ||
                    lowerName.endsWith(".heic") || lowerName.endsWith(".heif") ||
                    (mime.startsWith("image/") && !mime.contains("svg") && !mime.contains("photoshop"))

                if (isRasterMagic || isRasterExt) {
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        importMultipleLayerImages(listOf(uri))
                    }
                    return@execute
                }

                if (PsdCodec.isPsdFileHeader(streamed.file) || lowerName.endsWith(".psd")) {
                    val imported = PsdCodec.importPsdFileToProject(appCtx, streamed.file, safeName)
                        ?: throw IllegalStateException("Could not open PSD file")
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        openProjectInNewTab(
                            nextProject = imported,
                            selectedId = imported.layers.lastOrNull()?.id,
                            replaceIfBlankInitial = false
                        )
                        Toast.makeText(this, "Opened PSD: ${imported.name} (${imported.layers.size} layers)", Toast.LENGTH_SHORT).show()
                    }
                    return@execute
                }

                if (streamed.byteLength > 160L * 1024L * 1024L) {
                    throw IllegalStateException("File too large to load into memory")
                }
                val bytes = streamed.file.readBytes()

                val isBrushExt = lowerName.endsWith(".abr") || lowerName.endsWith(".brushpack") ||
                    lowerName.endsWith(".brushset") || lowerName.endsWith(".gbr") || lowerName.endsWith(".tpl")
                if (isBrushExt || BrushPackCodec.isLikelyAbr(bytes)) {
                    val parsedBrushes = BrushPackCodec.parseAnyBrushFile(displayName ?: "brushes.abr", bytes, BrushPackRepository)
                    if (parsedBrushes.brushes.isNotEmpty()) {
                        BrushPackRepository.addImportedBrushes(appCtx, parsedBrushes.brushes, BrushPackRepository.DuplicateStrategy.KEEP_BOTH)
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            Toast.makeText(
                                this,
                                "Imported ${parsedBrushes.brushes.size} brush(es) from ${displayName ?: "file"}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        return@execute
                    }
                }

                when {
                    AppStorageManager.isZipBytes(bytes) || lowerName.endsWith(".tz") || lowerName.endsWith(".json") ||
                        String(bytes, 0, min(bytes.size, 64), Charsets.UTF_8).trimStart().startsWith("{") -> {
                        val opened = AppStorageManager.readProjectStateFromBytes(appCtx, bytes, extractAssetsToLocalDir = true)
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            if (isBottomStripInitialized) {
                                bottomStripController.invalidateThemesCache()
                            }
                            openProjectInNewTab(
                                nextProject = opened,
                                selectedId = opened.layers.lastOrNull()?.id,
                                replaceIfBlankInitial = false
                            )
                            Toast.makeText(this, "Opened project: ${opened.name}", Toast.LENGTH_SHORT).show()
                        }
                    }
                    else -> {
                        val raw = String(bytes, Charsets.UTF_8)
                        val svgProjName = safeName.substringBeforeLast('.').ifBlank { "SVG Design" }
                        val svgW = 1080
                        val svgH = 1080
                        val parsed = SvgVectorCodec.parseSvgToResult(raw, svgW * 0.5f, svgH * 0.5f, 860f)
                        if (parsed.layers.isEmpty()) {
                            throw IllegalStateException("Unsupported or empty file format")
                        }
                        val svgAb = com.tzerone.tzphotoedit.model.ArtboardState(
                            id = "ab_main",
                            name = svgProjName,
                            width = svgW,
                            height = svgH,
                            background = com.tzerone.tzphotoedit.model.BackgroundState(type = com.tzerone.tzphotoedit.model.BackgroundType.TRANSPARENT)
                        )
                        val svgProject = ProjectState(
                            id = "prj_svg_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                            name = svgProjName,
                            width = svgW,
                            height = svgH,
                            background = svgAb.background,
                            effects = com.tzerone.tzphotoedit.model.EffectsState(vignetteEnabled = false),
                            layers = parsed.layers,
                            layerGroups = parsed.groups,
                            artboards = listOf(svgAb),
                            activeArtboardId = svgAb.id
                        )
                        RenderCacheManager.postMain {
                            if (isDestroyed || isFinishing) return@postMain
                            openProjectInNewTab(
                                nextProject = svgProject,
                                selectedId = svgProject.layers.lastOrNull()?.id,
                                replaceIfBlankInitial = false
                            )
                            Toast.makeText(this, "Opened SVG: ${svgProject.name} (${svgProject.layers.size} layers)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            } finally {
                streamed.file.delete()
            }
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            RenderCacheManager.postMain {
                if (!isDestroyed && !isFinishing) {
                    Toast.makeText(this, "File is too large for device memory", Toast.LENGTH_SHORT).show()
                }
            }
        } catch (t: Throwable) {
            RenderCacheManager.postMain {
                if (!isDestroyed && !isFinishing) {
                    Toast.makeText(
                        this,
                        t.message?.takeIf { it.isNotBlank() } ?: "Could not open selected file",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
    }
}

internal fun MainActivity.createImportSvgFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            handleImportedSvgUri(uri)
        }
    }

private data class ImportedDesignPayload(
    val svgRes: SvgVectorCodec.ParsedSvgResult?,
    val designLayers: List<CanvasLayer>,
    val designGroups: List<LayerGroup>,
    val isVectorDesign: Boolean
)

internal fun MainActivity.handleImportedSvgUriImpl(uri: Uri) {
    val ab = project.activeArtboard()
    val cx = ab.x + ab.width / 2f
    val cy = ab.y + ab.height / 2f
    val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val result = runCatching {
                val streamed = streamUriToTempFile(appCtx, uri, 16L * 1024L * 1024L)
                try {
                    val displayName = streamed.displayName
                    val lowerName = displayName?.lowercase(Locale.US).orEmpty()
                    val safeDisplayName = displayName?.takeIf { it.isNotBlank() } ?: "imported"
                    val offsetX = ab.x
                    val offsetY = ab.y
                    when {
                        PsdCodec.isPsdFileHeader(streamed.file) || lowerName.endsWith(".psd") -> {
                            val importedProj = PsdCodec.importPsdFileToProject(appCtx, streamed.file, safeDisplayName)
                                ?: throw IllegalStateException("No layers found in PSD file")
                            if (importedProj.layers.isEmpty()) throw IllegalStateException("No layers found in PSD file")
                            val shifted = importedProj.layers.map { l -> l.copyBase(x = l.x + offsetX, y = l.y + offsetY) }
                            ImportedDesignPayload(null, shifted, importedProj.layerGroups, false)
                        }
                        else -> {
                            if (streamed.byteLength > 16L * 1024L * 1024L) {
                                throw IllegalStateException("File too large (>16 MB)")
                            }
                            val raw = streamed.file.readText(Charsets.UTF_8)
                            val parsed = SvgVectorCodec.parseSvgToResult(raw, cx, cy, maxDim)
                            if (parsed.layers.isEmpty()) throw IllegalStateException("Selected file is not a valid SVG/PSD file")
                            ImportedDesignPayload(parsed, emptyList(), emptyList(), true)
                        }
                    }
                } finally {
                    streamed.file.delete()
                }
            }
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                result.onSuccess { payload ->
                    if (payload.svgRes != null) {
                        applyImportedSvgResult(payload.svgRes)
                    } else if (payload.designLayers.isNotEmpty()) {
                        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                        mutateProject(pushToHistory = true) { p ->
                            p.copy(
                                layers = p.layers + payload.designLayers,
                                layerGroups = p.layerGroups + payload.designGroups
                            )
                        }
                        binding.canvasStage.activeEnteredGroupId = null
                        val settings = AppSettingsStore.get(this)
                        val allImages = payload.designLayers.all { it is ImageLayer }
                        val targetTab = when {
                            payload.isVectorDesign && isTabVisibleInFooter(StudioTab.SHAPES, settings) -> StudioTab.SHAPES
                            allImages && isTabVisibleInFooter(StudioTab.IMAGE, settings) -> StudioTab.IMAGE
                            else -> null
                        }
                        if (targetTab != null) {
                            activeTab = targetTab
                            lastNonEffectsTab = targetTab
                        }
                        if (payload.designLayers.size == 1) {
                            selectedLayerIds = emptySet()
                            if (isLayersDrawerInitialized) {
                                layersDrawerController.setExternalSelection(emptySet())
                            }
                            selectLayer(payload.designLayers.first().id)
                            Toast.makeText(this, "Imported editable layer", Toast.LENGTH_SHORT).show()
                        } else {
                            val ids = payload.designLayers.mapTo(LinkedHashSet()) { it.id }
                            selectedLayerId = if (payload.isVectorDesign) {
                                payload.designLayers.lastOrNull { it is ShapeLayer || it is BezierLayer || it is ArrowLayer }?.id
                                    ?: payload.designLayers.lastOrNull()?.id
                            } else {
                                payload.designLayers.lastOrNull()?.id
                            }
                            setMultiSelection(ids, updateDrawer = true)
                            Toast.makeText(this, "Imported ${payload.designLayers.size} editable layers", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        this,
                        err.message?.takeIf { it.isNotBlank() } ?: "Selected file is not a valid SVG/PSD file",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
    }
}

internal fun MainActivity.importSvgMarkupToCanvasImpl(rawSvg: String, errorMsg: String = "Invalid or empty SVG markup") {
    val ab = project.activeArtboard()
    val cx = ab.x + ab.width / 2f
    val cy = ab.y + ab.height / 2f
    val maxDim = (min(ab.width, ab.height) * 0.45f).coerceIn(140f, 520f)
    RenderCacheManager.ioExecutor.execute {
        try {
            val parsed = runCatching {
                SvgVectorCodec.parseSvgToResult(rawSvg, cx, cy, maxDim)
            }.getOrDefault(SvgVectorCodec.ParsedSvgResult(emptyList()))
            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (parsed.layers.isEmpty()) {
                    Toast.makeText(this, errorMsg, Toast.LENGTH_SHORT).show()
                    return@post
                }
                applyImportedSvgResult(parsed)
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
    }
}

internal fun MainActivity.applyImportedSvgResultImpl(parsed: SvgVectorCodec.ParsedSvgResult) {
    val layers = parsed.layers
    if (layers.isEmpty()) return
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    mutateProject(pushToHistory = true) { p ->
        p.copy(
            layers = p.layers + layers,
            layerGroups = p.layerGroups + parsed.groups
        )
    }
    binding.canvasStage.activeEnteredGroupId = null
    if (isTabVisibleInFooter(StudioTab.SHAPES, AppSettingsStore.get(this))) {
        activeTab = StudioTab.SHAPES
        lastNonEffectsTab = StudioTab.SHAPES
    }
    if (layers.size == 1) {
        selectedLayerIds = emptySet()
        if (isLayersDrawerInitialized) {
            layersDrawerController.setExternalSelection(emptySet())
        }
        selectLayer(layers.first().id)
        Toast.makeText(this, "Imported editable SVG shape", Toast.LENGTH_SHORT).show()
    } else {
        val ids = layers.mapTo(LinkedHashSet()) { it.id }
        setMultiSelection(ids, updateDrawer = true)
        Toast.makeText(this, "Imported ${layers.size} editable SVG shapes", Toast.LENGTH_SHORT).show()
    }
}

internal fun MainActivity.openPasteSvgDialogImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    SvgInputDialogs.showPasteSvgDialog(this) { code ->
        importSvgMarkupToCanvas(code, "Invalid or empty SVG markup")
    }
}

internal fun MainActivity.openLayoutPresetsDialogImpl() {
    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
    val currentFrames = project.effectiveArtboards().map { ab ->
        MultiSelectAndArtboardMath.FrameSpec(ab.name, ab.width, ab.height)
    }
    LayoutPresetDialog.show(
        context = this,
        currentArtboards = currentFrames,
        onAddFrames = { specs ->
            if (specs.isEmpty()) return@show
            mutateProject(pushToHistory = true) { p ->
                var next = p
                for (spec in specs) {
                    next = next.addingArtboard(spec.width, spec.height, name = spec.name)
                }
                next
            }
            binding.canvasStage.fitToScreen()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
            val msg = if (specs.size > 1) {
                "Added ${specs.size} layout frames"
            } else {
                "Added frame: ${specs.first().name}"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        },
        onResizeCurrentArtboard = { spec ->
            val ab = project.activeArtboard()
            mutateProject(pushToHistory = true) { p ->
                p.resizingArtboard(ab.id, spec.width, spec.height).withActiveArtboardUpdated { cur ->
                    cur.copy(name = spec.name)
                }
            }
            binding.canvasStage.fitToScreen()
            if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_select_artboard") {
                optionExpandController.refreshActiveTool()
            }
            Toast.makeText(this, "Resized artboard to ${spec.width}×${spec.height}", Toast.LENGTH_SHORT).show()
        }
    )
}

internal fun MainActivity.importMultipleLayerImagesImpl(uris: List<Uri>) {
    if (uris.isEmpty()) return
    val total = uris.size
    val activeAb = project.activeArtboard()
    val canvasW = activeAb.width.toFloat()
    val canvasH = activeAb.height.toFloat()
    val abX = activeAb.x
    val abY = activeAb.y
    if (total > 3) {
        Toast.makeText(this, "Importing $total images...", Toast.LENGTH_SHORT).show()
    }
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val newLayers = ArrayList<ImageLayer>(total)
            for ((idx, uri) in uris.withIndex()) {
                val localPath = MediaImportHelper.copyUriToLocalCache(appCtx, uri, "layer_img") ?: continue
                val dims = MediaImportHelper.readBitmapDimensions(localPath)
                val maxSide = 520f
                val scale = min(
                    maxSide / dims.first.coerceAtLeast(1),
                    maxSide / dims.second.coerceAtLeast(1)
                ).coerceAtMost(1f)
                val w = (dims.first * scale).coerceAtLeast(120f)
                val h = (dims.second * scale).coerceAtLeast(120f)

                val posX: Float
                val posY: Float
                if (total == 1) {
                    posX = abX + canvasW / 2f
                    posY = abY + canvasH / 2f
                } else {
                    val col = (idx % 5) - 2
                    val row = ((idx / 5) % 5) - 2
                    posX = abX + (canvasW / 2f + col * 28f).coerceIn(w / 4f, (canvasW - w / 4f).coerceAtLeast(w / 4f))
                    posY = abY + (canvasH / 2f + row * 28f).coerceIn(h / 4f, (canvasH - h / 4f).coerceAtLeast(h / 4f))
                }

                val displayName = MediaImportHelper.resolveUriDisplayName(appCtx, uri)
                    ?: if (total == 1) "Image" else "Image ${idx + 1}"

                newLayers.add(
                    ImageLayer(
                        id = "img_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
                        name = displayName,
                        x = posX,
                        y = posY,
                        width = w,
                        height = h,
                        uriString = localPath
                    )
                )
            }

            mainHandler.post {
                if (isDestroyed || isFinishing) return@post
                if (newLayers.isEmpty()) {
                    Toast.makeText(this, "Failed to load selected images", Toast.LENGTH_SHORT).show()
                    return@post
                }
                if (isOptionExpandInitialized &&
                    optionExpandController.isOpen() &&
                    !optionExpandController.isCommittingTool
                ) {
                    optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = true)
                }
                mutateProject(pushToHistory = true) { p ->
                    p.copy(layers = p.layers + newLayers)
                }
                selectLayer(newLayers.last().id)
                if (newLayers.size > 1) {
                    Toast.makeText(this, "Added ${newLayers.size} images", Toast.LENGTH_SHORT).show()
                }
            }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
    }
}

internal fun MainActivity.createPickCustomStickersLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        val refresh = pendingStickerRefresh
        pendingStickerRefresh = null
        if (uris.isNotEmpty()) {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    val imported = runCatching {
                        StickerRepository.importStickerUris(appCtx, uris)
                    }.getOrDefault(emptyList())
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (imported.isNotEmpty()) {
                            Toast.makeText(
                                this@createPickCustomStickersLauncher,
                                if (imported.size == 1) "Sticker added" else "${imported.size} stickers added",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        refresh?.invoke()
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
            }
        } else {
            refresh?.invoke()
        }
    }

internal fun MainActivity.createPickBgImageLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    if (uri != null) {
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "bg_img")
                val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (localPath != null && dims != null) {
                        applyBackgroundImageToArtboardWithDims(localPath, dims)
                    } else {
                        Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
        }
    }
}

