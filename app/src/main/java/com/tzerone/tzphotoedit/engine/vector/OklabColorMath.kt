package com.tzerone.tzphotoedit.engine

import android.graphics.Color
import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.pow

/**
 * Pure Kotlin port of Vector Magic's OKLab color math & area-weighted Median-Cut
 * color quantizer (ported from Vector-Magic-main/color/quantize.rs).
 *
 * Produces cleaner, perceptually accurate vector palettes than naive RGB Euclidean
 * distance — deterministic with zero random-seed artifacts.
 */
internal object OklabColorMath {

    private class Sample(val r: Int, val g: Int, val b: Int, val weight: Long)

    private class Bucket(val samples: MutableList<Sample>) {
        fun channelRange(ch: Int): Int {
            var lo = 255
            var hi = 0
            for (s in samples) {
                val v = when (ch) {
                    0 -> s.r
                    1 -> s.g
                    else -> s.b
                }
                if (v < lo) lo = v
                if (v > hi) hi = v
            }
            return (hi - lo).coerceAtLeast(0)
        }

        fun widestChannel(): Int {
            var best = 0
            var bestRange = -1
            for (c in 0..2) {
                val r = channelRange(c)
                if (r > bestRange) {
                    bestRange = r
                    best = c
                }
            }
            return best
        }

        fun totalWeight(): Long {
            var sum = 0L
            for (s in samples) sum += s.weight
            return sum
        }

        fun representativeColor(): Int {
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var wSum = 0L
            for (s in samples) {
                rSum += s.r * s.weight
                gSum += s.g * s.weight
                bSum += s.b * s.weight
                wSum += s.weight
            }
            if (wSum == 0L) return Color.BLACK
            return Color.rgb(
                (rSum / wSum).toInt().coerceIn(0, 255),
                (gSum / wSum).toInt().coerceIn(0, 255),
                (bSum / wSum).toInt().coerceIn(0, 255)
            )
        }

        fun split(): Pair<Bucket, Bucket> {
            val ch = widestChannel()
            samples.sortBy { s ->
                when (ch) {
                    0 -> s.r
                    1 -> s.g
                    else -> s.b
                }
            }
            val half = totalWeight() / 2L
            var acc = 0L
            var cut = 1
            for (i in samples.indices) {
                acc += samples[i].weight
                if (acc >= half) {
                    cut = (i + 1).coerceIn(1, max(1, samples.size - 1))
                    break
                }
            }
            val left = samples.subList(0, cut).toMutableList()
            val right = samples.subList(cut, samples.size).toMutableList()
            return Bucket(left) to Bucket(right)
        }
    }

    /** Converts sRGB 0..255 channel to linear light 0..1. */
    private fun srgbToLinear(c: Int): Double {
        val v = c / 255.0
        return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    /** Converts ARGB color to perceptual OKLab (L, a, b) packed into a FloatArray(3). */
    fun toOklab(color: Int, out: FloatArray = FloatArray(3)): FloatArray {
        val r = srgbToLinear(Color.red(color))
        val g = srgbToLinear(Color.green(color))
        val b = srgbToLinear(Color.blue(color))

        val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
        val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
        val s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b

        val l_ = cbrt(l)
        val m_ = cbrt(m)
        val s_ = cbrt(s)

        out[0] = (0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_).toFloat()
        out[1] = (1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_).toFloat()
        out[2] = (0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_).toFloat()
        return out
    }

    /**
     * Builds an area-weighted Median-Cut palette of up to [maxColors] representative
     * ARGB colors from the given list of sampled pixels.
     */
    private fun linearToSrgb(v: Double): Int {
        val c = v.coerceIn(0.0, 1.0)
        val s = if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1.0 / 2.4) - 0.055
        return (s * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    /** Converts perceptual OKLab (L, a, b) back to opaque ARGB color. */
    fun oklabToColor(l: Float, a: Float, b: Float): Int {
        val l_ = (l + 0.3963377774 * a + 0.2158037573 * b)
        val m_ = (l - 0.1055613458 * a - 0.0638541728 * b)
        val s_ = (l - 0.0894841775 * a - 1.2914855480 * b)

        val l3 = l_ * l_ * l_
        val m3 = m_ * m_ * m_
        val s3 = s_ * s_ * s_

        val rLin = +4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3
        val gLin = -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3
        val bLin = -0.0041960863 * l3 - 0.7034186147 * m3 + 1.7076147010 * s3

        return Color.rgb(linearToSrgb(rLin), linearToSrgb(gLin), linearToSrgb(bLin))
    }

    fun medianCutPalette(pixels: IntArray, alphaMin: Int, maxColors: Int): IntArray {
        val k = maxColors.coerceIn(2, 32)
        // Unbiased 5-bit/channel histogram bins (+4 bin center prevents darkening bias)
        val hist = HashMap<Int, Long>(2048)
        for (c in pixels) {
            if (Color.alpha(c) < alphaMin) continue
            val rq = ((Color.red(c) and 0xF8) + 4).coerceAtMost(255)
            val gq = ((Color.green(c) and 0xF8) + 4).coerceAtMost(255)
            val bq = ((Color.blue(c) and 0xF8) + 4).coerceAtMost(255)
            val key = (rq shl 16) or (gq shl 8) or bq
            hist[key] = (hist[key] ?: 0L) + 1L
        }
        if (hist.isEmpty()) return IntArray(0)

        val samples = ArrayList<Sample>(hist.size)
        for ((key, weight) in hist) {
            samples.add(
                Sample(
                    r = (key shr 16) and 0xFF,
                    g = (key shr 8) and 0xFF,
                    b = key and 0xFF,
                    weight = weight
                )
            )
        }

        val buckets = mutableListOf(Bucket(samples))
        while (buckets.size < k) {
            var bestIdx = -1
            var bestRange = 0
            for (i in buckets.indices) {
                val b = buckets[i]
                if (b.samples.size <= 1) continue
                val r = b.channelRange(b.widestChannel())
                if (r > bestRange) {
                    bestRange = r
                    bestIdx = i
                }
            }
            if (bestIdx < 0 || bestRange == 0) break
            val target = buckets.removeAt(bestIdx)
            val (left, right) = target.split()
            buckets.add(left)
            buckets.add(right)
        }

        // Refine Median-Cut centroids with 6 iterations of weighted OKLab k-means
        val pCount = buckets.size
        val cL = FloatArray(pCount)
        val cA = FloatArray(pCount)
        val cB = FloatArray(pCount)
        val lab = FloatArray(3)
        for (i in 0 until pCount) {
            toOklab(buckets[i].representativeColor(), lab)
            cL[i] = lab[0]
            cA[i] = lab[1]
            cB[i] = lab[2]
        }

        val nSamples = samples.size
        val sL = FloatArray(nSamples)
        val sA = FloatArray(nSamples)
        val sB = FloatArray(nSamples)
        val sW = DoubleArray(nSamples)
        for (i in 0 until nSamples) {
            val s = samples[i]
            toOklab(Color.rgb(s.r, s.g, s.b), lab)
            sL[i] = lab[0]
            sA[i] = lab[1]
            sB[i] = lab[2]
            sW[i] = s.weight.toDouble()
        }

        val sumL = DoubleArray(pCount)
        val sumA = DoubleArray(pCount)
        val sumB = DoubleArray(pCount)
        val sumW = DoubleArray(pCount)
        repeat(6) {
            sumL.fill(0.0); sumA.fill(0.0); sumB.fill(0.0); sumW.fill(0.0)
            for (i in 0 until nSamples) {
                val l = sL[i]; val a = sA[i]; val b = sB[i]; val w = sW[i]
                var bestIdx = 0
                var bestDist = Float.MAX_VALUE
                for (ci in 0 until pCount) {
                    val dl = l - cL[ci]
                    val da = a - cA[ci]
                    val db = b - cB[ci]
                    val dd = dl * dl + da * da + db * db
                    if (dd < bestDist) {
                        bestDist = dd
                        bestIdx = ci
                    }
                }
                sumL[bestIdx] += l * w
                sumA[bestIdx] += a * w
                sumB[bestIdx] += b * w
                sumW[bestIdx] += w
            }
            for (ci in 0 until pCount) {
                if (sumW[ci] > 0.0) {
                    cL[ci] = (sumL[ci] / sumW[ci]).toFloat()
                    cA[ci] = (sumA[ci] / sumW[ci]).toFloat()
                    cB[ci] = (sumB[ci] / sumW[ci]).toFloat()
                }
            }
        }

        return IntArray(pCount) { i -> oklabToColor(cL[i], cA[i], cB[i]) }
    }
}
