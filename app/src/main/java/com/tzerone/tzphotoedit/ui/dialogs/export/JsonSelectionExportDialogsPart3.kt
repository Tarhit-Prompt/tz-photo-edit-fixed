package com.tzerone.tzphotoedit.ui.dialogs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppDefaults
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun ExportAndSizeDialogs.showExportTextStylesSelectionDialogImpl(
        context: Context,
        styles: List<SavedTextStyle>,
        preselectedIds: Set<String> = emptySet(),
        isNested: Boolean = true,
    fixedHeight: Int? = null,
    onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    if (styles.isEmpty()) {
        Toast.makeText(context, "No styles in My Styles to export", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (preselectedIds.isNotEmpty()) {
            styles.forEachIndexed { idx, st ->
                if (preselectedIds.contains(st.id)) add(idx)
            }
        }
        if (isEmpty()) {
            for (i in styles.indices) add(i)
        }
    }

    val targetHeight = fixedHeight ?: ThemeManager.standardPopupDialogHeight(context)
    val root = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val topBar = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, 0, 0, dpPx(8))
    }
    topBar.addView(TextView(context).apply {
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.TEXT_STYLES.folderName}/\nEach style saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == styles.size) "NONE" else "ALL"
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(ThemeManager.accentPrimary(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(12), dpPx(6), dpPx(12), dpPx(6))
    }
    topBar.addView(btnToggleAll)
    root.addView(topBar)

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    scroll.addView(listCol)
    root.addView(scroll)

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(styles.size)
    val sampleCache = ConcurrentHashMap<String, Bitmap>()
    val dismissed = AtomicBoolean(false)
    lateinit var syncSelectionUi: () -> Unit

    val previewW = 160
    val previewH = 80
    val appCtx = context.applicationContext

    fun renderStyleMiniBitmap(key: String, st: SavedTextStyle): Bitmap? {
        sampleCache[key]?.let { if (!it.isRecycled) return it }
        if (dismissed.get()) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            var fitLayer = st.applyTo(
                TextLayer(
                    id = st.id,
                    name = "Aa",
                    x = previewW / 2f,
                    y = previewH / 2f,
                    text = "Aa",
                    fontSize = 36f
                )
            )
            var (nw, nh) = TzPhotoEditRenderer.measureTextBounds(fitLayer, appCtx)
            val availW = (previewW - 20f).coerceAtLeast(48f)
            val availH = (previewH - 16f).coerceAtLeast(28f)
            if (nw > availW || nh > availH) {
                val fitScale = min(availW / nw.coerceAtLeast(1f), availH / nh.coerceAtLeast(1f))
                fitLayer = fitLayer.copy(fontSize = (fitLayer.fontSize * fitScale).coerceAtLeast(14f))
                val measured = TzPhotoEditRenderer.measureTextBounds(fitLayer, appCtx)
                nw = measured.first
                nh = measured.second
            }
            val previewProj = ProjectState(
                id = "sty_exp_preview",
                width = previewW,
                height = previewH,
                effects = EffectsState(vignetteEnabled = false),
                layers = listOf(fitLayer.copy(width = nw, height = nh))
            )
            TzPhotoEditRenderer.renderProject(appCtx, c, previewProj, skipTransparentBg = true)
            if (dismissed.get()) {
                if (!bmp.isRecycled) bmp.recycle()
                null
            } else {
                sampleCache[key] = bmp
                bmp
            }
        }.getOrNull()
    }

    for ((idx, st) in styles.withIndex()) {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val previewFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dpPx(66), dpPx(38)).apply { marginEnd = dpPx(10) }
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dpPx(6).toFloat()
                setStroke(dpPx(1), ThemeManager.borderColor(dark))
            }
        }
        val cacheKey = "${st.id}_${idx}_${st.hashCode()}"
        val ivPreview = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
            tag = cacheKey
        }
        previewFrame.addView(ivPreview)
        card.addView(previewFrame)

        RenderCacheManager.renderExecutor.execute {
            try {
                if (dismissed.get()) return@execute
                val bmp = renderStyleMiniBitmap(cacheKey, st) ?: return@execute
                ivPreview.post {
                    if (!dismissed.get() && ivPreview.tag == cacheKey && !bmp.isRecycled) {
                        ivPreview.setImageBitmap(bmp)
                    }
                }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in JsonSelectionExportDialogs.kt", t)
}
        }

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val styleTitle = "Text Style ${idx + 1}"
        infoCol.addView(TextView(context).apply {
            text = styleTitle
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tags = ArrayList<String>(4).apply {
            if (st.fontName.isNotBlank()) add(st.fontName.substringAfterLast('/'))
            if (st.stroke.enabled) add("Stroke")
            if (st.shadow.enabled) add("Shadow")
            if (st.threeD.enabled) add("3D")
        }
        infoCol.addView(TextView(context).apply {
            text = tags.joinToString(" • ").ifBlank { "Custom style" }
            textSize = 11f
            setTextColor(ThemeManager.textSecondary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(infoCol)

        val badge = makeSelectionBadge(context, dark, selectedIndices.contains(idx))
        card.addView(badge)
        styleSelectableCard(context, card, dark, selectedIndices.contains(idx))
        card.setOnClickListener {
            if (!selectedIndices.add(idx)) selectedIndices.remove(idx)
            syncSelectionUi()
        }
        cardRefs.add(card to badge)
        listCol.addView(card)
    }

    val safExporter = AppStorageManager.JsonBridge.requestSystemExportJson
    val mainHandler = Handler(Looper.getMainLooper())

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosen = selectedIndices.sorted().map { styles[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 style first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val singleNum = (styles.indexOf(single).takeIf { it >= 0 } ?: 0) + 1
                val base = AppStorageManager.sanitizeFileName("tz_style_$singleNum", "tz_style")
                val content = JsonPresetCodec.exportSingleStyleJson(single)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.TEXT_STYLES,
                            base,
                            content
                        )
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                    } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in JsonSelectionExportDialogs.kt", t)
}
                }
                safExporter("$base.json", content)
            })
        }
        add(ThemeManager.PopupFooterAction("CANCEL", ThemeManager.accentPrimary(dark)) { d ->
            d.dismiss()
        })
        add(ThemeManager.PopupFooterAction("EXPORT (${selectedIndices.size})", ThemeManager.accentPrimary(dark)) { d ->
            val chosenIdx = selectedIndices.sorted()
            if (chosenIdx.isEmpty()) {
                Toast.makeText(context, "Select at least 1 style", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val st = styles[idx]
                val rawBase = "tz_style_${idx + 1}"
                rawBase to JsonPresetCodec.exportSingleStyleJson(st)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.TEXT_STYLES,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/My Text Styles/",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (isUiAlive(context)) onExported?.invoke(saved)
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in JsonSelectionExportDialogs.kt", t)
}
            }
        })
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = context,
        title = "Export Text Styles JSON",
        isNested = isNested,
        fixedHeight = targetHeight,
        scrollableFixedBody = false,
        footerActions = actions
    ) { body, _ ->
        body.addView(root)
    }

    val exportBtn = (0 until scaffold.footerRow.childCount)
        .map { scaffold.footerRow.getChildAt(it) }
        .filterIsInstance<TextView>()
        .lastOrNull()

    syncSelectionUi = {
        cardRefs.forEachIndexed { idx, (card, badge) ->
            val sel = selectedIndices.contains(idx)
            styleSelectableCard(context, card, dark, sel)
            updateSelectionBadge(context, badge, dark, sel)
        }
        btnToggleAll.text = if (selectedIndices.size == styles.size && styles.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == styles.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in styles.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    scaffold.dialog.setOnDismissListener {
        dismissed.set(true)
        sampleCache.clear()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}

