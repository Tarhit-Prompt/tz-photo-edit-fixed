package com.tzerone.tzphotoedit.ui.tools

import com.tzerone.tzphotoedit.view.canRedoWarp
import com.tzerone.tzphotoedit.view.canUndoWarp
import com.tzerone.tzphotoedit.view.hideBrushCenterPreview
import com.tzerone.tzphotoedit.view.redoWarp
import com.tzerone.tzphotoedit.view.resetWarpAsync
import com.tzerone.tzphotoedit.view.showBrushCenterPreview
import com.tzerone.tzphotoedit.view.switchWarpMode
import com.tzerone.tzphotoedit.view.undoWarp

import android.annotation.SuppressLint
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.ui.ThemeManager
import kotlin.math.roundToInt

@SuppressLint("ClickableViewAccessibility")
internal fun ToolPanelHost.buildWarpToolUi(body: LinearLayout) {
    val d = isDark()
    buildPopupShell(
        body = body,
        centerVertically = false,
        showActionCol = true,
        onReset = {
            canvasStage.resetWarpAsync()
            canvasStage.hideBrushCenterPreview()
        }
    ) { leftCol ->
        leftCol.setPadding(dp(8), dp(4), dp(8), dp(4))
        val topSlot = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(58)
            )
        }
        leftCol.addView(topSlot)

        leftCol.addView(View(context).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
            setBackgroundColor(ThemeManager.dividerColor(d))
        })

        val hs = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(68))
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        lateinit var tilePush: LinearLayout
        lateinit var tileTwirl: LinearLayout
        lateinit var tileBloat: LinearLayout
        lateinit var tilePinch: LinearLayout
        lateinit var tileRestore: LinearLayout
        lateinit var tileSize: LinearLayout
        lateinit var tileStrength: LinearLayout
        lateinit var tileUndo: LinearLayout
        lateinit var tileRedo: LinearLayout
        lateinit var tileCompare: LinearLayout

        var lastTopSlotKey: String? = null
        fun renderTopSlot() {
            val nextKey = warpControlMode
            if (lastTopSlotKey == nextKey) return
            lastTopSlotKey = nextKey
            topSlot.removeAllViews()
            if (warpControlMode == "strength") {
                topSlot.addView(
                    buildCompactSliderBar(
                        label = "Strength",
                        min = 5,
                        max = 100,
                        current = canvasStage.warpStrength,
                        defaultVal = 50,
                        formatValue = { "$it%" },
                        onLiveChange = { v ->
                            canvasStage.warpStrength = v
                            cancelHideBrushPreview()
                            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "Strength $v%")
                            scheduleHideBrushPreview()
                        },
                        onStopTracking = { scheduleHideBrushPreview() }
                    )
                )
            } else {
                topSlot.addView(
                    buildCompactSliderBar(
                        label = "Size",
                        min = 16,
                        max = 420,
                        current = canvasStage.warpSize.roundToInt(),
                        defaultVal = 160,
                        formatValue = { "$it px" },
                        onLiveChange = { v ->
                            canvasStage.warpSize = v.toFloat()
                            canvasStage.showBrushCenterPreview(v.toFloat(), "$v px")
                            scheduleHideBrushPreview()
                        },
                        onStopTracking = { scheduleHideBrushPreview() }
                    )
                )
            }
        }

        fun syncTiles() {
            val m = canvasStage.warpMode
            styleStripTile(tilePush, m == WarpEngine.WarpMode.PUSH, enabled = true)
            styleStripTile(tileTwirl, m == WarpEngine.WarpMode.TWIRL, enabled = true)
            styleStripTile(tileBloat, m == WarpEngine.WarpMode.BLOAT, enabled = true)
            styleStripTile(tilePinch, m == WarpEngine.WarpMode.PINCH, enabled = true)
            styleStripTile(tileRestore, m == WarpEngine.WarpMode.RESTORE, enabled = true)
            styleStripTile(tileSize, warpControlMode == "size", enabled = true)
            styleStripTile(tileStrength, warpControlMode == "strength", enabled = true)
            val canUndo = canvasStage.canUndoWarp()
            val canRedo = canvasStage.canRedoWarp()
            styleStripTile(tileUndo, false, enabled = canUndo)
            styleStripTile(tileRedo, false, enabled = canRedo)
            styleStripTile(tileCompare, canvasStage.warpCompareOriginal, enabled = true)
        }

        fun selectMode(mode: WarpEngine.WarpMode) {
            if (canvasStage.warpMode == mode) return
            canvasStage.switchWarpMode(mode)
            syncTiles()
            renderTopSlot()
        }

        tilePush = buildStripTile(R.drawable.ic_quick_brush, "Push", true) {
            selectMode(WarpEngine.WarpMode.PUSH)
        }
        tileTwirl = buildStripTile(R.drawable.ic_rotate, "Twirl", false) {
            selectMode(WarpEngine.WarpMode.TWIRL)
        }
        tileBloat = buildStripTile(R.drawable.ic_size, "Bloat", false) {
            selectMode(WarpEngine.WarpMode.BLOAT)
        }
        tilePinch = buildStripTile(R.drawable.ic_crop_tool, "Pinch", false) {
            selectMode(WarpEngine.WarpMode.PINCH)
        }
        tileRestore = buildStripTile(R.drawable.ic_reset, "Restore", false) {
            selectMode(WarpEngine.WarpMode.RESTORE)
        }

        tileSize = buildStripTile(R.drawable.ic_size, "Size", true) {
            warpControlMode = "size"
            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "${canvasStage.warpSize.roundToInt()} px")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }
        tileStrength = buildStripTile(R.drawable.ic_contrast, "Strength", false) {
            warpControlMode = "strength"
            canvasStage.showBrushCenterPreview(canvasStage.warpSize, "Strength ${canvasStage.warpStrength}%")
            scheduleHideBrushPreview()
            syncTiles()
            renderTopSlot()
        }

        tileUndo = buildStripTile(R.drawable.ic_hdr_undo, "Undo", false) {
            if (canvasStage.undoWarp()) {
                syncTiles()
            }
        }
        tileRedo = buildStripTile(R.drawable.ic_hdr_redo, "Redo", false) {
            if (canvasStage.redoWarp()) {
                syncTiles()
            }
        }

        tileCompare = buildStripTile(R.drawable.ic_eye, "Compare", false) {}
        tileCompare.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    canvasStage.warpCompareOriginal = true
                    syncTiles()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    canvasStage.warpCompareOriginal = false
                    syncTiles()
                    true
                }
                else -> true
            }
        }

        fun addDivider() {
            row.addView(View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(40)).apply {
                    marginStart = dp(4)
                    marginEnd = dp(8)
                }
                setBackgroundColor(ThemeManager.dividerColor(d))
            })
        }

        row.addView(tilePush)
        row.addView(tileTwirl)
        row.addView(tileBloat)
        row.addView(tilePinch)
        row.addView(tileRestore)
        addDivider()
        row.addView(tileSize)
        row.addView(tileStrength)
        addDivider()
        row.addView(tileUndo)
        row.addView(tileRedo)
        row.addView(tileCompare)

        hs.addView(row)
        leftCol.addView(hs)
        bindScrollMemory("warp_strip", hs)

        canvasStage.onWarpHistoryChanged = {
            if (body.isAttachedToWindow) {
                syncTiles()
            }
        }

        syncTiles()
        renderTopSlot()
    }
}
