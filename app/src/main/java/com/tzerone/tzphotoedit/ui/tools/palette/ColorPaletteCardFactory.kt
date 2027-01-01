package com.tzerone.tzphotoedit.ui.tools.palette

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

/**
 * Compact, symmetrical card factory for the Color Palette tool panel.
 * Uses a consistent 4dp/8dp spacing rhythm with 48dp minimum touch targets
 * achieved via InsetDrawable around visually slim controls.
 */
internal object ColorPaletteCardFactory {

    private fun dp(context: Context, v: Int): Int =
        (v * context.resources.displayMetrics.density).roundToInt()

    fun boxyActiveFill(dark: Boolean): Int =
        if (dark) Color.parseColor("#3A3A40") else Color.parseColor("#DCECE9")

    fun boxyActiveStroke(dark: Boolean): Int =
        if (dark) Color.parseColor("#8A8A94") else Color.parseColor("#5FA399")

    fun boxyInactiveFill(dark: Boolean): Int =
        if (dark) Color.parseColor("#262628") else ThemeManager.panelSecondaryBg(false)

    fun boxyInactiveStroke(dark: Boolean): Int =
        if (dark) Color.parseColor("#37363B") else ThemeManager.borderColor(false)

    fun boxyActiveFg(dark: Boolean): Int =
        if (dark) Color.WHITE else ThemeManager.textPrimary(false)

    fun buildPillBackground(
        context: Context,
        dark: Boolean,
        active: Boolean,
        bgColorOverride: Int? = null,
        insetHdp: Int = 2,
        insetVdp: Int = 6
    ): InsetDrawable {
        val gd = GradientDrawable().apply {
            setColor(
                bgColorOverride
                    ?: if (active) boxyActiveFill(dark) else boxyInactiveFill(dark)
            )
            cornerRadius = dp(context, 10).toFloat()
            setStroke(
                dp(context, 1),
                if (active && bgColorOverride == null) boxyActiveStroke(dark) else boxyInactiveStroke(dark)
            )
        }
        return InsetDrawable(gd, dp(context, insetHdp), dp(context, insetVdp), dp(context, insetHdp), dp(context, insetVdp))
    }

    fun createModeTabCard(
        context: Context,
        dark: Boolean,
        label: String,
        iconRes: Int,
        active: Boolean,
        onClick: () -> Unit
    ): LinearLayout {
        val fg = if (active) boxyActiveFg(dark) else ThemeManager.textSecondary(dark)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(context, 48),
                1f
            )
            background = buildPillBackground(context, dark, active, insetHdp = 2, insetVdp = 6)
            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(context, 16), dp(context, 16)).apply {
                    marginEnd = dp(context, 4)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageResource(iconRes)
                setColorFilter(fg)
            })
            addView(TextView(context).apply {
                text = label
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(fg)
            })
            setOnClickListener { onClick() }
        }
    }

    fun createBoxyActionTile(
        context: Context,
        dark: Boolean,
        label: String,
        active: Boolean,
        iconRes: Int? = null,
        onClick: () -> Unit
    ): LinearLayout {
        val fg = if (active) boxyActiveFg(dark) else ThemeManager.textPrimary(dark)
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            background = buildPillBackground(context, dark, active, insetHdp = 2, insetVdp = 6)
            setPadding(dp(context, 6), dp(context, 4), dp(context, 6), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(context, 48),
                1f
            )
            if (iconRes != null) {
                addView(ImageView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(context, 14), dp(context, 14)).apply {
                        marginEnd = dp(context, 4)
                    }
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setImageResource(iconRes)
                    setColorFilter(fg)
                })
            }
            addView(TextView(context).apply {
                text = label
                textSize = 10.2f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(fg)
            })
            setOnClickListener { onClick() }
        }
    }

    fun createBoxyChip(
        context: Context,
        dark: Boolean,
        label: String,
        active: Boolean = false,
        textColorOverride: Int? = null,
        bgColorOverride: Int? = null,
        onClick: () -> Unit
    ): TextView {
        val fg = textColorOverride ?: if (active) boxyActiveFg(dark) else ThemeManager.textPrimary(dark)
        return TextView(context).apply {
            text = label
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            isSingleLine = true
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            setTextColor(fg)
            background = buildPillBackground(context, dark, active, bgColorOverride, insetHdp = 2, insetVdp = 6)
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(context, 48)
            ).apply { marginEnd = dp(context, 4) }
            setOnClickListener { onClick() }
        }
    }

    fun createLargeSwatchView(
        context: Context,
        dark: Boolean,
        color: Int,
        selected: Boolean,
        onClick: () -> Unit
    ): View {
        val gd = GradientDrawable().apply {
            cornerRadius = dp(context, 12).toFloat()
            setColor(color)
            setStroke(
                dp(context, if (selected) 2 else 1),
                if (selected) (if (dark) Color.WHITE else ThemeManager.textPrimary(false)) else ThemeManager.borderColor(dark)
            )
        }
        return View(context).apply {
            minimumWidth = dp(context, 48)
            minimumHeight = dp(context, 48)
            layoutParams = LinearLayout.LayoutParams(dp(context, 48), dp(context, 48))
            // Visually 36x36dp centered inside a 48x48dp touch target
            background = InsetDrawable(gd, dp(context, 6), dp(context, 6), dp(context, 6), dp(context, 6))
            setOnClickListener { onClick() }
        }
    }
}
