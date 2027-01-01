package com.tzerone.tzphotoedit.engine

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Offscreen OpenGL ES 2.0 GPU mesh warp renderer.
 *
 * Design notes:
 * - Uses EGL14 Pbuffer + FBO (inspired by android-gpuimage's PixelBuffer concept,
 *   without bundling any library code).
 * - Renders directly from the untouched original image once on Apply.
 * - Queries GL_MAX_TEXTURE_SIZE at runtime; images exceeding the hardware limit
 *   are rendered in tiles and stitched into the final full-resolution ARGB_8888 Bitmap.
 * - Preserves full alpha transparency (clears to transparent black and uses premultiplied
 *   blending compatible with Android ARGB_8888 Bitmaps).
 * - Falls back safely to hardware/Skia Canvas.drawBitmapMesh only if EGL context creation
 *   fails on an unsupported emulator/device.
 */
object GpuMeshWarpEngine {

    private const val VERTEX_SHADER = """
        attribute vec2 aPosition;
        attribute vec2 aTexCoord;
        uniform vec4 uViewRect;
        varying vec2 vTexCoord;
        void main() {
            float nx = (aPosition.x - uViewRect.x) / uViewRect.z;
            float ny = (aPosition.y - uViewRect.y) / uViewRect.w;
            gl_Position = vec4(nx * 2.0 - 1.0, ny * 2.0 - 1.0, 0.0, 1.0);
            vTexCoord = aTexCoord;
        }
    """

    private const val FRAGMENT_SHADER = """
        precision highp float;
        varying vec2 vTexCoord;
        uniform sampler2D uTexture;
        void main() {
            vec4 col = texture2D(uTexture, vTexCoord);
            gl_FragColor = col;
        }
    """

    /**
     * Normalized bounding box of the deformed mesh in [0..1] image-space units.
     * Can extend outside [0, 1] when the user pushes/bloats pixels beyond the original edges.
     */
    data class MeshBounds(
        val minX: Float,
        val minY: Float,
        val maxX: Float,
        val maxY: Float
    ) {
        val width: Float get() = (maxX - minX).coerceAtLeast(1e-4f)
        val height: Float get() = (maxY - minY).coerceAtLeast(1e-4f)
    }

    data class RenderOutput(
        val bitmap: Bitmap,
        val usedGpu: Boolean,
        val tiled: Boolean
    )

    fun computeMeshBounds(meshVerts: FloatArray): MeshBounds {
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 1 < meshVerts.size) {
            val x = meshVerts[i]
            val y = meshVerts[i + 1]
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            i += 2
        }
        if (!minX.isFinite() || !minY.isFinite() || !maxX.isFinite() || !maxY.isFinite()) {
            return MeshBounds(0f, 0f, 1f, 1f)
        }
        return MeshBounds(minX, minY, maxX, maxY)
    }

    /**
     * Builds triangle indices for a (cols+1) x (rows+1) grid using 16-bit indices.
     * Note: 64x64 grid has 4,225 vertices which fits comfortably in unsigned short (max 65,535).
     */
    fun buildGridIndices(cols: Int, rows: Int): ShortArray {
        val indices = ShortArray(cols * rows * 6)
        val stride = cols + 1
        var ptr = 0
        for (r in 0 until rows) {
            val row0 = r * stride
            val row1 = (r + 1) * stride
            for (c in 0 until cols) {
                val i00 = (row0 + c).toShort()
                val i10 = (row0 + c + 1).toShort()
                val i01 = (row1 + c).toShort()
                val i11 = (row1 + c + 1).toShort()
                indices[ptr++] = i00
                indices[ptr++] = i01
                indices[ptr++] = i10
                indices[ptr++] = i10
                indices[ptr++] = i01
                indices[ptr++] = i11
            }
        }
        return indices
    }

    /**
     * Renders the full-resolution warped image directly from [original] using OpenGL ES 2.0.
     * Automatically tiles if the source texture or output dimensions exceed GL_MAX_TEXTURE_SIZE.
     *
     * Must be called on a background thread (never on the UI thread).
     */
    fun renderFullRes(
        original: Bitmap,
        cols: Int,
        rows: Int,
        meshVerts: FloatArray,
        restTexCoords: FloatArray,
        bounds: MeshBounds,
        outWidth: Int,
        outHeight: Int
    ): RenderOutput {
        val safeW = outWidth.coerceAtLeast(1)
        val safeH = outHeight.coerceAtLeast(1)

        val gpuResult = runCatching {
            renderWithEgl2(
                original = original,
                cols = cols,
                rows = rows,
                meshVerts = meshVerts,
                restTexCoords = restTexCoords,
                bounds = bounds,
                outWidth = safeW,
                outHeight = safeH
            )
        }.getOrNull()

        if (gpuResult != null) {
            return gpuResult
        }

        // Safe fallback only if EGL/GLES20 context cannot be created on the device.
        val fallbackBmp = renderWithCanvasFallback(
            original = original,
            cols = cols,
            rows = rows,
            meshVerts = meshVerts,
            bounds = bounds,
            outWidth = safeW,
            outHeight = safeH
        )
        return RenderOutput(bitmap = fallbackBmp, usedGpu = false, tiled = false)
    }

    private fun renderWithEgl2(
        original: Bitmap,
        cols: Int,
        rows: Int,
        meshVerts: FloatArray,
        restTexCoords: FloatArray,
        bounds: MeshBounds,
        outWidth: Int,
        outHeight: Int
    ): RenderOutput? {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var surface: EGLSurface = EGL14.EGL_NO_SURFACE
        var program = 0
        val texIds = IntArray(1)
        var fboId = 0
        var fboTexId = 0

        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            if (display == EGL14.EGL_NO_DISPLAY) return null

            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_DEPTH_SIZE, 0,
                EGL14.EGL_STENCIL_SIZE, 0,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                return null
            }
            val config = configs[0]

            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, config, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            if (context == EGL14.EGL_NO_CONTEXT) return null

            // Small bootstrap Pbuffer; actual rendering happens into sized FBO tiles.
            val pbufAttribs = intArrayOf(EGL14.EGL_WIDTH, 16, EGL14.EGL_HEIGHT, 16, EGL14.EGL_NONE)
            surface = EGL14.eglCreatePbufferSurface(display, config, pbufAttribs, 0)
            if (surface == EGL14.EGL_NO_SURFACE) return null
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null

            val maxTexArr = IntArray(1)
            GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, maxTexArr, 0)
            val maxTexSize = max(512, maxTexArr[0])

            program = linkProgram(VERTEX_SHADER, FRAGMENT_SHADER)
            if (program == 0) return null

            val aPosLoc = GLES20.glGetAttribLocation(program, "aPosition")
            val aTexLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            val uViewRectLoc = GLES20.glGetUniformLocation(program, "uViewRect")
            val uTextureLoc = GLES20.glGetUniformLocation(program, "uTexture")

            // Upload source texture (tiled if source bitmap itself exceeds GL_MAX_TEXTURE_SIZE)
            val srcW = original.width
            val srcH = original.height
            val srcNeedsTiling = srcW > maxTexSize || srcH > maxTexSize
            val dstNeedsTiling = outWidth > maxTexSize || outHeight > maxTexSize

            val posBuffer = floatToDirectBuffer(meshVerts)
            val texBuffer = floatToDirectBuffer(restTexCoords)
            val indices = buildGridIndices(cols, rows)
            val indexBuffer = shortToDirectBuffer(indices)

            val outputBmp = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
            val stitchCanvas = Canvas(outputBmp)
            stitchCanvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)

            GLES20.glUseProgram(program)
            GLES20.glEnableVertexAttribArray(aPosLoc)
            GLES20.glEnableVertexAttribArray(aTexLoc)
            GLES20.glVertexAttribPointer(aPosLoc, 2, GLES20.GL_FLOAT, false, 0, posBuffer)
            GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, texBuffer)
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glEnable(GLES20.GL_BLEND)
            GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)

            if (!srcNeedsTiling) {
                GLES20.glGenTextures(1, texIds, 0)
                val texId = texIds[0]
                GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, original, 0)
                GLES20.glUniform1i(uTextureLoc, 0)

                val tileSize = min(maxTexSize, 2048)
                val tileCols = ceil(outWidth.toFloat() / tileSize).toInt().coerceAtLeast(1)
                val tileRows = ceil(outHeight.toFloat() / tileSize).toInt().coerceAtLeast(1)

                val fboArr = IntArray(1)
                val fboTexArr = IntArray(1)
                GLES20.glGenFramebuffers(1, fboArr, 0)
                GLES20.glGenTextures(1, fboTexArr, 0)
                fboId = fboArr[0]
                fboTexId = fboTexArr[0]

                var lastFboW = -1
                var lastFboH = -1
                var readBuf: ByteBuffer? = null
                var tileBmp: Bitmap? = null

                try {
                    for (tr in 0 until tileRows) {
                        val ty = tr * tileSize
                        val th = min(tileSize, outHeight - ty)
                        for (tc in 0 until tileCols) {
                            val tx = tc * tileSize
                            val tw = min(tileSize, outWidth - tx)

                            GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
                            if (tw != lastFboW || th != lastFboH) {
                                GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexId)
                                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                                GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                                GLES20.glTexImage2D(
                                    GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0,
                                    GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                                )
                                GLES20.glFramebufferTexture2D(
                                    GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                                    GLES20.GL_TEXTURE_2D, fboTexId, 0
                                )
                                val needed = tw * th * 4
                                if (readBuf == null || readBuf.capacity() < needed) {
                                    readBuf = ByteBuffer.allocateDirect(needed).order(ByteOrder.nativeOrder())
                                }
                                if (tileBmp == null || tileBmp.width != tw || tileBmp.height != th) {
                                    tileBmp?.recycle()
                                    tileBmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                                }
                                lastFboW = tw
                                lastFboH = th
                            }

                            val status = GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER)
                            if (status != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                                outputBmp.recycle()
                                return null
                            }

                            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
                            GLES20.glViewport(0, 0, tw, th)
                            GLES20.glClearColor(0f, 0f, 0f, 0f)
                            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

                            val vx = bounds.minX + (tx.toFloat() / outWidth.toFloat()) * bounds.width
                            val vy = bounds.minY + (ty.toFloat() / outHeight.toFloat()) * bounds.height
                            val vw = (tw.toFloat() / outWidth.toFloat()) * bounds.width
                            val vh = (th.toFloat() / outHeight.toFloat()) * bounds.height
                            GLES20.glUniform4f(uViewRectLoc, vx, vy, vw, vh)

                            GLES20.glDrawElements(GLES20.GL_TRIANGLES, indices.size, GLES20.GL_UNSIGNED_SHORT, indexBuffer)
                            GLES20.glFinish()

                            readBuf?.position(0)
                            if (readBuf != null && tileBmp != null) {
                                GLES20.glReadPixels(0, 0, tw, th, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readBuf)
                                readBuf.position(0)
                                tileBmp.copyPixelsFromBuffer(readBuf)
                                stitchCanvas.drawBitmap(tileBmp, tx.toFloat(), ty.toFloat(), null)
                            }
                        }
                    }
                } finally {
                    tileBmp?.let { if (!it.isRecycled) it.recycle() }
                }

                return RenderOutput(
                    bitmap = outputBmp,
                    usedGpu = true,
                    tiled = dstNeedsTiling || (tileCols > 1 || tileRows > 1)
                )
            } else {
                // Source bitmap itself exceeds GL_MAX_TEXTURE_SIZE: render source tiles mapped onto the same mesh.
                val srcTile = min(maxTexSize, 2048)
                val sCols = ceil(srcW.toFloat() / srcTile).toInt().coerceAtLeast(1)
                val sRows = ceil(srcH.toFloat() / srcTile).toInt().coerceAtLeast(1)

                val outTile = min(maxTexSize, 2048)
                val dCols = ceil(outWidth.toFloat() / outTile).toInt().coerceAtLeast(1)
                val dRows = ceil(outHeight.toFloat() / outTile).toInt().coerceAtLeast(1)

                val fboArr = IntArray(1)
                val fboTexArr = IntArray(1)
                GLES20.glGenFramebuffers(1, fboArr, 0)
                GLES20.glGenTextures(1, fboTexArr, 0)
                fboId = fboArr[0]
                fboTexId = fboTexArr[0]

                GLES20.glGenTextures(1, texIds, 0)
                val tileTexId = texIds[0]
                GLES20.glUniform1i(uTextureLoc, 0)

                val subTexCoords = FloatArray(restTexCoords.size)
                val subTexBuf = ByteBuffer.allocateDirect(subTexCoords.size * 4)
                    .order(ByteOrder.nativeOrder()).asFloatBuffer()

                // Outer loop per destination tile so the FBO is cleared once and all overlapping source tiles composite cleanly.
                for (dr in 0 until dRows) {
                    val ty = dr * outTile
                    val th = min(outTile, outHeight - ty)
                    for (dc in 0 until dCols) {
                        val tx = dc * outTile
                        val tw = min(outTile, outWidth - tx)

                        GLES20.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, fboId)
                        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, fboTexId)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                        GLES20.glTexImage2D(
                            GLES20.GL_TEXTURE_2D, 0, GLES20.GL_RGBA, tw, th, 0,
                            GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, null
                        )
                        GLES20.glFramebufferTexture2D(
                            GLES20.GL_FRAMEBUFFER, GLES20.GL_COLOR_ATTACHMENT0,
                            GLES20.GL_TEXTURE_2D, fboTexId, 0
                        )
                        if (GLES20.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                            outputBmp.recycle()
                            return null
                        }

                        GLES20.glViewport(0, 0, tw, th)
                        GLES20.glClearColor(0f, 0f, 0f, 0f)
                        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)

                        val vx = bounds.minX + (tx.toFloat() / outWidth.toFloat()) * bounds.width
                        val vy = bounds.minY + (ty.toFloat() / outHeight.toFloat()) * bounds.height
                        val vw = (tw.toFloat() / outWidth.toFloat()) * bounds.width
                        val vh = (th.toFloat() / outHeight.toFloat()) * bounds.height
                        GLES20.glUniform4f(uViewRectLoc, vx, vy, vw, vh)

                        for (sr in 0 until sRows) {
                            val sy = sr * srcTile
                            val sh = min(srcTile, srcH - sy)
                            val v0 = sy.toFloat() / srcH.toFloat()
                            val v1 = (sy + sh).toFloat() / srcH.toFloat()
                            for (sc in 0 until sCols) {
                                val sx = sc * srcTile
                                val sw = min(srcTile, srcW - sx)
                                val u0 = sx.toFloat() / srcW.toFloat()
                                val u1 = (sx + sw).toFloat() / srcW.toFloat()

                                val cellIndices = ArrayList<Short>(indices.size / (sCols * sRows) + 128)
                                var t = 0
                                while (t + 2 < indices.size) {
                                    val ia = indices[t].toInt() and 0xFFFF
                                    val ib = indices[t + 1].toInt() and 0xFFFF
                                    val ic = indices[t + 2].toInt() and 0xFFFF
                                    val ax = restTexCoords[ia * 2]
                                    val ay = restTexCoords[ia * 2 + 1]
                                    val bx = restTexCoords[ib * 2]
                                    val by = restTexCoords[ib * 2 + 1]
                                    val cx = restTexCoords[ic * 2]
                                    val cy = restTexCoords[ic * 2 + 1]
                                    val triMaxU = max(ax, max(bx, cx))
                                    val triMinU = min(ax, min(bx, cx))
                                    val triMaxV = max(ay, max(by, cy))
                                    val triMinV = min(ay, min(by, cy))
                                    if (triMaxU >= u0 && triMinU <= u1 && triMaxV >= v0 && triMinV <= v1) {
                                        cellIndices.add(indices[t])
                                        cellIndices.add(indices[t + 1])
                                        cellIndices.add(indices[t + 2])
                                    }
                                    t += 3
                                }
                                if (cellIndices.isEmpty()) continue

                                val srcSub = Bitmap.createBitmap(original, sx, sy, sw, sh)
                                try {
                                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tileTexId)
                                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
                                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
                                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
                                    GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
                                    GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, srcSub, 0)
                                } finally {
                                    if (!srcSub.isRecycled) srcSub.recycle()
                                }

                                val du = (u1 - u0).coerceAtLeast(1e-6f)
                                val dv = (v1 - v0).coerceAtLeast(1e-6f)
                                var k = 0
                                while (k + 1 < restTexCoords.size) {
                                    subTexCoords[k] = (restTexCoords[k] - u0) / du
                                    subTexCoords[k + 1] = (restTexCoords[k + 1] - v0) / dv
                                    k += 2
                                }
                                subTexBuf.clear()
                                subTexBuf.put(subTexCoords)
                                subTexBuf.position(0)
                                GLES20.glVertexAttribPointer(aTexLoc, 2, GLES20.GL_FLOAT, false, 0, subTexBuf)

                                val subIdxArr = ShortArray(cellIndices.size) { cellIndices[it] }
                                val subIdxBuf = shortToDirectBuffer(subIdxArr)
                                GLES20.glDrawElements(GLES20.GL_TRIANGLES, subIdxArr.size, GLES20.GL_UNSIGNED_SHORT, subIdxBuf)
                            }
                        }

                        GLES20.glFinish()
                        val readBuf = ByteBuffer.allocateDirect(tw * th * 4).order(ByteOrder.nativeOrder())
                        GLES20.glReadPixels(0, 0, tw, th, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, readBuf)
                        readBuf.position(0)
                        val tileBmp = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                        try {
                            tileBmp.copyPixelsFromBuffer(readBuf)
                            stitchCanvas.drawBitmap(tileBmp, tx.toFloat(), ty.toFloat(), null)
                        } finally {
                            if (!tileBmp.isRecycled) tileBmp.recycle()
                        }
                    }
                }

                return RenderOutput(bitmap = outputBmp, usedGpu = true, tiled = true)
            }
        } finally {
            if (display != EGL14.EGL_NO_DISPLAY && context != EGL14.EGL_NO_CONTEXT) {
                if (texIds[0] != 0) GLES20.glDeleteTextures(1, texIds, 0)
                if (fboTexId != 0) GLES20.glDeleteTextures(1, intArrayOf(fboTexId), 0)
                if (fboId != 0) GLES20.glDeleteFramebuffers(1, intArrayOf(fboId), 0)
                if (program != 0) GLES20.glDeleteProgram(program)
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (display != EGL14.EGL_NO_DISPLAY) {
                if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
                if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                EGL14.eglTerminate(display)
            }
        }
    }

    private fun renderWithCanvasFallback(
        original: Bitmap,
        cols: Int,
        rows: Int,
        meshVerts: FloatArray,
        bounds: MeshBounds,
        outWidth: Int,
        outHeight: Int
    ): Bitmap {
        val outBmp = Bitmap.createBitmap(outWidth, outHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(outBmp)
        canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
        val mapped = FloatArray(meshVerts.size)
        val invW = outWidth.toFloat() / bounds.width
        val invH = outHeight.toFloat() / bounds.height
        var i = 0
        while (i + 1 < meshVerts.size) {
            mapped[i] = (meshVerts[i] - bounds.minX) * invW
            mapped[i + 1] = (meshVerts[i + 1] - bounds.minY) * invH
            i += 2
        }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        canvas.drawBitmapMesh(original, cols, rows, mapped, 0, null, 0, paint)
        return outBmp
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, compiled, 0)
        if (compiled[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }

    private fun linkProgram(vertSrc: String, fragSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertSrc)
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragSrc)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES20.glDeleteShader(vs)
            if (fs != 0) GLES20.glDeleteShader(fs)
            return 0
        }
        val prog = GLES20.glCreateProgram()
        if (prog == 0) {
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            return 0
        }
        GLES20.glAttachShader(prog, vs)
        GLES20.glAttachShader(prog, fs)
        GLES20.glLinkProgram(prog)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, linked, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linked[0] == 0) {
            GLES20.glDeleteProgram(prog)
            return 0
        }
        return prog
    }

    private fun floatToDirectBuffer(data: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(data.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .apply {
                put(data)
                position(0)
            }

    private fun shortToDirectBuffer(data: ShortArray): ShortBuffer =
        ByteBuffer.allocateDirect(data.size * 2)
            .order(ByteOrder.nativeOrder())
            .asShortBuffer()
            .apply {
                put(data)
                position(0)
            }
}
