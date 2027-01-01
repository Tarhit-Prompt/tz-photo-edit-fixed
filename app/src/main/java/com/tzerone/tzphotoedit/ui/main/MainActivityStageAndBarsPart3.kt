package com.tzerone.tzphotoedit

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.ShapeTemplateCodec
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import android.text.TextUtils
import com.tzerone.tzphotoedit.MainActivity
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.ui.dialogs.ArtboardDialogs

internal fun MainActivity.renderDocumentTabsBar() {
    if (!isBindingInitialized) return
    val bar = binding.documentTabsBar
    val container = binding.documentTabsContainer

    if (documentTabs.size < 2 || isFullscreen) {
        bar.visibility = View.GONE
        return
    }

    val dark = ThemeManager.isDark(this)
    bar.visibility = View.VISIBLE
    val barBgDrawable = GradientDrawable().apply {
        setColor(ThemeManager.panelBg(dark))
    }
    val borderStrokePx = dp(1).coerceAtLeast(1)
    val borderDrawable = GradientDrawable().apply {
        setColor(ThemeManager.borderColor(dark))
    }
    bar.background = android.graphics.drawable.LayerDrawable(arrayOf(borderDrawable, barBgDrawable)).apply {
        setLayerInset(1, 0, borderStrokePx, 0, borderStrokePx)
    }
    container.removeAllViews()

    val activeBg = if (dark) Color.parseColor("#1E3A5F") else ThemeManager.accentSoftBg(false)
    val activeBorder = if (dark) Color.parseColor("#2563EB") else ThemeManager.accentPrimary(false)
    val inactiveBg = ThemeManager.cardElevatedBg(dark)
    val inactiveBorder = ThemeManager.borderColor(dark)
    val activeText = if (dark) Color.WHITE else Color.parseColor("#0F172A")
    val inactiveText = ThemeManager.textSecondary(dark)

    var activeChip: View? = null
    for (tab in documentTabs) {
        val isActive = tab.tabId == activeDocumentTabId
        val title = if (isActive) project.name else tab.project.name
        val chip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(6), dp(4))
            background = GradientDrawable().apply {
                setColor(if (isActive) activeBg else inactiveBg)
                cornerRadius = dp(8).toFloat()
                setStroke((dp(1) * (if (isActive) 1.5f else 1f)).toInt().coerceAtLeast(1), if (isActive) activeBorder else inactiveBorder)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(30)
            ).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { switchToDocumentTab(tab.tabId) }
        }

        val tv = TextView(this).apply {
            text = title.ifBlank { "Untitled" }
            textSize = 12f
            typeface = if (isActive) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (isActive) activeText else inactiveText)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(136)
            setPadding(0, 0, dp(6), 0)
        }
        chip.addView(tv)

        val btnClose = ImageView(this).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(if (isActive) activeText else inactiveText)
            setPadding(dp(3), dp(3), dp(3), dp(3))
            layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
            contentDescription = "Close Tab"
            setOnClickListener { confirmAndCloseDocumentTab(tab.tabId) }
        }
        chip.addView(btnClose)

        if (isActive) activeChip = chip
        container.addView(chip)
    }

    activeChip?.let { target ->
        bar.post {
            val scrollX = (target.left - dp(16)).coerceAtLeast(0)
            bar.smoothScrollTo(scrollX, 0)
        }
    }
}
