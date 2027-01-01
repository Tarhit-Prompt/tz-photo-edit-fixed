package com.tzerone.tzphotoedit.ui.tools.vector

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.ImageTraceEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.ui.tools.SliderControl
import com.tzerone.tzphotoedit.ui.tools.ToolPanelHost
import com.tzerone.tzphotoedit.ui.tools.addTzPhotoEditSlider
import com.tzerone.tzphotoedit.ui.tools.buildPopupShell
import com.tzerone.tzphotoedit.ui.tools.cardPillDrawable
import com.tzerone.tzphotoedit.ui.tools.dp
import com.tzerone.tzphotoedit.ui.tools.isDark
import com.tzerone.tzphotoedit.ui.tools.tealColor
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Clean, clutter-free offline raster-to-vector Image Trace tool panel.
 *
 * - No mini preview box, no enable/disable toggle, no Reset button, no "Apply Vector" button.
 * - Dual-source workflow: "Pick Image" (device picker) and "Select Image" (artboard ImageLayer).
 * - Renders native Bezier vector ShapeLayer(s) LIVE directly on the artboard.
 * - Tapping the side-panel Tick (✓) keeps the live traced vectors; Cross (✕) reverts cleanly.
 */
internal fun ToolPanelHost.populateImageTraceTool(
    body: LinearLayout,
    @Suppress("UNUSED_PARAMETER") proj: ProjectState
) {
    val d = isDark()
    val fg = ThemeManager.textPrimary(d)
    val sub = ThemeManager.textSecondary(d)
    val mainHandler = Handler(Looper.getMainLooper())
    val traceSeq = AtomicInteger(0)

    var options = ImageTraceEngine.TraceOptions()
    var activePreset: ImageTraceEngine.TracePreset? = null
    var sourceName: String = "Image Trace"
    var sourceUriOrPath: String = ""
    var sourcePlacement: ImageTraceEngine.TracePlacement? = null
    var decodedSource: Bitmap? = null
    var liveSessionStamp: Long = System.currentTimeMillis()
    var liveLayerIds: Set<String> = emptySet()
    var liveGroupId: String? = null
    var isAlive = true

    var pendingTraceRunnable: Runnable? = null

    var colorsSlider: SliderControl? = null
    var thresholdSlider: SliderControl? = null
    var detailSlider: SliderControl? = null
    var smoothSlider: SliderControl? = null
    var despeckleSlider: SliderControl? = null

    var colorsHolder: LinearLayout? = null
    var thresholdHolder: LinearLayout? = null

    fun safeRecycleSource() {
        val old = decodedSource
        decodedSource = null
        if (old != null && !old.isRecycled) {
            runCatching { old.recycle() }
        }
    }

    fun safeDecodeFromPathOrUri(pathOrUri: String): Bitmap? {
        if (pathOrUri.isBlank()) return null
        return try {
            val isContentUri = pathOrUri.startsWith("content://") || pathOrUri.startsWith("file://")
            val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (isContentUri) {
                val uri = Uri.parse(pathOrUri)
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOpts)
                }
            } else {
                val f = File(pathOrUri)
                if (!f.exists() || f.length() <= 0L) return null
                BitmapFactory.decodeFile(pathOrUri, boundsOpts)
            }
            val maxDim = max(boundsOpts.outWidth, boundsOpts.outHeight)
            if (maxDim <= 0) return null
            var sample = 1
            while (maxDim / sample > ImageTraceEngine.MAX_PROCESS_RES * 2) {
                sample *= 2
            }
            val decodeOpts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            if (isContentUri) {
                val uri = Uri.parse(pathOrUri)
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            } else {
                BitmapFactory.decodeFile(pathOrUri, decodeOpts)
            }
        } catch (_: Throwable) {
            null
        }
    }

    // onReset = null removes the Reset button; only side-panel Tick (✓) & Cross (✕) remain.
    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = null
    ) { left ->
        // Clean up background jobs & temporary source bitmap when panel detaches
        left.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {}
            override fun onViewDetachedFromWindow(v: View) {
                isAlive = false
                traceSeq.incrementAndGet()
                pendingTraceRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingTraceRunnable = null
                safeRecycleSource()
            }
        })

        var statusTv: TextView? = null
        var pickBtn: TextView? = null
        var selectImgBtn: TextView? = null
        val modePills = LinkedHashMap<ImageTraceEngine.TraceMode, TextView>()
        val presetPills = LinkedHashMap<ImageTraceEngine.TracePreset, TextView>()
        val scanPills = LinkedHashMap<Int, TextView>()
        var removeBgPill: TextView? = null
        var invertPill: TextView? = null

        fun syncTogglePill(tv: TextView?, active: Boolean) {
            tv ?: return
            tv.background = cardPillDrawable(active)
            tv.setTextColor(if (active) Color.WHITE else fg)
        }

        fun syncModeUi() {
            val isColor = options.mode == ImageTraceEngine.TraceMode.COLOR
            modePills.forEach { (m, tv) ->
                val active = m == options.mode
                tv.background = cardPillDrawable(active)
                tv.setTextColor(if (active) Color.WHITE else fg)
            }
            colorsHolder?.visibility = if (isColor) View.VISIBLE else View.GONE
            thresholdHolder?.visibility = if (isColor) View.GONE else View.VISIBLE
            presetPills.forEach { (p, tv) ->
                val active = p == activePreset
                tv.background = cardPillDrawable(active)
                tv.setTextColor(if (active) Color.WHITE else fg)
            }
            scanPills.forEach { (res, tv) ->
                val active = res == options.scanRes
                tv.background = cardPillDrawable(active)
                tv.setTextColor(if (active) Color.WHITE else fg)
            }
            syncTogglePill(removeBgPill, options.removeWhiteBg)
            syncTogglePill(invertPill, options.invert)
        }

        fun runLiveTraceNow() {
            if (!isAlive) return
            val src = decodedSource ?: return
            if (src.isRecycled) return
            val mySeq = traceSeq.incrementAndGet()
            val optSnapshot = options
            val nameSnapshot = sourceName
            val placementSnapshot = sourcePlacement
            statusTv?.text = "Tracing on artboard…"

            RenderCacheManager.ioExecutor.execute {
                val res = try {
                    ImageTraceEngine.traceBitmap(src, optSnapshot)
                } catch (_: Throwable) {
                    null
                }
                mainHandler.post {
                    if (!isAlive || mySeq != traceSeq.get()) return@post
                    if (res == null || res.parts.isEmpty()) {
                        statusTv?.text = "No shapes found — try adjusting Threshold or Colors"
                        return@post
                    }
                    val curProj = getProject()
                    val (updated, selIds, grpId) = ImageTraceEngine.applyTraceToProject(
                        project = curProj,
                        result = res,
                        layerBaseName = nameSnapshot,
                        placement = placementSnapshot,
                        sessionStamp = liveSessionStamp,
                        replaceLayerIds = liveLayerIds,
                        replaceGroupId = liveGroupId
                    )
                    liveLayerIds = selIds
                    liveGroupId = grpId
                    if (sourceUriOrPath.isNotBlank() && selIds.isNotEmpty()) {
                        ImageTraceEngine.rememberTraceSession(
                            ImageTraceEngine.TraceSessionRecord(
                                sourceUriOrPath = sourceUriOrPath,
                                layerBaseName = nameSnapshot,
                                options = optSnapshot,
                                placement = placementSnapshot,
                                sessionStamp = liveSessionStamp,
                                layerIds = selIds,
                                groupId = grpId
                            )
                        )
                    }
                    updateProjectLive(updated)
                    if (selIds.isNotEmpty()) {
                        onSelectLayerIds(selIds)
                    }
                    statusTv?.text = "${res.pathCount} paths · ${res.nodeCount} nodes · Live on artboard"
                }
            }
        }

        fun scheduleLiveTrace(debounceMs: Long = 0L) {
            pendingTraceRunnable?.let { mainHandler.removeCallbacks(it) }
            if (debounceMs <= 0L) {
                pendingTraceRunnable = null
                runLiveTraceNow()
                return
            }
            val r = Runnable {
                pendingTraceRunnable = null
                runLiveTraceNow()
            }
            pendingTraceRunnable = r
            mainHandler.postDelayed(r, debounceMs)
        }

        fun loadSourceAndTrace(
            uriOrPath: String,
            label: String,
            placement: ImageTraceEngine.TracePlacement?
        ) {
            statusTv?.text = "Loading image…"
            // Start a fresh live session when switching source image
            liveSessionStamp = System.currentTimeMillis()
            sourceName = label.ifBlank { "Image Trace" }
            sourceUriOrPath = uriOrPath
            sourcePlacement = placement

            RenderCacheManager.ioExecutor.execute {
                val bmp = safeDecodeFromPathOrUri(uriOrPath)
                mainHandler.post {
                    if (!isAlive) {
                        if (bmp != null && !bmp.isRecycled) runCatching { bmp.recycle() }
                        return@post
                    }
                    if (bmp == null) {
                        statusTv?.text = "Could not load selected image"
                        return@post
                    }
                    val oldSrc = decodedSource
                    decodedSource = bmp
                    if (oldSrc != null && oldSrc !== bmp && !oldSrc.isRecycled) {
                        runCatching { oldSrc.recycle() }
                    }
                    scheduleLiveTrace(0L)
                }
            }
        }

        fun showArtboardImagePicker(images: List<ImageLayer>) {
            val dlg = Dialog(context)
            dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
            val cardBg = if (d) Color.parseColor("#1E1E22") else Color.WHITE
            val itemBg = if (d) Color.parseColor("#2A2A30") else Color.parseColor("#F2F5F4")
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(14))
                background = GradientDrawable().apply {
                    setColor(cardBg)
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), ThemeManager.borderColor(d))
                }
            }
            root.addView(TextView(context).apply {
                text = "Select Artboard Image"
                textSize = 14.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(fg)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            })
            val scroll = ScrollView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            images.forEach { img ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = GradientDrawable().apply {
                        setColor(itemBg)
                        cornerRadius = dp(10).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        dlg.dismiss()
                        loadSourceAndTrace(
                            uriOrPath = img.uriString,
                            label = img.name.ifBlank { "Image Trace" },
                            placement = ImageTraceEngine.TracePlacement(
                                centerX = img.x,
                                centerY = img.y,
                                width = img.width,
                                height = img.height
                            )
                        )
                    }
                }
                row.addView(TextView(context).apply {
                    text = img.name.ifBlank { "Image Layer" }
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(fg)
                })
                row.addView(TextView(context).apply {
                    text = "${img.width.roundToInt()} × ${img.height.roundToInt()} px"
                    textSize = 10.5f
                    setTextColor(sub)
                })
                list.addView(row)
            }
            scroll.addView(list)
            root.addView(scroll)
            dlg.setContentView(root)
            dlg.window?.apply {
                setBackgroundDrawableResource(android.R.color.transparent)
                setLayout((context.resources.displayMetrics.widthPixels * 0.84f).roundToInt(), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            dlg.show()
        }

        // Top dual-source row: Pick Image + Select Image
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }

        pickBtn = TextView(context).apply {
            text = "Pick Image"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(tealColor())
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(5)
            }
            setOnClickListener {
                onPickPaletteAnalyzeImage { path ->
                    if (path.isBlank()) return@onPickPaletteAnalyzeImage
                    val base = runCatching { File(path).nameWithoutExtension }.getOrNull()
                        ?.takeIf { it.isNotBlank() } ?: "Image Trace"
                    loadSourceAndTrace(uriOrPath = path, label = base, placement = null)
                }
            }
        }

        selectImgBtn = TextView(context).apply {
            text = "Select Image"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(fg)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#2A2A2E") else Color.parseColor("#EDF1F0"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), ThemeManager.borderColor(d))
            }
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(5)
            }
            setOnClickListener {
                val curProj = getProject()
                val selImg = getSelectedLayer() as? ImageLayer
                if (selImg != null && selImg.uriString.isNotBlank()) {
                    loadSourceAndTrace(
                        uriOrPath = selImg.uriString,
                        label = selImg.name.ifBlank { "Image Trace" },
                        placement = ImageTraceEngine.TracePlacement(
                            centerX = selImg.x,
                            centerY = selImg.y,
                            width = selImg.width,
                            height = selImg.height
                        )
                    )
                    return@setOnClickListener
                }
                val artboardImages = curProj.layers
                    .filterIsInstance<ImageLayer>()
                    .filter { it.uriString.isNotBlank() }
                    .asReversed()
                when {
                    artboardImages.isEmpty() -> {
                        Toast.makeText(context, "No image found on artboard. Use Pick Image first.", Toast.LENGTH_SHORT).show()
                    }
                    artboardImages.size == 1 -> {
                        val img = artboardImages.first()
                        loadSourceAndTrace(
                            uriOrPath = img.uriString,
                            label = img.name.ifBlank { "Image Trace" },
                            placement = ImageTraceEngine.TracePlacement(
                                centerX = img.x,
                                centerY = img.y,
                                width = img.width,
                                height = img.height
                            )
                        )
                    }
                    else -> showArtboardImagePicker(artboardImages)
                }
            }
        }
        topRow.addView(pickBtn)
        topRow.addView(selectImgBtn)
        left.addView(topRow)

        // Compact status badge (replaces bulky mini preview box)
        statusTv = TextView(context).apply {
            text = "Pick or select an image to trace live on artboard"
            textSize = 10.6f
            setTextColor(sub)
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(if (d) Color.parseColor("#1B1B1F") else Color.parseColor("#F4F7F6"))
                cornerRadius = dp(8).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        left.addView(statusTv)

        // Mode row: Color / B&W
        val modeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        for (m in ImageTraceEngine.TraceMode.values()) {
            val pill = TextView(context).apply {
                text = m.label
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(7), dp(10), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (m == ImageTraceEngine.TraceMode.COLOR) dp(4) else 0
                    marginStart = if (m == ImageTraceEngine.TraceMode.BW) dp(4) else 0
                }
                setOnClickListener {
                    if (options.mode == m) return@setOnClickListener
                    activePreset = null
                    options = options.copy(mode = m)
                    syncModeUi()
                    scheduleLiveTrace(0L)
                }
            }
            modePills[m] = pill
            modeRow.addView(pill)
        }
        left.addView(modeRow)

        // Presets horizontal strip
        val presetScroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (p in ImageTraceEngine.TracePreset.values()) {
            val pill = TextView(context).apply {
                text = p.label
                textSize = 10.8f
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(10), dp(6), dp(10), dp(6))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(5) }
                setOnClickListener {
                    activePreset = p
                    options = options.copy(
                        mode = p.mode,
                        colors = p.colors,
                        threshold = p.threshold,
                        detail = p.detail,
                        smoothness = p.smoothness,
                        despeckle = p.despeckle,
                        scanRes = p.scanRes,
                        removeWhiteBg = p.removeWhiteBg
                    )
                    colorsSlider?.setValue(options.colors)
                    thresholdSlider?.setValue(options.threshold)
                    detailSlider?.setValue(options.detail)
                    smoothSlider?.setValue(options.smoothness)
                    despeckleSlider?.setValue(options.despeckle)
                    syncModeUi()
                    scheduleLiveTrace(0L)
                }
            }
            presetPills[p] = pill
            presetRow.addView(pill)
        }
        presetScroll.addView(presetRow)
        left.addView(presetScroll)

        // Colors slider (Color mode)
        val cHolder = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        colorsSlider = addTzPhotoEditSlider(
            parent = cHolder,
            label = "Colors",
            min = 2,
            max = 32,
            current = options.colors,
            formatValue = { "$it" },
            onStopTracking = { scheduleLiveTrace(0L) }
        ) { v ->
            activePreset = null
            options = options.copy(colors = v.coerceIn(2, 32))
            syncModeUi()
            scheduleLiveTrace(140L)
        }
        colorsHolder = cHolder
        left.addView(cHolder)

        // Threshold slider (B&W mode)
        val tHolder = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        thresholdSlider = addTzPhotoEditSlider(
            parent = tHolder,
            label = "Threshold",
            min = 10,
            max = 245,
            current = options.threshold,
            formatValue = { "$it" },
            onStopTracking = { scheduleLiveTrace(0L) }
        ) { v ->
            activePreset = null
            options = options.copy(threshold = v.coerceIn(10, 245))
            syncModeUi()
            scheduleLiveTrace(120L)
        }
        thresholdHolder = tHolder
        left.addView(tHolder)

        // Detail slider
        detailSlider = addTzPhotoEditSlider(
            parent = left,
            label = "Detail",
            min = 0,
            max = 100,
            current = options.detail,
            formatValue = { "$it%" },
            onStopTracking = { scheduleLiveTrace(0L) }
        ) { v ->
            activePreset = null
            options = options.copy(detail = v.coerceIn(0, 100))
            syncModeUi()
            scheduleLiveTrace(140L)
        }

        // Smoothing slider
        smoothSlider = addTzPhotoEditSlider(
            parent = left,
            label = "Smoothing",
            min = 0,
            max = 100,
            current = options.smoothness,
            formatValue = { "$it%" },
            onStopTracking = { scheduleLiveTrace(0L) }
        ) { v ->
            activePreset = null
            options = options.copy(smoothness = v.coerceIn(0, 100))
            syncModeUi()
            scheduleLiveTrace(120L)
        }

        // Despeckle slider
        despeckleSlider = addTzPhotoEditSlider(
            parent = left,
            label = "Despeckle",
            min = 0,
            max = 60,
            current = options.despeckle,
            formatValue = { "$it" },
            onStopTracking = { scheduleLiveTrace(0L) }
        ) { v ->
            activePreset = null
            options = options.copy(despeckle = v.coerceIn(0, 60))
            syncModeUi()
            scheduleLiveTrace(140L)
        }

        // Scan quality row
        val scanLabel = TextView(context).apply {
            text = "Scan Quality"
            textSize = 10.6f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(sub)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(4) }
        }
        left.addView(scanLabel)

        val scanRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(6) }
        }
        val scanLevels = listOf(384, 512, 768, 1080)
        scanLevels.forEachIndexed { idx, res ->
            val pill = TextView(context).apply {
                text = "$res"
                textSize = 10.2f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(6), dp(4), dp(6))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx < scanLevels.lastIndex) marginEnd = dp(4)
                }
                setOnClickListener {
                    if (options.scanRes == res) return@setOnClickListener
                    activePreset = null
                    options = options.copy(scanRes = res)
                    syncModeUi()
                    scheduleLiveTrace(0L)
                }
            }
            scanPills[res] = pill
            scanRow.addView(pill)
        }
        left.addView(scanRow)

        // Quick option pills: Remove White BG + Invert
        val toggleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(2); bottomMargin = dp(2) }
        }
        removeBgPill = TextView(context).apply {
            text = "Remove White BG"
            textSize = 10.8f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(4)
            }
            setOnClickListener {
                activePreset = null
                options = options.copy(removeWhiteBg = !options.removeWhiteBg)
                syncModeUi()
                scheduleLiveTrace(0L)
            }
        }
        invertPill = TextView(context).apply {
            text = "Invert"
            textSize = 10.8f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(7), dp(8), dp(7))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(4)
            }
            setOnClickListener {
                activePreset = null
                options = options.copy(invert = !options.invert)
                syncModeUi()
                scheduleLiveTrace(0L)
            }
        }
        toggleRow.addView(removeBgPill)
        toggleRow.addView(invertPill)
        left.addView(toggleRow)

        syncModeUi()

        // Re-editable Image Trace: restore prior session if user selected a traced shape/group
        val initialSel = getSelectedLayer()
        val existingTrace = ImageTraceEngine.lookupTraceSession(initialSel?.groupId, initialSel?.id)
        if (existingTrace != null && existingTrace.sourceUriOrPath.isNotBlank()) {
            options = existingTrace.options
            sourceName = existingTrace.layerBaseName
            sourceUriOrPath = existingTrace.sourceUriOrPath
            sourcePlacement = existingTrace.placement
            liveSessionStamp = existingTrace.sessionStamp
            liveLayerIds = existingTrace.layerIds
            liveGroupId = existingTrace.groupId
            colorsSlider?.setValue(options.colors)
            thresholdSlider?.setValue(options.threshold)
            detailSlider?.setValue(options.detail)
            smoothSlider?.setValue(options.smoothness)
            despeckleSlider?.setValue(options.despeckle)
            syncModeUi()
            statusTv?.text = "Editing existing trace — adjust sliders to refine"
            RenderCacheManager.ioExecutor.execute {
                val bmp = safeDecodeFromPathOrUri(existingTrace.sourceUriOrPath)
                mainHandler.post {
                    if (!isAlive) {
                        if (bmp != null && !bmp.isRecycled) runCatching { bmp.recycle() }
                        return@post
                    }
                    if (bmp != null) {
                        decodedSource = bmp
                    }
                }
            }
        } else if (initialSel is ImageLayer && initialSel.uriString.isNotBlank()) {
            loadSourceAndTrace(
                uriOrPath = initialSel.uriString,
                label = initialSel.name.ifBlank { "Image Trace" },
                placement = ImageTraceEngine.TracePlacement(
                    centerX = initialSel.x,
                    centerY = initialSel.y,
                    width = initialSel.width,
                    height = initialSel.height
                )
            )
        }
    }
}
