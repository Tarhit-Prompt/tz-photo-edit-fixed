package com.tzerone.tzphotoedit.ui.tools

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.switchmaterial.SwitchMaterial
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import android.os.Handler
import android.os.Looper
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.MaterialEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.EmbossConfig
import com.tzerone.tzphotoedit.model.ShiningConfig
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ReflectionConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.TextBackgroundConfig
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.TextureHistoryStore
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt


internal object TextureToolThumbCache {
    private val cache = android.util.LruCache<String, android.graphics.Bitmap>(24)

    fun get(key: String): android.graphics.Bitmap? {
        val bmp = cache.get(key)
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun put(key: String, bmp: android.graphics.Bitmap) {
        if (!bmp.isRecycled) cache.put(key, bmp)
    }
}

internal fun decodeTextureThumbHelper(context: android.content.Context, pathForThumb: String, targetSize: Int = 192): android.graphics.Bitmap? {
    val cacheKey = "${pathForThumb}_$targetSize"
    TextureToolThumbCache.get(cacheKey)?.let { return it }
    val decoded = try {
        val cleanPath = pathForThumb.removePrefix("file://")
        val boundsOpts = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        val localFile = java.io.File(cleanPath)
        if (localFile.exists() && localFile.isFile) {
            android.graphics.BitmapFactory.decodeFile(cleanPath, boundsOpts)
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
            var sample = 1
            while (boundsOpts.outWidth / (sample * 2) >= targetSize && boundsOpts.outHeight / (sample * 2) >= targetSize) {
                sample *= 2
            }
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            android.graphics.BitmapFactory.decodeFile(cleanPath, opts)
        } else {
            val uri = android.net.Uri.parse(pathForThumb)
            context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, boundsOpts)
            }
            if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) return null
            var sample = 1
            while (boundsOpts.outWidth / (sample * 2) >= targetSize && boundsOpts.outHeight / (sample * 2) >= targetSize) {
                sample *= 2
            }
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                android.graphics.BitmapFactory.decodeStream(stream, null, opts)
            }
        }
    } catch (_: OutOfMemoryError) {
        TzPhotoEditRenderer.trimMemoryCritical()
        null
    } catch (_: Throwable) {
        null
    }
    if (decoded != null && !decoded.isRecycled) {
        TextureToolThumbCache.put(cacheKey, decoded)
    }
    return decoded
}

internal fun ToolPanelHost.makeMiniPillRowHelper(
    fg: Int,
    fgMuted: Int,
    cardPillDrawable: (Boolean) -> android.graphics.drawable.Drawable,
    parent: LinearLayout,
    title: String,
    options: List<Pair<String, String>>,
    selectedValue: String,
    scrollable: Boolean = false,
    onSelect: (String) -> Unit
) {
    val labelTv = TextView(context).apply {
        text = title
        textSize = 11.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(fgMuted)
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(6)
            bottomMargin = dp(4)
        }
    }
    parent.addView(labelTv)
    val pills = LinkedHashMap<String, TextView>()
    val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            if (scrollable) LinearLayout.LayoutParams.WRAP_CONTENT else LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
    }
    fun syncPills(activeVal: String) {
        pills.forEach { (value, tv) ->
            val active = value == activeVal
            tv.background = cardPillDrawable(active)
            tv.setTextColor(if (active) Color.WHITE else fg)
        }
    }
    options.forEachIndexed { idx, (value, label) ->
        val pill = TextView(context).apply {
            text = label
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(7), dp(10), dp(7))
            layoutParams = if (scrollable) {
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(34)
                ).apply {
                    if (idx > 0) marginStart = dp(5)
                }
            } else {
                LinearLayout.LayoutParams(0, dp(34), 1f).apply {
                    if (idx > 0) marginStart = dp(4)
                }
            }
            setOnClickListener {
                syncPills(value)
                onSelect(value)
            }
        }
        pills[value] = pill
        row.addView(pill)
    }
    syncPills(selectedValue)
    if (scrollable) {
        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        hs.addView(row)
        parent.addView(hs)
    } else {
        parent.addView(row)
    }
}
