package com.tzerone.tzphotoedit.view

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import java.util.ArrayDeque
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import com.tzerone.tzphotoedit.view.CanvasStageView.StageToolMode
import com.tzerone.tzphotoedit.view.CanvasStageView.CutoutCommitResult

internal fun CanvasStageView.commitCutoutAsyncImpl(onComplete: (CutoutCommitResult?) -> Unit) {
    val sess = cutoutSession
    val layer = project.layers.firstOrNull { it.id == cutoutTargetLayerId } as? ImageLayer
    val appCtx = context.applicationContext

    cutoutJobGen.incrementAndGet()
    removeCallbacks(cutoutAntsRunnable)
    cutoutAntsRunning = false
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    cutoutSession = null
    cutoutTargetLayerId = null
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    cutoutDragStartBmp = null
    cutoutDragCurBmp = null
    cutoutLastBrushBmp = null
    colorRangeLoupeActive = false
    lastColorRangeX = -1
    lastColorRangeY = -1
    lastColorRangeBaseMask = null
    cutoutOverlayVisible = true
    cutoutLiveBgRemoval = false
    isAutoBgRunning = false
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.CUTOUT) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()

    if (sess == null || layer == null || !sess.hasImageChanges) {
        sess?.recycle()
        onComplete(null)
        return
    }

    RenderCacheManager.ioExecutor.execute {
        try {
            var res: CutoutCommitResult? = null
            try {
                val saved = CutoutEngine.saveTrimmedBitmap(appCtx, sess.workBmp, "cutout")
                if (saved != null) {
                    val (path, r) = saved
                    val bw = sess.w.coerceAtLeast(1).toFloat()
                    val bh = sess.h.coerceAtLeast(1).toFloat()
                    val u = (r.left + r.width() * 0.5f) / bw
                    val v = (r.top + r.height() * 0.5f) / bh
                    val lx = ((if (layer.flipH) 1f - u else u) - 0.5f) * layer.width
                    val ly = ((if (layer.flipV) 1f - v else v) - 0.5f) * layer.height
                    val rad = layer.rotation * PI / 180.0
                    val dx = (lx * cos(rad) - ly * sin(rad)).toFloat()
                    val dy = (lx * sin(rad) + ly * cos(rad)).toFloat()
                    res = CutoutCommitResult(
                        uriString = path,
                        newX = layer.x + dx,
                        newY = layer.y + dy,
                        newW = max(16f, (r.width() / bw) * layer.width),
                        newH = max(16f, (r.height() / bh) * layer.height)
                    )
                }
            } finally {
                sess.recycle()
            }
            val finalRes = res
            RenderCacheManager.postMain { onComplete(finalRes) }
    
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
        } catch (t: Throwable) {
    if (t is java.util.concurrent.CancellationException) throw t
    android.util.Log.w("TzPhotoEdit", "Recovered error in StageCutoutSession.kt", t)
}
    }
}

internal fun CanvasStageView.clearCutoutStateImpl() {
    cutoutJobGen.incrementAndGet()
    removeCallbacks(cutoutAntsRunnable)
    cutoutAntsRunning = false
    cutoutUndoStack.clear()
    cutoutRedoStack.clear()
    cutoutSession?.recycle()
    cutoutSession = null
    cutoutTargetLayerId = null
    cutoutPolyPts.clear()
    onPolygonPointsChanged?.invoke(0)
    cutoutDragStartBmp = null
    cutoutDragCurBmp = null
    cutoutLastBrushBmp = null
    colorRangeLoupeActive = false
    lastColorRangeX = -1
    lastColorRangeY = -1
    lastColorRangeBaseMask = null
    cutoutOverlayVisible = true
    cutoutLiveBgRemoval = false
    isAutoBgRunning = false
    brushIndicatorPt = null
    brushPinLabel = null
    if (toolMode == StageToolMode.CUTOUT) {
        toolMode = StageToolMode.NORMAL
    }
    invalidate()
}



data class AutoBgDetectedRegion(
    val id: Int,
    val label: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val area: Int,
    val mask: ByteArray
)

/**
 * Extracts up to 8 distinct connected foreground regions from a mask buffer.
 * Operates on a lightweight downsampled grid when large so it never causes ANR/OOM.
 */
internal fun extractConnectedRegions(
    fullMask: ByteArray,
    w: Int,
    h: Int,
    boxSnap: Boolean,
    maxRegions: Int = 8
): List<AutoBgDetectedRegion> {
    if (w <= 0 || h <= 0 || fullMask.size != w * h) return emptyList()
    val maxDim = maxOf(w, h)
    val step = if (maxDim > 320) (maxDim / 240).coerceAtLeast(1) else 1
    val gw = ((w + step - 1) / step).coerceAtLeast(1)
    val gh = ((h + step - 1) / step).coerceAtLeast(1)
    val gSize = gw * gh
    val grid = BooleanArray(gSize)
    for (gy in 0 until gh) {
        val sy = (gy * step).coerceAtMost(h - 1)
        val rowOff = sy * w
        val gRow = gy * gw
        for (gx in 0 until gw) {
            val sx = (gx * step).coerceAtMost(w - 1)
            grid[gRow + gx] = (fullMask[rowOff + sx].toInt() and 0xFF) >= 96
        }
    }
    val labels = IntArray(gSize)
    val queue = IntArray(gSize)
    data class CompStats(val label: Int, var minX: Int, var minY: Int, var maxX: Int, var maxY: Int, var count: Int)
    val comps = ArrayList<CompStats>()
    var curLabel = 0
    val minCompArea = (gSize / 400).coerceAtLeast(4)

    for (idx in 0 until gSize) {
        if (!grid[idx] || labels[idx] != 0) continue
        curLabel++
        var head = 0
        var tail = 0
        queue[tail++] = idx
        labels[idx] = curLabel
        var minX = gw
        var minY = gh
        var maxX = 0
        var maxY = 0
        while (head < tail) {
            val p = queue[head++]
            val py = p / gw
            val px = p - py * gw
            if (px < minX) minX = px
            if (px > maxX) maxX = px
            if (py < minY) minY = py
            if (py > maxY) maxY = py
            if (px > 0) {
                val n = p - 1
                if (grid[n] && labels[n] == 0) { labels[n] = curLabel; queue[tail++] = n }
            }
            if (px + 1 < gw) {
                val n = p + 1
                if (grid[n] && labels[n] == 0) { labels[n] = curLabel; queue[tail++] = n }
            }
            if (py > 0) {
                val n = p - gw
                if (grid[n] && labels[n] == 0) { labels[n] = curLabel; queue[tail++] = n }
            }
            if (py + 1 < gh) {
                val n = p + gw
                if (grid[n] && labels[n] == 0) { labels[n] = curLabel; queue[tail++] = n }
            }
        }
        if (tail >= minCompArea) {
            comps.add(CompStats(curLabel, minX, minY, maxX, maxY, tail))
        }
    }

    val topComps = comps.sortedByDescending { it.count }.take(maxRegions)
    val regions = ArrayList<AutoBgDetectedRegion>(topComps.size)
    topComps.forEachIndexed { idx, c ->
        val left = (c.minX * step).coerceIn(0, w - 1)
        val top = (c.minY * step).coerceIn(0, h - 1)
        val right = ((c.maxX + 1) * step).coerceIn(left + 1, w)
        val bottom = ((c.maxY + 1) * step).coerceIn(top + 1, h)
        val rMask = ByteArray(w * h)
        if (boxSnap) {
            for (y in top until bottom) {
                val rOff = y * w
                for (x in left until right) {
                    rMask[rOff + x] = 255.toByte()
                }
            }
        } else {
            val target = c.label
            for (y in top until bottom) {
                val gy = (y / step).coerceAtMost(gh - 1)
                val gRow = gy * gw
                val rOff = y * w
                for (x in left until right) {
                    val gx = (x / step).coerceAtMost(gw - 1)
                    if (labels[gRow + gx] == target) {
                        rMask[rOff + x] = fullMask[rOff + x]
                    }
                }
            }
        }
        regions.add(
            AutoBgDetectedRegion(
                id = idx + 1,
                label = "#${idx + 1}",
                left = left,
                top = top,
                right = right,
                bottom = bottom,
                area = (right - left) * (bottom - top),
                mask = rMask
            )
        )
    }
    return regions
}

/**
 * Runs multi-element Auto BG detection (`subject`, `box`, or `elements`) on a background thread.
 * Returns the detected regions so the user can toggle/select specific boxes, subjects, or icons.
 */
internal fun CanvasStageView.detectAutoBgRegionsImpl(
    mode: String = "subject",
    applyTransparentNow: Boolean = true,
    onStart: (() -> Unit)? = null,
    onComplete: ((List<AutoBgDetectedRegion>, Boolean) -> Unit)? = null
) {
    val sess = cutoutSession ?: run {
        onComplete?.invoke(emptyList(), false)
        return
    }
    val targetLayerId = cutoutTargetLayerId
    val gen = cutoutJobGen.incrementAndGet()
    isAutoBgRunning = true
    onStart?.invoke()

    val sw = sess.w
    val sh = sess.h
    val srcCopy: Bitmap? = runCatching {
        val base = if (!sess.initialBmp.isRecycled) sess.initialBmp else sess.workBmp
        base.copy(Bitmap.Config.ARGB_8888, false)
    }.getOrNull()
    val pxCopy: IntArray? = if (srcCopy == null) runCatching { sess.getInitialPixels().copyOf() }.getOrNull() else null
    val appCtx = context.applicationContext

    RenderCacheManager.ioExecutor.execute {
        try {
            val cancelCheck = { cutoutJobGen.get() != gen }
            var usedNeural = false
            var baseMask: ByteArray? = null
            try {
                if (srcCopy != null && !cancelCheck()) {
                    val neural = com.tzerone.tzphotoedit.engine.U2NetpEngine.segmentSubjectMask(
                        context = appCtx,
                        src = srcCopy,
                        isCancelled = cancelCheck
                    )
                    if (neural != null && neural.size == sw * sh) {
                        var nonZero = 0
                        for (b in neural) {
                            if ((b.toInt() and 0xFF) > 20) nonZero++
                        }
                        if (nonZero > (sw * sh) / 500) {
                            baseMask = neural
                            usedNeural = true
                        }
                    }
                }
                if (baseMask == null && !cancelCheck()) {
                    val fallbackPx = pxCopy ?: IntArray(sw * sh).also { buf ->
                        srcCopy?.getPixels(buf, 0, sw, 0, 0, sw, sh)
                    }
                    baseMask = CutoutEngine.computeAutoSubjectMask(
                        pixels = fallbackPx,
                        existingMask = ByteArray(sw * sh),
                        w = sw,
                        h = sh,
                        tapX = sw / 2,
                        tapY = sh / 2,
                        tolerance = if (mode == "box") 34 else 42,
                        op = CutoutEngine.SelectionOp.NEW,
                        allowedMask = sess.canvasAllowedMask,
                        isCancelled = cancelCheck
                    )
                }
            } finally {
                if (srcCopy != null && !srcCopy.isRecycled) srcCopy.recycle()
            }

            if (cancelCheck()) {
                post {
                    if (cutoutJobGen.get() == gen) isAutoBgRunning = false
                }
                return@execute
            }

            val finalMask = baseMask
            val regions = if (finalMask != null && finalMask.size == sw * sh) {
                extractConnectedRegions(
                    fullMask = finalMask,
                    w = sw,
                    h = sh,
                    boxSnap = (mode == "box"),
                    maxRegions = if (mode == "subject") 6 else 8
                )
            } else emptyList()

            post {
                isAutoBgRunning = false
                if (cutoutJobGen.get() != gen || cutoutSession !== sess || cutoutTargetLayerId != targetLayerId) {
                    return@post
                }
                if (finalMask == null || finalMask.size != sess.mask.size) {
                    onComplete?.invoke(emptyList(), usedNeural)
                    return@post
                }
                pushCutoutUndoSnapshot()
                if (mode == "box" && regions.isNotEmpty()) {
                    val combined = ByteArray(sess.mask.size)
                    for (r in regions) {
                        for (i in combined.indices) {
                            val v = r.mask[i].toInt() and 0xFF
                            if (v > (combined[i].toInt() and 0xFF)) combined[i] = v.toByte()
                        }
                    }
                    System.arraycopy(combined, 0, sess.mask, 0, combined.size)
                } else {
                    System.arraycopy(finalMask, 0, sess.mask, 0, finalMask.size)
                }
                sess.snapshotBaseMask()
                applyPendingCutoutModifiers(sess)
                sess.rubylithOverlay = applyTransparentNow
                cutoutLiveBgRemoval = applyTransparentNow
                if (applyTransparentNow) {
                    CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
                } else {
                    sess.updateOverlay()
                }
                onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
                syncCutoutAntsLoop()
                invalidate()
                onComplete?.invoke(regions, usedNeural)
            }
        } catch (_: OutOfMemoryError) {
            com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer.trimMemoryCritical()
            post { if (cutoutJobGen.get() == gen) isAutoBgRunning = false }
        } catch (_: Throwable) {
            post { if (cutoutJobGen.get() == gen) isAutoBgRunning = false }
        }
    }
}

internal fun CanvasStageView.applyAutoBgRegionsImpl(
    regions: List<AutoBgDetectedRegion>,
    selectedIds: Set<Int>,
    applyTransparentNow: Boolean = true
) {
    val sess = cutoutSession ?: return
    if (regions.isEmpty()) return
    pushCutoutUndoSnapshot()
    val combined = ByteArray(sess.mask.size)
    for (r in regions) {
        if (r.id !in selectedIds) continue
        if (r.mask.size != combined.size) continue
        for (i in combined.indices) {
            val v = r.mask[i].toInt() and 0xFF
            if (v > (combined[i].toInt() and 0xFF)) combined[i] = v.toByte()
        }
    }
    System.arraycopy(combined, 0, sess.mask, 0, combined.size)
    sess.snapshotBaseMask()
    applyPendingCutoutModifiers(sess)
    sess.rubylithOverlay = applyTransparentNow
    cutoutLiveBgRemoval = applyTransparentNow
    if (applyTransparentNow) {
        CutoutEngine.applyMaskDirectlyToWorkBmp(sess)
    } else {
        sess.updateOverlay()
    }
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    syncCutoutAntsLoop()
    invalidate()
}


/**
 * Non-destructively applies Brightness, Contrast, Saturation, Hue, and optional Tint
 * strictly inside the active selection mask, leaving all outside pixels untouched.
 */
internal fun CanvasStageView.applySelectionColorAdjustImpl(
    brightness: Int,
    contrast: Int,
    saturation: Int,
    hueDeg: Int,
    tintColor: Int = 0
) {
    val sess = cutoutSession ?: return
    if (!sess.ensureValidBuffers() || sess.initialBmp.isRecycled || sess.workBmp.isRecycled) return
    val w = sess.w
    val h = sess.h
    val total = w * h
    if (sess.mask.size != total) return

    val basePx = sess.getInitialPixels()
    val workPx = IntArray(total)
    System.arraycopy(basePx, 0, workPx, 0, total)

    val isIdentity = brightness == 0 && contrast == 0 && saturation == 0 && hueDeg == 0 && tintColor == 0
    if (isIdentity) {
        sess.workBmp.setPixels(workPx, 0, w, 0, 0, w, h)
        sess.hasImageChanges = false
        sess.updateOverlay()
        onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
        invalidate()
        return
    }

    val bOff = brightness * 2.55f
    val cScale = if (contrast >= 0) 1f + (contrast / 100f) * 1.5f else 1f + (contrast / 100f) * 0.8f
    val cTrans = (-0.5f * cScale + 0.5f) * 255f
    val sat = (1f + saturation / 100f).coerceIn(0f, 2.5f)

    val tintR = if (tintColor != 0) android.graphics.Color.red(tintColor) else 0
    val tintG = if (tintColor != 0) android.graphics.Color.green(tintColor) else 0
    val tintB = if (tintColor != 0) android.graphics.Color.blue(tintColor) else 0
    val tintMix = if (tintColor != 0) 0.28f else 0f

    val hueRad = Math.toRadians(hueDeg.toDouble())
    val cosH = kotlin.math.cos(hueRad).toFloat()
    val sinH = kotlin.math.sin(hueRad).toFloat()

    // Standard RGB hue-rotation matrix weights
    val h00 = 0.213f + cosH * 0.787f - sinH * 0.213f
    val h01 = 0.715f - cosH * 0.715f - sinH * 0.715f
    val h02 = 0.072f - cosH * 0.072f + sinH * 0.928f
    val h10 = 0.213f - cosH * 0.213f + sinH * 0.143f
    val h11 = 0.715f + cosH * 0.285f + sinH * 0.140f
    val h12 = 0.072f - cosH * 0.072f - sinH * 0.283f
    val h20 = 0.213f - cosH * 0.213f - sinH * 0.787f
    val h21 = 0.715f - cosH * 0.715f + sinH * 0.715f
    val h22 = 0.072f + cosH * 0.928f + sinH * 0.072f

    var changedAny = false
    for (i in 0 until total) {
        val m = sess.mask[i].toInt() and 0xFF
        if (m == 0) continue
        val p = basePx[i]
        val a = (p ushr 24) and 0xFF
        if (a == 0) continue

        var r = ((p ushr 16) and 0xFF).toFloat()
        var g = ((p ushr 8) and 0xFF).toFloat()
        var b = (p and 0xFF).toFloat()

        // Brightness + contrast
        r = r * cScale + cTrans + bOff
        g = g * cScale + cTrans + bOff
        b = b * cScale + cTrans + bOff

        // Saturation
        if (saturation != 0) {
            val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
            r = luma + (r - luma) * sat
            g = luma + (g - luma) * sat
            b = luma + (b - luma) * sat
        }

        // Hue
        if (hueDeg != 0) {
            val nr = r * h00 + g * h01 + b * h02
            val ng = r * h10 + g * h11 + b * h12
            val nb = r * h20 + g * h21 + b * h22
            r = nr; g = ng; b = nb
        }

        // Optional tint
        if (tintColor != 0) {
            r = r * (1f - tintMix) + tintR * tintMix
            g = g * (1f - tintMix) + tintG * tintMix
            b = b * (1f - tintMix) + tintB * tintMix
        }

        val cr = r.coerceIn(0f, 255f)
        val cg = g.coerceIn(0f, 255f)
        val cb = b.coerceIn(0f, 255f)

        val f = m / 255f
        val inv = 1f - f
        val or = (((p ushr 16) and 0xFF) * inv + cr * f).toInt().coerceIn(0, 255)
        val og = (((p ushr 8) and 0xFF) * inv + cg * f).toInt().coerceIn(0, 255)
        val ob = ((p and 0xFF) * inv + cb * f).toInt().coerceIn(0, 255)
        workPx[i] = (a shl 24) or (or shl 16) or (og shl 8) or ob
        changedAny = true
    }

    sess.workBmp.setPixels(workPx, 0, w, 0, 0, w, h)
    sess.hasImageChanges = changedAny
    sess.updateOverlay()
    onCutoutStateChanged?.invoke(sess.hasMask, sess.hasImageChanges)
    invalidate()
}
