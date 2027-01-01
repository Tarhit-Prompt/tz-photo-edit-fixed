package com.tzerone.tzphotoedit.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.ProjectState

/**
 * Modular Photoshop-style Clipping Mask resolver and renderer.
 *
 * Stacking rule (identical to Adobe Photoshop):
 * - A layer whose ID is in `project.clippedLayerIds` is clipped to the alpha silhouette
 *   of the nearest non-clipped layer directly beneath it in `project.layers`.
 * - Multiple consecutive clipped layers stack on the same base layer.
 * - Base layer renders first, then all its clipped children composite inside a saveLayer
 *   masked via `PorterDuff.Mode.DST_IN` against the base layer alpha.
 * - Zero breaking changes to any `CanvasLayer` subclass.
 */
object ClippingMaskRenderer {

    private val dstInPaint by lazy {
        Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN)
        }
    }

    /** Returns true if a non-clipped base layer exists directly beneath `layerId`. */
    fun canToggleClippingMask(project: ProjectState, layerId: String): Boolean {
        val idx = project.layers.indexOfFirst { it.id == layerId }
        return idx > 0
    }

    /** Finds the base layer that `layerId` is currently clipped to, or null if unclipped/orphaned. */
    fun findClippingBaseLayer(project: ProjectState, layerId: String): CanvasLayer? {
        if (layerId !in project.clippedLayerIds) return null
        val idx = project.layers.indexOfFirst { it.id == layerId }
        if (idx <= 0) return null
        for (i in idx - 1 downTo 0) {
            val cand = project.layers[i]
            if (cand.id !in project.clippedLayerIds) return cand
        }
        return null
    }

    /** Toggles Clipping Mask state for `layerId`, pruning any stale IDs no longer in `layers`. */
    fun toggleClippingMask(project: ProjectState, layerId: String): ProjectState {
        val validIds = project.layers.mapTo(HashSet(project.layers.size)) { it.id }
        val next = project.clippedLayerIds.filterTo(LinkedHashSet()) { it in validIds }
        if (layerId in next) {
            next.remove(layerId)
        } else {
            val idx = project.layers.indexOfFirst { it.id == layerId }
            if (idx > 0) {
                next.add(layerId)
            }
        }
        return project.copy(clippedLayerIds = next)
    }

    /** Cleans up orphaned clipping mask references after layer deletion, merge, or reorder. */
    fun pruneInvalidClippedIds(project: ProjectState): ProjectState {
        if (project.clippedLayerIds.isEmpty()) return project
        val validIds = LinkedHashSet<String>()
        var seenBase = false
        for (layer in project.layers) {
            if (layer.id in project.clippedLayerIds) {
                if (seenBase) validIds.add(layer.id)
            } else {
                seenBase = true
            }
        }
        return if (validIds == project.clippedLayerIds) project else project.copy(clippedLayerIds = validIds)
    }

    /**
     * Renders `project.layers` honoring Clipping Mask stacks without affecting non-clipped projects.
     * Fast-path: when `project.clippedLayerIds.isEmpty()`, delegates straight to `drawSingleLayer`
     * with zero `saveLayer` overhead.
     */
    fun renderProjectLayersWithClipping(
        context: Context,
        canvas: Canvas,
        project: ProjectState,
        gMap: Map<String, LayerGroup>,
        excludedLayerIds: Set<String>,
        overrideImageBitmaps: Map<String, Bitmap>,
        overrideImageSizes: Map<String, Pair<Float, Float>>,
        overrideLayerRotations: Map<String, Float>,
        useLayerCache: Boolean,
        displayZoom: Float
    ) {
        val layers = project.layers
        val clippedSet = project.clippedLayerIds

        if (clippedSet.isEmpty()) {
            for (layer in layers) {
                if (layer.id in excludedLayerIds) continue
                if (!project.isLayerEffectivelyHidden(layer, gMap)) {
                    TzPhotoEditRenderer.renderLayer(
                        context = context,
                        canvas = canvas,
                        layer = layer,
                        overrideImageBitmaps = overrideImageBitmaps,
                        overrideImageSizes = overrideImageSizes,
                        overrideLayerRotations = overrideLayerRotations,
                        useLayerCache = useLayerCache,
                        displayZoom = displayZoom
                    )
                }
            }
            return
        }

        var i = 0
        val n = layers.size
        while (i < n) {
            val base = layers[i]
            if (base.id in clippedSet) {
                // Orphaned clipped layer (no base beneath it): render normally
                if (base.id !in excludedLayerIds && !project.isLayerEffectivelyHidden(base, gMap)) {
                    TzPhotoEditRenderer.renderLayer(
                        context = context,
                        canvas = canvas,
                        layer = base,
                        overrideImageBitmaps = overrideImageBitmaps,
                        overrideImageSizes = overrideImageSizes,
                        overrideLayerRotations = overrideLayerRotations,
                        useLayerCache = useLayerCache,
                        displayZoom = displayZoom
                    )
                }
                i++
                continue
            }

            // Collect consecutive clipped layers stacked directly above `base`
            var j = i + 1
            val clippedChildren = ArrayList<CanvasLayer>()
            while (j < n && layers[j].id in clippedSet) {
                val child = layers[j]
                if (child.id !in excludedLayerIds && !project.isLayerEffectivelyHidden(child, gMap)) {
                    clippedChildren.add(child)
                }
                j++
            }

            val baseVisible = base.id !in excludedLayerIds && !project.isLayerEffectivelyHidden(base, gMap)
            if (clippedChildren.isEmpty()) {
                if (baseVisible) {
                    TzPhotoEditRenderer.renderLayer(
                        context = context,
                        canvas = canvas,
                        layer = base,
                        overrideImageBitmaps = overrideImageBitmaps,
                        overrideImageSizes = overrideImageSizes,
                        overrideLayerRotations = overrideLayerRotations,
                        useLayerCache = useLayerCache,
                        displayZoom = displayZoom
                    )
                }
                i = j
                continue
            }

            // If base layer is hidden in Photoshop, clipped children are also hidden
            if (!baseVisible) {
                i = j
                continue
            }

            // 1. Render base layer normally
            TzPhotoEditRenderer.renderLayer(
                context = context,
                canvas = canvas,
                layer = base,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                overrideLayerRotations = overrideLayerRotations,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom
            )

            // 2. Render clipped children in an offscreen layer masked by the base alpha
            val saveCount = canvas.saveLayer(null, null)
            for (child in clippedChildren) {
                TzPhotoEditRenderer.renderLayer(
                    context = context,
                    canvas = canvas,
                    layer = child,
                    overrideImageBitmaps = overrideImageBitmaps,
                    overrideImageSizes = overrideImageSizes,
                    overrideLayerRotations = overrideLayerRotations,
                    useLayerCache = false,
                    displayZoom = displayZoom
                )
            }
            val maskSave = canvas.saveLayer(null, dstInPaint)
            TzPhotoEditRenderer.renderLayer(
                context = context,
                canvas = canvas,
                layer = base,
                overrideImageBitmaps = overrideImageBitmaps,
                overrideImageSizes = overrideImageSizes,
                overrideLayerRotations = overrideLayerRotations,
                useLayerCache = useLayerCache,
                displayZoom = displayZoom
            )
            canvas.restoreToCount(maskSave)
            canvas.restoreToCount(saveCount)

            i = j
        }
    }
}
