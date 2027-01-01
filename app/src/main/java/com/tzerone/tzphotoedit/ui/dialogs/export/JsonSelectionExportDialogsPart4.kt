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

internal fun ExportAndSizeDialogs.showExportShapeTemplatesSelectionDialogImpl(
    context: Context,
    templates: List<com.tzerone.tzphotoedit.model.SavedShapeTemplate>,
    preselectedIds: Set<String> = emptySet(),
    isNested: Boolean = true,
    fixedHeight: Int? = null,
    onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    if (templates.isEmpty()) {
        Toast.makeText(context, "No shape templates in My Templates to export", Toast.LENGTH_SHORT).show()
        return
    }
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (preselectedIds.isNotEmpty()) {
            templates.forEachIndexed { idx, tpl ->
                if (preselectedIds.contains(tpl.id)) add(idx)
            }
        }
        if (isEmpty()) {
            for (i in templates.indices) add(i)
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
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.SHAPE_TEMPLATES.folderName}/\nEach template saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == templates.size) "NONE" else "ALL"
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

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(templates.size)
    val sampleCache = ConcurrentHashMap<String, Bitmap>()
    val dismissed = AtomicBoolean(false)
    lateinit var syncSelectionUi: () -> Unit

    val previewW = 160
    val previewH = 100
    val appCtx = context.applicationContext

    fun renderTemplateMiniBitmap(key: String, tpl: com.tzerone.tzphotoedit.model.SavedShapeTemplate): Bitmap? {
        sampleCache[key]?.let { if (!it.isRecycled) return it }
        if (dismissed.get()) return null
        return runCatching {
            val bmp = Bitmap.createBitmap(previewW, previewH, Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            val availW = (previewW - 22f).coerceAtLeast(36f)
            val availH = (previewH - 18f).coerceAtLeast(36f)
            val fitScale = min(availW / tpl.width.coerceAtLeast(1f), availH / tpl.height.coerceAtLeast(1f))
            val previewLayers = if (tpl.isGroupedTemplate) {
                val cx = previewW / 2f
                val cy = previewH / 2f
                tpl.groupShapes.mapIndexed { idx, item ->
                    item.toNewShapeLayer(
                        x = cx + item.relX * fitScale,
                        y = cy + item.relY * fitScale,
                        id = "exp_${tpl.id}_$idx"
                    ).copy(
                        width = (item.width * fitScale).coerceAtLeast(8f),
                        height = (item.height * fitScale).coerceAtLeast(8f),
                        rotation = item.rotation
                    )
                }
            } else {
                val rawLayer = tpl.toNewShapeLayer(previewW / 2f, previewH / 2f, id = "exp_${tpl.id}")
                listOf(
                    rawLayer.copy(
                        width = (rawLayer.width * fitScale).coerceAtLeast(20f),
                        height = (rawLayer.height * fitScale).coerceAtLeast(20f),
                        rotation = 0f
                    )
                )
            }
            val previewProj = ProjectState(
                id = "shp_exp_preview",
                width = previewW,
                height = previewH,
                effects = EffectsState(vignetteEnabled = false),
                layers = previewLayers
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

    for ((idx, tpl) in templates.withIndex()) {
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
            layoutParams = LinearLayout.LayoutParams(dpPx(66), dpPx(42)).apply { marginEnd = dpPx(10) }
            background = GradientDrawable().apply {
                setColor(ThemeManager.panelSecondaryBg(dark))
                cornerRadius = dpPx(6).toFloat()
                setStroke(dpPx(1), ThemeManager.borderColor(dark))
            }
        }
        val cacheKey = "${tpl.id}_${idx}_${tpl.hashCode()}"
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
                val bmp = renderTemplateMiniBitmap(cacheKey, tpl) ?: return@execute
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
        val titleText = tpl.name.ifBlank { "Shape Template ${idx + 1}" }
        infoCol.addView(TextView(context).apply {
            text = titleText
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val tags = ArrayList<String>(4).apply {
            add(tpl.shapeLabel.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() })
            if (tpl.stroke.enabled) add("Stroke")
            if (tpl.shadow.enabled) add("Shadow")
            if (tpl.threeD.enabled) add("3D")
        }
        infoCol.addView(TextView(context).apply {
            text = tags.joinToString(" • ").ifBlank { "Custom shape" }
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
                val chosen = selectedIndices.sorted().map { templates[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 template first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val singleNum = (templates.indexOf(single).takeIf { it >= 0 } ?: 0) + 1
                val base = AppStorageManager.sanitizeFileName("tz_shape_template_$singleNum", "tz_shape_template")
                val content = com.tzerone.tzphotoedit.model.ShapeTemplateCodec.exportSingleTemplateJson(single)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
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
                Toast.makeText(context, "Select at least 1 template", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val tpl = templates[idx]
                val rawBase = "tz_shape_template_${idx + 1}"
                rawBase to com.tzerone.tzphotoedit.model.ShapeTemplateCodec.exportSingleTemplateJson(tpl)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/My Shape Templates/",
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
        title = "Export Shape Templates JSON",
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
        btnToggleAll.text = if (selectedIndices.size == templates.size && templates.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == templates.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in templates.indices) selectedIndices.add(i)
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
