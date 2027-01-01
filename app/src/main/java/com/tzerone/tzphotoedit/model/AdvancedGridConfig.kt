package com.tzerone.tzphotoedit.model

import android.graphics.Color
import org.json.JSONObject

/**
 * Full configuration for the refactored Advanced Grid System, ported faithfully
 * from the reference TZ Photo Edit HTML Grid Engine.
 */
data class AdvancedGridConfig(
    /** Grid mode: divisions, size, isometric, golden, radial, hex, fibonacci, perspective, swiss */
    val mode: String = MODE_DIVISIONS,
    /** Draw pixel rulers along top & left viewport edges */
    val rulers: Boolean = false,
    /** Divisions (Symmetrical) mode */
    val cols: Int = 20,
    val rows: Int = 20,
    val linkColsRows: Boolean = true,
    /** Subdivisions (minor lines) for divisions mode: 1 (Off), 2 (2x), 4 (4x) */
    val subdiv: Int = 2,
    /** Pixel Size mode */
    val size: Int = 50,
    val majorEvery: Int = 4,
    /** Isometric mode */
    val isoAngle: Float = 30f,
    val isoSize: Int = 64,
    /** Golden Ratio mode */
    val spiral: Boolean = true,
    /** Anchor corner: 0=Top Left, 1=Top Right, 2=Bottom Right, 3=Bottom Left */
    val spiralCorner: Int = 0,
    /** Radial Polar mode */
    val rings: Int = 8,
    val spokes: Int = 12,
    /** Hexagonal mode: "flat" or "pointy" */
    val hexOri: String = HEX_FLAT,
    val hexSize: Int = 56,
    /** Fibonacci mode */
    val fibMirror: Boolean = true,
    val fibSteps: Int = 6,
    /** Perspective mode */
    val perspPts: Int = 1,
    val horizon: Int = 50,
    val rays: Int = 16,
    /** Swiss Hairline mode */
    val swissV: Int = 6,
    val swissBase: Int = 48,
    /** Style & Guides */
    val style: String = STYLE_LINES,
    val centerColor: String = CENTER_COLOR_GRID,
    val centerLines: Boolean = false,
    val diagonals: Boolean = false,
    val border: Boolean = true,
    val safeMargin: Boolean = false,
    val opacity: Int = 80,
    val lineWidth: Float = 1f,
    val color: Int = Color.parseColor("#808080")
) {
    fun normalized(): AdvancedGridConfig = copy(
        mode = if (mode in ALL_MODES) mode else MODE_DIVISIONS,
        cols = cols.coerceIn(2, 64),
        rows = rows.coerceIn(2, 64),
        subdiv = if (subdiv == 2 || subdiv == 4) subdiv else 1,
        size = size.coerceIn(8, 400),
        majorEvery = majorEvery.coerceIn(2, 10),
        isoAngle = isoAngle.coerceIn(10f, 60f),
        isoSize = isoSize.coerceIn(16, 240),
        spiralCorner = spiralCorner.coerceIn(0, 3),
        rings = rings.coerceIn(2, 24),
        spokes = spokes.coerceIn(4, 36),
        hexOri = if (hexOri == HEX_POINTY) HEX_POINTY else HEX_FLAT,
        hexSize = hexSize.coerceIn(16, 200),
        fibSteps = fibSteps.coerceIn(3, 9),
        perspPts = if (perspPts == 2) 2 else 1,
        horizon = horizon.coerceIn(5, 95),
        rays = rays.coerceIn(6, 36),
        swissV = swissV.coerceIn(2, 16),
        swissBase = swissBase.coerceIn(16, 160),
        style = if (style in ALL_STYLES) style else STYLE_LINES,
        centerColor = if (centerColor == CENTER_COLOR_ACCENT) CENTER_COLOR_ACCENT else CENTER_COLOR_GRID,
        opacity = opacity.coerceIn(5, 100),
        lineWidth = lineWidth.coerceIn(0.5f, 3f)
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("mode", mode)
        put("rulers", rulers)
        put("cols", cols.coerceIn(2, 64))
        put("rows", rows.coerceIn(2, 64))
        put("link", linkColsRows)
        put("subdiv", if (subdiv == 2 || subdiv == 4) subdiv else 1)
        put("size", size.coerceIn(8, 400))
        put("majorEvery", majorEvery.coerceIn(2, 10))
        put("isoAngle", isoAngle.toDouble())
        put("isoSize", isoSize.coerceIn(16, 240))
        put("spiral", spiral)
        put("spiralCorner", spiralCorner.coerceIn(0, 3))
        put("rings", rings.coerceIn(2, 24))
        put("spokes", spokes.coerceIn(4, 36))
        put("hexOri", hexOri)
        put("hexSize", hexSize.coerceIn(16, 200))
        put("fibMirror", fibMirror)
        put("fibSteps", fibSteps.coerceIn(3, 9))
        put("perspPts", if (perspPts == 2) 2 else 1)
        put("horizon", horizon.coerceIn(5, 95))
        put("rays", rays.coerceIn(6, 36))
        put("swissV", swissV.coerceIn(2, 16))
        put("swissBase", swissBase.coerceIn(16, 160))
        put("style", style)
        put("centerColor", centerColor)
        put("centerLines", centerLines)
        put("diagonals", diagonals)
        put("border", border)
        put("safeMargin", safeMargin)
        put("opacity", opacity.coerceIn(5, 100))
        put("lineWidth", lineWidth.coerceIn(0.5f, 3f).toDouble())
        put("color", color)
    }

    companion object {
        const val MODE_DIVISIONS = "divisions"
        const val MODE_SIZE = "size"
        const val MODE_ISOMETRIC = "isometric"
        const val MODE_GOLDEN = "golden"
        const val MODE_RADIAL = "radial"
        const val MODE_HEX = "hex"
        const val MODE_FIBONACCI = "fibonacci"
        const val MODE_PERSPECTIVE = "perspective"
        const val MODE_SWISS = "swiss"

        val ALL_MODES = listOf(
            MODE_DIVISIONS,
            MODE_SIZE,
            MODE_ISOMETRIC,
            MODE_GOLDEN,
            MODE_RADIAL,
            MODE_HEX,
            MODE_FIBONACCI,
            MODE_PERSPECTIVE,
            MODE_SWISS
        )

        const val STYLE_LINES = "lines"
        const val STYLE_DOTS = "dots"
        const val STYLE_CROSS = "cross"
        const val STYLE_DASHED = "dashed"

        val ALL_STYLES = listOf(
            STYLE_LINES,
            STYLE_DOTS,
            STYLE_CROSS,
            STYLE_DASHED
        )

        const val HEX_FLAT = "flat"
        const val HEX_POINTY = "pointy"

        const val CENTER_COLOR_GRID = "grid"
        const val CENTER_COLOR_ACCENT = "accent"

        val DIVISION_PRESETS = listOf(3, 4, 8, 12, 16, 20, 24, 32)

        fun fromJson(obj: JSONObject?): AdvancedGridConfig {
            if (obj == null) return AdvancedGridConfig()
            val def = AdvancedGridConfig()
            return AdvancedGridConfig(
                mode = obj.optString("mode", def.mode).ifBlank { def.mode },
                rulers = obj.optBoolean("rulers", def.rulers),
                cols = obj.optInt("cols", def.cols).coerceIn(2, 64),
                rows = obj.optInt("rows", def.rows).coerceIn(2, 64),
                linkColsRows = obj.optBoolean("link", def.linkColsRows),
                subdiv = obj.optInt("subdiv", def.subdiv),
                size = obj.optInt("size", def.size).coerceIn(8, 400),
                majorEvery = obj.optInt("majorEvery", def.majorEvery).coerceIn(2, 10),
                isoAngle = obj.optDouble("isoAngle", def.isoAngle.toDouble()).toFloat(),
                isoSize = obj.optInt("isoSize", def.isoSize).coerceIn(16, 240),
                spiral = obj.optBoolean("spiral", def.spiral),
                spiralCorner = obj.optInt("spiralCorner", def.spiralCorner).coerceIn(0, 3),
                rings = obj.optInt("rings", def.rings).coerceIn(2, 24),
                spokes = obj.optInt("spokes", def.spokes).coerceIn(4, 36),
                hexOri = obj.optString("hexOri", def.hexOri).ifBlank { def.hexOri },
                hexSize = obj.optInt("hexSize", def.hexSize).coerceIn(16, 200),
                fibMirror = obj.optBoolean("fibMirror", def.fibMirror),
                fibSteps = obj.optInt("fibSteps", def.fibSteps).coerceIn(3, 9),
                perspPts = obj.optInt("perspPts", def.perspPts),
                horizon = obj.optInt("horizon", def.horizon).coerceIn(5, 95),
                rays = obj.optInt("rays", def.rays).coerceIn(6, 36),
                swissV = obj.optInt("swissV", def.swissV).coerceIn(2, 16),
                swissBase = obj.optInt("swissBase", def.swissBase).coerceIn(16, 160),
                style = obj.optString("style", def.style).ifBlank { def.style },
                centerColor = obj.optString("centerColor", def.centerColor).ifBlank { def.centerColor },
                centerLines = obj.optBoolean("centerLines", def.centerLines),
                diagonals = obj.optBoolean("diagonals", def.diagonals),
                border = obj.optBoolean("border", def.border),
                safeMargin = obj.optBoolean("safeMargin", def.safeMargin),
                opacity = obj.optInt("opacity", def.opacity).coerceIn(5, 100),
                lineWidth = obj.optDouble("lineWidth", def.lineWidth.toDouble()).toFloat().coerceIn(0.5f, 3f),
                color = obj.optInt("color", def.color)
            ).normalized()
        }
    }
}
