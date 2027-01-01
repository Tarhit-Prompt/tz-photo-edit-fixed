package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.AssetTextStyle
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.EffectsState
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt


internal fun StylesBrowserDialog.prewarmAllImpl(context: Context) {
    if (!prewarmInProgress.compareAndSet(false, true)) return
    val appCtx = context.applicationContext
    RenderCacheManager.ioExecutor.execute {
        try {
            val dark = ThemeManager.isDark(appCtx)
            val themeTag = if (dark) "d" else "l"
            val defList = cachedDefaultStylesList ?: JsonPresetCodec.referenceDefaultStyles.also {
                cachedDefaultStylesList = it
            }
            val assetList = cachedAssetStylesList ?: AssetRepository.loadTextStyles(appCtx).also {
                cachedAssetStylesList = it
            }
            val myList = cachedMyStylesList ?: JsonPresetCodec.loadMyStyles(appCtx).also {
                cachedMyStylesList = it
            }
            val bg = getOrCreateNeutralBg(appCtx, dark) ?: return@execute
            for (st in defList) {
                val key = "def_${themeTag}_${st.id}"
                if (persistentSampleCache[key] == null) {
                    val sample = st.applyTo(
                        TextLayer(
                            id = st.id,
                            name = "SAMPLE",
                            x = SAMPLE_TILE_W / 2f,
                            y = SAMPLE_TILE_H / 2f,
                            text = "SAMPLE",
                            fontSize = 46f
                        )
                    )
                    renderSampleIntoCache(appCtx, bg, key, sample)
                }
            }
            for (ast in assetList) {
                val key = "ast_${themeTag}_${ast.id}"
                if (persistentSampleCache[key] == null) {
                    val thumb = ast.thumbUri?.let { TzPhotoEditRenderer.loadBitmap(appCtx, it) }
                    if (thumb != null && !thumb.isRecycled) {
                        persistentSampleCache[key] = thumb
                    } else {
                        renderSampleIntoCache(
                            appCtx,
                            bg,
                            key,
                            ast.template.copy(
                                x = SAMPLE_TILE_W / 2f,
                                y = SAMPLE_TILE_H / 2f,
                                text = "SAMPLE",
                                fontSize = 44f
                            )
                        )
                    }
                }
            }
            for (st in myList) {
                val key = "my_${themeTag}_${st.id}_${st.hashCode()}"
                if (persistentSampleCache[key] == null) {
                    val sample = st.applyTo(
                        TextLayer(
                            id = st.id,
                            name = "SAMPLE",
                            x = SAMPLE_TILE_W / 2f,
                            y = SAMPLE_TILE_H / 2f,
                            text = "SAMPLE",
                            fontSize = 46f
                        )
                    )
                    renderSampleIntoCache(appCtx, bg, key, sample)
                }
            }
        } finally {
            prewarmInProgress.set(false)
        }
    }
}

