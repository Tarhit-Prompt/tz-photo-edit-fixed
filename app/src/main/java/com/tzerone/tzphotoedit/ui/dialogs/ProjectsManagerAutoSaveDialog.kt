package com.tzerone.tzphotoedit.ui.dialogs

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import androidx.core.content.FileProvider
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.ui.ThemeManager
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt


internal fun ProjectsManagerDialogs.showAutoSaveHistoryDialogImpl(
    context: Context,
    onRestoreProject: (ProjectState) -> Unit,
    onSwitchToProjects: (() -> Unit)? = null
) {
    if (!isUiAlive(context)) return
    val dark = ThemeManager.isDark(context)
    val dp = context.resources.displayMetrics.density
    fun dpPx(v: Int) = (v * dp).roundToInt()

    val timeFmt = SimpleDateFormat("MMM dd, hh:mm:ss a", Locale.getDefault())
    val accentTeal = ThemeManager.accentPrimary(dark)
    val cornerRad = dpPx(14).toFloat()
    val fixedDialogHeight = ThemeManager.standardPopupDialogHeight(context)

    val root = FrameLayout(context).apply {
        background = GradientDrawable().apply {
            setColor(ThemeManager.cardBg(dark))
            cornerRadius = cornerRad
        }
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, cornerRad)
            }
        }
    }
    val contentCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }
    root.addView(contentCol)

    val header = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(ThemeManager.panelSecondaryBg(dark))
        setPadding(dpPx(14), dpPx(10), dpPx(14), dpPx(10))
    }
    val titleCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        addView(TextView(context).apply {
            text = context.getString(R.string.auto_save_history)
            textSize = 16.5f
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textPrimary(dark))
        })
        addView(TextView(context).apply {
            text = "TZ Photo Edit/Auto Save (Max 10 • 5s rolling)"
            textSize = 11f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(ThemeManager.textSecondary(dark))
        })
    }
    val btnClearAll = TextView(context).apply {
        text = "Clear All"
        textSize = 12f
        typeface = Typeface.DEFAULT_BOLD
        isSingleLine = true
        maxLines = 1
        setTextColor(ThemeManager.dangerColor(dark))
        background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
        setPadding(dpPx(10), dpPx(6), dpPx(10), dpPx(6))
        visibility = View.GONE
    }
    header.addView(titleCol)

    var dialogRef: Dialog? = null
    if (onSwitchToProjects != null) {
        val tint = ThemeManager.accentBlue(dark)
        val btnProjects = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ThemeManager.pillDrawable(context, dark, active = false, radiusDp = 8)
            setPadding(dpPx(9), dpPx(6), dpPx(10), dpPx(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dpPx(6) }
            addView(ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(15), dpPx(15)).apply { marginEnd = dpPx(4) }
                setImageResource(R.drawable.ic_folder)
                setColorFilter(tint)
            })
            addView(TextView(context).apply {
                text = "Projects"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                isSingleLine = true
                maxLines = 1
                setTextColor(tint)
            })
            setOnClickListener {
                val d = dialogRef
                if (d != null && d.isShowing) {
                    d.window?.setWindowAnimations(0)
                    d.dismiss()
                }
                Handler(Looper.getMainLooper()).post {
                    if (!isUiAlive(context)) return@post
                    onSwitchToProjects()
                }
            }
        }
        header.addView(btnProjects)
    }
    header.addView(btnClearAll)
    contentCol.addView(header)

    contentCol.addView(View(context).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
        setBackgroundColor(ThemeManager.dividerColor(dark))
    })

    val scroll = ScrollView(context).apply {
        overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        )
    }
    val listCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dpPx(12), dpPx(10), dpPx(12), dpPx(10))
    }
    scroll.addView(listCol)
    contentCol.addView(scroll)

    contentCol.addView(View(context).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(1))
        setBackgroundColor(ThemeManager.dividerColor(dark))
    })
    val footer = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dpPx(54)
        )
        setBackgroundColor(ThemeManager.cardBg(dark))
        setPadding(dpPx(16), 0, dpPx(16), 0)
    }
    val footerSpacer = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
    }
    val btnCancel = TextView(context).apply {
        text = context.getString(R.string.cancel).uppercase(Locale.getDefault())
        textSize = 13.5f
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(accentTeal)
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        setPadding(dpPx(14), dpPx(8), dpPx(8), dpPx(8))
    }
    footer.addView(footerSpacer)
    footer.addView(btnCancel)
    contentCol.addView(footer)

    if (dark) {
        root.addView(View(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            isClickable = false
            isFocusable = false
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = cornerRad
                setStroke(dpPx(1), ThemeManager.dividerColor(true))
            }
        })
    }

    var dismissed = false
    var loadGen = 0
    val popupW = ThemeManager.standardPopupWidth(context)
    val dialog = Dialog(context).apply {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(root, ViewGroup.LayoutParams(popupW, fixedDialogHeight))
    }
    dialogRef = dialog
    btnCancel.setOnClickListener { dialog.dismiss() }
    dialog.setOnDismissListener {
        dismissed = true
        loadGen++
    }

    lateinit var rebuildListAsync: () -> Unit

    fun renderEntries(gen: Int, entries: List<AppStorageManager.AutoSaveEntry>) {
        if (dismissed || gen != loadGen || !dialog.isShowing || !isUiAlive(context)) return
        listCol.animate().cancel()
        listCol.alpha = 1f
        listCol.removeAllViews()
        btnClearAll.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        if (entries.isEmpty()) {
            listCol.addView(TextView(context).apply {
                text = "No auto-save snapshots yet.\nEdits made on the canvas are automatically recorded here."
                textSize = 13.5f
                gravity = Gravity.CENTER
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(dpPx(12), dpPx(44), dpPx(12), dpPx(44))
            })
            return
        }

        val appCtx = context.applicationContext
        for (entry in entries) {
            val f = entry.file
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    setColor(ThemeManager.cardElevatedBg(dark))
                    cornerRadius = dpPx(10).toFloat()
                    setStroke(dpPx(1), ThemeManager.borderColor(dark))
                }
                setPadding(dpPx(10), dpPx(8), dpPx(6), dpPx(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dpPx(8) }
            }

            val thumbTag = "${f.absolutePath}:${f.lastModified()}:${f.length()}"
            val thumbCorner = dpPx(9).toFloat()
            val ivThumb = ImageView(context).apply {
                tag = thumbTag
                layoutParams = LinearLayout.LayoutParams(dpPx(62), dpPx(62)).apply {
                    marginEnd = dpPx(12)
                }
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply {
                    setColor(ThemeManager.panelSecondaryBg(dark))
                    cornerRadius = thumbCorner
                    setStroke(dpPx(1), ThemeManager.borderColor(dark))
                }
                clipToOutline = true
                outlineProvider = object : ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, thumbCorner)
                    }
                }
            }
            val cached = AppStorageManager.getCachedThumbnail(f)
            if (cached != null) {
                ivThumb.clearColorFilter()
                ivThumb.setPadding(0, 0, 0, 0)
                ivThumb.setImageBitmap(cached)
            } else {
                ivThumb.setPadding(dpPx(18), dpPx(18), dpPx(18), dpPx(18))
                ivThumb.setImageResource(R.drawable.ic_image)
                ivThumb.setColorFilter(ThemeManager.textSecondary(dark))
                RenderCacheManager.ioExecutor.execute {
                    try {
                        if (dismissed || gen != loadGen) return@execute
                        val bmp = loadProjectThumbnail(appCtx, f)
                        if (bmp != null && !bmp.isRecycled) {
                            ivThumb.post {
                                if (!dismissed && gen == loadGen && dialog.isShowing && isUiAlive(context) && ivThumb.tag == thumbTag && !bmp.isRecycled) {
                                    ivThumb.clearColorFilter()
                                    ivThumb.setPadding(0, 0, 0, 0)
                                    ivThumb.setImageBitmap(bmp)
                                }
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                    } catch (t: Throwable) {
if (t is java.util.concurrent.CancellationException) throw t
android.util.Log.w("TzPhotoEdit", "Recovered error in ProjectsManagerDialogs.kt", t)
}
                }
            }

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(context).apply {
                text = entry.projectName
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ThemeManager.textPrimary(dark))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (entry.slotLabel.isNotBlank()) {
                titleRow.addView(TextView(context).apply {
                    text = entry.slotLabel
                    textSize = 10f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    isSingleLine = true
                    setTextColor(accentTeal)
                    background = ThemeManager.pillDrawable(context, dark, active = true, radiusDp = 6)
                    setPadding(dpPx(6), dpPx(2), dpPx(6), dpPx(2))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dpPx(6) }
                })
            }
            infoCol.addView(titleRow)
            val abSuffix = if (entry.artboardCount > 1) " • ${entry.artboardCount} boards" else ""
            infoCol.addView(TextView(context).apply {
                text = "${timeFmt.format(Date(entry.timestamp))} • ${entry.width}×${entry.height} • ${entry.layerCount} layers$abSuffix"
                textSize = 11.5f
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setTextColor(ThemeManager.textSecondary(dark))
                setPadding(0, dpPx(2), 0, 0)
            })
            val btnDel = ImageButton(context).apply {
                layoutParams = LinearLayout.LayoutParams(dpPx(34), dpPx(34))
                background = null
                setImageResource(R.drawable.ic_delete)
                setColorFilter(ThemeManager.dangerColor(dark))
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                setPadding(dpPx(6), dpPx(6), dpPx(6), dpPx(6))
                setOnClickListener {
                    RenderCacheManager.ioExecutor.execute {
                        try {
                            AppStorageManager.deleteAutoSaveFile(appCtx, f)
                            root.post {
                                if (!dismissed && dialog.isShowing && isUiAlive(context)) rebuildListAsync()
                            }
                    
                        } catch (_: OutOfMemoryError) {
                            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                        } catch (t: Throwable) {
if (t is java.util.concurrent.CancellationException) throw t
android.util.Log.w("TzPhotoEdit", "Recovered error in ProjectsManagerDialogs.kt", t)
}
                    }
                }
            }
            card.addView(ivThumb)
            card.addView(infoCol)
            card.addView(btnDel)
            card.setOnClickListener {
                card.isEnabled = false
                RenderCacheManager.ioExecutor.execute {
                    try {
                        val res = runCatching {
                            AppStorageManager.readProjectStateFromFile(appCtx, f, extractAssetsToLocalDir = true)
                        }
                        root.post {
                            if (dismissed || !dialog.isShowing || !isUiAlive(context)) return@post
                            card.isEnabled = true
                            res.onSuccess { restored ->
                                onRestoreProject(restored)
                                if (dialog.isShowing) dialog.dismiss()
                                Toast.makeText(context, "Restored auto-save snapshot", Toast.LENGTH_SHORT).show()
                            }.onFailure {
                                Toast.makeText(context, "Failed to restore snapshot", Toast.LENGTH_SHORT).show()
                            }
                        }
                
                    } catch (_: OutOfMemoryError) {
                        com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                    } catch (t: Throwable) {
if (t is java.util.concurrent.CancellationException) throw t
android.util.Log.w("TzPhotoEdit", "Recovered error in ProjectsManagerDialogs.kt", t)
}
                }
            }
            listCol.addView(card)
        }
    }

    rebuildListAsync = {
        val gen = ++loadGen
        listCol.removeAllViews()
        listCol.addView(TextView(context).apply {
            text = "Loading auto-save history…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(ThemeManager.textSecondary(dark))
            setPadding(dpPx(12), dpPx(36), dpPx(12), dpPx(36))
        })
        val appCtx = context.applicationContext
        RenderCacheManager.ioExecutor.execute {
            try {
                if (dismissed || gen != loadGen) return@execute
                val entries = AppStorageManager.listAutoSaveEntries(appCtx)
                root.post { renderEntries(gen, entries) }
        
            } catch (_: OutOfMemoryError) {
                com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            } catch (t: Throwable) {
if (t is java.util.concurrent.CancellationException) throw t
android.util.Log.w("TzPhotoEdit", "Recovered error in ProjectsManagerDialogs.kt", t)
}
        }
    }

    btnClearAll.setOnClickListener {
        DialogUiHelpers.showConfirmDialog(context, "Clear Auto Save History", "Remove all saved auto-save history files?", isNested = true) {
            val appCtx = context.applicationContext
            RenderCacheManager.ioExecutor.execute {
                try {
                    AppStorageManager.clearAutoSaveHistory(appCtx)
                    root.post {
                        if (!dismissed && dialog.isShowing && isUiAlive(context)) rebuildListAsync()
                    }
            
                } catch (_: OutOfMemoryError) {
                    com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
                } catch (t: Throwable) {
if (t is java.util.concurrent.CancellationException) throw t
android.util.Log.w("TzPhotoEdit", "Recovered error in ProjectsManagerDialogs.kt", t)
}
            }
        }
    }

    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        decorView.setPadding(0, 0, 0, 0)
        setWindowAnimations(R.style.TzDialogWindowAnim)
        addFlags(WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED)
        addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        setDimAmount(if (dark) 0.62f else 0.45f)
        setGravity(Gravity.CENTER)
        setLayout(popupW, fixedDialogHeight)
    }
    dialog.show()
    rebuildListAsync()
}
