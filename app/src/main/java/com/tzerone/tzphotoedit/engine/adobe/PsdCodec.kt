package com.tzerone.tzphotoedit.engine.adobe

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerBlendMode
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.zip.Inflater
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Kotlin & Android streaming Adobe Photoshop (.PSD) binary codec.
 * Supports:
 * - Layered PSD Export (8BPS v1, 8-bit RGB/RGBA, PackBits RLE, blend modes, opacity, visibility, Unicode layer names, composite preview)
 * - Layered & Flattened PSD Import (extracts individual layers as editable ImageLayers with blend mode, opacity, position & bounds)
 */
object PsdCodec {

    private const val MAX_EXPORT_DIM = 4096
    internal const val MAX_IMPORT_DIM = 8192
    private const val MAX_LAYER_PIXEL_BUDGET = 16_777_216L // 16 MP cap per decoded layer to prevent OOM on 500MB PSDs

    fun isPsdHeader(bytes: ByteArray): Boolean {
        return bytes.size >= 26 &&
            bytes[0] == '8'.code.toByte() &&
            bytes[1] == 'B'.code.toByte() &&
            bytes[2] == 'P'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isPsdMagicPrefix(bytes: ByteArray): Boolean {
        return bytes.size >= 4 &&
            bytes[0] == '8'.code.toByte() &&
            bytes[1] == 'B'.code.toByte() &&
            bytes[2] == 'P'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()
    }

    fun isPsdFileHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 26L) return false
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val head = ByteArray(26)
                val n = raf.read(head)
                n >= 26 && isPsdHeader(head)
            }
        }.getOrDefault(false)
    }

    // =========================================================================
    // 1. Export Project Artboard -> Layered Adobe Photoshop (.PSD)
    // =========================================================================

    fun encodeProjectToPsdBytes(
        context: Context,
        project: ProjectState,
        artboard: ArtboardState,
        requestedW: Int = artboard.width,
        requestedH: Int = artboard.height
    ): ByteArray {
        val scaleDown = min(1f, MAX_EXPORT_DIM.toFloat() / max(requestedW, requestedH).coerceAtLeast(1))
        val outW = (requestedW * scaleDown).roundToInt().coerceIn(8, MAX_EXPORT_DIM)
        val outH = (requestedH * scaleDown).roundToInt().coerceIn(8, MAX_EXPORT_DIM)

        val gMap = project.groupMap()
        val containedIds = if (project.effectiveArtboards().size > 1) {
            MultiSelectAndArtboardMath.findContainedLayerIds(artboard, project.layers)
        } else null
        val visibleLayers = project.layers.filter { layer ->
            !project.isLayerEffectivelyHidden(layer, gMap) &&
                (containedIds == null || layer.id in containedIds)
        }

        data class PsdLayerEntry(
            val name: String,
            val top: Int,
            val left: Int,
            val bottom: Int,
            val right: Int,
            val opacity: Int,
            val blendKey: String,
            val hidden: Boolean,
            val channels: List<Pair<Int, ByteArray>> // channelId (-1,0,1,2) -> compressed PackBits payload (without 2-byte compression header)
        )

        val entries = ArrayList<PsdLayerEntry>(visibleLayers.size + 1)

        // Background layer at bottom if not pure transparent
        if (artboard.background.type != BackgroundType.TRANSPARENT) {
            val bgProj = project.copy(
                layers = emptyList(),
                width = artboard.width,
                height = artboard.height,
                background = artboard.background
            )
            val bgBmp = TzPhotoEditRenderer.exportArtboardToBitmap(
                context = context,
                project = bgProj,
                artboard = artboard,
                outWidth = outW,
                outHeight = outH,
                includeBackground = true
            )
            try {
                encodeBitmapRegionChannels(bgBmp, 0, 0, outW, outH)?.let { ch ->
                    entries.add(
                        PsdLayerEntry(
                            name = "Background",
                            top = 0,
                            left = 0,
                            bottom = outH,
                            right = outW,
                            opacity = 255,
                            blendKey = "norm",
                            hidden = false,
                            channels = ch
                        )
                    )
                }
            } finally {
                if (!bgBmp.isRecycled) bgBmp.recycle()
            }
        }

        // Individual editable layers (bottom -> top)
        val transparentAb = artboard.copy(background = BackgroundState(type = BackgroundType.TRANSPARENT))
        for (layer in visibleLayers) {
            val isolatedLayer = layer.copyBase(
                opacity = 100,
                blendMode = LayerBlendMode.NORMAL,
                hidden = false
            )
            val singleProj = project.copy(
                layers = listOf(isolatedLayer),
                background = BackgroundState(type = BackgroundType.TRANSPARENT)
            )
            val layerBmp = TzPhotoEditRenderer.exportArtboardToBitmap(
                context = context,
                project = singleProj,
                artboard = transparentAb,
                outWidth = outW,
                outHeight = outH,
                includeBackground = false
            )
            try {
                val tight = findOpaqueBounds(layerBmp)
                if (tight != null) {
                    val (l, t, r, b) = tight
                    encodeBitmapRegionChannels(layerBmp, l, t, r, b)?.let { ch ->
                        entries.add(
                            PsdLayerEntry(
                                name = layer.name.ifBlank { "Layer" },
                                top = t,
                                left = l,
                                bottom = b,
                                right = r,
                                opacity = ((layer.opacity.coerceIn(0, 100) / 100f) * 255f).roundToInt().coerceIn(0, 255),
                                blendKey = toPsdBlendKey(layer.blendMode),
                                hidden = false,
                                channels = ch
                            )
                        )
                    }
                }
            } finally {
                if (!layerBmp.isRecycled) layerBmp.recycle()
            }
        }

        val out = ByteArrayOutputStream(65536)

        // 1. File Header (26 bytes)
        out.write("8BPS".toByteArray(Charsets.ISO_8859_1))
        writeU16BE(out, 1) // Version 1
        out.write(ByteArray(6)) // Reserved 6 zero bytes
        writeU16BE(out, 4) // 4 channels: R, G, B, A
        writeS32BE(out, outH)
        writeS32BE(out, outW)
        writeU16BE(out, 8) // 8 bits per channel
        writeU16BE(out, 3) // RGB Color Mode

        // 2. Color Mode Data Section (4 bytes)
        writeS32BE(out, 0)

        // 3. Image Resources Section (Resolution Info 8BIM 0x03ED)
        val resSection = ByteArrayOutputStream(64)
        resSection.write("8BIM".toByteArray(Charsets.ISO_8859_1))
        writeU16BE(resSection, 0x03ED) // ResolutionInfo
        writeU16BE(resSection, 0) // Pascal name "" padded to even (2 bytes)
        writeS32BE(resSection, 16) // data length
        val dpiFixed = (project.dpi.coerceIn(72f, 600f) * 65536f).roundToInt()
        writeS32BE(resSection, dpiFixed) // hRes
        writeU16BE(resSection, 1) // hResUnit = px/inch
        writeU16BE(resSection, 1) // widthUnit = inch
        writeS32BE(resSection, dpiFixed) // vRes
        writeU16BE(resSection, 1) // vResUnit = px/inch
        writeU16BE(resSection, 1) // heightUnit = inch
        val resBytes = resSection.toByteArray()
        writeS32BE(out, resBytes.size)
        out.write(resBytes)

        // 4. Layer and Mask Information Section
        if (entries.isEmpty()) {
            writeS32BE(out, 0)
        } else {
            val layerInfoBuf = ByteArrayOutputStream(65536)
            writeS16BE(layerInfoBuf, entries.size) // layer count

            // Layer records
            for (e in entries) {
                writeS32BE(layerInfoBuf, e.top)
                writeS32BE(layerInfoBuf, e.left)
                writeS32BE(layerInfoBuf, e.bottom)
                writeS32BE(layerInfoBuf, e.right)
                writeU16BE(layerInfoBuf, e.channels.size)
                for ((chId, chPayload) in e.channels) {
                    writeS16BE(layerInfoBuf, chId)
                    writeS32BE(layerInfoBuf, 2 + chPayload.size) // +2 for compression u16
                }
                layerInfoBuf.write("8BIM".toByteArray(Charsets.ISO_8859_1))
                layerInfoBuf.write(e.blendKey.toByteArray(Charsets.ISO_8859_1), 0, 4)
                layerInfoBuf.write(e.opacity and 0xFF)
                layerInfoBuf.write(0) // clipping = base
                layerInfoBuf.write(if (e.hidden) 2 else 0) // flags
                layerInfoBuf.write(0) // filler

                // Extra data: mask(0) + blending ranges(0) + Pascal name (padded to 4) + Unicode name (luni)
                val extraBuf = ByteArrayOutputStream(128)
                writeS32BE(extraBuf, 0) // layer mask data len
                writeS32BE(extraBuf, 0) // blending ranges len

                val asciiName = e.name.take(64).toByteArray(Charsets.ISO_8859_1)
                val pLen = asciiName.size.coerceAtMost(255)
                extraBuf.write(pLen)
                extraBuf.write(asciiName, 0, pLen)
                val totalPascal = 1 + pLen
                val pad4 = (4 - (totalPascal and 3)) and 3
                repeat(pad4) { extraBuf.write(0) }

                // Unicode layer name ('luni' tagged block)
                val utf16Chars = e.name.toCharArray()
                val luniDataLen = 4 + utf16Chars.size * 2
                val luniPad = if ((luniDataLen and 1) != 0) 1 else 0
                extraBuf.write("8BIMluni".toByteArray(Charsets.ISO_8859_1))
                writeS32BE(extraBuf, luniDataLen + luniPad)
                writeS32BE(extraBuf, utf16Chars.size)
                for (ch in utf16Chars) {
                    writeU16BE(extraBuf, ch.code)
                }
                repeat(luniPad) { extraBuf.write(0) }

                val extraBytes = extraBuf.toByteArray()
                writeS32BE(layerInfoBuf, extraBytes.size)
                layerInfoBuf.write(extraBytes)
            }

            // Channel image data (matching order of records & channels)
            for (e in entries) {
                for ((_, chPayload) in e.channels) {
                    writeU16BE(layerInfoBuf, 1) // compression = 1 (PackBits RLE)
                    layerInfoBuf.write(chPayload)
                }
            }

            if ((layerInfoBuf.size() and 1) != 0) layerInfoBuf.write(0)
            val layerInfoBytes = layerInfoBuf.toByteArray()

            val layerAndMaskSection = ByteArrayOutputStream(layerInfoBytes.size + 16)
            writeS32BE(layerAndMaskSection, layerInfoBytes.size)
            layerAndMaskSection.write(layerInfoBytes)
            writeS32BE(layerAndMaskSection, 0) // Global layer mask info length = 0

            val lmBytes = layerAndMaskSection.toByteArray()
            writeS32BE(out, lmBytes.size)
            out.write(lmBytes)
        }

        // 5. Image Data Section (Composite RGBA, PackBits RLE)
        val compBmp = TzPhotoEditRenderer.exportArtboardToBitmap(
            context = context,
            project = project,
            artboard = artboard,
            outWidth = outW,
            outHeight = outH,
            includeBackground = true
        )
        try {
            writeCompositePackBitsImageData(out, compBmp)
        } finally {
            if (!compBmp.isRecycled) compBmp.recycle()
        }

        return out.toByteArray()
    }

    // =========================================================================
    // 2. Import Adobe Photoshop (.PSD) -> Editable Layered ProjectState
    // =========================================================================

    internal interface PsdByteSource : Closeable {
        val length: Long
        fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int
        fun readRange(pos: Long, len: Int): ByteArray {
            if (len <= 0) return ByteArray(0)
            val out = ByteArray(len)
            val n = readBytes(pos, out, 0, len)
            return if (n == len) out else out.copyOf(n.coerceAtLeast(0))
        }
        fun u8(pos: Long): Int
        fun u16BE(pos: Long): Int
        fun s16BE(pos: Long): Int {
            val u = u16BE(pos)
            return if (u >= 0x8000) u - 0x10000 else u
        }
        fun s32BE(pos: Long): Int
        fun u32BE(pos: Long): Long = s32BE(pos).toLong() and 0xFFFFFFFFL
    }

    internal class ByteArrayPsdSource(private val data: ByteArray) : PsdByteSource {
        override val length: Long = data.size.toLong()
        override fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (pos < 0L || pos >= data.size || len <= 0) return 0
            val p = pos.toInt()
            val avail = min(len, data.size - p)
            if (avail > 0) System.arraycopy(data, p, dst, dstOff, avail)
            return avail
        }
        override fun u8(pos: Long): Int {
            val p = pos.toInt()
            return if (p in data.indices) (data[p].toInt() and 0xFF) else 0
        }
        override fun u16BE(pos: Long): Int {
            val p = pos.toInt()
            if (p < 0 || p + 1 >= data.size) return 0
            return ((data[p].toInt() and 0xFF) shl 8) or (data[p + 1].toInt() and 0xFF)
        }
        override fun s32BE(pos: Long): Int {
            val p = pos.toInt()
            if (p < 0 || p + 3 >= data.size) return 0
            return ((data[p].toInt() and 0xFF) shl 24) or
                ((data[p + 1].toInt() and 0xFF) shl 16) or
                ((data[p + 2].toInt() and 0xFF) shl 8) or
                (data[p + 3].toInt() and 0xFF)
        }
        override fun close() = Unit
    }

    internal class RandomAccessFilePsdSource(file: File) : PsdByteSource {
        private val raf = RandomAccessFile(file, "r")
        override val length: Long = raf.length()
        private val page = ByteArray(65536)
        private var pageStart: Long = -1L
        private var pageLen: Int = 0

        private fun ensurePage(pos: Long): Boolean {
            if (pos < 0L || pos >= length) return false
            if (pageStart >= 0L && pos >= pageStart && pos < pageStart + pageLen) {
                return true
            }
            raf.seek(pos)
            val n = raf.read(page)
            if (n <= 0) return false
            pageStart = pos
            pageLen = n
            return true
        }

        override fun readBytes(pos: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
            if (pos < 0L || pos >= length || len <= 0) return 0
            var cur = pos
            var outOff = dstOff
            var rem = min(len.toLong(), length - pos).toInt()
            var total = 0
            while (rem > 0) {
                if (rem > page.size) {
                    raf.seek(cur)
                    val n = raf.read(dst, outOff, rem)
                    if (n <= 0) break
                    cur += n
                    outOff += n
                    rem -= n
                    total += n
                } else {
                    if (!ensurePage(cur)) break
                    val inPage = (cur - pageStart).toInt()
                    val take = min(rem, pageLen - inPage)
                    if (take <= 0) break
                    System.arraycopy(page, inPage, dst, outOff, take)
                    cur += take
                    outOff += take
                    rem -= take
                    total += take
                }
            }
            return total
        }

        override fun u8(pos: Long): Int {
            if (!ensurePage(pos)) return 0
            return page[(pos - pageStart).toInt()].toInt() and 0xFF
        }

        override fun u16BE(pos: Long): Int {
            if (pos < 0L || pos + 2L > length) return 0
            if (pageStart >= 0L && pos >= pageStart && pos + 2L <= pageStart + pageLen) {
                val p = (pos - pageStart).toInt()
                return ((page[p].toInt() and 0xFF) shl 8) or (page[p + 1].toInt() and 0xFF)
            }
            val b0 = u8(pos)
            val b1 = u8(pos + 1L)
            return (b0 shl 8) or b1
        }

        override fun s32BE(pos: Long): Int {
            if (pos < 0L || pos + 4L > length) return 0
            if (pageStart >= 0L && pos >= pageStart && pos + 4L <= pageStart + pageLen) {
                val p = (pos - pageStart).toInt()
                return ((page[p].toInt() and 0xFF) shl 24) or
                    ((page[p + 1].toInt() and 0xFF) shl 16) or
                    ((page[p + 2].toInt() and 0xFF) shl 8) or
                    (page[p + 3].toInt() and 0xFF)
            }
            val b0 = u8(pos)
            val b1 = u8(pos + 1L)
            val b2 = u8(pos + 2L)
            val b3 = u8(pos + 3L)
            return (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }

        override fun close() {
            runCatching { raf.close() }
        }
    }

    fun importPsdToProject(
        context: Context,
        bytes: ByteArray,
        fileName: String = "Imported.psd"
    ): ProjectState? {
        if (!isPsdHeader(bytes)) return null
        return ByteArrayPsdSource(bytes).use { src ->
            importPsdFromSource(context, src, fileName)
        }
    }

    fun importPsdFileToProject(
        context: Context,
        psdFile: File,
        fileName: String = psdFile.name
    ): ProjectState? {
        if (!isPsdFileHeader(psdFile)) return null
        return RandomAccessFilePsdSource(psdFile).use { src ->
            importPsdFromSource(context, src, fileName)
        }
    }

    internal fun computeStrideForDims(w: Int, h: Int): Int {
        var step = 1
        while (step < 16) {
            val dw = max(1, w / step)
            val dh = max(1, h / step)
            if (dw <= MAX_IMPORT_DIM && dh <= MAX_IMPORT_DIM && dw.toLong() * dh.toLong() <= MAX_LAYER_PIXEL_BUDGET) {
                break
            }
            step++
        }
        return step
    }

    internal fun findOpaqueBounds(bmp: Bitmap): IntArray? {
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
                if ((row[x] ushr 24) > 0) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return intArrayOf(minX, minY, maxX + 1, maxY + 1)
    }

    internal fun writeCompositePackBitsImageData(out: ByteArrayOutputStream, bmp: Bitmap) {
        val w = bmp.width
        val h = bmp.height
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        writeU16BE(out, 1) // PackBits RLE

        val rRows = ArrayList<ByteArray>(h)
        val gRows = ArrayList<ByteArray>(h)
        val bRows = ArrayList<ByteArray>(h)
        val aRows = ArrayList<ByteArray>(h)

        val rRow = ByteArray(w)
        val gRow = ByteArray(w)
        val bRow = ByteArray(w)
        val aRow = ByteArray(w)

        for (y in 0 until h) {
            val off = y * w
            for (x in 0 until w) {
                val c = pixels[off + x]
                rRow[x] = ((c ushr 16) and 0xFF).toByte()
                gRow[x] = ((c ushr 8) and 0xFF).toByte()
                bRow[x] = (c and 0xFF).toByte()
                aRow[x] = ((c ushr 24) and 0xFF).toByte()
            }
            rRows.add(encodePackBitsRow(rRow))
            gRows.add(encodePackBitsRow(gRow))
            bRows.add(encodePackBitsRow(bRow))
            aRows.add(encodePackBitsRow(aRow))
        }

        // In composite Image Data, ALL scanline byte counts for all channels come first!
        for (r in rRows) writeU16BE(out, r.size)
        for (r in gRows) writeU16BE(out, r.size)
        for (r in bRows) writeU16BE(out, r.size)
        for (r in aRows) writeU16BE(out, r.size)

        for (r in rRows) out.write(r)
        for (r in gRows) out.write(r)
        for (r in bRows) out.write(r)
        for (r in aRows) out.write(r)
    }

    internal fun extractStridedSampleFromRow(row: ByteArray, col: Int, bps: Int): Byte {
        return when (bps) {
            4 -> {
                val off = col * 4
                if (off + 3 >= row.size) 0 else {
                    val bits = ((row[off].toInt() and 0xFF) shl 24) or
                        ((row[off + 1].toInt() and 0xFF) shl 16) or
                        ((row[off + 2].toInt() and 0xFF) shl 8) or
                        (row[off + 3].toInt() and 0xFF)
                    val f = Float.fromBits(bits)
                    if (f.isFinite()) (f.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte() else 0
                }
            }
            2 -> {
                val off = col * 2
                if (off < row.size) row[off] else 0
            }
            else -> if (col < row.size) row[col] else 0
        }
    }

    internal fun buildCmykLayerBitmap(
        w: Int,
        h: Int,
        cArr: ByteArray,
        mArr: ByteArray,
        yArr: ByteArray,
        kArr: ByteArray,
        aArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val av = if (aArr != null) (aArr[i].toInt() and 0xFF) else 255
            // Photoshop stores CMYK channels inverted (255 = 0% ink, 0 = 100% ink)
            val c = (cArr[i].toInt() and 0xFF) / 255f
            val m = (mArr[i].toInt() and 0xFF) / 255f
            val y = (yArr[i].toInt() and 0xFF) / 255f
            val k = (kArr[i].toInt() and 0xFF) / 255f
            val rv = (c * k * 255f).roundToInt().coerceIn(0, 255)
            val gv = (m * k * 255f).roundToInt().coerceIn(0, 255)
            val bv = (y * k * 255f).roundToInt().coerceIn(0, 255)
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching {
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    internal fun buildLayerBitmap(
        w: Int,
        h: Int,
        r: ByteArray,
        g: ByteArray,
        b: ByteArray,
        a: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val av = if (a != null) (a[i].toInt() and 0xFF) else 255
            val rv = r[i].toInt() and 0xFF
            val gv = g[i].toInt() and 0xFF
            val bv = b[i].toInt() and 0xFF
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching {
            Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }

    internal fun encodePackBitsRow(row: ByteArray): ByteArray {
        val out = ByteArrayOutputStream(row.size)
        var i = 0
        val n = row.size
        while (i < n) {
            var runLen = 1
            while (i + runLen < n && runLen < 128 && row[i + runLen] == row[i]) {
                runLen++
            }
            if (runLen >= 3) {
                out.write((1 - runLen) and 0xFF)
                out.write(row[i].toInt() and 0xFF)
                i += runLen
            } else {
                val litStart = i
                var litLen = 0
                while (i < n && litLen < 128) {
                    var nextRun = 1
                    while (i + nextRun < n && nextRun < 3 && row[i + nextRun] == row[i]) {
                        nextRun++
                    }
                    if (nextRun >= 3 && litLen > 0) break
                    i++
                    litLen++
                }
                out.write((litLen - 1) and 0xFF)
                out.write(row, litStart, litLen)
            }
        }
        return out.toByteArray()
    }

    internal fun decodePackBitsRow(
        src: ByteArray,
        srcStart: Int,
        srcEnd: Int,
        dst: ByteArray,
        dstStart: Int,
        width: Int
    ) {
        var p = srcStart
        var outIdx = 0
        while (p < srcEnd && outIdx < width) {
            val n = src[p++].toInt() // signed -128..127
            if (n in 0..127) {
                val count = n + 1
                val avail = min(count, min(srcEnd - p, width - outIdx))
                if (avail > 0) {
                    System.arraycopy(src, p, dst, dstStart + outIdx, avail)
                }
                p += count
                outIdx += avail
            } else if (n in -127..-1) {
                if (p >= srcEnd) break
                val rep = src[p++]
                val count = 1 - n
                val avail = min(count, width - outIdx)
                for (k in 0 until avail) {
                    dst[dstStart + outIdx + k] = rep
                }
                outIdx += avail
            }
        }
    }

    internal fun toPsdBlendKey(mode: LayerBlendMode): String = when (mode) {
        LayerBlendMode.NORMAL -> "norm"
        LayerBlendMode.MULTIPLY -> "mul "
        LayerBlendMode.SCREEN -> "scrn"
        LayerBlendMode.OVERLAY -> "over"
        LayerBlendMode.DARKEN -> "dark"
        LayerBlendMode.LIGHTEN -> "lite"
        LayerBlendMode.ADD -> "lddg"
        LayerBlendMode.COLOR_DODGE -> "div "
        LayerBlendMode.COLOR_BURN -> "idiv"
        LayerBlendMode.SOFT_LIGHT -> "sLit"
        LayerBlendMode.HARD_LIGHT -> "hLit"
        LayerBlendMode.DIFFERENCE -> "diff"
        LayerBlendMode.EXCLUSION -> "smud"
        LayerBlendMode.HUE -> "hue "
        LayerBlendMode.SATURATION -> "sat "
        LayerBlendMode.COLOR -> "colr"
        LayerBlendMode.LUMINOSITY -> "lum "
    }

    internal fun fromPsdBlendKey(key: String): LayerBlendMode = when (key.lowercase(Locale.ROOT)) {
        "mul " -> LayerBlendMode.MULTIPLY
        "scrn" -> LayerBlendMode.SCREEN
        "over" -> LayerBlendMode.OVERLAY
        "dark" -> LayerBlendMode.DARKEN
        "lite" -> LayerBlendMode.LIGHTEN
        "lddg" -> LayerBlendMode.ADD
        "div " -> LayerBlendMode.COLOR_DODGE
        "idiv" -> LayerBlendMode.COLOR_BURN
        "slit" -> LayerBlendMode.SOFT_LIGHT
        "hlit" -> LayerBlendMode.HARD_LIGHT
        "diff" -> LayerBlendMode.DIFFERENCE
        "smud" -> LayerBlendMode.EXCLUSION
        "hue " -> LayerBlendMode.HUE
        "sat " -> LayerBlendMode.SATURATION
        "colr" -> LayerBlendMode.COLOR
        "lum " -> LayerBlendMode.LUMINOSITY
        else -> LayerBlendMode.NORMAL
    }

    internal fun writeU16BE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    internal fun writeS16BE(out: ByteArrayOutputStream, v: Int) = writeU16BE(out, v)

    internal fun writeS32BE(out: ByteArrayOutputStream, v: Int) {
        out.write((v ushr 24) and 0xFF)
        out.write((v ushr 16) and 0xFF)
        out.write((v ushr 8) and 0xFF)
        out.write(v and 0xFF)
    }

    internal fun buildIndexedLayerBitmap(
        w: Int,
        h: Int,
        idxArr: ByteArray,
        palette: ByteArray,
        aArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val idx = idxArr[i].toInt() and 0xFF
            val rv = palette[idx].toInt() and 0xFF
            val gv = palette[256 + idx].toInt() and 0xFF
            val bv = palette[512 + idx].toInt() and 0xFF
            val av = if (aArr != null) (aArr[i].toInt() and 0xFF) else 255
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }

    internal fun buildLabLayerBitmap(
        w: Int,
        h: Int,
        lArr: ByteArray,
        aChArr: ByteArray,
        bChArr: ByteArray,
        alphaArr: ByteArray?
    ): Bitmap? {
        val pixels = IntArray(w * h)
        for (i in pixels.indices) {
            val l = (lArr[i].toInt() and 0xFF) * 100.0 / 255.0
            val a = (aChArr[i].toInt() and 0xFF) - 128.0
            val b = (bChArr[i].toInt() and 0xFF) - 128.0
            val fy = (l + 16.0) / 116.0
            val fx = a / 500.0 + fy
            val fz = fy - b / 200.0
            fun fInv(t: Double) = if (t > 0.20689655) t * t * t else (t - 16.0 / 116.0) / 7.787
            val x = 0.95047 * fInv(fx)
            val y = 1.00000 * fInv(fy)
            val z = 1.08883 * fInv(fz)
            fun gamma(u: Double): Int {
                val c = if (u <= 0.0031308) 12.92 * u else 1.055 * Math.pow(u, 1.0 / 2.4) - 0.055
                return (c.coerceIn(0.0, 1.0) * 255.0).roundToInt().coerceIn(0, 255)
            }
            val rv = gamma(3.2406 * x - 1.5372 * y - 0.4986 * z)
            val gv = gamma(-0.9689 * x + 1.8758 * y + 0.0415 * z)
            val bv = gamma(0.0557 * x - 0.2040 * y + 1.0570 * z)
            val av = if (alphaArr != null) (alphaArr[i].toInt() and 0xFF) else 255
            pixels[i] = (av shl 24) or (rv shl 16) or (gv shl 8) or bv
        }
        return runCatching { Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888) }.getOrNull()
    }
}
