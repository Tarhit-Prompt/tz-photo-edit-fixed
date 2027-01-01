package com.tzerone.tzphotoedit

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

internal fun MainActivity.createPickBgPresetImageLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        if (uris.isEmpty()) return@registerForActivityResult
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val imported = ArrayList<Triple<String, String, String>>(uris.size)
                for (uri in uris) {
                    if (MediaImportHelper.isSvgUri(appCtx, uri)) continue
                    val seq = MediaImportHelper.nextSequenceId()
                    val savedPath = MediaImportHelper.copyUriToLocalDir(appCtx, uri, "bg_presets", "preset")

                    if (savedPath != null) {
                        val presetId = "bg_img_${System.currentTimeMillis()}_${seq}"
                        val presetName = MediaImportHelper.resolveUriDisplayName(appCtx, uri) ?: "Custom Image"
                        imported.add(Triple(presetId, presetName, savedPath))
                    }
                }

                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    var lastSavedPath: String? = null
                    for ((presetId, presetName, savedPath) in imported) {
                        lastSavedPath = savedPath
                        JsonPresetCodec.saveBgPreset(
                            this,
                            SavedBackgroundPreset(
                                id = presetId,
                                name = presetName,
                                type = BackgroundType.IMAGE,
                                imageUri = savedPath,
                                isCustom = true
                            )
                        )
                    }

                    if (lastSavedPath != null) {
                        if (optionExpandController.isOpen() && optionExpandController.activeToolId == "bg_presets") {
                            applyProjectLive(
                                project.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath,
                                            cropOriginalUri = null,
                                            cropLeft = 0f,
                                            cropTop = 0f,
                                            cropRight = 1f,
                                            cropBottom = 1f,
                                            cropStraightenAngle = 0f,
                                            cropFlipH = false,
                                            cropFlipV = false,
                                            cropImageRotation = 0
                                        )
                                    )
                                }
                            )
                            optionExpandController.refreshActiveTool()
                        } else {
                            mutateProject(pushToHistory = true) { p ->
                                p.withActiveArtboardUpdated { ab ->
                                    ab.copy(
                                        background = ab.background.copy(
                                            type = BackgroundType.IMAGE,
                                            imageUri = lastSavedPath,
                                            cropOriginalUri = null,
                                            cropLeft = 0f,
                                            cropTop = 0f,
                                            cropRight = 1f,
                                            cropBottom = 1f,
                                            cropStraightenAngle = 0f,
                                            cropFlipH = false,
                                            cropFlipV = false,
                                            cropImageRotation = 0
                                        )
                                    )
                                }
                            }
                        }
                        val msg = if (imported.size > 1) "${imported.size} background presets added" else "Background preset added"
                        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Failed to load image", Toast.LENGTH_SHORT).show()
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

internal fun MainActivity.applyPickedQuoteImpl(quote: String) {
    val hasBengali = quote.any { it in '\u0980'..'\u09FF' }
    val defaultSystemFonts = setOf("Sans Regular", "Sans Bold", "Serif Regular", "Serif Bold")
    val selText = getSelectedLayer() as? TextLayer
    if (selText != null) {
        mutateProject(pushToHistory = true) { p ->
            p.copy(layers = p.layers.map { l ->
                if (l is TextLayer && l.id == selText.id) {
                    val nextFont = if (hasBengali && l.fontName in defaultSystemFonts) {
                        if (l.bold) "fonts/Bangla/NotoSansBengali-Bold.ttf" else "fonts/Bangla/NotoSansBengali-Regular.ttf"
                    } else l.fontName
                    val updated = l.copy(text = quote, fontName = nextFont)
                    TzPhotoEditRenderer.remeasureTextLayer(updated, l, this)
                } else l
            })
        }
    } else {
        val ab = project.activeArtboard()
        val tl = TextLayer(
            id = "txt_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
            name = quote.take(18),
            x = ab.x + ab.width / 2f,
            y = ab.y + ab.height / 2f,
            text = quote,
            fontSize = 68f,
            fontName = if (hasBengali) "fonts/Bangla/NotoSansBengali-Regular.ttf" else "Sans Regular"
        )
        val (nw, nh) = TzPhotoEditRenderer.measureTextBounds(tl, this)
        addLayer(tl.copy(width = nw, height = nh))
    }
}

internal fun MainActivity.createQuotesLauncher() = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
    if (res.resultCode == Activity.RESULT_OK) {
        val quote = res.data?.getStringExtra(QuotesActivity.EXTRA_QUOTE) ?: return@registerForActivityResult
        applyPickedQuote(quote)
    }
}

internal fun MainActivity.createPickTextureLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    if (uri != null) {
        val targetIds = if (selectedLayerIds.size >= 2) LinkedHashSet(selectedLayerIds) else setOfNotNull(selectedLayerId)
        if (targetIds.isEmpty()) return@registerForActivityResult
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "tex_img")
                if (localPath.isNullOrBlank()) {
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        Toast.makeText(this, "Could not load image texture", Toast.LENGTH_SHORT).show()
                    }
                    return@execute
                }
                com.tzerone.tzphotoedit.model.TextureHistoryStore.record(applicationContext, localPath)
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    val transformProject: (ProjectState) -> ProjectState = { p ->
                        val gMap = p.groupMap()
                        p.copy(layers = p.layers.map { l ->
                            if (l.id in targetIds && !p.isLayerEffectivelyLocked(l, gMap)) {
                                when (l) {
                                    is TextLayer -> l.copy(textureUri = localPath, materialEnabled = true)
                                    is ShapeLayer -> l.copy(textureUri = localPath, materialEnabled = true)
                                    else -> l
                                }
                            } else l
                        })
                    }
                    val textureToolOpen = isOptionExpandInitialized &&
                        optionExpandController.isOpen() &&
                        (optionExpandController.activeToolId == "text_texture" ||
                            optionExpandController.activeToolId == "shape_texture")
                    if (textureToolOpen) {
                        applyProjectLive(transformProject(project))
                        optionExpandController.refreshActiveTool()
                    } else {
                        mutateProject(pushToHistory = true, transform = transformProject)
                    }
                }
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                mainHandler.post {
                    if (!isDestroyed && !isFinishing) {
                        Toast.makeText(this, "Image is too large for memory", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (_: Throwable) {
                mainHandler.post {
                    if (!isDestroyed && !isFinishing) {
                        Toast.makeText(this, "Could not apply texture image", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
}

internal fun MainActivity.createPickPaletteAnalyzeLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    val cb = pendingPaletteImageCallback
    pendingPaletteImageCallback = null
    if (uri != null && cb != null) {
        RenderCacheManager.ioExecutor.execute {
            try {
                val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "palette_src")
                mainHandler.post {
                    if (isDestroyed || isFinishing) return@post
                    if (localPath != null) {
                        cb(localPath)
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

