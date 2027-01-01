package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.model.AdvancedGridConfig
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure Kotlin math helpers for the Advanced Grid System, ported faithfully
 * from TZ Photo Edit.html (getFibRatios, getGridLines, info summary, ruler steps).
 */
object AdvancedGridMath {

    const val GOLDEN_RATIO_COMPLEMENT = 0.38196601125f

    private val RULER_STEPS = intArrayOf(1, 2, 5, 10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000)

    fun getFibRatios(n: Int): FloatArray {
        val count = n.coerceIn(3, 9)
        val seq = IntArray(count)
        seq[0] = 1
        seq[1] = 1
        for (i in 2 until count) {
            seq[i] = seq[i - 1] + seq[i - 2]
        }
        val maxVal = seq[count - 1].toFloat().coerceAtLeast(1f)
        return FloatArray(count) { seq[it] / maxVal }
    }

    /**
     * Returns artboard-space snap line coordinates along the requested axis ("x" or "y")
     * matching getGridLines(axis) from TZ Photo Edit.html.
     */
    fun getGridLines(
        axis: String,
        artboardLen: Float,
        zoom: Float,
        cfg: AdvancedGridConfig
    ): FloatArray {
        val isX = axis == "x"
        val len = artboardLen
        val z = max(0.01f, zoom)
        if (len <= 0f) return FloatArray(0)
        val out = ArrayList<Float>(64)

        when (cfg.mode) {
            AdvancedGridConfig.MODE_DIVISIONS -> {
                val cnt = (if (isX) cfg.cols else cfg.rows).coerceIn(2, 64)
                val sub = if (cfg.subdiv == 2 || cfg.subdiv == 4) cfg.subdiv else 1
                val step = len / cnt
                val total = cnt * sub
                for (i in 1 until total) {
                    val v = i * len / total
                    if (sub == 1 || (step * z / sub) >= 12f || (i % sub == 0)) {
                        out.add(v)
                    }
                }
            }
            AdvancedGridConfig.MODE_SIZE -> {
                var step = max(1f, cfg.size.toFloat())
                while (step * z < 12f) step *= 2f
                val mid = len * 0.5f
                out.add(mid)
                var k = 1
                while (mid + k * step < len - 0.5f) {
                    out.add(mid + k * step)
                    out.add(mid - k * step)
                    k++
                }
            }
            AdvancedGridConfig.MODE_GOLDEN -> {
                val p = GOLDEN_RATIO_COMPLEMENT
                out.add(len * p)
                out.add(len * (1f - p))
                out.add(len * 0.5f)
            }
            AdvancedGridConfig.MODE_FIBONACCI -> {
                val rats = getFibRatios(cfg.fibSteps)
                val mid = len * 0.5f
                for (r in rats) {
                    out.add(mid * r)
                    if (cfg.fibMirror) {
                        out.add(len - mid * r)
                    }
                }
                out.add(mid)
            }
            AdvancedGridConfig.MODE_SWISS -> {
                if (isX) {
                    val n = cfg.swissV.coerceIn(2, 16)
                    for (i in 1 until n) {
                        out.add(i * len / n)
                    }
                } else {
                    var step = max(16f, cfg.swissBase.toFloat())
                    while (step * z < 12f) step *= 2f
                    val mid = len * 0.5f
                    out.add(mid)
                    var k = 1
                    while (mid + k * step < len - 0.5f) {
                        out.add(mid + k * step)
                        out.add(mid - k * step)
                        k++
                    }
                }
            }
            AdvancedGridConfig.MODE_PERSPECTIVE -> {
                if (!isX) {
                    out.add(len * (cfg.horizon.coerceIn(5, 95) / 100f))
                }
            }
        }

        if (cfg.safeMargin) {
            val sm = 0.05f
            out.add(len * sm)
            out.add(len * (1f - sm))
        }

        return FloatArray(out.size) { out[it] }
    }

    /**
     * Human-readable summary badge matching the HTML header pill (e.g. "20 × 20 · 54×54 px").
     */
    fun formatInfoLabel(artboardW: Float, artboardH: Float, cfg: AdvancedGridConfig): String {
        val w = max(1f, artboardW)
        val h = max(1f, artboardH)
        return when (cfg.mode) {
            AdvancedGridConfig.MODE_DIVISIONS -> {
                val cw = (w / cfg.cols.coerceIn(2, 64)).roundToInt()
                val ch = (h / cfg.rows.coerceIn(2, 64)).roundToInt()
                "${cfg.cols} × ${cfg.rows} · ${cw}×${ch} px"
            }
            AdvancedGridConfig.MODE_SIZE -> "${cfg.size} px · maj ×${cfg.majorEvery}"
            AdvancedGridConfig.MODE_ISOMETRIC -> {
                val angStr = if (abs(cfg.isoAngle - 26.565f) < 0.2f) "26.6°" else "${cfg.isoAngle.roundToInt()}°"
                "Iso $angStr · ${cfg.isoSize} px"
            }
            AdvancedGridConfig.MODE_GOLDEN -> if (cfg.spiral) "Golden φ · Spiral" else "Golden φ · Grid"
            AdvancedGridConfig.MODE_RADIAL -> "${cfg.rings} rings · ${cfg.spokes} spokes"
            AdvancedGridConfig.MODE_HEX -> {
                val ori = if (cfg.hexOri == AdvancedGridConfig.HEX_POINTY) "Pointy" else "Flat"
                "Hex $ori · ${cfg.hexSize} px"
            }
            AdvancedGridConfig.MODE_FIBONACCI -> {
                val m = if (cfg.fibMirror) "Mirror" else "Single"
                "Fib ${cfg.fibSteps} · $m"
            }
            AdvancedGridConfig.MODE_PERSPECTIVE -> "${cfg.perspPts}PT · H ${cfg.horizon}%"
            AdvancedGridConfig.MODE_SWISS -> "Swiss ${cfg.swissV}c · ${cfg.swissBase} px"
            else -> "${cfg.cols} × ${cfg.rows}"
        }
    }

    /**
     * Computes ruler major & minor spacing matching drawRulers() in TZ Photo Edit.html.
     */
    fun computeRulerSpacing(zoom: Float, targetPx: Float = 72f): Pair<Float, Float> {
        val z = max(0.01f, zoom)
        var major = 2000f
        for (s in RULER_STEPS) {
            if (s * z >= targetPx) {
                major = s.toFloat()
                break
            }
        }
        val minor = if (major >= 50f) major / 5f else major / 2f
        return major to minor
    }

    /**
     * Returns combined normalized snap guide coordinates (0f..1f) for any layer move/resize.
     * When Advance Grid is enabled, includes every active Advance Grid line for the current
     * mode (Symmetrical, Pixel Size, Golden, Fibonacci, Swiss, Perspective, Safe Margin, Center)
     * plus custom guides so snapping works seamlessly for Shapes, Images, Text, Bezier & Groups.
     */
    fun effectiveSnapGuidesNorm(
        grid: com.tzerone.tzphotoedit.model.GridState,
        axis: String,
        artboardLen: Float,
        zoom: Float,
        advancedGridTool: Boolean
    ): List<Float> {
        val baseGuides = if (axis == "x") grid.vGuides else grid.hGuides
        if (!advancedGridTool || !grid.enabled || artboardLen <= 0f) return baseGuides
        val cfg = grid.advancedGrid.normalized()
        val lines = getGridLines(axis, artboardLen, zoom, cfg)
        val out = ArrayList<Float>(baseGuides.size + lines.size + 1)
        if (grid.showGuides) {
            out.addAll(baseGuides)
        }
        val invLen = 1f / artboardLen
        for (coord in lines) {
            val norm = coord * invLen
            if (norm > 0.001f && norm < 0.999f) {
                out.add(norm)
            }
        }
        if (cfg.centerLines) {
            out.add(0.5f)
        }
        return out
    }
}
