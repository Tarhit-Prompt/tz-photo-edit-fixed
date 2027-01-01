package com.tzerone.tzphotoedit.engine

import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.PathToken
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.fmt
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath.parsePathCommands
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.COLOR_BLACK
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.COLOR_WHITE
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.colorAlpha
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.colorBlue
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.colorGreen
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.colorRed
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.fmt
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.regularPolyPath
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.rgb
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.shapeLayerToSvgPathD
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.starPolyPath
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.toHexRgb
import com.tzerone.tzphotoedit.engine.SvgVectorCodec.xmlEscape
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GradientDirection
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.TextLayer
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun SvgVectorCodec.generateSvgForArtboardImpl(
        project: ProjectState,
        artboard: ArtboardState,
        outWidth: Int = artboard.width,
        outHeight: Int = artboard.height,
        textAsOutlines: Boolean = false
    ): String {
    val w = outWidth.coerceIn(16, 8192)
    val h = outHeight.coerceIn(16, 8192)
    val abW = artboard.width.toFloat().coerceAtLeast(1f)
    val abH = artboard.height.toFloat().coerceAtLeast(1f)
    val sx = w / abW
    val sy = h / abH

    val defs = StringBuilder()
    val body = StringBuilder()
    var gradCounter = 1
    var shadowCounter = 1
    var needArtboardClip = false
    val usedIds = HashSet<String>()

    fun safeXmlId(raw: String, fallbackPrefix: String): String {
        val cleaned = raw.replace(Regex("[^A-Za-z0-9_.-]"), "_").trim('_')
        val base = when {
            cleaned.isEmpty() -> fallbackPrefix
            cleaned[0].isDigit() || cleaned[0] == '-' || cleaned[0] == '.' -> "${fallbackPrefix}_$cleaned"
            else -> cleaned
        }
        var candidate = base
        var idx = 2
        while (!usedIds.add(candidate)) {
            candidate = "${base}_$idx"
            idx++
        }
        return candidate
    }

    fun nextGrad(g: GradientFill): String {
        val gid = "grad_${gradCounter++}"
        val stops = g.stops.sortedBy { it.offset }
        if (g.type == GradientDirection.RADIAL) {
            defs.append("    <radialGradient id=\"$gid\" cx=\"50%\" cy=\"50%\" r=\"50%\">\n")
        } else {
            val (x1, y1, x2, y2) = when (g.type) {
                GradientDirection.LINEAR_H -> listOf(0, 50, 100, 50)
                GradientDirection.LINEAR_DIAG -> listOf(0, 0, 100, 100)
                else -> {
                    val rad = g.angle * PI / 180.0
                    val dx = (cos(rad) * 50.0).roundToInt()
                    val dy = (sin(rad) * 50.0).roundToInt()
                    listOf(50 - dx, 50 - dy, 50 + dx, 50 + dy)
                }
            }
            defs.append("    <linearGradient id=\"$gid\" x1=\"$x1%\" y1=\"$y1%\" x2=\"$x2%\" y2=\"$y2%\">\n")
        }
        for (st in stops) {
            val pct = (st.offset * 100f).roundToInt().coerceIn(0, 100)
            val op = colorAlpha(st.color) / 255f
            defs.append("      <stop offset=\"$pct%\" stop-color=\"${toHexRgb(st.color)}\" stop-opacity=\"${fmt(op)}\" />\n")
        }
        defs.append(if (g.type == GradientDirection.RADIAL) "    </radialGradient>\n" else "    </linearGradient>\n")
        return "url(#$gid)"
    }

    fun nextShadowFilter(sh: ShadowConfig): String {
        if (!sh.enabled || sh.opacity <= 0) return ""
        val fid = "shadow_${shadowCounter++}"
        val dx = sh.offsetX * sx
        val dy = sh.offsetY * sy
        val stdDev = (sh.blur * 0.5f * sx).coerceAtLeast(0f)
        val col = toHexRgb(sh.color)
        val op = (sh.opacity.coerceIn(0, 100) / 100f) * (colorAlpha(sh.color) / 255f)
        defs.append("    <filter id=\"$fid\" x=\"-40%\" y=\"-40%\" width=\"180%\" height=\"180%\">\n")
        defs.append("      <feDropShadow dx=\"${fmt(dx)}\" dy=\"${fmt(dy)}\" stdDeviation=\"${fmt(stdDev)}\" flood-color=\"$col\" flood-opacity=\"${fmt(op)}\" />\n")
        defs.append("    </filter>\n")
        return " filter=\"url(#$fid)\""
    }

    // Background
    val bg = artboard.background
    when (bg.type) {
        BackgroundType.COLOR -> {
            val colHex = toHexRgb(bg.color)
            val bgOp = (colorAlpha(bg.color) / 255f)
            body.append("  <rect id=\"artboard_bg\" data-name=\"Background\" x=\"0\" y=\"0\" width=\"$w\" height=\"$h\" fill=\"$colHex\" fill-opacity=\"${fmt(bgOp)}\" />\n")
        }
        BackgroundType.GRADIENT -> {
            val gUrl = nextGrad(bg.gradient)
            body.append("  <rect id=\"artboard_bg\" data-name=\"Background\" x=\"0\" y=\"0\" width=\"$w\" height=\"$h\" fill=\"$gUrl\" />\n")
        }
        BackgroundType.TRANSPARENT, BackgroundType.IMAGE -> Unit
    }

    val gMap: Map<String, LayerGroup> = project.groupMap()

    fun isGroupVisible(groupId: String?): Boolean {
        var cur = groupId
        val visited = HashSet<String>()
        while (cur != null && visited.add(cur)) {
            val grp = gMap[cur] ?: return true
            if (grp.hidden) return false
            cur = grp.parentGroupId
        }
        return true
    }

    fun groupChainFor(groupId: String?): List<LayerGroup> {
        val chain = ArrayList<LayerGroup>()
        var cur = groupId
        val visited = HashSet<String>()
        while (cur != null && visited.add(cur)) {
            val grp = gMap[cur] ?: break
            chain.add(grp)
            cur = grp.parentGroupId
        }
        chain.reverse()
        return chain
    }

    fun layerBoundsRelation(layer: CanvasLayer): Int {
        // 0 = fully outside, 1 = partially outside (needs clipPath), 2 = fully inside
        val hw = layer.width * 0.5f
        val hh = layer.height * 0.5f
        val rad = layer.rotation * PI / 180.0
        val cosR = abs(cos(rad)).toFloat()
        val sinR = abs(sin(rad)).toFloat()
        val extX = hw * cosR + hh * sinR
        val extY = hw * sinR + hh * cosR
        val minX = layer.x - extX
        val maxX = layer.x + extX
        val minY = layer.y - extY
        val maxY = layer.y + extY
        val abMinX = artboard.x
        val abMinY = artboard.y
        val abMaxX = artboard.x + abW
        val abMaxY = artboard.y + abH
        if (maxX <= abMinX || minX >= abMaxX || maxY <= abMinY || minY >= abMaxY) return 0
        if (minX >= abMinX && maxX <= abMaxX && minY >= abMinY && maxY <= abMaxY) return 2
        return 1
    }

    val openGroups = ArrayList<String>()

    fun syncGroupStack(targetChain: List<LayerGroup>) {
        var common = 0
        val maxCommon = min(openGroups.size, targetChain.size)
        while (common < maxCommon && openGroups[common] == targetChain[common].id) {
            common++
        }
        while (openGroups.size > common) {
            openGroups.removeAt(openGroups.lastIndex)
            val indent = "  ".repeat(openGroups.size + 1)
            body.append("$indent</g>\n")
        }
        for (i in common until targetChain.size) {
            val grp = targetChain[i]
            val indent = "  ".repeat(openGroups.size + 1)
            val gid = safeXmlId(grp.id, "group")
            val gName = xmlEscape(grp.name.ifBlank { grp.id })
            body.append("$indent<g id=\"$gid\" data-name=\"$gName\">\n")
            openGroups.add(grp.id)
        }
    }

    for (layer in project.layers) {
        if (project.isLayerEffectivelyHidden(layer, gMap) || !isGroupVisible(layer.groupId)) continue
        val boundsRel = layerBoundsRelation(layer)
        if (boundsRel == 0) continue

        syncGroupStack(groupChainFor(layer.groupId))
        val indent = "  ".repeat(openGroups.size + 1)

        val clipAttr = if (boundsRel == 1) {
            needArtboardClip = true
            " clip-path=\"url(#ab_clip_1)\""
        } else ""

        val lx = (layer.x - artboard.x) * sx
        val ly = (layer.y - artboard.y) * sy
        val lw = layer.width * sx
        val lh = layer.height * sy
        val layerOp = (layer.opacity / 100f).coerceIn(0f, 1f)

        val tParts = ArrayList<String>(3)
        tParts.add("translate(${fmt(lx)}, ${fmt(ly)})")
        if (abs(layer.rotation) > 0.01f) {
            tParts.add("rotate(${fmt(layer.rotation)})")
        }
        if (layer is ImageLayer && (layer.flipH || layer.flipV)) {
            val fx = if (layer.flipH) -1f else 1f
            val fy = if (layer.flipV) -1f else 1f
            tParts.add("scale(${fmt(fx)}, ${fmt(fy)})")
        }
        val transformAttr = " transform=\"${tParts.joinToString(" ")}\""
        val idAttr = " id=\"${safeXmlId(layer.id, "layer")}\" data-name=\"${xmlEscape(layer.name.ifBlank { layer.id })}\""

        fun svgStrokeAttrs(st: StrokeConfig): String {
            if (!st.enabled || st.width <= 0f) return ""
            val cap = when (st.resolvedCapStyle()) {
                0 -> "butt"
                2 -> "square"
                else -> "round"
            }
            val join = when (st.joinStyle) {
                1 -> "bevel"
                2 -> "miter"
                else -> "round"
            }
            val stOp = layerOp * (st.opacity.coerceIn(0, 100) / 100f)
            val sb = StringBuilder()
            sb.append(" stroke=\"${toHexRgb(st.color)}\"")
            sb.append(" stroke-width=\"${fmt(st.width * sx)}\"")
            sb.append(" stroke-opacity=\"${fmt(stOp)}\"")
            sb.append(" stroke-linecap=\"$cap\" stroke-linejoin=\"$join\"")
            if (st.miterLimit != 4f) sb.append(" stroke-miterlimit=\"${fmt(st.miterLimit)}\"")
            if (st.dashPattern.isNotEmpty()) {
                sb.append(" stroke-dasharray=\"${st.dashPattern.joinToString(",") { fmt(it * sx) }}\"")
                if (st.dashPhase > 0f) sb.append(" stroke-dashoffset=\"${fmt(st.dashPhase * sx)}\"")
            }
            return sb.toString()
        }

        when (layer) {
            is ShapeLayer -> {
                val effType = layer.effectiveFillType()
                val effColor = layer.effectiveFillColor()
                val fillStr = when {
                    effType == FillType.NONE || layer.fillOpacity <= 0 -> "none"
                    effType == FillType.GRADIENT -> nextGrad(layer.gradient)
                    else -> toHexRgb(effColor)
                }
                val fillOp = if (effType == FillType.NONE || layer.fillOpacity <= 0) 0f
                else (layer.fillOpacity / 100f) * layerOp * (if (effType == FillType.COLOR) colorAlpha(effColor) / 255f else 1f)
                val strokeAttrs = svgStrokeAttrs(layer.stroke)
                val filterAttr = nextShadowFilter(layer.shadow)
                val dStr = shapeLayerToSvgPathD(layer, lw, lh)
                val fillRule = if (layer.customVectorPath?.fillEvenOdd == true) " fill-rule=\"evenodd\"" else ""
                body.append("$indent<path$idAttr$transformAttr$clipAttr$filterAttr d=\"$dStr\" fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$fillRule$strokeAttrs />\n")
            }
            is BezierLayer -> {
                if (layer.anchors.size >= 2) {
                    val sb = StringBuilder()
                    layer.anchors.forEachIndexed { idx, a ->
                        val ax = (a.x - 0.5f) * lw
                        val ay = (a.y - 0.5f) * lh
                        if (idx == 0) {
                            sb.append("M ${fmt(ax)} ${fmt(ay)}")
                        } else {
                            val prev = layer.anchors[idx - 1]
                            val c1x = (prev.ctrlOutX - 0.5f) * lw
                            val c1y = (prev.ctrlOutY - 0.5f) * lh
                            val c2x = (a.ctrlInX - 0.5f) * lw
                            val c2y = (a.ctrlInY - 0.5f) * lh
                            sb.append(" C ${fmt(c1x)} ${fmt(c1y)}, ${fmt(c2x)} ${fmt(c2y)}, ${fmt(ax)} ${fmt(ay)}")
                        }
                    }
                    if (layer.closed) sb.append(" Z")
                    val fillStr = if (layer.fillEnabled && layer.fillType != FillType.NONE) {
                        if (layer.fillType == FillType.GRADIENT) nextGrad(layer.gradient) else toHexRgb(layer.color)
                    } else "none"
                    val fillOp = if (fillStr == "none") 0f else layerOp
                    val strokeAttrs = svgStrokeAttrs(layer.stroke)
                    val filterAttr = nextShadowFilter(layer.shadow)
                    body.append("$indent<path$idAttr$transformAttr$clipAttr$filterAttr d=\"$sb\" fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$strokeAttrs />\n")
                }
            }
            is ArrowLayer -> {
                val hw = lw * 0.5f
                val hh = lh * 0.5f
                val stemHalf = (layer.stemWidth * sx * 0.5f).coerceAtMost(hh * 0.8f)
                val headW = (layer.headSize * sx).coerceAtMost(lw * 0.45f)
                val dStr = "M ${fmt(-hw)} ${fmt(-stemHalf)} L ${fmt(hw - headW)} ${fmt(-stemHalf)} L ${fmt(hw - headW)} ${fmt(-hh)} L ${fmt(hw)} 0 L ${fmt(hw - headW)} ${fmt(hh)} L ${fmt(hw - headW)} ${fmt(stemHalf)} L ${fmt(-hw)} ${fmt(stemHalf)} Z"
                val fillStr = when (layer.fillType) {
                    FillType.NONE -> "none"
                    FillType.GRADIENT -> nextGrad(layer.gradient)
                    else -> toHexRgb(layer.color)
                }
                val fillOp = if (fillStr == "none") 0f else layerOp
                val strokeAttrs = svgStrokeAttrs(layer.stroke)
                val filterAttr = nextShadowFilter(layer.shadow)
                body.append("$indent<path$idAttr$transformAttr$clipAttr$filterAttr d=\"$dStr\" fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$strokeAttrs />\n")
            }
            is TextLayer -> {
                val tEffType = layer.effectiveFillType()
                val fillStr = when {
                    tEffType == FillType.NONE || layer.fillOpacity <= 0 -> "none"
                    tEffType == FillType.GRADIENT -> nextGrad(layer.gradient)
                    else -> toHexRgb(layer.effectiveFillColor())
                }
                val fSize = (layer.fontSize * sx).coerceAtLeast(6f)
                val weight = if (layer.bold) " font-weight=\"bold\"" else ""
                val style = if (layer.italic) " font-style=\"italic\"" else ""
                val decList = ArrayList<String>(2)
                if (layer.underline) decList.add("underline")
                if (layer.strikethrough) decList.add("line-through")
                val decoAttr = if (decList.isNotEmpty()) " text-decoration=\"${decList.joinToString(" ")}\"" else ""
                val anchor = when (layer.align) {
                    0 -> "start"
                    2 -> "end"
                    else -> "middle"
                }
                val letterAttr = if (abs(layer.letterSpacing) > 0.001f) {
                    " letter-spacing=\"${fmt(layer.letterSpacing * fSize)}\""
                } else ""
                val fillOp = if (fillStr == "none") 0f else layerOp * (layer.fillOpacity.coerceIn(0, 100) / 100f)
                val strokeAttrs = svgStrokeAttrs(layer.stroke)
                val filterAttr = nextShadowFilter(layer.shadow)
                val fontFam = xmlEscape(layer.fontName.ifBlank { "sans-serif" })
                val metaAttrs = " data-tz-font=\"$fontFam\" data-tz-size=\"${fmt(fSize)}\" data-tz-align=\"${layer.align}\" data-tz-line-spacing=\"${fmt(layer.lineSpacing)}\" data-tz-letter-spacing=\"${fmt(layer.letterSpacing)}\" data-tz-curve=\"${layer.effectiveCurve()}\" data-tz-bold=\"${layer.bold}\" data-tz-italic=\"${layer.italic}\" data-tz-text-as-outlines=\"$textAsOutlines\""
                val lines = layer.text.split("\n")
                if (lines.size <= 1) {
                    val escaped = xmlEscape(layer.text)
                    body.append("$indent<text$idAttr$transformAttr$clipAttr$filterAttr$metaAttrs x=\"0\" y=\"${fmt(fSize * 0.35f)}\" text-anchor=\"$anchor\" font-family=\"$fontFam\" font-size=\"${fmt(fSize)}\"$weight$style$decoAttr$letterAttr fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$strokeAttrs>$escaped</text>\n")
                } else {
                    val lineStep = fSize * layer.lineSpacing.coerceAtLeast(0.5f)
                    val totalH = lineStep * (lines.size - 1)
                    val startY = -totalH * 0.5f + fSize * 0.35f
                    body.append("$indent<text$idAttr$transformAttr$clipAttr$filterAttr$metaAttrs x=\"0\" y=\"${fmt(startY)}\" text-anchor=\"$anchor\" font-family=\"$fontFam\" font-size=\"${fmt(fSize)}\"$weight$style$decoAttr$letterAttr fill=\"$fillStr\" fill-opacity=\"${fmt(fillOp)}\"$strokeAttrs>\n")
                    lines.forEachIndexed { idx, line ->
                        val dy = if (idx == 0) "0" else fmt(lineStep)
                        // Emit full line text in one tspan so Bangla conjuncts & vowel signs stay shaped intact.
                        body.append("$indent  <tspan x=\"0\" dy=\"$dy\">${xmlEscape(line)}</tspan>\n")
                    }
                    body.append("$indent</text>\n")
                }
            }
            is DrawingLayer -> {
                val scaleX = lw / layer.sourceWidth.coerceAtLeast(1f)
                val scaleY = lh / layer.sourceHeight.coerceAtLeast(1f)
                val filterAttr = nextShadowFilter(layer.shadow)
                body.append("$indent<g$idAttr$transformAttr$clipAttr$filterAttr>\n")
                for (st in layer.strokes) {
                    if (st.eraser || st.points.size < 2) continue
                    val sb = StringBuilder()
                    st.points.forEachIndexed { idx, pt ->
                        val px = (pt.x - layer.sourceWidth * 0.5f) * scaleX
                        val py = (pt.y - layer.sourceHeight * 0.5f) * scaleY
                        sb.append(if (idx == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
                    }
                    val col = toHexRgb(st.color)
                    val sw = (st.width * sx).coerceAtLeast(1f)
                    body.append("$indent  <path d=\"$sb\" fill=\"none\" stroke=\"$col\" stroke-width=\"${fmt(sw)}\" stroke-linecap=\"round\" stroke-linejoin=\"round\" stroke-opacity=\"${fmt((st.opacity / 100f) * layerOp)}\" />\n")
                }
                body.append("$indent</g>\n")
            }
            is ImageLayer -> Unit
        }
    }

    // Close any remaining open group tags
    syncGroupStack(emptyList())

    if (needArtboardClip) {
        defs.append("    <clipPath id=\"ab_clip_1\">\n")
        defs.append("      <rect x=\"0\" y=\"0\" width=\"$w\" height=\"$h\" />\n")
        defs.append("    </clipPath>\n")
    }

    val svg = StringBuilder()
    svg.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    svg.append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$w\" height=\"$h\" viewBox=\"0 0 $w $h\">\n")
    if (defs.isNotEmpty()) {
        svg.append("  <defs>\n").append(defs).append("  </defs>\n")
    }
    svg.append(body)
    svg.append("</svg>\n")
    return svg.toString()
}

internal fun SvgVectorCodec.shapeLayerToSvgPathDImpl(layer: ShapeLayer, w: Float, h: Float): String {
    val hw = w * 0.5f
    val hh = h * 0.5f
    val roundedTokens = ShapeCornerRadiusEngine.buildRoundedPathTokens(layer)
    if (roundedTokens != null && roundedTokens.isNotEmpty()) {
        val sb = StringBuilder()
        for ((idx, tok) in roundedTokens.withIndex()) {
            if (idx > 0) sb.append(' ')
            when (tok) {
                is PathToken.MoveTo -> sb.append("M ${fmt(tok.x)} ${fmt(tok.y)}")
                is PathToken.LineTo -> sb.append("L ${fmt(tok.x)} ${fmt(tok.y)}")
                is PathToken.QuadTo -> sb.append("Q ${fmt(tok.cx)} ${fmt(tok.cy)} ${fmt(tok.x)} ${fmt(tok.y)}")
                is PathToken.CubicTo -> sb.append("C ${fmt(tok.c1x)} ${fmt(tok.c1y)} ${fmt(tok.c2x)} ${fmt(tok.c2y)} ${fmt(tok.x)} ${fmt(tok.y)}")
                PathToken.Close -> sb.append('Z')
            }
        }
        return sb.toString()
    }
    val cvp = layer.customVectorPath
    if (layer.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
        val tokens = MultiSelectAndArtboardMath.parsePathCommands(cvp.commands)
        val sb = StringBuilder(tokens.size * 18)
        for ((idx, tok) in tokens.withIndex()) {
            if (idx > 0) sb.append(' ')
            when (tok) {
                is PathToken.MoveTo -> sb.append("M ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                is PathToken.LineTo -> sb.append("L ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                is PathToken.QuadTo -> sb.append("Q ${fmt(tok.cx * w)} ${fmt(tok.cy * h)} ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                is PathToken.CubicTo -> sb.append("C ${fmt(tok.c1x * w)} ${fmt(tok.c1y * h)} ${fmt(tok.c2x * w)} ${fmt(tok.c2y * h)} ${fmt(tok.x * w)} ${fmt(tok.y * h)}")
                PathToken.Close -> sb.append('Z')
            }
        }
        return sb.toString()
    }
    return when (layer.shapeLabel) {
        BoundedShapeLabel.OVAL -> {
            val kx = hw * 0.5522848f
            val ky = hh * 0.5522848f
            "M 0 ${fmt(-hh)} C ${fmt(kx)} ${fmt(-hh)} ${fmt(hw)} ${fmt(-ky)} ${fmt(hw)} 0 C ${fmt(hw)} ${fmt(ky)} ${fmt(kx)} ${fmt(hh)} 0 ${fmt(hh)} C ${fmt(-kx)} ${fmt(hh)} ${fmt(-hw)} ${fmt(ky)} ${fmt(-hw)} 0 C ${fmt(-hw)} ${fmt(-ky)} ${fmt(-kx)} ${fmt(-hh)} 0 ${fmt(-hh)} Z"
        }
        BoundedShapeLabel.TRI1 -> "M 0 ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
        BoundedShapeLabel.TRI2 -> "M ${fmt(-hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
        BoundedShapeLabel.DIAMOND -> "M 0 ${fmt(-hh)} L ${fmt(hw)} 0 L 0 ${fmt(hh)} L ${fmt(-hw)} 0 Z"
        BoundedShapeLabel.PENT -> regularPolyPath(5, hw, hh)
        BoundedShapeLabel.HEX -> regularPolyPath(6, hw, hh)
        BoundedShapeLabel.OCT -> regularPolyPath(8, hw, hh)
        BoundedShapeLabel.STAR -> starPolyPath(5, hw, hh, 0.42f)
        else -> {
            val eff = ShapeCornerRadiusEngine.resolveEffectiveRadii(layer)
            val r0 = eff[0]; val r1 = eff[1]; val r2 = eff[2]; val r3 = eff[3]
            if (r0 <= 0.5f && r1 <= 0.5f && r2 <= 0.5f && r3 <= 0.5f) {
                "M ${fmt(-hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(-hh)} L ${fmt(hw)} ${fmt(hh)} L ${fmt(-hw)} ${fmt(hh)} Z"
            } else {
                val k0 = r0 * 0.5522848f
                val k1 = r1 * 0.5522848f
                val k2 = r2 * 0.5522848f
                val k3 = r3 * 0.5522848f
                "M ${fmt(-hw + r0)} ${fmt(-hh)} L ${fmt(hw - r1)} ${fmt(-hh)} C ${fmt(hw - r1 + k1)} ${fmt(-hh)} ${fmt(hw)} ${fmt(-hh + r1 - k1)} ${fmt(hw)} ${fmt(-hh + r1)} L ${fmt(hw)} ${fmt(hh - r2)} C ${fmt(hw)} ${fmt(hh - r2 + k2)} ${fmt(hw - r2 + k2)} ${fmt(hh)} ${fmt(hw - r2)} ${fmt(hh)} L ${fmt(-hw + r3)} ${fmt(hh)} C ${fmt(-hw + r3 - k3)} ${fmt(hh)} ${fmt(-hw)} ${fmt(hh - r3 + k3)} ${fmt(-hw)} ${fmt(hh - r3)} L ${fmt(-hw)} ${fmt(-hh + r0)} C ${fmt(-hw)} ${fmt(-hh + r0 - k0)} ${fmt(-hw + r0 - k0)} ${fmt(-hh)} ${fmt(-hw + r0)} ${fmt(-hh)} Z"
            }
        }
    }
}

internal fun SvgVectorCodec.regularPolyPathImpl(sides: Int, hw: Float, hh: Float): String {
    val sb = StringBuilder()
    for (i in 0 until sides) {
        val a = -PI / 2.0 + i * (2.0 * PI / sides)
        val px = (cos(a) * hw).toFloat()
        val py = (sin(a) * hh).toFloat()
        sb.append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
    }
    return sb.append(" Z").toString()
}

internal fun SvgVectorCodec.starPolyPathImpl(points: Int, hw: Float, hh: Float, innerFrac: Float): String {
    val sb = StringBuilder()
    val total = points * 2
    for (i in 0 until total) {
        val a = -PI / 2.0 + i * (2.0 * PI / total)
        val f = if (i % 2 == 0) 1f else innerFrac
        val px = (cos(a) * hw * f).toFloat()
        val py = (sin(a) * hh * f).toFloat()
        sb.append(if (i == 0) "M " else " L ").append(fmt(px)).append(' ').append(fmt(py))
    }
    return sb.append(" Z").toString()
}

internal fun SvgVectorCodec.toHexRgbImpl(color: Int): String {
    return String.format(Locale.US, "#%02X%02X%02X", colorRed(color), colorGreen(color), colorBlue(color))
}

internal fun SvgVectorCodec.xmlEscapeImpl(s: String): String {
    return s.replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}

internal fun SvgVectorCodec.fmtImpl(v: Float): String {
    val r = (v * 100f).roundToInt() / 100f
    return if (r == r.toInt().toFloat()) r.toInt().toString() else r.toString()
}

internal val NAMED_COLORS = mapOf(
    "black" to COLOR_BLACK,
    "white" to COLOR_WHITE,
    "red" to rgb(255, 0, 0),
    "green" to rgb(0, 128, 0),
    "lime" to rgb(0, 255, 0),
    "blue" to rgb(0, 0, 255),
    "yellow" to rgb(255, 255, 0),
    "cyan" to rgb(0, 255, 255),
    "aqua" to rgb(0, 255, 255),
    "magenta" to rgb(255, 0, 255),
    "gray" to rgb(128, 128, 128),
    "grey" to rgb(128, 128, 128),
    "silver" to rgb(192, 192, 192),
    "orange" to rgb(255, 165, 0),
    "purple" to rgb(128, 0, 128),
    "pink" to rgb(255, 192, 203),
    "teal" to rgb(0, 128, 128),
    "navy" to rgb(0, 0, 128),
    "indigo" to rgb(75, 0, 130)
)
