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

internal fun ToolPanelHost.buildTextureToolUi(body: LinearLayout, sel: CanvasLayer?): Boolean {
    val hasTextureTarget = getTargetLayers().any { it is TextLayer || it is ShapeLayer || it is ImageLayer } ||
        sel is TextLayer || sel is ShapeLayer || sel is ImageLayer
    if (!hasTextureTarget) return true

    val d = isDark()
    val fg = ThemeManager.textPrimary(d)
    val fgMuted = ThemeManager.textSecondary(d)
    val mainHandler = Handler(Looper.getMainLooper())

    var lastAppliedPath: String? = when (sel) {
        is TextLayer -> sel.textureUri
        is ShapeLayer -> sel.textureUri
        else -> null
    }
    var texEnabled = when (sel) {
        is TextLayer -> sel.materialEnabled || !sel.textureUri.isNullOrBlank()
        is ShapeLayer -> sel.materialEnabled || !sel.textureUri.isNullOrBlank()
        is ImageLayer -> sel.shining.enabled
        else -> false
    }
    var texScalePct = when (sel) {
        is TextLayer -> (sel.textureScale * 100f).roundToInt().coerceIn(15, 300)
        is ShapeLayer -> (sel.textureScale * 100f).roundToInt().coerceIn(15, 300)
        else -> 100
    }
    var texOffsetXPct = when (sel) {
        is TextLayer -> sel.textureOffsetX.roundToInt().coerceIn(-100, 100)
        is ShapeLayer -> sel.textureOffsetX.roundToInt().coerceIn(-100, 100)
        else -> 0
    }
    var texOffsetYPct = when (sel) {
        is TextLayer -> sel.textureOffsetY.roundToInt().coerceIn(-100, 100)
        is ShapeLayer -> sel.textureOffsetY.roundToInt().coerceIn(-100, 100)
        else -> 0
    }
    var texRotDeg = when (sel) {
        is TextLayer -> sel.textureRotation.roundToInt().coerceIn(-180, 180)
        is ShapeLayer -> sel.textureRotation.roundToInt().coerceIn(-180, 180)
        else -> 0
    }
    var texOpacityPct = when (sel) {
        is TextLayer -> sel.textureOpacity.coerceIn(0, 100)
        is ShapeLayer -> sel.textureOpacity.coerceIn(0, 100)
        else -> 100
    }
    var texTileMode = when (sel) {
        is TextLayer -> sel.textureTileMode.ifBlank { "REPEAT" }
        is ShapeLayer -> sel.textureTileMode.ifBlank { "REPEAT" }
        else -> "REPEAT"
    }
    var texFitMode = when (sel) {
        is TextLayer -> sel.textureFitMode.ifBlank { "COVER" }
        is ShapeLayer -> sel.textureFitMode.ifBlank { "COVER" }
        else -> "COVER"
    }
    var texFlipX = when (sel) {
        is TextLayer -> sel.textureFlipX
        is ShapeLayer -> sel.textureFlipX
        else -> false
    }
    var texFlipY = when (sel) {
        is TextLayer -> sel.textureFlipY
        is ShapeLayer -> sel.textureFlipY
        else -> false
    }
    var texBrightness = when (sel) {
        is TextLayer -> sel.textureBrightness.coerceIn(-100, 100)
        is ShapeLayer -> sel.textureBrightness.coerceIn(-100, 100)
        else -> 0
    }
    var texContrast = when (sel) {
        is TextLayer -> sel.textureContrast.coerceIn(-100, 100)
        is ShapeLayer -> sel.textureContrast.coerceIn(-100, 100)
        else -> 0
    }
    var texSaturation = when (sel) {
        is TextLayer -> sel.textureSaturation.coerceIn(-100, 100)
        is ShapeLayer -> sel.textureSaturation.coerceIn(-100, 100)
        else -> 0
    }
    var texBlendMode = when (sel) {
        is TextLayer -> sel.textureBlendMode.ifBlank { "NORMAL" }
        is ShapeLayer -> sel.textureBlendMode.ifBlank { "NORMAL" }
        else -> "NORMAL"
    }
    var shineEnabled = when (sel) {
        is TextLayer -> sel.shining.enabled
        is ShapeLayer -> sel.shining.enabled
        is ImageLayer -> sel.shining.enabled
        else -> false
    }
    var shineStrength = when (sel) {
        is TextLayer -> if (sel.shining.enabled) sel.shining.intensity else 65
        is ShapeLayer -> if (sel.shining.enabled) sel.shining.intensity else 65
        is ImageLayer -> if (sel.shining.enabled) sel.shining.intensity else 65
        else -> 65
    }
    var embossOn = when (sel) {
        is TextLayer -> sel.emboss.enabled
        is ShapeLayer -> sel.emboss.enabled
        is ImageLayer -> sel.emboss.enabled
        else -> false
    }
    var activePresetId: String? = MaterialEngine.findPresetByFilePath(lastAppliedPath)?.id
    var rememberedPreset: MaterialEngine.MaterialPreset =
        MaterialEngine.builtInPresets.firstOrNull { it.id == activePresetId }
            ?: MaterialEngine.builtInPresets.first()

    var previewRefreshCallback: ((String?) -> Unit)? = null

    fun applyTextureLive(texPath: String?, tintColor: Int?, enabled: Boolean = texEnabled) {
        if (enabled && !texPath.isNullOrBlank()) {
            lastAppliedPath = texPath
        }
        val scaleFloat = (texScalePct.coerceIn(15, 300) / 100f)
        val oxFloat = texOffsetXPct.coerceIn(-100, 100).toFloat()
        val oyFloat = texOffsetYPct.coerceIn(-100, 100).toFloat()
        val rotFloat = texRotDeg.coerceIn(-180, 180).toFloat()
        val opInt = texOpacityPct.coerceIn(0, 100)
        val isMat = enabled && (activePresetId != null || shineEnabled)

        updateTargetLayersLive { layer ->
            val nextShining = if (isMat && shineEnabled && shineStrength > 0 && (texPath != null || tintColor != null)) {
                ShiningConfig(
                    enabled = true,
                    intensity = shineStrength,
                    specularBoost = (shineStrength * 0.78f).toInt().coerceIn(0, 100),
                    opacity = (45 + (shineStrength * 0.55f).toInt()).coerceIn(0, 100)
                )
            } else {
                ShiningConfig(enabled = false)
            }
            val nextEmboss: (EmbossConfig) -> EmbossConfig = { cur ->
                if (enabled && embossOn && (texPath != null || tintColor != null)) {
                    cur.copy(
                        enabled = true,
                        intensity = (40 + (shineStrength * 0.35f).toInt()).coerceIn(20, 95),
                        ambient = 42,
                        hardness = 58
                    )
                } else if (!enabled) {
                    cur.copy(enabled = false)
                } else {
                    cur
                }
            }
            when (layer) {
                is TextLayer -> layer.copy(
                    textureUri = if (enabled) texPath else null,
                    textureScale = scaleFloat,
                    textureOffsetX = oxFloat,
                    textureOffsetY = oyFloat,
                    textureRotation = rotFloat,
                    textureOpacity = opInt,
                    textureTileMode = texTileMode,
                    textureFitMode = texFitMode,
                    textureFlipX = texFlipX,
                    textureFlipY = texFlipY,
                    textureBrightness = texBrightness,
                    textureContrast = texContrast,
                    textureSaturation = texSaturation,
                    textureBlendMode = texBlendMode,
                    materialEnabled = enabled,
                    shining = nextShining,
                    emboss = nextEmboss(layer.emboss)
                )
                is ShapeLayer -> layer.copy(
                    textureUri = if (enabled) texPath else null,
                    textureScale = scaleFloat,
                    textureOffsetX = oxFloat,
                    textureOffsetY = oyFloat,
                    textureRotation = rotFloat,
                    textureOpacity = opInt,
                    textureTileMode = texTileMode,
                    textureFitMode = texFitMode,
                    textureFlipX = texFlipX,
                    textureFlipY = texFlipY,
                    textureBrightness = texBrightness,
                    textureContrast = texContrast,
                    textureSaturation = texSaturation,
                    textureBlendMode = texBlendMode,
                    materialEnabled = enabled,
                    shining = nextShining,
                    emboss = nextEmboss(layer.emboss)
                )
                is ImageLayer -> layer.copy(
                    shining = nextShining,
                    emboss = nextEmboss(layer.emboss)
                )
                else -> layer
            }
        }
        previewRefreshCallback?.invoke(if (enabled) texPath else lastAppliedPath)
    }

    fun removeTextures() {
        texEnabled = false
        activePresetId = null
        lastAppliedPath = null
        shineEnabled = false
        applyTextureLive(null, null, enabled = false)
    }

    fun selectPreset(preset: MaterialEngine.MaterialPreset) {
        rememberedPreset = preset
        activePresetId = preset.id
        texEnabled = true
        val tint = MaterialEngine.primarySwatchColor(preset)
        RenderCacheManager.ioExecutor.execute {
            val path = runCatching {
                MaterialEngine.getOrCreatePresetFile(context, preset, size = 1024)
            }.getOrNull()
            mainHandler.post {
                if (path != null) {
                    TextureHistoryStore.record(context, path)
                    applyTextureLive(path, tint, enabled = true)
                } else {
                    Toast.makeText(context, "Could not apply material", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun decodeTextureThumb(pathForThumb: String, targetSize: Int = 192): android.graphics.Bitmap? =
        decodeTextureThumbHelper(context, pathForThumb, targetSize)

    fun makeMiniPillRow(
        parent: LinearLayout,
        title: String,
        options: List<Pair<String, String>>,
        selectedValue: String,
        scrollable: Boolean = false,
        onSelect: (String) -> Unit
    ) = makeMiniPillRowHelper(fg, fgMuted, { a -> cardPillDrawable(a) }, parent, title, options, selectedValue, scrollable, onSelect)

    buildPopupShell(
        body = body,
        centerVertically = false,
        onReset = {
            texScalePct = 100
            texOffsetXPct = 0
            texOffsetYPct = 0
            texRotDeg = 0
            texOpacityPct = 100
            texTileMode = "REPEAT"
            texFitMode = "COVER"
            texFlipX = false
            texFlipY = false
            texBrightness = 0
            texContrast = 0
            texSaturation = 0
            texBlendMode = "NORMAL"
            removeTextures()
            refreshActiveTool()
        }
    ) { left ->
        lateinit var controlsContainer: LinearLayout
        val cardViews = LinkedHashMap<String, LinearLayout>()

        fun styleSwatchCard(card: LinearLayout, active: Boolean) {
            val bgCol = when {
                d && active -> Color.parseColor("#3A3A40")
                d -> Color.parseColor("#262628")
                active -> Color.parseColor("#DCECE9")
                else -> ThemeManager.cardElevatedBg(false)
            }
            val strokeCol = when {
                active && d -> Color.parseColor("#A5F3FC")
                active -> Color.parseColor("#5FA399")
                d -> Color.parseColor("#37363B")
                else -> ThemeManager.borderColor(false)
            }
            card.background = GradientDrawable().apply {
                setColor(bgCol)
                cornerRadius = dp(10).toFloat()
                setStroke(if (active) dp(2) else dp(1), strokeCol)
            }
            (card.getChildAt(1) as? TextView)?.setTextColor(fg)
        }

        fun updateSelection() {
            cardViews.forEach { (id, card) ->
                styleSwatchCard(card, active = texEnabled && id == activePresetId)
            }
        }

        // Top On/Off toggle switch
        controlsContainer = addEnabledSection(
            parent = left,
            initialEnabled = texEnabled
        ) { enabled ->
            texEnabled = enabled
            if (!enabled) {
                applyTextureLive(null, null, enabled = false)
                updateSelection()
            } else {
                val existing = lastAppliedPath
                if (!existing.isNullOrBlank()) {
                    val preset = MaterialEngine.findPresetByFilePath(existing)
                    if (preset != null) {
                        selectPreset(preset)
                    } else {
                        applyTextureLive(existing, null, enabled = true)
                    }
                } else {
                    selectPreset(rememberedPreset)
                }
                updateSelection()
            }
        }

        // Two-section mode switch: Pick Image | Templates
        var showTemplatesTab = activePresetId != null
        val tabBtnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val recentBorderUpdaters = LinkedHashMap<String, (Boolean) -> Unit>()
        fun updateRecentBorders() {
            recentBorderUpdaters.forEach { (rp, updater) ->
                updater(texEnabled && rp == lastAppliedPath)
            }
        }
        val pickImageSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (showTemplatesTab) android.view.View.GONE else android.view.View.VISIBLE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val templatesSection = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (showTemplatesTab) android.view.View.VISIBLE else android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val btnPickTab = TextView(context).apply {
            text = "Pick Image"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(4) }
        }
        val btnTemplatesTab = TextView(context).apply {
            text = "Templates"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginStart = dp(4) }
        }
        fun syncTexTabs() {
            btnPickTab.background = cardPillDrawable(!showTemplatesTab)
            btnPickTab.setTextColor(if (!showTemplatesTab) Color.WHITE else fg)
            btnTemplatesTab.background = cardPillDrawable(showTemplatesTab)
            btnTemplatesTab.setTextColor(if (showTemplatesTab) Color.WHITE else fg)
            pickImageSection.visibility = if (showTemplatesTab) android.view.View.GONE else android.view.View.VISIBLE
            templatesSection.visibility = if (showTemplatesTab) android.view.View.VISIBLE else android.view.View.GONE
        }
        btnPickTab.setOnClickListener {
            showTemplatesTab = false
            syncTexTabs()
        }
        btnTemplatesTab.setOnClickListener {
            showTemplatesTab = true
            syncTexTabs()
        }
        tabBtnRow.addView(btnPickTab)
        tabBtnRow.addView(btnTemplatesTab)
        controlsContainer.addView(tabBtnRow)

        // --- SECTION 1: Pick Image (Compact 3-column row: Add | Preview | Remove) ---
        val pickRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val pickAddWrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginEnd = dp(3) }
        }
        val pickAddCard = createProBoxyCard(
            iconRes = R.drawable.ic_add,
            label = "Add",
            active = false,
            widthDp = 72,
            heightDp = 68
        ) { onPickTextureImage() }
        pickAddCard.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(74),
            Gravity.CENTER
        )
        pickAddWrapper.addView(pickAddCard)
        pickRow.addView(pickAddWrapper)

        val previewWrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                marginStart = dp(3)
                marginEnd = dp(3)
            }
        }
        val previewCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(5), dp(5), dp(5), dp(4))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                dp(74),
                Gravity.CENTER
            )
        }
        val previewIv = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { bottomMargin = dp(3) }
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(if (d) Color.parseColor("#323236") else Color.parseColor("#E2E8F0"))
            }
        }
        val previewLabel = TextView(context).apply {
            text = "No Image"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isSingleLine = true
            includeFontPadding = false
            setTextColor(fg)
        }
        var previewLoadSeq = 0
        fun setPreviewPlaceholder() {
            previewLoadSeq++
            previewIv.colorFilter = null
            previewIv.scaleType = ImageView.ScaleType.CENTER_INSIDE
            previewIv.setImageResource(R.drawable.ic_texture)
            previewIv.setColorFilter(fgMuted)
            previewLabel.text = "No Image"
            styleSwatchCard(previewCard, active = false)
        }
        fun loadPreviewThumbnail(sourcePath: String?) {
            val cleaned = sourcePath?.takeIf { it.isNotBlank() }
            if (cleaned == null) {
                setPreviewPlaceholder()
                return
            }
            val seq = ++previewLoadSeq
            val cached = TextureToolThumbCache.get("${cleaned}_192")
            if (cached != null && !cached.isRecycled) {
                previewIv.colorFilter = null
                previewIv.scaleType = ImageView.ScaleType.CENTER_CROP
                previewIv.setImageBitmap(cached)
                previewLabel.text = "Preview"
                styleSwatchCard(previewCard, active = texEnabled)
                return
            }
            previewLabel.text = "Preview"
            styleSwatchCard(previewCard, active = texEnabled)
            RenderCacheManager.ioExecutor.execute {
                val bmp = decodeTextureThumb(cleaned, 192)
                mainHandler.post {
                    if (seq != previewLoadSeq || !previewIv.isAttachedToWindow) return@post
                    if (bmp != null && !bmp.isRecycled) {
                        previewIv.colorFilter = null
                        previewIv.scaleType = ImageView.ScaleType.CENTER_CROP
                        previewIv.setImageBitmap(bmp)
                        previewLabel.text = "Preview"
                        styleSwatchCard(previewCard, active = texEnabled)
                    } else {
                        setPreviewPlaceholder()
                    }
                }
            }
        }
        previewRefreshCallback = { path -> loadPreviewThumbnail(path) }

        val initialPreviewPath = lastAppliedPath?.takeIf { it.isNotBlank() }
            ?: when (sel) {
                is TextLayer -> sel.textureUri
                is ShapeLayer -> sel.textureUri
                else -> null
            }?.takeIf { it.isNotBlank() }
        loadPreviewThumbnail(initialPreviewPath)

        previewCard.addView(previewIv)
        previewCard.addView(previewLabel)
        previewWrapper.addView(previewCard)
        pickRow.addView(previewWrapper)

        val removeWrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(76), 1f).apply { marginStart = dp(3) }
        }
        val removeCard = createProBoxyCard(
            iconRes = R.drawable.ic_delete,
            label = "Remove",
            active = false,
            widthDp = 72,
            heightDp = 68
        ) {
            removeTextures()
            updateSelection()
            updateRecentBorders()
            setPreviewPlaceholder()
        }
        removeCard.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(74),
            Gravity.CENTER
        )
        removeWrapper.addView(removeCard)
        pickRow.addView(removeWrapper)
        pickImageSection.addView(pickRow)

        // Recently used textures strip — Templates-style cards (max 5, auto-evict oldest, close button per item)
        val recentPaths = TextureHistoryStore.load(context).take(5)
        if (recentPaths.isNotEmpty()) {
            val recentLabel = TextView(context).apply {
                text = "Recent"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(fgMuted)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(4)
                    bottomMargin = dp(6)
                }
            }
            pickImageSection.addView(recentLabel)
            val recentScroll = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            val recentRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (rp in recentPaths) {
                val isCurrent = texEnabled && rp == lastAppliedPath
                val cardWrap = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(64), dp(68)).apply { marginEnd = dp(8) }
                    isClickable = true
                    isFocusable = true
                }
                fun applyRecentCardBorder(active: Boolean) {
                    cardWrap.background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(if (d) Color.parseColor("#262628") else Color.parseColor("#F1F5F9"))
                        setStroke(
                            if (active) dp(2) else dp(1),
                            if (active) (if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399"))
                            else (if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false))
                        )
                    }
                }
                applyRecentCardBorder(isCurrent)
                recentBorderUpdaters[rp] = ::applyRecentCardBorder
                cardWrap.setOnClickListener {
                    activePresetId = MaterialEngine.findPresetByFilePath(rp)?.id
                    texEnabled = true
                    TextureHistoryStore.record(context, rp)
                    applyTextureLive(rp, null, enabled = true)
                    updateSelection()
                    updateRecentBorders()
                }
                val iv = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    ).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    background = GradientDrawable().apply {
                        cornerRadius = dp(8).toFloat()
                        setColor(if (d) Color.parseColor("#1E1E22") else Color.parseColor("#E2E8F0"))
                    }
                }
                val closeBtn = ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(2)
                        marginEnd = dp(2)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.argb(195, 24, 24, 28))
                        setStroke(dp(1), Color.argb(120, 255, 255, 255))
                    }
                    setImageResource(R.drawable.ic_close)
                    setColorFilter(Color.WHITE)
                    setPadding(dp(3), dp(3), dp(3), dp(3))
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        TextureHistoryStore.remove(context, rp)
                        recentBorderUpdaters.remove(rp)
                        recentRow.removeView(cardWrap)
                        if (recentRow.childCount == 0) {
                            recentLabel.visibility = android.view.View.GONE
                            recentScroll.visibility = android.view.View.GONE
                        }
                    }
                }
                cardWrap.addView(iv)
                cardWrap.addView(closeBtn)
                recentRow.addView(cardWrap)
                val cachedRecent = TextureToolThumbCache.get("${rp}_160")
                if (cachedRecent != null && !cachedRecent.isRecycled) {
                    iv.setImageBitmap(cachedRecent)
                } else {
                    RenderCacheManager.ioExecutor.execute {
                        val bmp = decodeTextureThumb(rp, 160)
                        mainHandler.post {
                            if (bmp != null && !bmp.isRecycled && iv.isAttachedToWindow) {
                                iv.setImageBitmap(bmp)
                            }
                        }
                    }
                }
            }
            recentScroll.addView(recentRow)
            pickImageSection.addView(recentScroll)
        }
        controlsContainer.addView(pickImageSection)

        // --- SECTION 2: Templates ---
        val cardScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(6)
            }
        }
        val cardRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
        }

        fun buildCardItem(preset: MaterialEngine.MaterialPreset): Pair<FrameLayout, LinearLayout> {
            val wrapper = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(74), dp(74)).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setPadding(dp(4), dp(5), dp(4), dp(4))
                layoutParams = FrameLayout.LayoutParams(dp(70), dp(70), Gravity.CENTER)
            }
            val swatch = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { bottomMargin = dp(3) }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                background = GradientDrawable().apply {
                    cornerRadius = dp(8).toFloat()
                    setColor(MaterialEngine.primarySwatchColor(preset))
                }
            }
            val thumb = runCatching { MaterialEngine.loadPresetThumbnail(context, preset, 160) }.getOrNull()
            if (thumb != null && !thumb.isRecycled) {
                swatch.setImageBitmap(thumb)
            } else {
                RenderCacheManager.ioExecutor.execute {
                    val loaded = runCatching { MaterialEngine.loadPresetThumbnail(context, preset, 160) }.getOrNull()
                    mainHandler.post {
                        if (loaded != null && !loaded.isRecycled && swatch.isAttachedToWindow) swatch.setImageBitmap(loaded)
                    }
                }
            }
            val tv = TextView(context).apply {
                text = preset.name
                textSize = 9.5f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                includeFontPadding = false
                setTextColor(fg)
            }
            card.addView(swatch)
            card.addView(tv)
            card.setOnClickListener {
                selectPreset(preset)
                controlsContainer.alpha = 1f
                updateSelection()
            }
            styleSwatchCard(card, active = texEnabled && activePresetId == preset.id)
            wrapper.addView(card)

            if (preset.isCustom) {
                val closeBtn = TextView(context).apply {
                    text = "×"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ThemeManager.dangerColor(d))
                        setStroke(dp(1), if (d) Color.parseColor("#262628") else Color.WHITE)
                    }
                    layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.TOP or Gravity.END)
                    setOnClickListener {
                        Dialogs.showConfirmDialog(
                            context = context,
                            title = "Remove Template",
                            message = "Are you sure you want to remove \"${preset.name}\" from your templates?",
                            confirmLabel = "Delete",
                            cancelLabel = "Cancel",
                            destructive = true
                        ) {
                            MaterialEngine.deleteCustomPreset(preset)
                            if (activePresetId == preset.id) {
                                removeTextures()
                            }
                            refreshActiveTool()
                        }
                    }
                }
                wrapper.addView(closeBtn)
            }
            return wrapper to card
        }

        val addWrapper = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(74), dp(74)).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
        }
        val addCard = createProBoxyCard(
            iconRes = R.drawable.ic_add,
            label = "Add",
            active = false,
            widthDp = 70,
            heightDp = 68
        ) {
            onPickPaletteAnalyzeImage { path ->
                if (path.isBlank()) return@onPickPaletteAnalyzeImage
                RenderCacheManager.ioExecutor.execute {
                    val saved = MaterialEngine.saveCustomMaterialFromFile(context, path)
                    mainHandler.post {
                        if (saved != null) {
                            texEnabled = true
                            activePresetId = saved.id
                            rememberedPreset = saved
                            TextureHistoryStore.record(context, saved.customFilePath)
                            applyTextureLive(saved.customFilePath, null, enabled = true)
                            refreshActiveTool()
                        } else {
                            Toast.makeText(context, "Could not save template", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        addCard.layoutParams = FrameLayout.LayoutParams(dp(70), dp(70), Gravity.CENTER)
        addWrapper.addView(addCard)
        cardRow.addView(addWrapper)

        for (preset in MaterialEngine.builtInPresets) {
            val (wrapper, card) = buildCardItem(preset)
            cardViews[preset.id] = card
            cardRow.addView(wrapper)
        }
        for (preset in MaterialEngine.loadCustomPresets(context)) {
            val (wrapper, card) = buildCardItem(preset)
            cardViews[preset.id] = card
            cardRow.addView(wrapper)
        }
        cardScroll.addView(cardRow)
        templatesSection.addView(cardScroll)
        controlsContainer.addView(templatesSection)
        syncTexTabs()

        // Tile & Fit compact pill rows
        makeMiniPillRow(
            parent = controlsContainer,
            title = "Tile Mode",
            options = listOf("REPEAT" to "Repeat", "MIRROR" to "Mirror", "CLAMP" to "Clamp"),
            selectedValue = texTileMode
        ) { v ->
            texTileMode = v
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }
        makeMiniPillRow(
            parent = controlsContainer,
            title = "Fit Mode",
            options = listOf("COVER" to "Cover", "FIT" to "Fit", "STRETCH" to "Stretch"),
            selectedValue = texFitMode
        ) { v ->
            texFitMode = v
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }

        // Flip H / Flip V row
        val flipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(6)
                bottomMargin = dp(2)
            }
        }
        val btnFlipX = TextView(context).apply {
            text = if (texFlipX) "Flip H: ON" else "Flip H"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = cardPillDrawable(texFlipX)
            setTextColor(if (texFlipX) Color.WHITE else fg)
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginEnd = dp(4) }
            setOnClickListener {
                texFlipX = !texFlipX
                text = if (texFlipX) "Flip H: ON" else "Flip H"
                background = cardPillDrawable(texFlipX)
                setTextColor(if (texFlipX) Color.WHITE else fg)
                if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                    applyTextureLive(lastAppliedPath, null, enabled = true)
                }
            }
        }
        val btnFlipY = TextView(context).apply {
            text = if (texFlipY) "Flip V: ON" else "Flip V"
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            background = cardPillDrawable(texFlipY)
            setTextColor(if (texFlipY) Color.WHITE else fg)
            layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply { marginStart = dp(4) }
            setOnClickListener {
                texFlipY = !texFlipY
                text = if (texFlipY) "Flip V: ON" else "Flip V"
                background = cardPillDrawable(texFlipY)
                setTextColor(if (texFlipY) Color.WHITE else fg)
                if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                    applyTextureLive(lastAppliedPath, null, enabled = true)
                }
            }
        }
        flipRow.addView(btnFlipX)
        flipRow.addView(btnFlipY)
        controlsContainer.addView(flipRow)

        // Transform sliders
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Scale",
            min = 15,
            max = 300,
            current = texScalePct,
            formatValue = { "$it%" }
        ) { v ->
            texScalePct = v.coerceIn(15, 300)
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Position X",
            min = -100,
            max = 100,
            current = texOffsetXPct,
            formatValue = { if (it > 0) "+$it%" else "$it%" }
        ) { v ->
            texOffsetXPct = v.coerceIn(-100, 100)
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Position Y",
            min = -100,
            max = 100,
            current = texOffsetYPct,
            formatValue = { if (it > 0) "+$it%" else "$it%" }
        ) { v ->
            texOffsetYPct = v.coerceIn(-100, 100)
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Rotation",
            min = -180,
            max = 180,
            current = texRotDeg,
            formatValue = { "${it}°" }
        ) { v ->
            texRotDeg = v.coerceIn(-180, 180)
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }
        addTzPhotoEditSlider(
            parent = controlsContainer,
            label = "Opacity",
            min = 0,
            max = 100,
            current = texOpacityPct,
            formatValue = { "$it%" }
        ) { v ->
            texOpacityPct = v.coerceIn(0, 100)
            if (texEnabled && !lastAppliedPath.isNullOrBlank()) {
                applyTextureLive(lastAppliedPath, null, enabled = true)
            }
        }

        // Blend Mode, Color Adjustments, Shine / Gloss, and 3D Emboss removed for a clean Texture tool

    }
    return true
}
