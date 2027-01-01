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

internal fun MainActivity.openImportProjectPickerImpl(onImported: (ProjectState) -> Unit) {
    pendingProjectImportCallback = onImported
    importProjectLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.createExportJsonLauncher() =
    registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val payload = pendingExportJson
        pendingExportJson = null
        if (uri != null && payload != null) {
            RenderCacheManager.ioExecutor.execute {
                try {
                    val res = runCatching {
                        contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                        }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess {
                            Toast.makeText(this, "Exported JSON", Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            Toast.makeText(this, "Failed to export JSON", Toast.LENGTH_SHORT).show()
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

internal fun MainActivity.createImportJsonLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val cb = pendingImportCallback
        pendingImportCallback = null
        if (uri != null && cb != null) {
            val appCtx = applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    val res = runCatching {
                        appCtx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    }
                    RenderCacheManager.postMain {
                        if (isDestroyed || isFinishing) return@postMain
                        res.onSuccess { text ->
                            if (!text.isNullOrBlank()) {
                                cb(text)
                            } else {
                                Toast.makeText(this, "Selected file is empty", Toast.LENGTH_SHORT).show()
                            }
                        }.onFailure {
                            Toast.makeText(this, "Failed to read JSON file", Toast.LENGTH_SHORT).show()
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

internal fun MainActivity.requestExportJsonImpl(suggestedName: String, content: String) {
    pendingExportJson = content
    exportJsonLauncher.launch(suggestedName)
}

internal fun MainActivity.requestImportJsonImpl(onLoaded: (String) -> Unit) {
    pendingImportCallback = onLoaded
    importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
}

internal fun MainActivity.createImportCustomFontsLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingFontImportCallback
        pendingFontImportCallback = null
        if (uris.isNullOrEmpty()) {
            cb?.invoke(emptyList())
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val imported = AppStorageManager.importCustomFontUris(appCtx, uris)
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (imported.isNotEmpty()) {
                        Toast.makeText(
                            this,
                            if (imported.size == 1) "Imported font: ${imported.first().displayName}"
                            else "Imported ${imported.size} fonts to fonts/",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        Toast.makeText(
                            this,
                            "Select valid .ttf, .otf, or .ttc font files",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                    cb?.invoke(imported)
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
        }
    }

internal fun MainActivity.requestImportCustomFontsImpl(onImported: (List<FontEntry>) -> Unit) {
    pendingFontImportCallback = onImported
    importCustomFontsLauncher.launch(
        arrayOf("font/*", "application/x-font-ttf", "application/x-font-otf", "application/octet-stream", "*/*")
    )
}

internal fun MainActivity.createImportBrushFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val cb = pendingBrushImportCallback
        pendingBrushImportCallback = null
        if (uris.isNullOrEmpty() || cb == null) {
            cb?.invoke(emptyList())
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            val loaded = ArrayList<Pair<String, ByteArray>>()
            var lastErrorMsg: String? = null
            try {
                for (uri in uris) {
                    val name = queryUriDisplayName(appCtx, uri) ?: "brush_file"
                    val readRes = runCatching {
                        appCtx.contentResolver.openInputStream(uri)?.use { ins ->
                            val buf = java.io.ByteArrayOutputStream()
                            val chunk = ByteArray(32768)
                            var total = 0
                            while (true) {
                                val n = ins.read(chunk)
                                if (n <= 0) break
                                total += n
                                if (total > BrushPackCodec.MAX_INPUT_BYTES) {
                                    val mb = BrushPackCodec.MAX_INPUT_BYTES / (1024 * 1024)
                                    throw IllegalStateException("$name exceeds $mb MB limit")
                                }
                                buf.write(chunk, 0, n)
                            }
                            buf.toByteArray()
                        } ?: throw IllegalStateException("Could not open $name")
                    }
                    readRes.onSuccess { bytes ->
                        if (bytes.isNotEmpty()) {
                            loaded.add(name to bytes)
                        }
                    }.onFailure { err ->
                        lastErrorMsg = err.message
                    }
                }
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                lastErrorMsg = "Out of memory while reading brush file"
            } catch (t: Throwable) {
                lastErrorMsg = t.message
            } finally {
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    if (loaded.isEmpty() && !lastErrorMsg.isNullOrBlank()) {
                        Toast.makeText(this, lastErrorMsg, Toast.LENGTH_SHORT).show()
                    }
                    cb(loaded)
                }
            }
        }
    }

internal fun MainActivity.createExportBrushFileLauncher() =
    registerForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        val payload = pendingExportBrushBytes
        val fileName = pendingExportBrushName
        val mime = pendingExportBrushMime
        val cb = pendingExportBrushCallback
        pendingExportBrushBytes = null
        pendingExportBrushCallback = null
        if (uri == null || payload == null) {
            cb?.invoke(false)
            return@registerForActivityResult
        }
        val appCtx = applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                val ok = runCatching {
                    appCtx.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload)
                        out.flush()
                    } ?: error("Cannot open output stream")
                }.isSuccess
                val cachedShare = if (ok) writeBrushShareCacheFile(appCtx, fileName, payload) else null
                RenderCacheManager.postMain {
                    if (isDestroyed || isFinishing) return@postMain
                    cb?.invoke(ok)
                    if (ok) {
                        val bar = Snackbar.make(binding.root, "Saved $fileName", Snackbar.LENGTH_LONG)
                        if (cachedShare != null) {
                            bar.setAction("Share") {
                                shareBrushCacheFile(cachedShare, mime, fileName)
                            }
                        }
                        bar.show()
                    } else {
                        Toast.makeText(this, "Failed to save $fileName", Toast.LENGTH_SHORT).show()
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

internal fun MainActivity.queryUriDisplayNameImpl(context: Context, uri: Uri): String? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) name = c.getString(idx)?.takeIf { it.isNotBlank() }
            }
        }
    }
    if (name.isNullOrBlank()) {
        name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }
    if (!name.isNullOrBlank() && !name.contains('.')) {
        val mime = runCatching { context.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US)
        val ext = when {
            mime == null -> null
            mime.contains("photoshop") -> "psd"
            mime.contains("svg") -> "svg"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mime)
        }
        if (!ext.isNullOrBlank()) {
            name = "$name.$ext"
        }
    }
    return name
}

internal fun MainActivity.writeBrushShareCacheFileImpl(context: Context, fileName: String, bytes: ByteArray): File? {
    return runCatching {
        val dir = File(context.cacheDir, "shared_brushes").apply { mkdirs() }
        val safe = AppStorageManager.sanitizeFileName(fileName, "brushes.brushpack")
        val out = File(dir, safe)
        out.writeBytes(bytes)
        out
    }.getOrNull()
}

internal fun MainActivity.shareBrushCacheFileImpl(file: File, mimeType: String, title: String) {
    runCatching {
        val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(send, "Share Brushes"))
    }.onFailure {
        Toast.makeText(this, "No share app available", Toast.LENGTH_SHORT).show()
    }
}

internal fun MainActivity.requestImportBrushFilesImpl(onLoaded: (List<Pair<String, ByteArray>>) -> Unit) {
    pendingBrushImportCallback = onLoaded
    importBrushFilesLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.requestExportBrushFileImpl(
        suggestedFileName: String,
        mimeType: String,
        bytes: ByteArray,
        onSaved: (Boolean) -> Unit
    ) {
    pendingExportBrushName = suggestedFileName
    pendingExportBrushMime = mimeType
    pendingExportBrushBytes = bytes
    pendingExportBrushCallback = onSaved
    exportBrushFileLauncher.launch(suggestedFileName)
}

internal fun MainActivity.requestShareBrushBytesImpl(fileName: String, mimeType: String, bytes: ByteArray) {
    val appCtx = applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val file = writeBrushShareCacheFile(appCtx, fileName, bytes)
            RenderCacheManager.postMain {
                if (isDestroyed || isFinishing) return@postMain
                if (file != null) {
                    shareBrushCacheFile(file, mimeType, fileName)
                } else {
                    Toast.makeText(this, "Could not prepare brush file for sharing", Toast.LENGTH_SHORT).show()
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

internal fun MainActivity.createPickLayerImageLauncher() = registerForActivityResult(PickSingleRasterImageContract()) { uri ->
    val reselectId = reselectingImageLayerId
    reselectingImageLayerId = null
    if (uri != null) {
        if (reselectId != null) {
            RenderCacheManager.ioExecutor.execute {
                try {
                    val localPath = MediaImportHelper.copyUriToLocalCache(applicationContext, uri, "layer_img")
                    val dims = localPath?.let { MediaImportHelper.readBitmapDimensions(it) }
                    mainHandler.post {
                        if (isDestroyed || isFinishing) return@post
                        if (localPath == null || dims == null) {
                            Toast.makeText(this, "Please select a PNG/JPG raster image", Toast.LENGTH_SHORT).show()
                            return@post
                        }
                        val maxSide = 520f
                        val scale = min(
                            maxSide / dims.first.coerceAtLeast(1),
                            maxSide / dims.second.coerceAtLeast(1)
                        ).coerceAtMost(1f)
                        val w = (dims.first * scale).coerceAtLeast(120f)
                        val h = (dims.second * scale).coerceAtLeast(120f)
                        mutateProject(pushToHistory = true) { p ->
                            p.copy(layers = p.layers.map { l ->
                                if (l is ImageLayer && l.id == reselectId) {
                                    l.copy(
                                        uriString = localPath,
                                        width = w,
                                        height = h,
                                        cropOriginalUri = null,
                                        cropLeft = 0f,
                                        cropTop = 0f,
                                        cropRight = 1f,
                                        cropBottom = 1f,
                                        cropStraightenAngle = 0f,
                                        cropFlipH = false,
                                        cropFlipV = false
                                    )
                                } else l
                            })
                        }
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in MainActivityIoAndImport.kt", t)
}
            }
        } else {
            importMultipleLayerImages(listOf(uri))
        }
    }
}

internal fun MainActivity.createPickMultipleLayerImagesLauncher() =
    registerForActivityResult(PickMultipleRasterImagesContract()) { uris ->
        reselectingImageLayerId = null
        if (uris.isNotEmpty()) {
            importMultipleLayerImages(uris)
        }
    }

internal fun MainActivity.createImportSvgGalleryLauncher() =
    registerForActivityResult(PickSvgFromGalleryContract()) { uri ->
        if (uri != null) {
            handleImportedSvgUri(uri)
        }
    }

internal fun MainActivity.openUniversalDesignFilesPickerImpl() {
    openUniversalFilesLauncher.launch(arrayOf("*/*"))
}

internal fun MainActivity.createOpenUniversalFilesLauncher() =
    registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            openUniversalDesignUri(uri)
        }
    }

internal data class StreamedUriTempResult(
    val file: File,
    val headerBytes: ByteArray,
    val byteLength: Long,
    val displayName: String?,
    val mime: String
)

internal fun MainActivity.streamUriToTempFile(
    appCtx: Context,
    uri: Uri,
    defaultMaxBytes: Long = 64L * 1024L * 1024L
): StreamedUriTempResult {
    val displayName = queryUriDisplayName(appCtx, uri) ?: MediaImportHelper.resolveUriDisplayName(appCtx, uri)
    val lowerName = displayName?.lowercase(Locale.US).orEmpty()
    val mime = runCatching { appCtx.contentResolver.getType(uri) }.getOrNull()?.lowercase(Locale.US).orEmpty()
    val isPsdHint = lowerName.endsWith(".psd") || mime.contains("photoshop")
    val isTzHint = lowerName.endsWith(".tz") || lowerName.endsWith(".zip")
    val maxPsdBytes = 500L * 1024L * 1024L
    val maxTzBytes = 256L * 1024L * 1024L
    val knownSize = runCatching {
        appCtx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !c.isNull(idx)) c.getLong(idx) else -1L
            } else -1L
        } ?: -1L
    }.getOrDefault(-1L)
    val initialLimit = when {
        isPsdHint -> maxPsdBytes
        isTzHint -> maxTzBytes
        else -> maxPsdBytes
    }
    if (knownSize > initialLimit) {
        throw IllegalStateException("File too large (>${initialLimit / (1024L * 1024L)} MB)")
    }

    val tmpFile = File.createTempFile("tz_imp_", ".tmp", appCtx.cacheDir)
    var succeeded = false
    try {
        val headBuf = ByteArray(512)
        var headLen = 0
        var total = 0L
        var resolvedMax = when {
            isPsdHint -> maxPsdBytes
            isTzHint -> maxTzBytes
                else -> defaultMaxBytes.coerceAtLeast(16L * 1024L * 1024L)
        }
        var headerChecked = isPsdHint || isTzHint
        appCtx.contentResolver.openInputStream(uri)?.use { stream ->
            FileOutputStream(tmpFile).use { fos ->
                val chunk = ByteArray(65536)
                while (true) {
                    val read = stream.read(chunk)
                    if (read <= 0) break
                    if (headLen < headBuf.size) {
                        val copyLen = min(read, headBuf.size - headLen)
                        System.arraycopy(chunk, 0, headBuf, headLen, copyLen)
                        headLen += copyLen
                    }
                    total += read
                    if (!headerChecked && headLen >= 16) {
                        headerChecked = true
                        val headSlice = headBuf.copyOf(headLen)
                        when {
                            PsdCodec.isPsdMagicPrefix(headSlice) -> resolvedMax = maxPsdBytes
                            headLen >= 4 && headSlice[0] == 'P'.code.toByte() && headSlice[1] == 'K'.code.toByte() -> resolvedMax = maxTzBytes
                        }
                    }
                    if (total > resolvedMax) {
                        throw IllegalStateException("File too large (>${resolvedMax / (1024L * 1024L)} MB)")
                    }
                    fos.write(chunk, 0, read)
                }
            }
        } ?: throw IllegalStateException("Unable to read selected file")
        val finalHead = headBuf.copyOf(headLen)
        if (!headerChecked && finalHead.isNotEmpty()) {
            when {
                PsdCodec.isPsdMagicPrefix(finalHead) -> resolvedMax = maxPsdBytes
            }
            if (total > resolvedMax) {
                throw IllegalStateException("File too large (>${resolvedMax / (1024L * 1024L)} MB)")
            }
        }
        succeeded = true
        return StreamedUriTempResult(
            file = tmpFile,
            headerBytes = finalHead,
            byteLength = total,
            displayName = displayName,
            mime = mime
        )
    } finally {
        if (!succeeded) {
            tmpFile.delete()
        }
    }
}

