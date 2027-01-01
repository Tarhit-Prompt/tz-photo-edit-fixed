package com.tzerone.tzphotoedit.engine.adobe

import com.tzerone.tzphotoedit.engine.adobe.PsdCodec.PsdByteSource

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


internal fun PsdCodec.importPsdFromSource(
    context: Context,
    src: PsdByteSource,
    fileName: String
): ProjectState? {
    if (src.length < 26L) return null
    val sig = src.readRange(0L, 4)
    if (sig.size < 4 || sig[0] != '8'.code.toByte() || sig[1] != 'B'.code.toByte() || sig[2] != 'P'.code.toByte() || sig[3] != 'S'.code.toByte()) {
        return null
    }
    val version = src.u16BE(4L)
    if (version != 1) return null // PSB (version 2) uses 64-bit offsets
    val docChannels = src.u16BE(12L).coerceIn(1, 56)
    val docH = src.s32BE(14L)
    val docW = src.s32BE(18L)
    val depth = src.u16BE(22L)
    val colorMode = src.u16BE(24L)
    if (docW !in 1..30000 || docH !in 1..30000) return null
    if (depth != 8 && depth != 16 && depth != 32) return null
    if (colorMode !in intArrayOf(1, 2, 3, 4, 9)) return null // Grayscale, Indexed, RGB, CMYK, Lab

    var pos = 26L
    if (pos + 4L > src.length) return null
    val colorModeLen = src.u32BE(pos)
    val colorPalette = if (colorMode == 2 && colorModeLen >= 768L && pos + 4L + 768L <= src.length) {
        src.readRange(pos + 4L, 768)
    } else null
    pos += 4L + colorModeLen

    if (pos + 4L > src.length) return null
    val imgResLen = src.u32BE(pos)
    pos += 4L + imgResLen

    if (pos + 4L > src.length) return null
    val layerMaskLen = src.u32BE(pos)
    val layerMaskStart = pos + 4L
    val layerMaskEnd = min(src.length, layerMaskStart + layerMaskLen)

    val importScale = min(1f, MAX_IMPORT_DIM.toFloat() / max(docW, docH).coerceAtLeast(1))
    val targetDocW = (docW * importScale).roundToInt().coerceIn(8, MAX_IMPORT_DIM)
    val targetDocH = (docH * importScale).roundToInt().coerceIn(8, MAX_IMPORT_DIM)

    val importedLayers = ArrayList<CanvasLayer>()
    val importDir = File(context.filesDir, "psd_imports").apply { mkdirs() }
    val stamp = System.currentTimeMillis()

    if (layerMaskLen > 4L && layerMaskStart + 4L <= layerMaskEnd) {
        val layerInfoLen = src.u32BE(layerMaskStart)
        var lp = layerMaskStart + 4L
        val layerInfoEnd = min(layerMaskEnd, lp + layerInfoLen)
        if (layerInfoLen > 0L && lp + 2L <= layerInfoEnd) {
            val rawCount = src.s16BE(lp)
            lp += 2L
            val layerCount = kotlin.math.abs(rawCount).coerceAtMost(1024)

            data class ParsedChannelMeta(val id: Int, val byteLen: Long)
            data class ParsedLayerMeta(
                val top: Int,
                val left: Int,
                val bottom: Int,
                val right: Int,
                val channels: List<ParsedChannelMeta>,
                val blendKey: String,
                val opacity: Int,
                val hidden: Boolean,
                val name: String
            )

            val metas = ArrayList<ParsedLayerMeta>(layerCount)
            for (i in 0 until layerCount) {
                if (lp + 18L > layerInfoEnd) break
                val top = src.s32BE(lp)
                val left = src.s32BE(lp + 4L)
                val bottom = src.s32BE(lp + 8L)
                val right = src.s32BE(lp + 12L)
                val chCount = src.u16BE(lp + 16L).coerceIn(0, 24)
                lp += 18L
                val chList = ArrayList<ParsedChannelMeta>(chCount)
                for (c in 0 until chCount) {
                    if (lp + 6L > layerInfoEnd) break
                    val chId = src.s16BE(lp)
                    val chLen = src.u32BE(lp + 2L)
                    lp += 6L
                    chList.add(ParsedChannelMeta(chId, chLen))
                }
                if (lp + 16L > layerInfoEnd) break
                lp += 4L // 8BIM signature
                val blendKey = String(src.readRange(lp, 4), Charsets.ISO_8859_1)
                lp += 4L
                val opacity = src.u8(lp++)
                lp++ // clipping
                val flags = src.u8(lp++)
                lp++ // filler
                val extraLen = src.u32BE(lp)
                lp += 4L
                val extraEnd = min(layerInfoEnd, lp + extraLen)

                var layerName = "Layer ${i + 1}"
                if (lp + 8L <= extraEnd) {
                    val maskLen = src.u32BE(lp)
                    var ep = min(extraEnd, lp + 4L + maskLen)
                    if (ep + 4L <= extraEnd) {
                        val blendRangesLen = src.u32BE(ep)
                        ep = min(extraEnd, ep + 4L + blendRangesLen)
                    }
                    if (ep < extraEnd) {
                        val pLen = src.u8(ep)
                        if (ep + 1L + pLen <= extraEnd && pLen > 0) {
                            layerName = String(src.readRange(ep + 1L, pLen), Charsets.ISO_8859_1).trim().ifBlank { layerName }
                        }
                        val pTotal = 1 + pLen
                        ep += pTotal + ((4 - (pTotal and 3)) and 3)
                        while (ep + 12L <= extraEnd) {
                            val blkSig = src.readRange(ep, 4)
                            if (blkSig.size == 4 && blkSig[0] == '8'.code.toByte() && blkSig[1] == 'B'.code.toByte() &&
                                blkSig[2] == 'I'.code.toByte() && blkSig[3] == 'M'.code.toByte()
                            ) {
                                val tag = String(src.readRange(ep + 4L, 4), Charsets.ISO_8859_1)
                                val tLen = src.u32BE(ep + 8L)
                                val tStart = ep + 12L
                                if (tag == "luni" && tLen >= 4L && tStart + tLen <= extraEnd) {
                                    val uChars = src.s32BE(tStart)
                                    if (uChars in 1..256 && tStart + 4L + uChars * 2L <= extraEnd) {
                                        val sb = StringBuilder(uChars)
                                        for (ci in 0 until uChars) {
                                            val code = src.u16BE(tStart + 4L + ci * 2L)
                                            if (code != 0) sb.append(code.toChar())
                                        }
                                        val uni = sb.toString().trim()
                                        if (uni.isNotBlank()) layerName = uni
                                    }
                                }
                                val paddedLen = (tLen + 1L) and 1L.inv()
                                ep = tStart + max(tLen, paddedLen)
                            } else {
                                break
                            }
                        }
                    }
                }
                lp = extraEnd
                metas.add(
                    ParsedLayerMeta(
                        top = top,
                        left = left,
                        bottom = bottom,
                        right = right,
                        channels = chList,
                        blendKey = blendKey,
                        opacity = opacity,
                        hidden = (flags and 2) != 0,
                        name = layerName
                    )
                )
            }

            // Decode channel pixels one layer at a time so heap stays bounded even for 500 MB PSDs
            for ((idx, m) in metas.withIndex()) {
                val w = m.right - m.left
                val h = m.bottom - m.top
                val step = if (w > 0 && h > 0) computeStrideForDims(w, h) else 1
                val decW = if (w > 0) max(1, w / step) else 0
                val decH = if (h > 0) max(1, h / step) else 0
                var ch0: ByteArray? = null
                var ch1: ByteArray? = null
                var ch2: ByteArray? = null
                var ch3: ByteArray? = null
                var aBytes: ByteArray? = null

                for (ch in m.channels) {
                    val chStart = lp
                    val chEnd = min(layerInfoEnd, lp + ch.byteLen)
                    lp = chEnd
                    if (w <= 0 || h <= 0 || w > 30000 || h > 30000 || chEnd - chStart < 2L) continue
                    if (ch.id !in -1..3) continue
                    val comp = src.u16BE(chStart)
                    val decoded = decodeChannelPixelsFromSource(
                        src = src,
                        dataOff = chStart + 2L,
                        chEnd = chEnd,
                        w = w,
                        h = h,
                        step = step,
                        decW = decW,
                        decH = decH,
                        comp = comp,
                        depth = depth
                    )
                    if (decoded != null) {
                        when (ch.id) {
                            0 -> ch0 = decoded
                            1 -> ch1 = decoded
                            2 -> ch2 = decoded
                            3 -> ch3 = decoded
                            -1 -> aBytes = decoded
                        }
                    }
                }

                if (decW > 0 && decH > 0 && ch0 != null) {
                    val bmp = if (colorMode == 4 && ch1 != null && ch2 != null && ch3 != null) {
                        buildCmykLayerBitmap(decW, decH, ch0, ch1, ch2, ch3, aBytes)
                    } else if (colorMode == 2 && colorPalette != null) {
                        buildIndexedLayerBitmap(decW, decH, ch0, colorPalette, aBytes)
                    } else if (colorMode == 9 && ch1 != null && ch2 != null) {
                        buildLabLayerBitmap(decW, decH, ch0, ch1, ch2, aBytes)
                    } else {
                        val gArr = ch1 ?: ch0
                        val bArr = ch2 ?: ch0
                        buildLayerBitmap(decW, decH, ch0, gArr, bArr, aBytes)
                    }
                    ch0 = null; ch1 = null; ch2 = null; ch3 = null; aBytes = null
                    if (bmp != null) {
                        val savedFile = File(importDir, "psd_${stamp}_$idx.png")
                        val savedOk = runCatching {
                            val targetLw = max(1, (w * importScale).roundToInt())
                            val targetLh = max(1, (h * importScale).roundToInt())
                            val scaledBmp = if (bmp.width != targetLw || bmp.height != targetLh) {
                                Bitmap.createScaledBitmap(bmp, targetLw, targetLh, true).also {
                                    if (it !== bmp && !bmp.isRecycled) bmp.recycle()
                                }
                            } else bmp
                            try {
                                FileOutputStream(savedFile).use { fos ->
                                    scaledBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                                }
                            } finally {
                                if (!scaledBmp.isRecycled) scaledBmp.recycle()
                            }
                            true
                        }.getOrDefault(false)
                        if (savedOk) {
                            val cx = (m.left + w * 0.5f) * importScale
                            val cy = (m.top + h * 0.5f) * importScale
                            val lw = max(4f, w * importScale)
                            val lh = max(4f, h * importScale)
                            importedLayers.add(
                                ImageLayer(
                                    id = "img_psd_${stamp}_${MediaImportHelper.nextSequenceId()}_$idx",
                                    name = m.name,
                                    x = cx,
                                    y = cy,
                                    width = lw,
                                    height = lh,
                                    opacity = ((m.opacity / 255f) * 100f).roundToInt().coerceIn(0, 100),
                                    hidden = m.hidden,
                                    blendMode = fromPsdBlendKey(m.blendKey),
                                    uriString = savedFile.absolutePath
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    // Fallback: if no layers were extracted (flattened PSD), decode composite Image Data section from source
    if (importedLayers.isEmpty() && layerMaskEnd + 2L <= src.length) {
        val comp = src.u16BE(layerMaskEnd)
        val compositeBmp = decodeCompositeImageDataFromSource(
            src = src,
            dataOff = layerMaskEnd + 2L,
            w = docW,
            h = docH,
            channels = docChannels,
            colorMode = colorMode,
            comp = comp,
            depth = depth,
            palette = colorPalette
        )
        if (compositeBmp != null) {
            val savedFile = File(importDir, "psd_${stamp}_flat.png")
            val scaledBmp = if (compositeBmp.width != targetDocW || compositeBmp.height != targetDocH) {
                Bitmap.createScaledBitmap(compositeBmp, targetDocW, targetDocH, true).also {
                    if (it !== compositeBmp && !compositeBmp.isRecycled) compositeBmp.recycle()
                }
            } else compositeBmp
            try {
                runCatching {
                    FileOutputStream(savedFile).use { fos ->
                        scaledBmp.compress(Bitmap.CompressFormat.PNG, 100, fos)
                    }
                }
            } finally {
                if (!scaledBmp.isRecycled) scaledBmp.recycle()
            }
            importedLayers.add(
                ImageLayer(
                    id = "img_psd_${stamp}_${MediaImportHelper.nextSequenceId()}_flat",
                    name = "PSD Composite",
                    x = targetDocW * 0.5f,
                    y = targetDocH * 0.5f,
                    width = targetDocW.toFloat(),
                    height = targetDocH.toFloat(),
                    uriString = savedFile.absolutePath
                )
            )
        }
    }

    if (importedLayers.isEmpty()) return null
    val projName = fileName.substringBeforeLast('.').ifBlank { "PSD Design" }
    val ab = ArtboardState(
        id = "ab_main",
        name = projName,
        x = 0f,
        y = 0f,
        width = targetDocW,
        height = targetDocH,
        background = BackgroundState(type = BackgroundType.TRANSPARENT)
    )
    return ProjectState(
        id = "prj_psd_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}",
        name = projName,
        width = targetDocW,
        height = targetDocH,
        background = ab.background,
        effects = com.tzerone.tzphotoedit.model.EffectsState(vignetteEnabled = false),
        layers = importedLayers,
        artboards = listOf(ab),
        activeArtboardId = ab.id
    )
}

// =========================================================================
// Helpers: Pixel Packing, PackBits RLE, Blend Modes, Big-Endian IO
// =========================================================================


internal fun PsdCodec.encodeBitmapRegionChannels(
    bmp: Bitmap,
    left: Int,
    top: Int,
    right: Int,
    bottom: Int
): List<Pair<Int, ByteArray>>? {
    val w = right - left
    val h = bottom - top
    if (w <= 0 || h <= 0) return null
    val pixels = IntArray(w * h)
    bmp.getPixels(pixels, 0, w, left, top, w, h)

    val alphaStream = ByteArrayOutputStream(w * h / 2 + h * 2)
    val rStream = ByteArrayOutputStream(w * h / 2 + h * 2)
    val gStream = ByteArrayOutputStream(w * h / 2 + h * 2)
    val bStream = ByteArrayOutputStream(w * h / 2 + h * 2)

    val aRow = ByteArray(w)
    val rRow = ByteArray(w)
    val gRow = ByteArray(w)
    val bRow = ByteArray(w)

    val aRows = ArrayList<ByteArray>(h)
    val rRows = ArrayList<ByteArray>(h)
    val gRows = ArrayList<ByteArray>(h)
    val bRows = ArrayList<ByteArray>(h)

    for (y in 0 until h) {
        val rowOff = y * w
        for (x in 0 until w) {
            val c = pixels[rowOff + x]
            aRow[x] = ((c ushr 24) and 0xFF).toByte()
            rRow[x] = ((c ushr 16) and 0xFF).toByte()
            gRow[x] = ((c ushr 8) and 0xFF).toByte()
            bRow[x] = (c and 0xFF).toByte()
        }
        aRows.add(encodePackBitsRow(aRow))
        rRows.add(encodePackBitsRow(rRow))
        gRows.add(encodePackBitsRow(gRow))
        bRows.add(encodePackBitsRow(bRow))
    }

    fun packChannel(rows: List<ByteArray>, dst: ByteArrayOutputStream): ByteArray {
        for (r in rows) writeU16BE(dst, r.size)
        for (r in rows) dst.write(r)
        return dst.toByteArray()
    }

    return listOf(
        -1 to packChannel(aRows, alphaStream),
        0 to packChannel(rRows, rStream),
        1 to packChannel(gRows, gStream),
        2 to packChannel(bRows, bStream)
    )
}


internal fun PsdCodec.decodeZipChannelFromSource(
    src: PsdByteSource,
    dataOff: Long,
    chEnd: Long,
    w: Int,
    h: Int,
    step: Int,
    decW: Int,
    decH: Int,
    bytesPerSample: Int,
    withPrediction: Boolean
): ByteArray? {
    val rowBytes = w * bytesPerSample
    val rowBuf = ByteArray(rowBytes)
    val out = ByteArray(decW * decH)
    val inBuf = ByteArray(65536)
    val inflater = Inflater()
    var srcPos = dataOff
    try {
        var y = 0
        var rowFill = 0
        while (y < h) {
            if (inflater.needsInput()) {
                val rem = (chEnd - srcPos).coerceAtMost(inBuf.size.toLong()).toInt()
                if (rem <= 0) break
                val read = src.readBytes(srcPos, inBuf, 0, rem)
                if (read <= 0) break
                srcPos += read
                inflater.setInput(inBuf, 0, read)
            }
            val n = inflater.inflate(rowBuf, rowFill, rowBytes - rowFill)
            if (n > 0) {
                rowFill += n
                if (rowFill == rowBytes) {
                    if (withPrediction) {
                        if (bytesPerSample == 1) {
                            var acc = 0
                            for (x in 0 until w) {
                                acc = (acc + (rowBuf[x].toInt() and 0xFF)) and 0xFF
                                rowBuf[x] = acc.toByte()
                            }
                        } else if (bytesPerSample == 2) {
                            var acc = 0
                            for (x in 0 until w) {
                                val p = x * 2
                                val delta = ((rowBuf[p].toInt() and 0xFF) shl 8) or (rowBuf[p + 1].toInt() and 0xFF)
                                acc = (acc + delta) and 0xFFFF
                                rowBuf[p] = (acc ushr 8).toByte()
                                rowBuf[p + 1] = (acc and 0xFF).toByte()
                            }
                        }
                    }
                    if (y % step == 0) {
                        val dy = y / step
                        if (dy < decH) {
                            val dstRow = dy * decW
                            for (dx in 0 until decW) {
                                out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bytesPerSample)
                            }
                        }
                    }
                    rowFill = 0
                    y++
                }
            } else if (inflater.finished() || inflater.needsDictionary()) {
                break
            }
        }
    } catch (_: Throwable) {
        return null
    } finally {
        inflater.end()
    }
    return out
}


internal fun PsdCodec.decodeChannelPixelsFromSource(
    src: PsdByteSource,
    dataOff: Long,
    chEnd: Long,
    w: Int,
    h: Int,
    step: Int,
    decW: Int,
    decH: Int,
    comp: Int,
    depth: Int = 8
): ByteArray? {
    val bps = when (depth) { 32 -> 4; 16 -> 2; else -> 1 }
    val rowBytes = w * bps
    if (comp == 0) {
        val out = ByteArray(decW * decH)
        val rowBuf = ByteArray(rowBytes)
        var pos = dataOff
        for (y in 0 until h) {
            val avail = min(rowBytes.toLong(), chEnd - pos).toInt()
            if (avail <= 0) break
            val n = src.readBytes(pos, rowBuf, 0, avail)
            pos += rowBytes.toLong()
            if (n <= 0) break
            if (y % step == 0) {
                val dy = y / step
                if (dy < decH) {
                    val dstRow = dy * decW
                    for (dx in 0 until decW) {
                        out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                    }
                }
            }
        }
        return out
    }
    if (comp == 1) {
        if (dataOff + h * 2L > chEnd) return null
        val rowLens = IntArray(h) { y -> src.u16BE(dataOff + y * 2L) }
        var curPos = dataOff + h * 2L
        val out = ByteArray(decW * decH)
        val rowBuf = ByteArray(rowBytes)
        var maxRLen = 256
        for (l in rowLens) if (l > maxRLen) maxRLen = l
        val packBuf = ByteArray(maxRLen.coerceAtMost(rowBytes * 2 + 256))
        for (y in 0 until h) {
            val rLen = rowLens[y]
            if (curPos + rLen > chEnd) break
            if (y % step == 0) {
                val dy = y / step
                if (dy < decH && rLen > 0) {
                    val packed = if (rLen <= packBuf.size) packBuf else ByteArray(rLen)
                    val got = src.readBytes(curPos, packed, 0, rLen)
                    java.util.Arrays.fill(rowBuf, 0.toByte())
                    decodePackBitsRow(packed, 0, got, rowBuf, 0, rowBytes)
                    val dstRow = dy * decW
                    for (dx in 0 until decW) {
                        out[dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                    }
                }
            }
            curPos += rLen.toLong()
        }
        return out
    }
    if (comp == 2 || comp == 3) {
        return decodeZipChannelFromSource(src, dataOff, chEnd, w, h, step, decW, decH, bps, withPrediction = (comp == 3))
    }
    return null
}


internal fun PsdCodec.decodeCompositeImageDataFromSource(
    src: PsdByteSource,
    dataOff: Long,
    w: Int,
    h: Int,
    channels: Int,
    colorMode: Int,
    comp: Int,
    depth: Int = 8,
    palette: ByteArray? = null
): Bitmap? {
    if (w <= 0 || h <= 0 || w > 30000 || h > 30000) return null
    val chCount = channels.coerceIn(1, 5)
    val step = computeStrideForDims(w, h)
    val decW = max(1, w / step)
    val decH = max(1, h / step)
    val bps = when (depth) { 32 -> 4; 16 -> 2; else -> 1 }
    val rowBytes = w * bps
    val planeRawSize = rowBytes.toLong() * h.toLong()
    val planes = Array(chCount) { ByteArray(decW * decH) }

    if (comp == 0) {
        val rowBuf = ByteArray(rowBytes)
        var p = dataOff
        for (c in 0 until chCount) {
            var rPos = p
            for (y in 0 until h) {
                val avail = min(rowBytes.toLong(), src.length - rPos).toInt()
                if (avail <= 0) break
                val got = src.readBytes(rPos, rowBuf, 0, avail)
                rPos += rowBytes.toLong()
                if (got <= 0) break
                if (y % step == 0) {
                    val dy = y / step
                    if (dy < decH) {
                        val dstRow = dy * decW
                        for (dx in 0 until decW) {
                            planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                        }
                    }
                }
            }
            p += planeRawSize
        }
    } else if (comp == 1) {
        val totalRows = channels * h
        if (dataOff + totalRows * 2L > src.length) return null
        val rowLens = IntArray(totalRows) { idx -> src.u16BE(dataOff + idx * 2L) }
        var curPos = dataOff + totalRows * 2L
        val rowBuf = ByteArray(rowBytes)
        val packBuf = ByteArray(rowBytes * 2 + 256)
        for (c in 0 until channels) {
            for (y in 0 until h) {
                val rLen = rowLens[c * h + y]
                if (curPos + rLen > src.length) break
                if (c < chCount && y % step == 0) {
                    val dy = y / step
                    if (dy < decH && rLen > 0) {
                        val packed = if (rLen <= packBuf.size) packBuf else ByteArray(rLen)
                        val got = src.readBytes(curPos, packed, 0, rLen)
                        java.util.Arrays.fill(rowBuf, 0.toByte())
                        decodePackBitsRow(packed, 0, got, rowBuf, 0, rowBytes)
                        val dstRow = dy * decW
                        for (dx in 0 until decW) {
                            planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                        }
                    }
                }
                curPos += rLen.toLong()
            }
        }
    } else if (comp == 2 || comp == 3) {
        val rowBuf = ByteArray(rowBytes)
        val inBuf = ByteArray(65536)
        val inflater = Inflater()
        var srcPos = dataOff
        try {
            for (c in 0 until chCount) {
                var y = 0
                var rowFill = 0
                while (y < h) {
                    if (inflater.needsInput()) {
                        val rem = (src.length - srcPos).coerceAtMost(inBuf.size.toLong()).toInt()
                        if (rem <= 0) break
                        val read = src.readBytes(srcPos, inBuf, 0, rem)
                        if (read <= 0) break
                        srcPos += read
                        inflater.setInput(inBuf, 0, read)
                    }
                    val n = inflater.inflate(rowBuf, rowFill, rowBytes - rowFill)
                    if (n > 0) {
                        rowFill += n
                        if (rowFill == rowBytes) {
                            if (y % step == 0) {
                                val dy = y / step
                                if (dy < decH) {
                                    val dstRow = dy * decW
                                    for (dx in 0 until decW) {
                                        planes[c][dstRow + dx] = extractStridedSampleFromRow(rowBuf, dx * step, bps)
                                    }
                                }
                            }
                            rowFill = 0
                            y++
                        }
                    } else if (inflater.finished() || inflater.needsDictionary()) {
                        break
                    }
                }
            }
        } catch (_: Throwable) {
            return null
        } finally {
            inflater.end()
        }
    } else {
        return null
    }

    if (colorMode == 2 && palette != null) {
        val a = if (chCount >= 2) planes[1] else null
        return buildIndexedLayerBitmap(decW, decH, planes[0], palette, a)
    }
    if (colorMode == 9 && chCount >= 3) {
        val a = if (chCount >= 4) planes[3] else null
        return buildLabLayerBitmap(decW, decH, planes[0], planes[1], planes[2], a)
    }
    if (colorMode == 4 && chCount >= 4) {
        val a = if (chCount >= 5) planes[4] else null
        return buildCmykLayerBitmap(decW, decH, planes[0], planes[1], planes[2], planes[3], a)
    }
    val r = planes[0]
    val g = if (colorMode == 1 || chCount < 3) planes[0] else planes[1]
    val b = if (colorMode == 1 || chCount < 3) planes[0] else planes[2]
    val a = if (colorMode == 3 && chCount >= 4) planes[3] else if (colorMode == 1 && chCount >= 2) planes[1] else null
    return buildLayerBitmap(decW, decH, r, g, b, a)
}

