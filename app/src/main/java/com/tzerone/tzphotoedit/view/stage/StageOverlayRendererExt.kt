package com.tzerone.tzphotoedit.view.stage

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.GradientCropMath
import com.tzerone.tzphotoedit.engine.LayerTransformMath.SmartGuideLine
import com.tzerone.tzphotoedit.engine.LayerTransformMath.StageHandleHit
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.GradientCropConfig
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.RealisticShadowConfig
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.view.CanvasStageView
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin


internal fun StageOverlayRenderer.getShapeBuilderMeshPaint(dotColor: Int): Paint {
    if (sbMeshColorCached != dotColor || sbMeshPaint.shader == null) {
        sbMeshColorCached = dotColor
        val tile = 10
        val bmp = android.graphics.Bitmap.createBitmap(tile, tile, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = dotColor
        }
        c.drawCircle(2.5f, 2.5f, 1.45f, p)
        c.drawCircle(7.5f, 7.5f, 1.45f, p)
        sbMeshPaint.shader = android.graphics.BitmapShader(
            bmp,
            android.graphics.Shader.TileMode.REPEAT,
            android.graphics.Shader.TileMode.REPEAT
        )
    }
    return sbMeshPaint
}

internal fun StageOverlayRenderer.getCachedBrushHardnessDash(invScale: Float): DashPathEffect {
    val existing = cachedBrushHardnessEffect
    if (existing != null && kotlin.math.abs(invScale - cachedBrushHardnessInvScale) <= 0.002f) {
        return existing
    }
    cachedBrushHardnessInvScale = invScale
    tempDash2[0] = 4f * invScale
    tempDash2[1] = 3f * invScale
    return DashPathEffect(tempDash2, 0f).also { cachedBrushHardnessEffect = it }
}


internal fun StageOverlayRenderer.getCachedCutoutDash(invScale: Float, phasePx: Float = 0f): DashPathEffect {
    val phase = phasePx * invScale
    val existing = cachedCutoutEffect
    if (existing != null && kotlin.math.abs(invScale - cachedCutoutInvScale) <= 0.002f && kotlin.math.abs(phase - cachedCutoutPhase) <= 0.25f) {
        return existing
    }
    cachedCutoutInvScale = invScale
    cachedCutoutPhase = phase
    tempCutoutDash2[0] = 8f * invScale
    tempCutoutDash2[1] = 6f * invScale
    return DashPathEffect(tempCutoutDash2, phase).also { cachedCutoutEffect = it }
}


internal fun StageOverlayRenderer.drawCropHandleCircle(canvas: Canvas, hx: Float, hy: Float, hr: Float) = drawCropHandleCircleImpl(canvas, hx, hy, hr)

internal fun StageOverlayRenderer.drawSnappedAnglePill(
    canvas: Canvas,
    cx: Float,
    py: Float,
    invScale: Float,
    snappedAngleDeg: Float
) = drawSnappedAnglePillImpl(canvas, cx, py, invScale, snappedAngleDeg)

internal fun StageOverlayRenderer.getOrBuildParamRadialShader(key: String, innerCol: Int, midCol: Int, outerCol: Int, midStop: Float): RadialGradient = getOrBuildParamRadialShaderImpl(key, innerCol, midCol, outerCol, midStop)

internal fun StageOverlayRenderer.expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, bx: Float, by: Float): Pair<Float, Float> = expandedWarpBmpToCanvasImpl(layer, session, bx, by)

internal fun StageOverlayRenderer.expandedWarpBmpToCanvas(layer: ImageLayer, session: WarpEngine.WarpSession, p: PointF): Pair<Float, Float> = expandedWarpBmpToCanvasImpl(layer, session, p)

internal fun StageOverlayRenderer.drawLayerSelectionOutline(canvas: Canvas, layer: ImageLayer, invScale: Float) = drawLayerSelectionOutlineImpl(canvas, layer, invScale)

internal fun StageOverlayRenderer.layerBmpToCanvas(layer: ImageLayer, bw: Float, bh: Float, bx: Float, by: Float): Pair<Float, Float> = layerBmpToCanvasImpl(layer, bw, bh, bx, by)

internal fun StageOverlayRenderer.drawShaperStrokeOverlay(canvas: Canvas, points: List<PointF>, invScale: Float) {
    if (points.size < 2) return
    tempPath.reset()
    tempPath.moveTo(points[0].x, points[0].y)
    for (i in 1 until points.size) {
        tempPath.lineTo(points[i].x, points[i].y)
    }
    shapeMaskGuidePaint.color = Color.argb(95, 56, 189, 248)
    shapeMaskGuidePaint.strokeWidth = 10f * invScale
    shapeMaskGuidePaint.strokeCap = Paint.Cap.ROUND
    shapeMaskGuidePaint.strokeJoin = Paint.Join.ROUND
    canvas.drawPath(tempPath, shapeMaskGuidePaint)

    shapeMaskBorderPaint.color = Color.parseColor("#38BDF8")
    shapeMaskBorderPaint.strokeWidth = 3.2f * invScale
    shapeMaskBorderPaint.strokeCap = Paint.Cap.ROUND
    shapeMaskBorderPaint.strokeJoin = Paint.Join.ROUND
    canvas.drawPath(tempPath, shapeMaskBorderPaint)
}
