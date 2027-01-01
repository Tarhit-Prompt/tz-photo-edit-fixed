package com.tzerone.tzphotoedit

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.tzerone.tzphotoedit.engine.TzPhotoEditRenderer
import com.tzerone.tzphotoedit.model.AppSettingsStore
import com.tzerone.tzphotoedit.model.AppStorageManager
import com.tzerone.tzphotoedit.model.JsonPresetCodec
import com.tzerone.tzphotoedit.model.LayerGroup
import com.tzerone.tzphotoedit.model.MediaImportHelper
import com.tzerone.tzphotoedit.model.ProjectState
import com.tzerone.tzphotoedit.model.SavedShapeTemplate
import com.tzerone.tzphotoedit.model.ShapeTemplateCodec
import com.tzerone.tzphotoedit.model.SavedTextStyle
import com.tzerone.tzphotoedit.model.ShapeLayer
import com.tzerone.tzphotoedit.model.StudioTab
import com.tzerone.tzphotoedit.model.TextLayer
import com.tzerone.tzphotoedit.ui.CompactDropdown
import com.tzerone.tzphotoedit.ui.Dialogs
import com.tzerone.tzphotoedit.ui.ThemeManager
import com.tzerone.tzphotoedit.undo.HistoryManager
import com.tzerone.tzphotoedit.view.CanvasStageView
import java.io.File
import android.text.TextUtils
import com.tzerone.tzphotoedit.MainActivity
import com.tzerone.tzphotoedit.R
import com.tzerone.tzphotoedit.model.ArtboardState
import com.tzerone.tzphotoedit.ui.dialogs.ArtboardDialogs

internal fun MainActivity.setupStylesPopupImpl() {
    binding.btnPopupBrowse.setOnClickListener {
        hideStylesPopup()
        if (activeTab == StudioTab.SHAPES) {
            Dialogs.showShapeTemplatesDialog(
                context = this,
                project = project,
                onApplyTemplate = { tpl ->
                    applySavedShapeTemplate(tpl)
                },
                onRequestImportTemplates = { fixedDialogHeight, onImported ->
                    Dialogs.showImportJsonSourceDialog(
                        context = this,
                        title = "Import Shape Templates JSON",
                        folderType = AppStorageManager.JsonFolderType.SHAPE_TEMPLATES,
                        isNested = true,
                        fixedHeight = fixedDialogHeight
                    ) { raw ->
                        runCatching {
                            val imported = ShapeTemplateCodec.importTemplatesJson(raw)
                            if (imported.isEmpty()) {
                                Toast.makeText(this, "No valid shape templates found in JSON", Toast.LENGTH_SHORT).show()
                            } else {
                                onImported(imported)
                            }
                        }.onFailure {
                            Toast.makeText(this, "Invalid shape templates JSON file", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                onRequestExportTemplates = { allMyTemplates, preselectedIds, fixedDialogHeight ->
                    Dialogs.showExportShapeTemplatesSelectionDialog(
                        context = this,
                        templates = allMyTemplates,
                        preselectedIds = preselectedIds,
                        isNested = true,
                        fixedHeight = fixedDialogHeight
                    )
                }
            )
            return@setOnClickListener
        }
        Dialogs.showStylesDialog(
            context = this,
            project = project,
            onApplySavedStyle = { savedStyle ->
                applySavedTextStyle(savedStyle)
            },
            onApplyAssetStyle = { assetStyle ->
                applyTemplateTextLayer(assetStyle.template)
            },
            onRequestImportStyles = { fixedDialogHeight, onImported ->
                Dialogs.showImportJsonSourceDialog(
                    context = this,
                    title = "Import Text Styles JSON",
                    folderType = AppStorageManager.JsonFolderType.TEXT_STYLES,
                    isNested = true,
                    fixedHeight = fixedDialogHeight
                ) { raw ->
                    runCatching {
                        val imported = JsonPresetCodec.importStylesJson(raw)
                        if (imported.isEmpty()) {
                            Toast.makeText(this, "No valid styles found in JSON", Toast.LENGTH_SHORT).show()
                        } else {
                            onImported(imported)
                        }
                    }.onFailure {
                        Toast.makeText(this, "Invalid styles JSON file", Toast.LENGTH_SHORT).show()
                    }
                }
            },
            onRequestExportStyles = { allMyStyles, preselectedIds, fixedDialogHeight ->
                Dialogs.showExportTextStylesSelectionDialog(
                    context = this,
                    styles = allMyStyles,
                    preselectedIds = preselectedIds,
                    isNested = true,
                    fixedHeight = fixedDialogHeight
                )
            }
        )
    }

    binding.btnPopupSave.setOnClickListener {
        hideStylesPopup()
        if (activeTab == StudioTab.SHAPES) {
            val gMap = project.groupMap()
            val multiShapes = if (selectedLayerIds.size >= 2) {
                project.layers.filterIsInstance<ShapeLayer>().filter { it.id in selectedLayerIds }
            } else emptyList()

            val shapesToSave: List<ShapeLayer>
            val groupTitle: String
            if (multiShapes.size >= 2) {
                shapesToSave = multiShapes
                val commonGid = multiShapes.firstOrNull()?.groupId?.takeIf { gid ->
                    multiShapes.all { it.groupId == gid } && gMap[gid]?.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP
                }
                groupTitle = commonGid?.let { gMap[it]?.name } ?: "Grouped Shapes (${multiShapes.size})"
            } else {
                val sel = getSelectedLayer() as? ShapeLayer
                if (sel == null) {
                    Toast.makeText(this, "Select a shape or grouped shapes first", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                var topGroup: com.tzerone.tzphotoedit.model.LayerGroup? = null
                var curGid = sel.groupId
                val seenG = HashSet<String>()
                while (curGid != null && seenG.add(curGid)) {
                    val g = gMap[curGid] ?: break
                    if (g.kind == com.tzerone.tzphotoedit.model.LayerContainerKind.GROUP) {
                        topGroup = g
                        curGid = g.parentGroupId
                    } else {
                        break
                    }
                }
                val grpMemberIds = topGroup?.let { project.collectLayerIdsInGroup(it.id) }.orEmpty()
                val grpShapes = if (grpMemberIds.size >= 2) {
                    project.layers.filterIsInstance<ShapeLayer>().filter { it.id in grpMemberIds }
                } else emptyList()
                if (grpShapes.size >= 2) {
                    shapesToSave = grpShapes
                    groupTitle = topGroup?.name?.ifBlank { "Grouped Shapes (${grpShapes.size})" }
                        ?: "Grouped Shapes (${grpShapes.size})"
                } else {
                    shapesToSave = listOf(sel)
                    groupTitle = sel.name
                }
            }

            val confirmMsg = if (shapesToSave.size >= 2) {
                "Save the grouped shapes (${shapesToSave.size} shapes) as a new template ?"
            } else {
                "Save the current shape as a new template ?"
            }
            Dialogs.showConfirmDialog(
                context = this,
                title = "Confirmation :",
                message = confirmMsg
            ) {
                val tpl = if (shapesToSave.size >= 2) {
                    SavedShapeTemplate.fromGroupedShapes(shapesToSave, groupName = groupTitle)
                } else {
                    SavedShapeTemplate.fromShapeLayer(shapesToSave.first())
                }
                ShapeTemplateCodec.appendMyTemplate(this, tpl)
                com.tzerone.tzphotoedit.ui.dialogs.ShapeTemplateBrowserDialog.invalidateCache()
                Toast.makeText(this, "Saved to My Shape Templates!", Toast.LENGTH_SHORT).show()
            }
            return@setOnClickListener
        }
        val sel = getSelectedLayer() as? TextLayer ?: return@setOnClickListener
        Dialogs.showConfirmDialog(
            context = this,
            title = "Confirmation :",
            message = "Save the current text as a new style ?"
        ) {
            val style = SavedTextStyle.fromTextLayer(sel)
            JsonPresetCodec.appendMyStyle(this, style)
            Toast.makeText(this, "Saved to My Styles!", Toast.LENGTH_SHORT).show()
        }
    }
}

internal fun MainActivity.toggleStylesPopupImpl() {
    if (binding.stylesPopup.visibility == View.VISIBLE) {
        hideStylesPopup()
    } else {
        binding.stylesPopup.animate().cancel()
        binding.stylesPopup.clearAnimation()
        binding.stylesPopup.visibility = View.VISIBLE
        binding.stylesPopup.alpha = 0f
        binding.stylesPopup.translationY = dp(8).toFloat()
        binding.stylesPopup.scaleX = 0.94f
        binding.stylesPopup.scaleY = 0.94f
        binding.stylesPopup.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setDuration(170L)
            .setInterpolator(android.view.animation.DecelerateInterpolator(1.6f))
            .withLayer()
            .start()
    }
}

internal fun MainActivity.hideStylesPopupImpl() {
    activeLayerQuickPopup?.dismiss()
    activeLayerQuickPopup = null
    if (binding.stylesPopup.visibility == View.VISIBLE) {
        binding.stylesPopup.animate().cancel()
        binding.stylesPopup.clearAnimation()
        binding.stylesPopup.animate()
            .alpha(0f)
            .translationY(dp(6).toFloat())
            .scaleX(0.95f)
            .scaleY(0.95f)
            .setDuration(115L)
            .withLayer()
            .withEndAction {
                if (isDestroyed || isFinishing) return@withEndAction
                binding.stylesPopup.visibility = View.GONE
                binding.stylesPopup.alpha = 1f
                binding.stylesPopup.translationY = 0f
                binding.stylesPopup.scaleX = 1f
                binding.stylesPopup.scaleY = 1f
            }
            .start()
    }
}

internal fun MainActivity.applySavedTextStyleImpl(s: SavedTextStyle) {
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? TextLayer)?.id)
    }
    if (targetIds.isEmpty()) return
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is TextLayer && l.id in targetIds) {
                val applied = s.applyTo(l)
                TzPhotoEditRenderer.remeasureTextLayer(applied, l, this)
            } else l
        })
    }
}

internal fun MainActivity.applySavedShapeTemplateImpl(t: SavedShapeTemplate) {
    if (t.isGroupedTemplate) {
        val ab = project.activeArtboard()
        val cx = ab.x + ab.width / 2f
        val cy = ab.y + ab.height / 2f
        val (newGroup, createdLayers) = t.toNewGroupedLayers(cx, cy)
        val createdIds = createdLayers.mapTo(LinkedHashSet()) { it.id }
        mutateProject(pushToHistory = true) { p ->
            p.copy(
                layerGroups = p.layerGroups + newGroup,
                layers = p.layers + createdLayers
            )
        }
        selectedLayerIds = createdIds
        selectedLayerId = createdLayers.firstOrNull()?.id
        syncUi()
        return
    }
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? ShapeLayer)?.id)
    }
    if (targetIds.isEmpty()) {
        val ab = project.activeArtboard()
        val newLayer = t.toNewShapeLayer(ab.x + ab.width / 2f, ab.y + ab.height / 2f)
        addLayer(newLayer)
        return
    }
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is ShapeLayer && l.id in targetIds) {
                t.applyTo(l)
            } else l
        })
    }
}

internal fun MainActivity.applyTemplateTextLayerImpl(template: TextLayer) {
    val targetIds = if (selectedLayerIds.size >= 2) {
        selectedLayerIds
    } else {
        setOfNotNull((getSelectedLayer() as? TextLayer)?.id)
    }
    if (targetIds.isEmpty()) return
    mutateProject(pushToHistory = true) { p ->
        p.copy(layers = p.layers.map { l ->
            if (l is TextLayer && l.id in targetIds) {
                val applied = l.copy(
                    fontName = template.fontName,
                    bold = template.bold,
                    italic = template.italic,
                    underline = template.underline,
                    strikethrough = template.strikethrough,
                    letterSpacing = template.letterSpacing,
                    fillType = template.fillType,
                    colorEnabled = template.colorEnabled,
                    color = template.color,
                    gradient = template.gradient,
                    textureUri = template.textureUri,
                    stroke = template.stroke,
                    shadow = template.shadow,
                    innerShadow = template.innerShadow,
                    emboss = template.emboss,
                    background = template.background,
                    threeD = template.threeD,
                    threeDShadow = template.threeDShadow,
                    reflection = template.reflection,
                    blendMode = template.blendMode,
                    shining = template.shining,
                    glow = template.glow,
                    relight = template.relight,
                    rimLight = template.rimLight,
                    colorGrading = template.colorGrading
                )
                TzPhotoEditRenderer.remeasureTextLayer(applied, l, this)
            } else l
        })
    }
}


internal data class DocumentTabSession(
    val tabId: String,
    var project: ProjectState,
    var selectedLayerId: String?,
    var selectedLayerIds: Set<String>,
    var history: HistoryManager,
    var zoom: Float? = null,
    var panX: Float? = null,
    var panY: Float? = null
)

internal fun MainActivity.ensureInitialDocumentTab() {
    if (documentTabs.isEmpty()) {
        val tabId = "tab_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        documentTabs.add(
            DocumentTabSession(
                tabId = tabId,
                project = project,
                selectedLayerId = selectedLayerId,
                selectedLayerIds = selectedLayerIds,
                history = history
            )
        )
        activeDocumentTabId = tabId
    }
    renderDocumentTabsBar()
}

internal fun MainActivity.syncActiveTabState() {
    val activeId = activeDocumentTabId ?: return
    val idx = documentTabs.indexOfFirst { it.tabId == activeId }
    if (idx < 0) return
    val tab = documentTabs[idx]
    tab.project = project
    tab.selectedLayerId = selectedLayerId
    tab.selectedLayerIds = selectedLayerIds
    tab.history = history
    if (isBindingInitialized) {
        tab.zoom = binding.canvasStage.zoom
        tab.panX = binding.canvasStage.panX
        tab.panY = binding.canvasStage.panY
    }
}

internal fun MainActivity.openProjectInNewTab(
    nextProject: ProjectState,
    selectedId: String? = nextProject.layers.lastOrNull()?.id,
    replaceIfBlankInitial: Boolean = false
) {
    ensureInitialDocumentTab()
    syncActiveTabState()

    val canReplaceBlank = replaceIfBlankInitial &&
        documentTabs.size == 1 &&
        project.id == "proj_default" &&
        !history.canUndo() &&
        project.layers.size <= 1 &&
        (project.layers.isEmpty() || project.layers.first().name == "New Text" || project.layers.first().id == "txt_default")

    if (canReplaceBlank) {
        val cur = documentTabs[0]
        cur.project = nextProject
        cur.selectedLayerId = selectedId
        cur.selectedLayerIds = emptySet()
        cur.history = HistoryManager()
        cur.zoom = null
        cur.panX = null
        cur.panY = null
        history = cur.history
    } else {
        val newTabId = "tab_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
        val newHistory = HistoryManager()
        documentTabs.add(
            DocumentTabSession(
                tabId = newTabId,
                project = nextProject,
                selectedLayerId = selectedId,
                selectedLayerIds = emptySet(),
                history = newHistory
            )
        )
        activeDocumentTabId = newTabId
        history = newHistory
    }

    if (isOptionExpandInitialized) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
    }
    applyLoadedProject(
        nextProject = nextProject,
        selectedId = selectedId,
        pushHistory = false
    )
    renderDocumentTabsBar()
}

internal fun MainActivity.switchToDocumentTab(tabId: String) {
    if (tabId == activeDocumentTabId) return
    val target = documentTabs.firstOrNull { it.tabId == tabId } ?: return

    if (isOptionExpandInitialized) {
        optionExpandController.discardOrFinishForExternalAction(commitLiveEdits = false)
    }
    syncActiveTabState()

    activeDocumentTabId = target.tabId
    history = target.history
    applyLoadedProject(
        nextProject = target.project,
        selectedId = target.selectedLayerId,
        pushHistory = false
    )
    if (target.selectedLayerIds.isNotEmpty()) {
        setMultiSelection(target.selectedLayerIds, updateDrawer = true)
    }
    val tz = target.zoom
    val tpx = target.panX
    val tpy = target.panY
    if (tz != null && tpx != null && tpy != null) {
        binding.canvasStage.zoom = tz
        binding.canvasStage.panX = tpx
        binding.canvasStage.panY = tpy
        binding.canvasStage.invalidate()
        binding.zoomIndicatorPill.text = "${kotlin.math.round(tz * 100f).toInt()}%"
    }
    renderDocumentTabsBar()
}

internal fun MainActivity.confirmAndCloseDocumentTab(tabId: String) {
    if (documentTabs.size <= 1) {
        Toast.makeText(this, "At least one tab must remain open", Toast.LENGTH_SHORT).show()
        return
    }
    val idx = documentTabs.indexOfFirst { it.tabId == tabId }
    if (idx < 0) return
    val tab = documentTabs[idx]
    val tabTitle = tab.project.name.ifBlank { "Untitled Design" }
    val dark = ThemeManager.isDark(this)

    val msgView = TextView(this).apply {
        text = "Close \"$tabTitle\"? Any unsaved changes in this tab will be lost."
        textSize = 14f
        setTextColor(ThemeManager.textSecondary(dark))
        setPadding(dp(4), dp(4), dp(4), dp(8))
    }

    val scaffold = ThemeManager.buildUnifiedPopupScaffold(
        context = this,
        title = "Close Tab",
        scrollableBody = false,
        footerActions = listOf(
            ThemeManager.PopupFooterAction("Cancel", ThemeManager.textSecondary(dark)) { d ->
                d.dismiss()
            },
            ThemeManager.PopupFooterAction("Close", Color.parseColor("#EF4444")) { d ->
                d.dismiss()
                performCloseDocumentTab(tabId)
            }
        )
    ) { body, _ ->
        body.addView(msgView)
    }
    scaffold.dialog.show()
}

internal fun MainActivity.performCloseDocumentTab(tabId: String) {
    if (documentTabs.size <= 1) return
    val idx = documentTabs.indexOfFirst { it.tabId == tabId }
    if (idx < 0) return
    val wasActive = (tabId == activeDocumentTabId)
    documentTabs.removeAt(idx)
    if (wasActive) {
        val nextIdx = idx.coerceAtMost(documentTabs.lastIndex).coerceAtLeast(0)
        val nextTab = documentTabs[nextIdx]
        activeDocumentTabId = null
        switchToDocumentTab(nextTab.tabId)
    } else {
        renderDocumentTabsBar()
        renderBottomOptionsStrip()
    }
}

internal fun MainActivity.showNewTabDialog() {
    ensureInitialDocumentTab()
    val ab = project.activeArtboard()
    val nextNum = documentTabs.size + 1
    ArtboardDialogs.showNewTabDialog(
        context = this,
        defaultName = "Untitled $nextNum",
        fitWidth = ab.width,
        fitHeight = ab.height
    ) { name, w, h ->
        val stamp = System.currentTimeMillis()
        val defaultProj = createDefaultPresetProject()
        val defaultBg = defaultProj.activeArtboard().background
        val newAb = ArtboardState(
            id = "ab_main",
            name = name,
            x = 0f,
            y = 0f,
            width = w,
            height = h,
            background = defaultBg
        )
        val newProj = ProjectState(
            id = "proj_tab_${stamp}_${MediaImportHelper.nextSequenceId()}",
            name = name,
            width = w,
            height = h,
            background = defaultBg,
            effects = defaultProj.effects,
            layers = emptyList(),
            artboards = listOf(newAb),
            activeArtboardId = newAb.id
        )
        openProjectInNewTab(newProj, selectedId = null, replaceIfBlankInitial = false)
    }
}

