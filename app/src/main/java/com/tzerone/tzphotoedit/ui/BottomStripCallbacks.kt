package com.tzerone.tzphotoedit.ui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewTreeObserver
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.databinding.ActivityMainBinding
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.engine.RenderCacheManager
import com.tzerone.tzphotoedit.engine.TextCaseFormatter
import com.tzerone.tzphotoedit.engine.TextCaseMode
import com.tzerone.tzphotoedit.engine.VectorBooleanEngine
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.ArrowLayer
import com.tzerone.tzphotoedit.model.AssetPreset
import com.tzerone.tzphotoedit.model.AssetRepository
import com.tzerone.tzphotoedit.model.BackgroundType
import com.tzerone.tzphotoedit.model.BezierLayer
import com.tzerone.tzphotoedit.model.BoundedShapeLabel
import com.tzerone.tzphotoedit.model.CanvasLayer
import com.tzerone.tzphotoedit.model.DrawingLayer
import com.tzerone.tzphotoedit.model.ImageLayer
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.model.ToolArea
import com.tzerone.tzphotoedit.model.ToolsModifierStore
import java.io.File
import kotlin.math.roundToInt


interface BottomStripCallbacks {
    fun isUiAlive(): Boolean
    fun getActiveTab(): StudioTab
    fun getProject(): ProjectState
    fun getSelectedLayer(): CanvasLayer?
    fun selectLayer(id: String?)
    fun setActiveTab(tab: StudioTab)
    fun pushHistory(snapshot: ProjectState)
    fun setProjectAndSync(project: ProjectState, selectedId: String?)
    fun mutateProject(pushToHistory: Boolean, transform: (ProjectState) -> ProjectState)
    fun addLayer(layer: CanvasLayer)
    fun duplicateSelectedLayer()
    fun bringSelectedToFront()
    fun sendSelectedToBack()
    fun moveSelectedLayerUp() {}
    fun moveSelectedLayerDown() {}
    fun deleteSelectedLayer()
    fun rasterizeSelectedLayer()
    fun openTextEditorFor(layer: TextLayer)
    fun addNewText(initial: String)
    fun openQuotesActivity()
    fun openStickersDialog()
    fun openShapeCreator()
    fun startNewBezier()
    fun openAdvanceImageSize()
    fun openImportProjectPicker(onImported: (ProjectState) -> Unit)
    fun launchReselectImage(layerId: String)
    fun launchPickMultipleImages()
    fun launchPickBgImage()
    fun fitSelectedLayerToArtboard() {}
    fun toggleStylesPopup()
    fun hideStylesPopup()
    fun syncUi()
    fun getSelectedLayerIds(): Set<String> = emptySet()
    fun onSelectLayerIds(ids: Set<String>) {}
    fun openAddArtboardDialog() {}
    fun launchImportSvgFromGallery() {}
    fun launchImportSvgFromFiles() {}
    fun openPasteSvgDialog() {}
    fun openLayoutPresetsDialog() {}
    fun cropArtboardToBounds() {}
    fun toggleLockSelectedLayer() {}
    fun toggleHideSelectedLayer() {}
    fun deleteSelectedArtboard() {}
    fun mergeMultiSelectedLayers() {}
    fun convertSelectedTextToShapes() {}
    fun hasMultipleTabs(): Boolean = false
    fun hasUniversalClipboard(): Boolean = false
    fun universalCopySelectedLayer() {}
    fun universalPasteLayer() {}
}
