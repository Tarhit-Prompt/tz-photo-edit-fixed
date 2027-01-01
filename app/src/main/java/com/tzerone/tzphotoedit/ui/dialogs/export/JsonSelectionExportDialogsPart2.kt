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

internal fun ExportAndSizeDialogs.showExportGradientsSelectionDialogImpl(
        context: Context,
        activeGradient: GradientFill?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val seenSignatures = HashSet<String>()
    val candidates = ArrayList<GradientFill>().apply {
        if (activeGradient != null) {
            seenSignatures.add(JsonPresetCodec.gradToWebJson(activeGradient).toString())
            add(activeGradient)
        }
        for (g in JsonPresetCodec.loadCustomGradients(context)) {
            val sig = JsonPresetCodec.gradToWebJson(g).toString()
            if (seenSignatures.add(sig)) add(g)
        }
        if (isEmpty()) {
            for (g in AppDefaults.defaultGradients.take(6)) {
                val sig = JsonPresetCodec.gradToWebJson(g).toString()
                if (seenSignatures.add(sig)) add(g)
            }
        }
    }

    val selectedIndices = LinkedHashSet<Int>().apply {
        if (candidates.isNotEmpty()) add(0)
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
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.GRADIENTS.folderName}/\nEach gradient saves as a separate .json file"
        textSize = 11.5f
        setTextColor(ThemeManager.textSecondary(dark))
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
    })
    val btnToggleAll = TextView(context).apply {
        text = if (selectedIndices.size == candidates.size) "NONE" else "ALL"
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

    val cardRefs = ArrayList<Pair<LinearLayout, TextView>>(candidates.size)
    lateinit var syncSelectionUi: () -> Unit

    fun buildGradBaseName(grad: GradientFill, idx: Int): String {
        val firstHex = grad.stops.firstOrNull()?.color?.let { JsonPresetCodec.colorToHex(it).removePrefix("#") } ?: "000000"
        val lastHex = grad.stops.lastOrNull()?.color?.let { JsonPresetCodec.colorToHex(it).removePrefix("#") } ?: "FFFFFF"
        return "grad_${firstHex}_${lastHex}_${idx + 1}"
    }

    for ((idx, grad) in candidates.withIndex()) {
        val isActive = (idx == 0 && activeGradient != null)
        val sortedStops = grad.stops.sortedBy { it.offset }.ifEmpty { GradientFill().stops }
        val cols = if (sortedStops.size >= 2) sortedStops.map { it.color }.toIntArray() else intArrayOf(sortedStops[0].color, sortedStops[0].color)
        val pos = if (sortedStops.size >= 2) sortedStops.map { it.offset.coerceIn(0f, 1f) }.toFloatArray() else floatArrayOf(0f, 1f)

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpPx(10), dpPx(8), dpPx(12), dpPx(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dpPx(6) }
        }

        val swatch = object : View(context) {
            private val checker = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = makeCheckerShader(context) }
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dpPx(1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            private var cachedShader: Shader? = null
            private var cachedW = -1
            private var cachedH = -1
            override fun onDraw(canvas: Canvas) {
                val w = width.toFloat().coerceAtLeast(1f)
                val h = height.toFloat().coerceAtLeast(1f)
                val rad = min(w, h) / 2f - stroke.strokeWidth
                val cx = w / 2f
                val cy = h / 2f
                if (cachedShader == null || cachedW != width || cachedH != height) {
                    val sx = grad.startX
                    val sy = grad.startY
                    val ex = grad.endX
                    val ey = grad.endY
                    val x0: Float
                    val y0: Float
                    val x1: Float
                    val y1: Float
                    if (sx != null && sy != null && ex != null && ey != null) {
                        x0 = sx * w
                        y0 = sy * h
                        x1 = ex * w
                        y1 = ey * h
                    } else if (grad.type == GradientDirection.RADIAL) {
                        x0 = cx; y0 = cy; x1 = cx + rad; y1 = cy
                    } else {
                        val aRad = Math.toRadians(grad.angle.toDouble())
                        val dx = cos(aRad).toFloat()
                        val dy = sin(aRad).toFloat()
                        x0 = cx - dx * rad
                        y0 = cy - dy * rad
                        x1 = cx + dx * rad
                        y1 = cy + dy * rad
                    }
                    cachedShader = if (grad.type == GradientDirection.RADIAL) {
                        val r = hypot((x1 - x0).toDouble(), (y1 - y0).toDouble()).toFloat().coerceAtLeast(1f)
                        RadialGradient(x0, y0, r, cols, pos, Shader.TileMode.CLAMP)
                    } else {
                        LinearGradient(x0, y0, x1, y1, cols, pos, Shader.TileMode.CLAMP)
                    }
                    cachedW = width
                    cachedH = height
                }
                fill.shader = cachedShader
                canvas.drawCircle(cx, cy, rad, checker)
                canvas.drawCircle(cx, cy, rad, fill)
                canvas.drawCircle(cx, cy, rad, stroke)
            }
        }.apply {
            val sz = dpPx(36)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = dpPx(10) }
        }
        card.addView(swatch)

        val infoCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val typeTitle = if (grad.type == GradientDirection.RADIAL) "Radial Gradient" else "Linear Gradient (${grad.angle.roundToInt()}°)"
        infoCol.addView(TextView(context).apply {
            text = if (isActive) "$typeTitle (Active)" else typeTitle
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val stopsLabel = sortedStops.take(3).joinToString(" → ") { JsonPresetCodec.colorToHex(it.color) } +
            if (sortedStops.size > 3) " (+${sortedStops.size - 3})" else ""
        infoCol.addView(TextView(context).apply {
            text = "${sortedStops.size} stops • $stopsLabel"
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
    val appCtx = context.applicationContext

    val actions = ArrayList<ThemeManager.PopupFooterAction>().apply {
        if (safExporter != null) {
            add(ThemeManager.PopupFooterAction("SAVE COPY...", ThemeManager.accentBlue(dark), alignLeft = true) { d ->
                val chosenIdx = selectedIndices.sorted()
                if (chosenIdx.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosenIdx.isEmpty()) "Select 1 gradient first" else "Tap EXPORT to save ${chosenIdx.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val idx = chosenIdx.first()
                val single = candidates[idx]
                val content = JsonPresetCodec.exportSingleGradientJson(single)
                val base = buildGradBaseName(single, idx)
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.GRADIENTS,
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
                Toast.makeText(context, "Select at least 1 gradient", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosenIdx.map { idx ->
                val grad = candidates[idx]
                buildGradBaseName(grad, idx) to JsonPresetCodec.exportSingleGradientJson(grad)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.GRADIENTS,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/Gradients/",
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
        title = "Export Gradients JSON",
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
        btnToggleAll.text = if (selectedIndices.size == candidates.size && candidates.isNotEmpty()) "NONE" else "ALL"
        exportBtn?.text = "EXPORT (${selectedIndices.size})"
    }

    btnToggleAll.setOnClickListener {
        if (selectedIndices.size == candidates.size) {
            selectedIndices.clear()
        } else {
            selectedIndices.clear()
            for (i in candidates.indices) selectedIndices.add(i)
        }
        syncSelectionUi()
    }

    syncSelectionUi()
    scaffold.dialog.show()
}

