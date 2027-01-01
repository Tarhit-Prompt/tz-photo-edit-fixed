package com.tzerone.tzphotoedit.ui.tools

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.min

internal fun ToolPanelHost.buildCompactSliderBar(
    label: String,
    min: Int,
    max: Int,
    current: Int,
    defaultVal: Int,
    formatValue: (Int) -> String,
    onLiveChange: (Int) -> Unit,
    onStopTracking: (() -> Unit)? = null,
    compactInline: Boolean = false
): LinearLayout {
    val d = isDark()
    val accent = Color.parseColor("#2F6BFF")
    val row = LinearLayout(context).apply {
        orientation = if (compactInline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(if (compactInline) 0 else 2), dp(4), dp(if (compactInline) 0 else 2))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.MATCH_PARENT
        )
    }

    val tvLabel = TextView(context).apply {
        text = label
        textSize = if (compactInline) 11f else 11.5f
        setTextColor(ThemeManager.textSecondary(d))
        if (!compactInline) {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        } else {
            setPadding(dp(2), 0, dp(6), 0)
        }
    }
    val tvVal = TextView(context).apply {
        text = formatValue(current.coerceIn(min, max))
        textSize = if (compactInline) 11.5f else 12f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accent)
        if (compactInline) {
            setPadding(dp(4), 0, dp(2), 0)
        }
    }
    if (!compactInline) {
        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(2))
        }
        headerRow.addView(tvLabel)
        headerRow.addView(tvVal)
        row.addView(headerRow)
    }

    val ctrlRow = if (compactInline) row else LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val range = (max - min).coerceAtLeast(1)
    var valueState = current.coerceIn(min, max)
    var programmaticSync = false
    val coalescer = RenderCacheManager.VsyncCoalescer<Int> { emitted ->
        onLiveChange(emitted)
    }

    row.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            coalescer.cancel()
        }
    })

    val seek = SeekBar(context).apply {
        this.max = range
        this.progress = valueState - min
        minimumHeight = 0
        thumbTintList = ColorStateList.valueOf(accent)
        progressTintList = ColorStateList.valueOf(accent)
        progressBackgroundTintList = ColorStateList.valueOf(ThemeManager.seekTrackColor(d))
        layoutParams = LinearLayout.LayoutParams(0, dp(26), 1f)
    }

    val btnMinus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_minus)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = (valueState - 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnPlus = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28))
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_plus_simple)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = (valueState + 1).coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    val btnResetVal = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(4) }
        background = ThemeManager.circleButtonDrawable(context, d)
        ThemeManager.styleOutlineCircleView(this)
        setImageResource(R.drawable.ic_reset)
        setColorFilter(ThemeManager.textPrimary(d))
        setPadding(dp(6), dp(6), dp(6), dp(6))
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setOnClickListener {
            coalescer.cancel()
            val next = defaultVal.coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    tvVal.setOnClickListener {
        com.tzerone.tzphotoedit.ui.tools.showManualSliderInputDialog(context, label, min, max, valueState) { entered ->
            coalescer.cancel()
            val next = entered.coerceIn(min, max)
            valueState = next
            programmaticSync = true
            seek.progress = next - min
            programmaticSync = false
            tvVal.text = formatValue(next)
            onLiveChange(next)
            onStopTracking?.invoke()
        }
    }

    seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
            if (programmaticSync) return
            val v = min + progress
            valueState = v
            tvVal.text = formatValue(v)
            if (fromUser) coalescer.post(v)
        }
        override fun onStartTrackingTouch(sb: SeekBar?) {
            sb?.parent?.requestDisallowInterceptTouchEvent(true)
            RenderCacheManager.setInteractiveDrag(true)
        }
        override fun onStopTrackingTouch(sb: SeekBar?) {
            sb?.parent?.requestDisallowInterceptTouchEvent(false)
            coalescer.flush()
            tvVal.text = formatValue(valueState)
            RenderCacheManager.setInteractiveDrag(false)
            onStopTracking?.invoke()
        }
    })

    if (compactInline) {
        ctrlRow.addView(tvLabel)
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(tvVal)
        ctrlRow.addView(btnResetVal)
    } else {
        ctrlRow.addView(btnMinus)
        ctrlRow.addView(seek)
        ctrlRow.addView(btnPlus)
        ctrlRow.addView(btnResetVal)
        row.addView(ctrlRow)
    }
    return row
}

internal fun ToolPanelHost.styleStripTile(tile: LinearLayout, active: Boolean, enabled: Boolean = true) {
    val d = isDark()
    val actFill = if (d) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")
    val actStroke = if (d) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")
    val offFill = if (d) Color.parseColor("#262628") else ThemeManager.cardBg(false)
    val offStroke = if (d) Color.parseColor("#37363B") else ThemeManager.borderColor(false)
    val inactiveTint = ThemeManager.iconInactive(d)
    val activeTint = if (d) Color.WHITE else ThemeManager.textPrimary(false)
    tile.alpha = if (enabled) 1f else 0.4f
    tile.isEnabled = enabled
    tile.isClickable = enabled
    tile.background = GradientDrawable().apply {
        setColor(if (active) actFill else offFill)
        cornerRadius = dp(10).toFloat()
        setStroke(dp(1), if (active) actStroke else offStroke)
    }
    (tile.getChildAt(0) as? ImageView)?.setColorFilter(if (active) activeTint else inactiveTint)
    (tile.getChildAt(1) as? TextView)?.apply {
        setTextColor(if (active) activeTint else inactiveTint)
        typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }
}

internal fun ToolPanelHost.buildStripTile(
    iconRes: Int,
    label: String,
    active: Boolean,
    enabled: Boolean = true,
    onClick: () -> Unit
): LinearLayout {
    val tile = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        minimumWidth = dp(70)
        setPadding(dp(10), dp(6), dp(10), dp(6))
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(60)
        ).apply { marginEnd = dp(6) }

        addView(ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(22), dp(22))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        })
        addView(TextView(context).apply {
            text = label
            textSize = 10.5f
            isSingleLine = true
            maxLines = 1
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        })
        setOnClickListener {
            if (isEnabled) onClick()
        }
    }
    styleStripTile(tile, active, enabled)
    return tile
}
