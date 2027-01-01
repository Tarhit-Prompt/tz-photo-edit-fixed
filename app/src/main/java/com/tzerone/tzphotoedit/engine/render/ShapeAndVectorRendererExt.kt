package com.tzerone.tzphotoedit.engine.render

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import com.tzerone.tzphotoedit.engine.BlurEngine
import com.tzerone.tzphotoedit.engine.BrushEngine
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.ShapeCornerRadiusEngine
import com.tzerone.tzphotoedit.engine.ShapePathBuilder
import com.tzerone.tzphotoedit.engine.ThreeDProjectionMath
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.FillType
import com.tzerone.tzphotoedit.model.GlowMode
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StrokeConfig
import com.tzerone.tzphotoedit.model.ThreeDShadowPreset
import com.tzerone.tzphotoedit.model.ThreeDViewMode
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun ShapeAndVectorRenderer.buildShapePathInto(layer: ShapeLayer, sc: RenderScratch): Path {
    buildShapePathInto(layer, sc.path, sc)
    return sc.path
}


internal fun ShapeAndVectorRenderer.buildShapePathInto(layer: ShapeLayer, path: Path, sc: RenderScratch) {
    val hw = layer.width / 2f
    val hh = layer.height / 2f
    val cvp = layer.customVectorPath
    if (layer.shapeLabel == BoundedShapeLabel.CUSTOM_PATH && cvp != null && cvp.commands.isNotBlank()) {
        val effRadii = ShapeCornerRadiusEngine.resolveEffectiveRadii(layer)
        if (ShapeCornerRadiusEngine.hasAnyRounding(effRadii) &&
            ShapeCornerRadiusEngine.buildRoundedCustomPathInto(
                outPath = path,
                commands = cvp.commands,
                fillEvenOdd = cvp.fillEvenOdd,
                w = layer.width,
                h = layer.height,
                radii = effRadii
            )
        ) {
            return
        }
        ShapePathBuilder.buildCustomPathInto(path, cvp.commands, cvp.fillEvenOdd, layer.width, layer.height)
        return
    }
    val radiiList = layer.cornerRadii
    if (layer.shapeLabel == BoundedShapeLabel.RECT && radiiList != null && radiiList.size == 4) {
        val maxR = min(layer.width, layer.height) / 2f
        val r0 = if (layer.cornerEnabled.getOrElse(0) { true }) radiiList[0].coerceIn(0f, maxR) else 0f
        val r1 = if (layer.cornerEnabled.getOrElse(1) { true }) radiiList[1].coerceIn(0f, maxR) else 0f
        val r2 = if (layer.cornerEnabled.getOrElse(2) { true }) radiiList[2].coerceIn(0f, maxR) else 0f
        val r3 = if (layer.cornerEnabled.getOrElse(3) { true }) radiiList[3].coerceIn(0f, maxR) else 0f
        if (r0 > 0.5f || r1 > 0.5f || r2 > 0.5f || r3 > 0.5f) {
            path.reset()
            sc.rectF.set(-hw, -hh, hw, hh)
            val rad8 = sc.radii8
            rad8[0] = r0; rad8[1] = r0
            rad8[2] = r1; rad8[3] = r1
            rad8[4] = r2; rad8[5] = r2
            rad8[6] = r3; rad8[7] = r3
            path.addRoundRect(sc.rectF, rad8, Path.Direction.CW)
            return
        }
    }
    if (layer.shapeLabel != BoundedShapeLabel.RECT) {
        val effRadii = ShapeCornerRadiusEngine.resolveEffectiveRadii(layer)
        if (ShapeCornerRadiusEngine.hasAnyRounding(effRadii) &&
            ShapeCornerRadiusEngine.buildRoundedBoundedShapePathInto(
                outPath = path,
                label = layer.shapeLabel,
                w = layer.width,
                h = layer.height,
                radii = effRadii
            )
        ) {
            return
        }
    }
    ShapePathBuilder.buildBoundedShapePathInto(path, layer.shapeLabel, layer.width, layer.height, layer.cornerRadius)
}


internal fun ShapeAndVectorRenderer.applyStrokeConfig(
    sp: Paint,
    stroke: StrokeConfig,
    left: Float,
    top: Float,
    width: Float,
    height: Float,
    alphaFactor: Float
) {
    sp.reset()
    sp.flags = Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG
    sp.style = Paint.Style.STROKE
    sp.strokeCap = when (stroke.resolvedCapStyle()) {
        0 -> Paint.Cap.BUTT
        2 -> Paint.Cap.SQUARE
        else -> Paint.Cap.ROUND
    }
    sp.strokeJoin = when (stroke.joinStyle) {
        1 -> Paint.Join.BEVEL
        2 -> Paint.Join.MITER
        else -> Paint.Join.ROUND
    }
    sp.strokeMiter = stroke.miterLimit.coerceIn(1f, 100f)
    sp.strokeWidth = stroke.width
    sp.pathEffect = if (stroke.dashPattern.isNotEmpty()) {
        val raw = stroke.dashPattern.map { it.coerceAtLeast(0.5f) }
        val even = if (raw.size % 2 == 1) raw + raw.first() else raw
        DashPathEffect(even.toFloatArray(), stroke.dashPhase.coerceAtLeast(0f))
    } else null
    if (stroke.fillType == FillType.GRADIENT) {
        sp.shader = ShapePathBuilder.createShader(stroke.gradient, left, top, width, height)
        val strokeAlpha = ((stroke.opacity.coerceIn(0, 100) / 100f) * (255f * alphaFactor)).roundToInt().coerceIn(0, 255)
        sp.alpha = strokeAlpha
    } else {
        sp.shader = null
        sp.color = RenderPools.strokePaintColor(stroke, alphaFactor)
    }
    if (stroke.blurRadius > 0.5f) {
        sp.maskFilter = BlurMaskFilter(stroke.blurRadius.coerceIn(1f, 60f), BlurMaskFilter.Blur.NORMAL)
    } else {
        sp.maskFilter = null
    }
}

