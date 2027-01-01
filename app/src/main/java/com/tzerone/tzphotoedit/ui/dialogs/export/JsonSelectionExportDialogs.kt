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

internal fun ExportAndSizeDialogs.makeSelectionBadgeImpl(context: Context, dark: Boolean, selected: Boolean): TextView {
    val sz = DialogUiHelpers.dp(context, 24)
    return TextView(context).apply {
        text = if (selected) "✓" else ""
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        layoutParams = LinearLayout.LayoutParams(sz, sz).apply {
            marginStart = DialogUiHelpers.dp(context, 10)
        }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            if (selected) {
                setColor(ThemeManager.accentPrimary(dark))
            } else {
                setColor(Color.TRANSPARENT)
                setStroke(DialogUiHelpers.dp(context, 2), ThemeManager.borderColor(dark))
            }
        }
    }
}

internal fun ExportAndSizeDialogs.updateSelectionBadgeImpl(context: Context, badge: TextView, dark: Boolean, selected: Boolean) {
    badge.text = if (selected) "✓" else ""
    badge.background = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        if (selected) {
            setColor(ThemeManager.accentPrimary(dark))
        } else {
            setColor(Color.TRANSPARENT)
            setStroke(DialogUiHelpers.dp(context, 2), ThemeManager.borderColor(dark))
        }
    }
}

internal fun ExportAndSizeDialogs.styleSelectableCardImpl(context: Context, card: LinearLayout, dark: Boolean, selected: Boolean) {
    card.background = GradientDrawable().apply {
        setColor(if (selected) ThemeManager.accentSoftBg(dark) else ThemeManager.cardElevatedBg(dark))
        cornerRadius = DialogUiHelpers.dp(context, 10).toFloat()
        setStroke(
            DialogUiHelpers.dp(context, if (selected) 2 else 1),
            if (selected) ThemeManager.accentPrimary(dark) else ThemeManager.borderColor(dark)
        )
    }
}

internal fun ExportAndSizeDialogs.showExportColorsSelectionDialogImpl(
        context: Context,
        activeColor: Int?,
        isNested: Boolean = false,
        fixedHeight: Int? = null,
        onExported: ((List<File>) -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val candidates = ArrayList<Int>().apply {
        if (activeColor != null) add(activeColor)
        for (c in JsonPresetCodec.loadCustomColors(context)) {
            if (!contains(c)) add(c)
        }
        if (isEmpty()) {
            addAll(AppDefaults.defaultColors.take(8))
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
        text = "Folder: TZ Photo Edit/${AppStorageManager.JsonFolderType.COLORS.folderName}/\nEach color saves as a separate .json file"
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

    for ((idx, col) in candidates.withIndex()) {
        val isActive = (idx == 0 && activeColor != null && col == activeColor)
        val hex = JsonPresetCodec.colorToHex(col)
        val a = Color.alpha(col)
        val r = Color.red(col)
        val g = Color.green(col)
        val b = Color.blue(col)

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
            private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = col }
            private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = dpPx(1).toFloat()
                color = ThemeManager.borderColor(dark)
            }
            override fun onDraw(canvas: Canvas) {
                val rad = min(width, height) / 2f - stroke.strokeWidth
                val cx = width / 2f
                val cy = height / 2f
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
        infoCol.addView(TextView(context).apply {
            text = if (isActive) "$hex (Active)" else hex
            textSize = 13.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(ThemeManager.textPrimary(dark))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        infoCol.addView(TextView(context).apply {
            text = "RGBA($r, $g, $b, $a) • color_${hex.removePrefix("#")}.json"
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
                val chosen = selectedIndices.sorted().map { candidates[it] }
                if (chosen.size != 1) {
                    Toast.makeText(
                        context,
                        if (chosen.isEmpty()) "Select 1 color first" else "Tap EXPORT to save ${chosen.size} separate files",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@PopupFooterAction
                }
                d.dismiss()
                val single = chosen.first()
                val hexClean = JsonPresetCodec.colorToHex(single).removePrefix("#")
                val content = JsonPresetCodec.exportSingleColorJson(single)
                val base = "color_$hexClean"
                RenderCacheManager.ioExecutor.execute {
                    try {
                        AppStorageManager.saveUniqueJsonToFolder(
                            appCtx,
                            AppStorageManager.JsonFolderType.COLORS,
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
            val chosen = selectedIndices.sorted().map { candidates[it] }
            if (chosen.isEmpty()) {
                Toast.makeText(context, "Select at least 1 color", Toast.LENGTH_SHORT).show()
                return@PopupFooterAction
            }
            d.dismiss()
            val batch = chosen.map { col ->
                val hexClean = JsonPresetCodec.colorToHex(col).removePrefix("#")
                "color_$hexClean" to JsonPresetCodec.exportSingleColorJson(col)
            }
            RenderCacheManager.ioExecutor.execute {
                try {
                    val saved = AppStorageManager.saveBatchJsonToFolder(
                        appCtx,
                        AppStorageManager.JsonFolderType.COLORS,
                        batch
                    )
                    mainHandler.post {
                        val n = if (saved.isNotEmpty()) saved.size else batch.size
                        Toast.makeText(
                            appCtx,
                            "Exported $n file(s) to TZ Photo Edit/Colors/",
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
        title = "Export Colors JSON",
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

