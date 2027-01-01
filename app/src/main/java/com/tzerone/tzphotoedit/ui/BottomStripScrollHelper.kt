package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.TextCaseFormatter
import com.tzerone.tzphotoedit.engine.TextCaseMode
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetPreset
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import java.io.File
import kotlin.math.roundToInt


internal fun BottomStripController.cancelPendingScrollRestore() {
    val prev = pendingScrollPreDrawListener ?: return
    pendingScrollPreDrawListener = null
    val vto = binding.optionsStripScroll.viewTreeObserver
    if (vto.isAlive) {
        vto.removeOnPreDrawListener(prev)
    }
}

internal fun BottomStripController.restoreScrollBeforeNextDraw(strip: View, restoreX: Int) {
    cancelPendingScrollRestore()
    val sc = binding.optionsStripScroll
    val targetX = restoreX.coerceAtLeast(0)
    // Reset immediately if we know target is 0 to avoid drawing at stale offset on first frame
    if (targetX == 0 && sc.scrollX != 0) {
        sc.scrollTo(0, 0)
    }
    val vto = sc.viewTreeObserver
    if (!vto.isAlive) return
    val listener = object : ViewTreeObserver.OnPreDrawListener {
        override fun onPreDraw(): Boolean {
            val liveVto = sc.viewTreeObserver
            if (liveVto.isAlive) {
                liveVto.removeOnPreDrawListener(this)
            }
            if (pendingScrollPreDrawListener === this) {
                pendingScrollPreDrawListener = null
            }
            if (!callbacks.isUiAlive() || !sc.isAttachedToWindow) return true
            val maxScroll = (strip.width - sc.width).coerceAtLeast(0)
            val clamped = targetX.coerceIn(0, maxScroll)
            if (sc.scrollX != clamped) {
                sc.scrollTo(clamped, 0)
            }
            return true
        }
    }
    pendingScrollPreDrawListener = listener
    vto.addOnPreDrawListener(listener)
}
