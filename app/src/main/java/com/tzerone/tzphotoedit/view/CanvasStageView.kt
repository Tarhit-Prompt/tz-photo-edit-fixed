package com.tzerone.tzphotoedit.view

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import com.tzerone.tzphotoedit.engine.CropBounds
import com.tzerone.tzphotoedit.engine.CropHandle
import com.tzerone.tzphotoedit.engine.CutoutEngine
import com.tzerone.tzphotoedit.engine.EyedropperStateLogic
import com.tzerone.tzphotoedit.engine.LayerTransformMath
import com.tzerone.tzphotoedit.engine.MultiSelectAndArtboardMath
import com.tzerone.tzphotoedit.engine.RetouchEngine
import com.tzerone.tzphotoedit.engine.ShapeBuilderCutMode
import com.tzerone.tzphotoedit.engine.ShapeBuilderMode
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.engine.WarpEngine
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicInteger
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.model.BezierAnchor
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawPoint
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.DrawingStroke
import com.tzerone.tzphotoedit.model.GradientFill
import com.tzerone.tzphotoedit.model.GridState
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.PixelLoupeDrawer
import com.tzerone.tzphotoedit.view.stage.StageOverlayRenderer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

class CanvasStageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class BrushConfig(
        var color: Int = Color.parseColor("#FF3B30"),
        var width: Float = 30f,
        var blur: Float = 0f,
        var dashed: Boolean = false,
        var neon: Boolean = false,
        var fill: Boolean = false,
        var eraser: Boolean = false,
        var presetId: String = "hard",
        var hardness: Int = 70,
        var opacity: Int = 100,
        var flow: Int = 100
    )

    enum class StageToolMode {
        NORMAL,
        DRAW,
        PERSPECTIVE,
        MASK,
        SHAPE_MASK,
        BEZIER,
        BITMAP_ERASER,
        EYEDROPPER,
        CROP,
        WARP,
        CUTOUT,
        RETOUCH,
        SHADOW_OFFSET,
        SHAPE_BUILDER,
        SHAPER,
        MIRROR,
        VECTOR_PAINT,
        VECTOR_ERASER,
        SELECT_ARTBOARD,
        GRAD_CROP,
        REALISTIC_SHADOW,
        RELIGHT
    }

    enum class ShadowDragTarget {
        NONE,
        DROP_SHADOW,
        INNER_SHADOW
    }

    data class WarpCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    data class CutoutCommitResult(
        val uriString: String,
        val newX: Float,
        val newY: Float,
        val newW: Float,
        val newH: Float
    )

    enum class CropTarget {
        IMAGE_LAYER,
        CANVAS
    }

    var suppressNextAutoFit: Boolean = false

    var project: ProjectState = ProjectState(id = "init")
        set(value) {
            val projectIdChanged = field.id != value.id
            val countChanged = field.effectiveArtboards().size != value.effectiveArtboards().size
            val activeChanged = field.activeArtboardId != value.activeArtboardId
            val dimsChanged = field.width != value.width || field.height != value.height
            field = value
            if (projectIdChanged || countChanged || dimsChanged) {
                clearDragBoundsCache()
                activeSmartGuides = emptyList()
                activeSmartSpacingGuides = emptyList()
            }
            if (toolMode == StageToolMode.EYEDROPPER) {
                if (projectIdChanged || countChanged || dimsChanged || !eyedropperDragging) {
                    eyedropperBitmapDirty = true
                }
                if (!eyedropperDragging) {
                    prewarmEyedropperBitmapAsync()
                }
            }
            val allowAutoFit = autoFit && !suppressNextAutoFit &&
                activePointers.isEmpty() &&
                dragMode != DragMode.MOVE_ARTBOARD &&
                dragMode != DragMode.RESIZE_ARTBOARD
            suppressNextAutoFit = false
            val shouldFitForChange = projectIdChanged || countChanged || (dimsChanged && !activeChanged && toolMode != StageToolMode.SELECT_ARTBOARD)
            if (shouldFitForChange && allowAutoFit && width > 0 && height > 0) {
                fitToScreen()
            } else {
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var grid: GridState = GridState()
        set(value) {
            field = value
            notifyViewportOrGridChanged()
            invalidate()
        }

    var advancedGridTool: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                if (!value) {
                    onActiveSnapGuidesChanged?.invoke(null, null)
                }
                notifyViewportOrGridChanged()
                invalidate()
            }
        }

    var isDarkTheme: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                workspaceDotsPaintCache = null
                invalidate()
            }
        }

    var gridEditMode: Boolean = false
        set(value) {
            field = value
            if (!value) {
                selectedGuideIndex = -1
            } else if (selectedGuideIndex < 0) {
                if (grid.hGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = true
                    selectedGuideIndex = 0
                } else if (grid.vGuides.isNotEmpty()) {
                    selectedGuideIsHorizontal = false
                    selectedGuideIndex = 0
                }
            }
            invalidate()
        }
    var selectedGuideIsHorizontal: Boolean = true
    var selectedGuideIndex: Int = -1
    internal var guideDragStartNorm: Float = 0.5f
    var onGridChanged: ((GridState) -> Unit)? = null
    var onGuideSelected: ((Boolean, Int, Float) -> Unit)? = null

    var selectedLayerId: String? = null
        set(value) {
            field = value
            invalidate()
        }

    var selectedLayerIds: Set<String> = emptySet()
        set(value) {
            field = value
            invalidate()
        }

    var dragToSelectEnabled: Boolean = true
    var rotationSnapEnabled: Boolean = true
    var lockLayerSelectionOnCanvas: Boolean = false

    internal var lastTouchProjX: Float = 0f
    internal var lastTouchProjY: Float = 0f
    internal var lastTouchViewX: Float = 0f
    internal var lastTouchViewY: Float = 0f
    internal var moveAnchorProjX: Float = 0f
    internal var moveAnchorProjY: Float = 0f
    internal var pendingContextMenuRunnable: Runnable? = null
    internal var doubleTapConsumedGesture: Boolean = false
    internal var pendingMultiTapSingleId: String? = null
    internal var activeArtboardContainedIds: Set<String>? = null

    var activeTextToolEditing: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var zoomModeEnabled: Boolean = false
        set(value) {
            field = value
            notifyZoomChanged()
            invalidate()
        }

    var artboardTransformUnlocked: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var activeEnteredGroupId: String? = null
    var onEnteredGroupChanged: ((String?) -> Unit)? = null
    var onLayerLongPressContextMenu: ((Float, Float) -> Unit)? = null

    var toolMode: StageToolMode = StageToolMode.NORMAL
        set(value) {
            val prev = field
            field = value
            if (prev != value &&
                value != StageToolMode.DRAW &&
                value != StageToolMode.BITMAP_ERASER &&
                value != StageToolMode.WARP &&
                value != StageToolMode.CUTOUT &&
                value != StageToolMode.RETOUCH
            ) {
                brushIndicatorPt = null
                brushPinLabel = null
            }
            if (value != StageToolMode.DRAW) {
                activeDrawPoints.clear()
                drawLastPt = null
            }
            if (value != StageToolMode.BITMAP_ERASER) {
                activeEraserPoints.clear()
                eraserLastLayerPt = null
                eraserStrokeAdded = false
            }
            if (value == StageToolMode.EYEDROPPER && prev != StageToolMode.EYEDROPPER) {
                prewarmEyedropperBitmapAsync()
            } else if (value != StageToolMode.EYEDROPPER) {
                eyedropperSnapshotGen++
                eyedropperX = Float.NaN
                eyedropperY = Float.NaN
                eyedropperDragging = false
                eyedropperBitmapDirty = false
                eyedropperBitmap?.recycle()
                eyedropperBitmap = null
            }
            if (value != StageToolMode.CROP) {
                activeCropHandle = CropHandle.NONE
            }
            if (value != StageToolMode.WARP) {
                warpActiveVertex = -1
                warpLastBmpPt = null
            }
            if (value != StageToolMode.CUTOUT) {
                cutoutPolyPts.clear()
                cutoutDragStartBmp = null
                cutoutDragCurBmp = null
                cutoutLastBrushBmp = null
                colorRangeLoupeActive = false
            }
            if (value != StageToolMode.RETOUCH) {
                retouchLastBmpPt = null
            }
            if (value != StageToolMode.SHADOW_OFFSET) {
                shadowDragging = false
            }
            if (value != StageToolMode.SHAPE_BUILDER) {
                shapeBuilderSession?.highlightedCellIds?.clear()
                shapeBuilderSession?.highlightedStrokeIds?.clear()
                shapeBuilderSession?.dragTrailPoints?.clear()
            }
            if (value != StageToolMode.SHAPER) {
                shaperStrokePoints.clear()
                vectorLivePoints.clear()
                mirrorDraggingAxis = false
            }
            if (value != StageToolMode.SELECT_ARTBOARD) {
                activeArtboardDragId = null
                artboardTransformUnlocked = false
            } else if (prev != value) {
                artboardTransformUnlocked = false
            }
            if (value != StageToolMode.BEZIER) {
                activeVertexIndex = -1
                activeShapeSubpathIdx = 0
                activeBezierPart = 0
            }
            invalidate()
        }

    var bezierActionMode: Int = 0 // 0 = Pen / Add Point, 1 = Direct Select / Drag Point, 2 = Move Shape, 3 = Curvature
    internal val shaperStrokePoints: MutableList<PointF> = ArrayList()
    var shaperActiveFillColor: Int = Color.WHITE
    var shaperActiveFillEnabled: Boolean = true
    var shaperActiveStrokeEnabled: Boolean = true
    var shaperActiveStrokeColor: Int = Color.BLACK
    var shaperActiveStrokeWidth: Float = 1f
    var onShaperStrokeFinished: ((List<PointF>) -> Unit)? = null
    internal val vectorLivePoints: MutableList<PointF> = ArrayList()
    internal var mirrorEnabled: Boolean = false
    internal var mirrorGroupId: String? = null
    internal var mirrorAxisX: Float = 0f
    internal var mirrorAxisInitialized: Boolean = false
    internal var mirrorDraggingAxis: Boolean = false
    internal var mirrorAutoMerge: Boolean = true
    var onMirrorAxisChanged: ((oldAxisX: Float, newAxisX: Float) -> Unit)? = null
    internal val vectorPaintBrushConfig = BrushConfig(
        color = Color.BLACK,
        width = 18f,
        eraser = false,
        presetId = "hard",
        hardness = 100,
        opacity = 100,
        flow = 100
    )
    internal val vectorEraserBrushConfig = BrushConfig(
        color = Color.WHITE,
        width = 28f,
        eraser = true,
        presetId = "hard",
        hardness = 100,
        opacity = 100,
        flow = 100
    )
    internal var vectorPaintColor: Int
        get() = vectorPaintBrushConfig.color
        set(value) { vectorPaintBrushConfig.color = value }
    internal var vectorPaintBrushWidth: Float
        get() = vectorPaintBrushConfig.width
        set(value) { vectorPaintBrushConfig.width = value }
    internal var vectorPaintAutoUnite: Boolean = true
    internal var vectorPaintSmoothing: Int = 75
    internal var vectorPaintKeepSelected: Boolean = true
    internal var vectorEraserWidth: Float
        get() = vectorEraserBrushConfig.width
        set(value) { vectorEraserBrushConfig.width = value }
    internal var vectorEraserSelectedOnly: Boolean = false
    internal var vectorLastLiveEraseIndex: Int = 0
    internal var vectorLastLiveEraseTimeMs: Long = 0L
    internal var vectorEraseStrokeSnapshotPushed: Boolean = false
    internal val vectorUndoStack: ArrayDeque<ProjectState> = ArrayDeque()
    internal val vectorRedoStack: ArrayDeque<ProjectState> = ArrayDeque()
    // Reusable hot-path paints for mirror axis & vector paint live preview (zero per-frame allocations for 120 FPS)
    internal val mirrorAxisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2563EB.toInt()
    }
    internal var mirrorDashEffect: android.graphics.DashPathEffect? = null
    internal var mirrorDashLastScale: Float = -1f
    internal val mirrorHandleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    internal val mirrorHandleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = 0xFF2563EB.toInt()
    }
    internal val vectorPreviewFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    var onMirrorStrokeFinished: ((List<PointF>) -> Unit)? = null
    var onVectorPaintStrokeFinished: ((List<PointF>) -> Unit)? = null
    var onVectorEraseLiveStep: ((List<PointF>) -> Unit)? = null
    var onVectorEraseStrokeFinished: ((List<PointF>) -> Unit)? = null
    var bezierStraightLineMode: Boolean = false
    var bezierSymmetricHandles: Boolean = false
    var onShapeNodeSelectionChanged: ((Int, Int) -> Unit)? = null
    var onShapeMaskChanged: ((com.tzerone.tzphotoedit.model.ShapeMaskConfig) -> Unit)? = null
    internal var shapeMaskDragPart: Int = 0 // 0=none, 1=TL, 2=TR, 3=BR, 4=BL, 5=move
    internal var shapeMaskStartNormX: Float = 0f
    internal var shapeMaskStartNormY: Float = 0f
    internal var shapeMaskOrigCfg: com.tzerone.tzphotoedit.model.ShapeMaskConfig? = null
    internal var shapeMaskSnapshotSent: Boolean = false
    val imageEraserConfig = BrushConfig(
        color = Color.WHITE,
        width = 30f,
        eraser = true,
        presetId = "hard",
        hardness = 70,
        opacity = 100,
        flow = 100
    )
    var bitmapEraserWidth: Float
        get() = imageEraserConfig.width
        set(value) {
            imageEraserConfig.width = value
        }

    var warpMode: WarpEngine.WarpMode = WarpEngine.WarpMode.PUSH
    var warpSize: Float = 160f
    var warpStrength: Int = 50
    var warpCompareOriginal: Boolean = false
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var warpOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var onWarpHistoryChanged: (() -> Unit)? = null
    internal var warpTargetLayerId: String? = null
    internal var warpSession: WarpEngine.WarpSession? = null
    @Volatile
    internal var warpCommitInFlight: Boolean = false
    internal val warpJobGen = AtomicInteger(0)
    internal var warpActiveVertex: Int = -1
    internal var warpLastBmpPt: PointF? = null
    internal var warpHasChanges: Boolean = false
    internal var warpStrokeSnapshotted: Boolean = false

    var cutoutMode: CutoutEngine.CutoutMode = CutoutEngine.CutoutMode.LASSO
    var cutoutOp: CutoutEngine.SelectionOp = CutoutEngine.SelectionOp.NEW
    var cutoutTolerance: Int = 36
    var cutoutBrushRadius: Float = 36f
    var cutoutBrushHardness: Int = 80
    var cutoutLiveBgRemoval: Boolean = false
    @Volatile
    var isAutoBgRunning: Boolean = false
        internal set
    var cutoutFeather: Int = 0
    var cutoutExpand: Int = 0
    var cutoutSmooth: Int = 0
    var cutoutContrast: Int = 0
    var cutoutOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    var onCutoutStateChanged: ((Boolean, Boolean) -> Unit)? = null
    var onCutoutSessionReady: (() -> Unit)? = null
    var onPolygonPointsChanged: ((Int) -> Unit)? = null
    var cutoutHighContrastAnts: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    internal var cutoutTargetLayerId: String? = null
    internal var cutoutSession: CutoutEngine.CutoutSession? = null
    internal val cutoutPolyPts = mutableListOf<PointF>()
    internal var cutoutDragStartBmp: PointF? = null
    internal var cutoutDragCurBmp: PointF? = null
    internal var cutoutLastBrushBmp: PointF? = null
    internal var colorRangeLoupeActive: Boolean = false
    internal var colorRangeTouchViewX: Float = 0f
    internal var colorRangeTouchViewY: Float = 0f
    internal var colorRangeSampleBmpX: Int = 0
    internal var colorRangeSampleBmpY: Int = 0
    internal var colorRangeSampledColor: Int = Color.TRANSPARENT
    internal var lastColorRangeX: Int = -1
    internal var lastColorRangeY: Int = -1
    internal var lastColorRangeOp: CutoutEngine.SelectionOp = CutoutEngine.SelectionOp.NEW
    internal var lastColorRangeBaseMask: ByteArray? = null
    internal var cutoutAntsPhase: Float = 0f
    internal val cutoutJobGen = AtomicInteger(0)
    internal val cutoutUndoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    internal val cutoutRedoStack = ArrayDeque<CutoutEngine.CutoutUndoSnapshot>()
    internal var cutoutAntsRunning = false
    internal val cutoutAntsRunnable = object : Runnable {
        override fun run() {
            if (!isAttachedToWindow ||
                toolMode != StageToolMode.CUTOUT ||
                (cutoutSession?.hasMask != true && cutoutPolyPts.isEmpty() && cutoutDragStartBmp == null)
            ) {
                cutoutAntsRunning = false
                return
            }
            cutoutAntsPhase = (cutoutAntsPhase + 1.25f) % 28f
            invalidate()
            postDelayed(this, 45L)
        }
    }

    var retouchMode: RetouchEngine.RetouchMode = RetouchEngine.RetouchMode.DODGE
    var retouchSize: Float = 60f
    var retouchStrength: Int = 55
    var retouchOpacity: Int = 100
    var retouchOverlayVisible: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }
    internal var retouchTargetLayerId: String? = null
    internal var retouchSession: RetouchEngine.RetouchSession? = null
    internal val retouchJobGen = AtomicInteger(0)
    internal var retouchLastBmpPt: PointF? = null
    internal var retouchDirtyBounds: RectF? = null

    val brushConfig = BrushConfig()
    internal val pendingStrokes = mutableListOf<DrawingStroke>()
    internal val redoPendingStrokes = mutableListOf<DrawingStroke>()
    internal val activeDrawPoints = mutableListOf<DrawPoint>()
    internal val activeEraserPoints = mutableListOf<DrawPoint>()
    internal var liveDrawBitmap: Bitmap? = null
    internal var liveDrawScale: Float = 1f
    internal var liveDrawOriginX: Float = 0f
    internal var liveDrawOriginY: Float = 0f
    internal var liveDrawWorldW: Float = 1280f
    internal var liveDrawWorldH: Float = 1280f
    internal var liveDrawStampCounter: Int = 1
    internal var currentStrokeSeed: Int = 1
    internal var currentEraserSeed: Int = 1
    internal var eraserLastLayerPt: DrawPoint? = null
    internal var drawLastPt: DrawPoint? = null
    internal var brushIndicatorPt: DrawPoint? = null
    internal var brushPinLabel: String? = null

    internal var activeSmartGuides: List<LayerTransformMath.SmartGuideLine> = emptyList()
    internal var activeSmartSpacingGuides: List<LayerTransformMath.SmartSpacingGuide> = emptyList()
    internal var sizeSnapMatchedW: Boolean = false
    internal var sizeSnapMatchedH: Boolean = false
    internal var sizeSnapRefWBounds: LayerTransformMath.LayerBounds? = null
    internal var sizeSnapRefHBounds: LayerTransformMath.LayerBounds? = null

    internal var activePerspectiveIndex = -1
    internal var activeShapeSubpathIdx = 0
    internal var activeVertexIndex = -1
    internal var liveCornerBaseSps: List<com.tzerone.tzphotoedit.engine.VectorPathNodeEditor.EditableSubpath>? = null
    internal var liveCornerSpIdx: Int = -1
    internal var liveCornerNodeIdx: Int = -1
    internal var liveCornerBisectorX: Float = 0f
    internal var liveCornerBisectorY: Float = 0f
    internal var liveCornerAnchorX: Float = 0f
    internal var liveCornerAnchorY: Float = 0f
    internal var liveCornerMaxPull: Float = 1f
    internal var liveCornerDragFraction: Float = 0f
    internal var penDragActive: Boolean = false
    var onLiveCornerRadiusChanged: ((Int) -> Unit)? = null
    internal var liveCornerAllMode: Boolean = true
    internal var liveCornerSelectedIdx: Int = -1
    internal var liveCornerActiveDrag: Boolean = false
    internal var liveCornerDragCornerIdx: Int = -1
    internal var liveCornerDragStartRadii: FloatArray = FloatArray(4)
    internal var liveCornerDragRadiusPx: Float = 0f
    internal var liveCornerDragStartProj: Float = 0f
    internal var liveCornerDragStartRadius: Float = 0f
    internal var liveCornerDragMaxPx: Float = 1f
    internal var liveCornerDragAtMax: Boolean = false
    internal var liveCornerDragTipX: Float = 0f
    internal var liveCornerDragTipY: Float = 0f
    internal var liveCornerLastTapTimeMs: Long = 0L
    internal var liveCornerLastTapIdx: Int = -1
    internal var liveCornerWidgetMoved: Boolean = false
    var onLiveCornerModeChanged: ((allCorners: Boolean, selectedCornerIdx: Int, radiusPx: Float) -> Unit)? = null
    internal var activeBezierPart = 0 // 0 = anchor, 1 = ctrlIn, 2 = ctrlOut, 3 = moveShape
    internal var bezierMoveStartProjX = 0f
    internal var bezierMoveStartProjY = 0f
    internal var bezierMoveOrigX = 0f
    internal var bezierMoveOrigY = 0f
    internal var bezierSnapshotSent = false
    internal var bezierClosingCandidate = false
    internal var bezierTouchDownViewX = 0f
    internal var bezierTouchDownViewY = 0f
    internal var curvatureLastTapTimeMs: Long = 0L
    internal var curvatureLastTapSubpathIdx: Int = -1
    internal var curvatureLastTapNodeIdx: Int = -1
    internal var curvatureDragMoved: Boolean = false
    internal var eyedropperX = Float.NaN
    internal var eyedropperY = Float.NaN
    internal var eyedropperColor = Color.WHITE
    internal var eyedropperDragging = false
    internal var eyedropperBitmapDirty = false
    internal var eyedropperBitmap: Bitmap? = null
    internal var eyedropperSnapshotGen = 0
    internal var eyedropperWorldX = 0f
    internal var eyedropperWorldY = 0f
    internal var eyedropperWorldW = 1f
    internal var eyedropperWorldH = 1f

    internal var dragBoundsCacheLayerId: String? = null
    internal var dragBoundsCacheArtboardId: String? = null
    internal var dragBoundsCacheSnapLayers = false
    internal var dragBoundsCacheSnapArtboards = false
    internal var dragBoundsCacheExcludeActiveAb = false
    internal var dragBoundsCacheWorld: List<LayerTransformMath.LayerBounds>? = null
    internal var dragBoundsCacheRel: List<LayerTransformMath.LayerBounds>? = null

    internal fun clearDragBoundsCache() {
        dragBoundsCacheLayerId = null
        dragBoundsCacheArtboardId = null
        dragBoundsCacheWorld = null
        dragBoundsCacheRel = null
    }

    internal var cachedCropPreviewProj: ProjectState? = null
    internal var cachedCropPreviewTarget: CropTarget? = null
    internal var cachedCropPreviewSelectedId: String? = null
    internal var cachedCropPreviewAngle: Float = Float.NaN
    internal var cachedCropFullAb: ArtboardState? = null
    internal var cachedCropCanvasMetrics: FloatArray? = null
    internal var cachedCropRenderBase: ProjectState? = null
    internal var cachedCropBgOnlyProj: ProjectState? = null
    internal var cachedCropLayersProj: ProjectState? = null
    internal var cachedCropPrevAngle: Float = 0f

    internal fun clearCropPreviewCache() {
        cachedCropPreviewProj = null
        cachedCropPreviewTarget = null
        cachedCropPreviewSelectedId = null
        cachedCropPreviewAngle = Float.NaN
        cachedCropFullAb = null
        cachedCropCanvasMetrics = null
        cachedCropRenderBase = null
        cachedCropBgOnlyProj = null
        cachedCropLayersProj = null
        cachedCropPrevAngle = 0f
    }

    var shadowDragTarget: ShadowDragTarget = ShadowDragTarget.NONE
    var onShadowOffsetChanged: ((Float, Float) -> Unit)? = null
    internal var shadowDragging = false
    internal var shadowOrigOffsetX = 0f
    internal var shadowOrigOffsetY = 0f

    var onGradCropChanged: ((com.tzerone.tzphotoedit.model.GradientCropConfig) -> Unit)? = null
    internal var gradCropActiveHandle = 0 // 0=none, 1=start, 2=end
    internal var gradCropOrigHandles: com.tzerone.tzphotoedit.engine.GradCropHandles? = null
    internal var gradCropSnapshotSent = false
    internal var gradCropLastSnappedDeg: Float? = null

    var onRealisticShadowLightChanged: ((Int, Int) -> Unit)? = null
    internal var realisticLightDragging = false
    internal var realisticLightSnapshotSent = false

    var onLayerSelected: ((String?) -> Unit)? = null
    var onMultiLayerSelected: ((Set<String>) -> Unit)? = null
    var onMultiLayersMoved: ((Map<String, Pair<Float, Float>>) -> Unit)? = null
    var onMultiLayersTransformed: ((List<CanvasLayer>) -> Unit)? = null
    var onArtboardSelected: ((String) -> Unit)? = null
    var onArtboardMoved: ((String, Float, Float, Set<String>?) -> Unit)? = null
    var onArtboardBoundsChanged: ((String, Float, Float, Int, Int) -> Unit)? = null
    var onShapeBuilderStateChanged: (() -> Unit)? = null
    var onBeforeTransform: (() -> Unit)? = null
    var onLayerTransform: ((CanvasLayer) -> Unit)? = null
    var onTransformEnd: (() -> Unit)? = null
    var onDoubleTapText: ((TextLayer) -> Unit)? = null
    var onDrawStrokeCountChanged: ((Int) -> Unit)? = null
    internal var relightDraggingIndex: Int = -1
    internal var relightSnapshotSent: Boolean = false
    var onRelightChanged: ((com.tzerone.tzphotoedit.model.RelightConfig) -> Unit)? = null
    var onEyedropperColor: ((Int) -> Unit)? = null
    var onEyedropperCommit: ((Int) -> Unit)? = null
    var onEyedropperSampled: ((Float, Float, Int) -> Unit)? = null
    var onEyedropperStyleSampled: ((EyedropperStateLogic.SampledStyle) -> Unit)? = null
    var onEyedropperStyleCommit: ((EyedropperStateLogic.SampledStyle) -> Unit)? = null
    var onZoomChanged: ((Int, Boolean) -> Unit)? = null
    var onViewportOrGridChanged: (() -> Unit)? = null
    var onActiveSnapGuidesChanged: ((Float?, Float?) -> Unit)? = null
    var onDrawingActiveChanged: ((Boolean) -> Unit)? = null

    internal var shapeBuilderSession: VectorBooleanEngine.ShapeBuilderSession? = null
    internal var sbLastProjX: Float = 0f
    internal var sbLastProjY: Float = 0f
    internal var marqueeRect: RectF? = null
    internal var multiMoveOrigins: Map<String, Pair<Float, Float>> = emptyMap()
    internal var multiTransformOrigins: List<MultiSelectAndArtboardMath.LayerOriginSnapshot> = emptyList()
    internal var multiGroupCx: Float = 0f
    internal var multiGroupCy: Float = 0f
    internal var multiGroupOrigCx: Float = 0f
    internal var multiGroupOrigCy: Float = 0f
    internal var multiGroupOrigW: Float = 0f
    internal var multiGroupOrigH: Float = 0f
    internal var multiGroupActiveW: Float = 0f
    internal var multiGroupActiveH: Float = 0f
    internal var multiGroupPreviewRot: Float = 0f
    internal var multiRotateSnappedDeg: Float? = null
    internal var singleRotateSnappedDeg: Float? = null
    internal var lastRotateSnapDeg: Float? = null
    internal var multiOriginRotations: List<Float> = emptyList()
    internal var multiScaleAnchorX: Float = 0f
    internal var multiScaleAnchorY: Float = 0f
    internal var multiScaleEdgeMode: Int = 0 // 0 = uniform corner, 1 = horiz edge, 2 = vert edge
    internal var multiPadOrigins: Map<String, com.tzerone.tzphotoedit.model.LayerPaddingConfig?> = emptyMap()
    internal var multiRadialRadiusOrigins: Map<String, Float> = emptyMap()
    internal var activeArtboardDragId: String? = null
    internal var activeArtboardCorner: MultiSelectAndArtboardMath.ArtboardResizeCorner? = null
    internal var origArtboardX: Float = 0f
    internal var origArtboardY: Float = 0f
    internal var origArtboardW: Int = 0
    internal var origArtboardH: Int = 0
    internal var artboardDragFrozen: Boolean = false
    internal var artboardDragStageLeft: Float = 0f
    internal var artboardDragStageTop: Float = 0f
    internal var artboardDragBaseScale: Float = 1f

    var zoom: Float = 1f
        internal set
    var panX: Float = 0f
        internal set
    var panY: Float = 0f
        internal set
    var autoFit: Boolean = true
        internal set

    var cropTarget: CropTarget = CropTarget.CANVAS
        internal set
    var cropRect: RectF = RectF(0f, 0f, 1280f, 1280f)
        internal set
    var cropAspectRatio: Float? = null
        internal set
    var cropManualMode: Boolean = true
        internal set
    var straightenAngle: Float = 0f
        internal set

    internal var activeCropHandle = CropHandle.NONE
    internal var cropDragStartX = 0f
    internal var cropDragStartY = 0f
    internal var cropRectStart = CropBounds(0f, 0f, 1280f, 1280f)
    internal var hasManualCropSelection = false
    internal var cropDraggingNewRect = false
    internal val artboardTitleHitRects = ArrayList<Pair<String, RectF>>(8)
    internal var pendingTitleArtboardId: String? = null
    internal var pendingTitleDownX = 0f
    internal var pendingTitleDownY = 0f

    internal val activePointers = LinkedHashMap<Int, Pair<Float, Float>>()
    internal var gestureActive = false
    internal var gestureWaitingAllUp = false
    internal var gesturePid0 = -1
    internal var gesturePid1 = -1
    internal var gestureInitialDist = 1f
    internal var gestureInitialZoom = 1f
    internal var gestureInitialPanX = 0f
    internal var gestureInitialPanY = 0f
    internal var gestureStartMidX = 0f
    internal var gestureStartMidY = 0f
    internal var gestureAnchorImgX = 0f
    internal var gestureAnchorImgY = 0f
    internal var gesturePrevDist = 1f
    internal var gesturePrevMidX = 0f
    internal var gesturePrevMidY = 0f
    internal var lastNotifiedZoomPct: Int = -1
    internal var lastNotifiedZoomVisible: Boolean? = null

    internal var baseScale = 1f
    internal var stageLeft = 0f
    internal var stageTop = 0f

    internal enum class DragMode {
        NONE, MOVE, RESIZE_CORNER, RESIZE_LEFT, RESIZE_RIGHT, RESIZE_TOP, RESIZE_BOTTOM, ROTATE,
        PAN, MOVE_GUIDE, MARQUEE, MOVE_ARTBOARD, RESIZE_ARTBOARD,
        MULTI_RESIZE_CORNER, MULTI_ROTATE, RADIAL_WIDGET
    }

    internal var dragMode = DragMode.NONE
    internal var activeSelectionHandle = LayerTransformMath.StageHandleHit.NONE
    internal var activeRadialWidget = com.tzerone.tzphotoedit.engine.RadialRepeatMath.RadialWidgetHit.NONE
    internal var radialWidgetStartInstances = 8
    internal var radialWidgetStartRadius = 140f
    internal var radialWidgetStartAngleDeg = -90f
    internal var radialWidgetStartSweepDeg = 360f
    internal var radialWidgetStartEndDeg = 270f
    internal var radialWidgetOrigLayer: com.tzerone.tzphotoedit.model.CanvasLayer? = null
    internal var emptyTapPending = false
    internal var dragSnapshotSent = false
    internal var dragSlopPassed = false
    internal var touchStartViewX = 0f
    internal var touchStartViewY = 0f
    internal var touchStartProjX = 0f
    internal var touchStartProjY = 0f
    internal var lastTouchX = 0f
    internal var lastTouchY = 0f
    internal var cutoutPendingTap = false
    internal var cutoutTapStartViewX = 0f
    internal var cutoutTapStartViewY = 0f
    internal var cutoutBrushMoved = false
    internal var retouchStartViewX = 0f
    internal var retouchStartViewY = 0f
    internal var retouchMoved = false
    internal var origLayerX = 0f
    internal var origLayerY = 0f
    internal var origLayerW = 0f
    internal var origLayerH = 0f
    internal var origRot = 0f
    internal var origFontSize = 0f
    internal var origAspect = 1f
    internal var origLocalX = 1f
    internal var origLocalY = 1f
    internal var origTouchAngleDeg = 0f
    internal var origHandleEdgeOffsetX = 0f
    internal var origHandleEdgeOffsetY = 0f
    internal var origPadConfig: com.tzerone.tzphotoedit.model.LayerPaddingConfig? = null
    internal var origBoxL = 0f
    internal var origBoxT = 0f
    internal var origBoxR = 0f
    internal var origBoxB = 0f
    internal var origTextPadL = 12f
    internal var origTextPadR = 12f
    internal val tempPath = Path()
    internal val tempStageRect = RectF()
    internal val tempStageRadii8 = FloatArray(8)
    internal val tempOverrideBitmaps = HashMap<String, Bitmap>(2)
    internal val tempOverrideSizes = HashMap<String, Pair<Float, Float>>(2)
    internal val tempOverrideRotations = HashMap<String, Float>(2)
    internal val tempEffHiddenIds = HashSet<String>(16)
    internal val tempHitQuadXY = FloatArray(8)
    internal val tempSelectableLayers = ArrayList<CanvasLayer>(32)
    internal val tempTitleHitRectsForMath = ArrayList<Pair<String, MultiSelectAndArtboardMath.BoundsRect>>(8)
    internal var lastEraserUpdateMs: Long = 0L
    internal var eraserStrokeAdded = false
    internal val overlayRenderer = StageOverlayRenderer()
    internal val asyncFrameListener: () -> Unit = { postInvalidateOnAnimation() }

    internal val checkerPaint: Paint by lazy {
        val tile = 32
        val half = tile / 2
        val bmp = Bitmap.createBitmap(tile, tile, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val light = Paint().apply { color = Color.parseColor("#FFFFFF") }
        val dark = Paint().apply { color = Color.parseColor("#D9D9D9") }
        c.drawRect(0f, 0f, half.toFloat(), half.toFloat(), light)
        c.drawRect(half.toFloat(), 0f, tile.toFloat(), half.toFloat(), dark)
        c.drawRect(0f, half.toFloat(), half.toFloat(), tile.toFloat(), dark)
        c.drawRect(half.toFloat(), half.toFloat(), tile.toFloat(), tile.toFloat(), light)
        Paint().apply {
            shader = BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
    internal var workspaceDotsPaintCache: Paint? = null
    internal fun getWorkspaceDotsPaint(): Paint = getWorkspaceDotsPaintImpl()
    internal val loupeDrawer: PixelLoupeDrawer by lazy {
        PixelLoupeDrawer(resources.displayMetrics.density)
    }
    internal val stageBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.parseColor("#B4B4B4")
    }

    internal val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDoubleTap(e: MotionEvent): Boolean {
            cancelPendingContextMenu()
            if (gestureActive || gestureWaitingAllUp || activePointers.size > 1) return false
            if (zoomModeEnabled) {
                doubleTapConsumedGesture = true
                cancelSingleFingerInteractions()
                resetZoomToFit()
                return true
            }
            if (toolMode != StageToolMode.NORMAL || lockLayerSelectionOnCanvas) return false
            val (px, py) = viewToProject(e.x, e.y)
            val hit = hitTestLayer(px, py) ?: return false
            doubleTapConsumedGesture = true
            cancelSingleFingerInteractions()
            val gMap = project.groupMap()
            if (hit.groupId != null && hit.groupId in gMap) {
                val targetGroupId = hit.groupId
                if (activeEnteredGroupId != targetGroupId) {
                    activeEnteredGroupId = targetGroupId
                    selectedLayerIds = emptySet()
                    onEnteredGroupChanged?.invoke(targetGroupId)
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                    return true
                }
            }
            if (hit is TextLayer && !project.isLayerEffectivelyLocked(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                }
                onDoubleTapText?.invoke(hit)
                return true
            }
            if (!project.isLayerEffectivelyHidden(hit, gMap)) {
                if (!(selectedLayerId == hit.id && selectedLayerIds.isEmpty())) {
                    selectedLayerIds = emptySet()
                    onLayerSelected?.invoke(hit.id)
                    invalidate()
                }
            }
            return true
        }
    })

    init {
        gestureDetector.setIsLongpressEnabled(false)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); onAttachedToWindowImpl() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); onDetachedFromWindowImpl() }
    override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); onWindowVisibilityChangedImpl(visibility) }
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus && (dragMode == DragMode.MARQUEE || marqueeRect != null)) {
            cancelSingleFingerInteractions()
        }
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { super.onSizeChanged(w, h, oldw, oldh); onSizeChangedImpl(w, h, oldw, oldh) }
    override fun onDraw(canvas: Canvas) { super.onDraw(canvas); onDrawImpl(canvas) }
    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean = onTouchEventImpl(event)

    companion object {
        fun recomputeBezierBounds(layer: BezierLayer): BezierLayer = canvasStageRecomputeBezierBoundsImpl(layer)
    }
}
