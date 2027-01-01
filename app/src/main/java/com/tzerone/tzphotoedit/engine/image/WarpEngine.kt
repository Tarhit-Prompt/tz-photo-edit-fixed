package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import java.io.File
import java.io.FileOutputStream
import java.util.ArrayDeque
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * High-performance GPU mesh-based Warp engine.
 *
 * Key architecture guarantees:
 * - Zero pixel loops on the main thread.
 * - Zero Bitmap allocations per touch event.
 * - Dense normalized mesh grid (64x64 = 4,225 vertices); brushing updates ONLY
 *   the vertices overlapping the brush radius in O(brushArea).
 * - Original full-resolution image is NEVER modified during preview editing.
 * - Preview renders directly via hardware-accelerated Canvas.drawBitmapMesh
 *   from an immutable screen-resolution preview bitmap.
 * - Full-resolution Apply runs once on a background thread using OpenGL ES 2.0
 *   (GpuMeshWarpEngine) directly from the untouched original bitmap, automatically
 *   tiling when the image exceeds GL_MAX_TEXTURE_SIZE and preserving alpha.
 * - Compact FloatArray Undo/Redo stack (~34 KB per snapshot) + instant Reset.
 */
object WarpEngine {

    enum class WarpMode {
        PUSH,
        TWIRL,
        BLOAT,
        PINCH,
        RESTORE
    }

    const val DEFAULT_MESH_COLS = 64
    const val DEFAULT_MESH_ROWS = 64
    private const val PREVIEW_MAX_DIM = 1280
    private const val MAX_OUTPUT_DIM = 4096
    private const val MAX_UNDO_STEPS = 30
    private const val MESH_BOUND_PAD = 0.75f

    class WarpSession(
        val origFullBmp: Bitmap,
        val previewBmp: Bitmap,
        val layerW: Float,
        val layerH: Float,
        val cols: Int = DEFAULT_MESH_COLS,
        val rows: Int = DEFAULT_MESH_ROWS
    ) {
        val stride: Int = cols + 1
        val vertexCount: Int = (cols + 1) * (rows + 1)

        /** Immutable rest coordinates in normalized [0..1] image UV space. */
        val restVerts: FloatArray = FloatArray(vertexCount * 2)

        /** Mutable deformed coordinates in normalized [0..1] image space. */
        val meshVerts: FloatArray = FloatArray(vertexCount * 2)

        /** Preallocated scratch buffer for canvas.drawBitmapMesh (zero allocation per frame). */
        val screenDrawVerts: FloatArray = FloatArray(vertexCount * 2)

        val previewPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        private val undoStack = ArrayDeque<FloatArray>(MAX_UNDO_STEPS)
        private val redoStack = ArrayDeque<FloatArray>(MAX_UNDO_STEPS)

        var hasChanges: Boolean = false
            private set

        init {
            var ptr = 0
            for (r in 0..rows) {
                val v = r.toFloat() / rows.toFloat()
                for (c in 0..cols) {
                    val u = c.toFloat() / cols.toFloat()
                    restVerts[ptr] = u
                    restVerts[ptr + 1] = v
                    meshVerts[ptr] = u
                    meshVerts[ptr + 1] = v
                    ptr += 2
                }
            }
        }

        fun canUndo(): Boolean = undoStack.isNotEmpty()
        fun canRedo(): Boolean = redoStack.isNotEmpty()

        fun snapshotForUndo() {
            undoStack.addLast(meshVerts.clone())
            while (undoStack.size > MAX_UNDO_STEPS) {
                undoStack.removeFirst()
            }
            redoStack.clear()
        }

        fun markModified() {
            hasChanges = true
        }

        fun undo(): Boolean {
            if (undoStack.isEmpty()) return false
            redoStack.addLast(meshVerts.clone())
            val prev = undoStack.removeLast()
            System.arraycopy(prev, 0, meshVerts, 0, meshVerts.size)
            hasChanges = isMeshDeformed()
            return true
        }

        fun redo(): Boolean {
            if (redoStack.isEmpty()) return false
            undoStack.addLast(meshVerts.clone())
            val next = redoStack.removeLast()
            System.arraycopy(next, 0, meshVerts, 0, meshVerts.size)
            hasChanges = isMeshDeformed()
            return true
        }

        fun reset(): Boolean {
            if (!isMeshDeformed() && undoStack.isEmpty() && redoStack.isEmpty()) return false
            if (isMeshDeformed()) {
                snapshotForUndo()
            }
            System.arraycopy(restVerts, 0, meshVerts, 0, meshVerts.size)
            hasChanges = false
            return true
        }

        fun isMeshDeformed(): Boolean {
            var i = 0
            while (i < meshVerts.size) {
                if (kotlin.math.abs(meshVerts[i] - restVerts[i]) > 1e-4f) return true
                i++
            }
            return false
        }

        @Volatile
        var isDisposed: Boolean = false
            private set

        @Synchronized
        fun recycle() {
            if (isDisposed) return
            isDisposed = true
            if (previewBmp !== origFullBmp && !previewBmp.isRecycled) previewBmp.recycle()
            if (!origFullBmp.isRecycled) origFullBmp.recycle()
        }
    }

    data class RenderCommitResult(
        val trimmedBmp: Bitmap,
        val centerOffsetCanvasX: Float,
        val centerOffsetCanvasY: Float,
        val newCanvasW: Float,
        val newCanvasH: Float,
        val usedGpu: Boolean,
        val tiled: Boolean
    )

    fun createSession(
        src: Bitmap,
        layerW: Float,
        layerH: Float
    ): WarpSession {
        val swOrig = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && src.config == Bitmap.Config.HARDWARE) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else if (src.config != Bitmap.Config.ARGB_8888) {
            src.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            src.copy(Bitmap.Config.ARGB_8888, false)
        }

        val maxSide = max(swOrig.width, swOrig.height).coerceAtLeast(1)
        val preview = if (maxSide > PREVIEW_MAX_DIM) {
            val scale = PREVIEW_MAX_DIM.toFloat() / maxSide.toFloat()
            val pw = (swOrig.width * scale).roundToInt().coerceAtLeast(1)
            val ph = (swOrig.height * scale).roundToInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(swOrig, pw, ph, true)
        } else {
            swOrig
        }

        return WarpSession(
            origFullBmp = swOrig,
            previewBmp = preview,
            layerW = layerW.coerceAtLeast(1f),
            layerH = layerH.coerceAtLeast(1f)
        )
    }

    /**
     * Applies a brush stroke segment directly to ONLY the mesh vertices within the brush radius.
     * Coordinates (ax, ay, bx, by) are in normalized [0..1] image space.
     * [radiusNormX] is the brush radius in normalized width units (radiusCanvas / layerW).
     *
     * Returns true if at least one vertex moved.
     */
    fun applyBrushSegment(
        session: WarpSession,
        mode: WarpMode,
        ax: Float,
        ay: Float,
        bx: Float,
        by: Float,
        radiusCanvasPx: Float,
        strengthPct: Int
    ): Boolean {
        val lw = session.layerW.coerceAtLeast(1f)
        val lh = session.layerH.coerceAtLeast(1f)
        val rPx = max(4f, radiusCanvasPx)
        val invLw = 1f / lw
        val invLh = 1f / lh
        val strength = (strengthPct.coerceIn(5, 100) / 100f)

        val dpx = (bx - ax) * lw
        val dpy = (by - ay) * lh
        val distPx = hypot(dpx, dpy)

        if (mode == WarpMode.PUSH) {
            if (distPx < 0.35f) return false
            val stepPx = max(3f, rPx * 0.28f)
            val steps = min(10, max(1, ceil(distPx / stepPx).toInt()))
            val sdx = (bx - ax) / steps
            val sdy = (by - ay) / steps
            var changed = false
            for (i in 1..steps) {
                val cx = ax + sdx * i
                val cy = ay + sdy * i
                if (applyBrushDab(session, mode, cx, cy, sdx, sdy, rPx, invLw, invLh, strength)) {
                    changed = true
                }
            }
            if (changed) session.markModified()
            return changed
        } else {
            val changed = applyBrushDab(session, mode, bx, by, 0f, 0f, rPx, invLw, invLh, strength)
            if (changed) session.markModified()
            return changed
        }
    }

    private fun applyBrushDab(
        session: WarpSession,
        mode: WarpMode,
        cx: Float,
        cy: Float,
        dx: Float,
        dy: Float,
        rPx: Float,
        invLw: Float,
        invLh: Float,
        strength: Float
    ): Boolean {
        val lw = session.layerW
        val lh = session.layerH
        val cols = session.cols
        val rows = session.rows
        val stride = session.stride
        val verts = session.meshVerts
        val rest = session.restVerts

        val rNormX = rPx * invLw
        val rNormY = rPx * invLh
        val rrPx = rPx * rPx
        val invRrPx = 1f / rrPx

        // Compute tight bounding box of vertices inside the brush circle.
        // Because vertices can move away from their rest positions, add a small margin
        // by scanning only the conservative cell range around (cx, cy).
        val cMin = max(0, floor((cx - rNormX * 1.35f) * cols).toInt())
        val cMax = min(cols, ceil((cx + rNormX * 1.35f) * cols).toInt())
        val rMin = max(0, floor((cy - rNormY * 1.35f) * rows).toInt())
        val rMax = min(rows, ceil((cy + rNormY * 1.35f) * rows).toInt())

        val minBound = -MESH_BOUND_PAD
        val maxBound = 1f + MESH_BOUND_PAD
        var moved = false

        // Always do a fast check in the conservative bounding box first,
        // checking actual deformed vertex position against the brush circle.
        for (r in rMin..rMax) {
            val rowOff = r * stride
            for (c in cMin..cMax) {
                val idx = (rowOff + c) * 2
                val vx = verts[idx]
                val vy = verts[idx + 1]
                val offX = (vx - cx) * lw
                val offY = (vy - cy) * lh
                val distSq = offX * offX + offY * offY
                if (distSq >= rrPx) continue

                val t = distSq * invRrPx
                val omt = 1f - t
                val falloff = omt * omt

                var nx = vx
                var ny = vy
                when (mode) {
                    WarpMode.PUSH -> {
                        val f = falloff * (0.35f + 0.65f * strength)
                        nx = vx + dx * f
                        ny = vy + dy * f
                    }
                    WarpMode.TWIRL -> {
                        val angle = falloff * strength * 0.22f
                        val ca = cos(angle)
                        val sa = sin(angle)
                        val rx = offX * ca - offY * sa
                        val ry = offX * sa + offY * ca
                        nx = cx + rx * invLw
                        ny = cy + ry * invLh
                    }
                    WarpMode.BLOAT -> {
                        val scale = 1f + falloff * strength * 0.085f
                        nx = cx + offX * scale * invLw
                        ny = cy + offY * scale * invLh
                    }
                    WarpMode.PINCH -> {
                        val scale = 1f - falloff * strength * 0.085f
                        nx = cx + offX * scale * invLw
                        ny = cy + offY * scale * invLh
                    }
                    WarpMode.RESTORE -> {
                        val blend = (falloff * (0.12f + 0.48f * strength)).coerceIn(0f, 1f)
                        nx = vx + (rest[idx] - vx) * blend
                        ny = vy + (rest[idx + 1] - vy) * blend
                    }
                }

                nx = nx.coerceIn(minBound, maxBound)
                ny = ny.coerceIn(minBound, maxBound)
                if (nx != vx || ny != vy) {
                    verts[idx] = nx
                    verts[idx + 1] = ny
                    moved = true
                }
            }
        }
        return moved
    }

    /**
     * Draws the live warped mesh directly onto the hardware-accelerated Canvas.
     * Zero Bitmap allocation and zero pixel loops per frame.
     */
    fun drawPreviewMesh(
        canvas: Canvas,
        layer: ImageLayer,
        session: WarpSession,
        compareOriginal: Boolean = false
    ) {
        if (session.isDisposed) return
        val bmp = session.previewBmp
        if (bmp.isRecycled) return

        val hw = layer.width * 0.5f
        val hh = layer.height * 0.5f
        val paint = session.previewPaint
        paint.alpha = ((layer.opacity.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(0, 255)

        canvas.save()
        canvas.translate(layer.x, layer.y)
        if (layer.rotation != 0f) canvas.rotate(layer.rotation)
        canvas.scale(if (layer.flipH) -1f else 1f, if (layer.flipV) -1f else 1f)

        if (compareOriginal || !session.hasChanges) {
            val dst = android.graphics.RectF(-hw, -hh, hw, hh)
            canvas.drawBitmap(bmp, null, dst, paint)
        } else {
            val srcVerts = session.meshVerts
            val drawVerts = session.screenDrawVerts
            val lw = layer.width
            val lh = layer.height
            var i = 0
            while (i + 1 < srcVerts.size) {
                drawVerts[i] = srcVerts[i] * lw - hw
                drawVerts[i + 1] = srcVerts[i + 1] * lh - hh
                i += 2
            }
            canvas.drawBitmapMesh(
                bmp,
                session.cols,
                session.rows,
                drawVerts,
                0,
                null,
                0,
                paint
            )
        }

        canvas.restore()
    }

    /**
     * Renders the final full-resolution warped image ONCE from the untouched original Bitmap
     * using OpenGL ES 2.0 (GpuMeshWarpEngine), preserving alpha transparency and exact geometry.
     *
     * Must be called on a background thread.
     */
    fun renderFinalAndMeasure(
        session: WarpSession,
        flipH: Boolean,
        flipV: Boolean,
        rotationDeg: Float
    ): RenderCommitResult {
        val orig = session.origFullBmp
        val bounds = GpuMeshWarpEngine.computeMeshBounds(session.meshVerts)

        val rawOutW = (orig.width * bounds.width).roundToInt().coerceAtLeast(16)
        val rawOutH = (orig.height * bounds.height).roundToInt().coerceAtLeast(16)
        val outMax = max(rawOutW, rawOutH)
        val outScale = if (outMax > MAX_OUTPUT_DIM) MAX_OUTPUT_DIM.toFloat() / outMax.toFloat() else 1f
        val outW = (rawOutW * outScale).roundToInt().coerceAtLeast(16)
        val outH = (rawOutH * outScale).roundToInt().coerceAtLeast(16)

        val gpuOut = GpuMeshWarpEngine.renderFullRes(
            original = orig,
            cols = session.cols,
            rows = session.rows,
            meshVerts = session.meshVerts,
            restTexCoords = session.restVerts,
            bounds = bounds,
            outWidth = outW,
            outHeight = outH
        )

        // Compute exact canvas center offset accounting for flip and rotation.
        val centerU = (bounds.minX + bounds.maxX) * 0.5f
        val centerV = (bounds.minY + bounds.maxY) * 0.5f
        val lx = ((if (flipH) 1f - centerU else centerU) - 0.5f) * session.layerW
        val ly = ((if (flipV) 1f - centerV else centerV) - 0.5f) * session.layerH
        val rad = rotationDeg * PI / 180.0
        val dxCanvas = (lx * cos(rad) - ly * sin(rad)).toFloat()
        val dyCanvas = (lx * sin(rad) + ly * cos(rad)).toFloat()

        return RenderCommitResult(
            trimmedBmp = gpuOut.bitmap,
            centerOffsetCanvasX = dxCanvas,
            centerOffsetCanvasY = dyCanvas,
            newCanvasW = max(16f, bounds.width * session.layerW),
            newCanvasH = max(16f, bounds.height * session.layerH),
            usedGpu = gpuOut.usedGpu,
            tiled = gpuOut.tiled
        )
    }

    fun saveWarpedBitmap(context: Context, bmp: Bitmap, sourceUri: String? = null): String? {
        if (bmp.isRecycled) return null
        return runCatching {
            val dir = File(context.filesDir, "media").apply { mkdirs() }
            val lowerUri = sourceUri?.lowercase().orEmpty()
            val cleanUri = lowerUri.substringBefore('?').substringBefore('#')
            val mime = if (!sourceUri.isNullOrBlank() && sourceUri.startsWith("content://")) {
                runCatching { context.contentResolver.getType(android.net.Uri.parse(sourceUri))?.lowercase() }.getOrNull().orEmpty()
            } else {
                ""
            }
            val isSrcPng = cleanUri.endsWith(".png") || mime == "image/png"
            val isSrcJpg = cleanUri.endsWith(".jpg") || cleanUri.endsWith(".jpeg") || mime == "image/jpeg" || mime == "image/jpg"
            val isSrcWebp = cleanUri.endsWith(".webp") || mime == "image/webp"

            val (ext, fmt, quality) = when {
                isSrcPng -> Triple("png", Bitmap.CompressFormat.PNG, 100)
                isSrcJpg && !bmp.hasAlpha() -> Triple("jpg", Bitmap.CompressFormat.JPEG, 95)
                isSrcWebp -> {
                    val webpFmt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        Bitmap.CompressFormat.WEBP_LOSSLESS
                    } else {
                        @Suppress("DEPRECATION")
                        Bitmap.CompressFormat.WEBP
                    }
                    Triple("webp", webpFmt, 100)
                }
                bmp.hasAlpha() -> Triple("png", Bitmap.CompressFormat.PNG, 100)
                else -> Triple("jpg", Bitmap.CompressFormat.JPEG, 95)
            }
            val file = File(dir, "warped_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}.$ext")
            FileOutputStream(file).use { out ->
                bmp.compress(fmt, quality, out)
            }
            file.absolutePath
        }.getOrNull()
    }

    /**
     * Computes the tight bounding Rect of pixels with non-zero alpha.
     * Uses a single row buffer to avoid full-frame IntArray allocations.
     */
    fun extractNonZeroRect(bmp: Bitmap): Rect {
        if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            return Rect(0, 0, 1, 1)
        }
        val w = bmp.width
        val h = bmp.height
        val row = IntArray(w)
        var minX = w
        var minY = h
        var maxX = -1
        var maxY = -1
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                if ((row[x] ushr 24) != 0) {
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
        }
        return if (maxX < minX || maxY < minY) {
            Rect(0, 0, 1, 1)
        } else {
            Rect(minX, minY, maxX + 1, maxY + 1)
        }
    }
}
