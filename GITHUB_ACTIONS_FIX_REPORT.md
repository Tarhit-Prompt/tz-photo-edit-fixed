# GitHub Actions Build Fix Report — TZ Photo Edit

## Log Summary (`job-logs.txt`)
- **Commit:** `8a234c83820da1a510e4b09e184799c557817567` (`Tarhit-Prompt/tz-photo-edit-fixed`)
- **Environment:** Ubuntu 26.04.1, Temurin JDK 17.0.21+2, Gradle 8.9, AGP 8.7.3, Kotlin 2.0.21, `compileSdk = 35`, `build-tools;35.0.0`
- **Passed stages:** Resource generation/merging, DataBinding/ViewBinding class generation, manifest processing, `processDebugResources`
- **Failed stage:** `:app:compileDebugKotlin` — **719 error lines across 42 Kotlin files** (caused by 11 distinct root causes introduced during earlier file splits)

## Root Causes Fixed

1. **Private cross-file visibility (`ShaperEngineExt.kt`, `BottomStripController.kt`, `StylesBrowserDialog.kt`, `VectorBooleanTools.kt`, `PsdCodec.kt`):**
   - Promoted `estimateCornerRoundness` (`ShaperEngineExt.kt`), `callbacks` and `pendingScrollPreDrawListener` (`BottomStripController.kt`), `cachedDefaultStylesList` / `cachedAssetStylesList` / `cachedMyStylesList` (`StylesBrowserDialog.kt`), `resolveVectorTargets` (`VectorBooleanTools.kt`), and `PsdByteSource` (`PsdCodec.kt`) from `private` to `internal`.
   - Added `import com.tzerone.tzphotoedit.engine.adobe.PsdCodec.PsdByteSource` in `PsdCodecExt.kt`.

2. **Missing `event: MotionEvent` parameter (`StageSelectTouchMove.kt`, `StageRadialWidgetTouchMove.kt`):**
   - Added `event: MotionEvent` parameter and passed it from the caller.

3. **Missing imports & top-level vs. nested references (`StageCanvasDrawPass.kt`, `VectorPathCornerWidgets.kt`, `StageOverlayToolTouchPart3.kt`, `SelectionAndHandleOverlays.kt`):**
   - Added `import com.tzerone.tzphotoedit.view.stage.drawShaperStrokeOverlay` in `StageCanvasDrawPass.kt`.
   - Added `EditableNode` and `EditableSubpath` imports in `VectorPathCornerWidgets.kt`.
   - Updated `VectorPathNodeEditor.LIVE_CORNER_*` / `ParametricCornerWidget` references to top-level `com.tzerone.tzphotoedit.engine.*`.

4. **Missing nested type imports (`CanvasStageViewExt.kt`):**
   - Added imports for `CropTarget`, `WarpCommitResult`, `CutoutCommitResult`, `DragMode`, and `StageToolMode` from `CanvasStageView`.

5. **Missing extension receiver & forwarding methods (`MirrorAndVectorPaintEngineExt.kt`, `MirrorAndVectorPaintEngine.kt`):**
   - Converted 11 split top-level functions (`smoothStrokePoints`, `stabilizeLiveStroke`, `findMirrorPartner`, `syncMirrorTransform`, `syncMirrorAxisChange`, `syncMirrorDelete`, `isMirrorPartnerId`, `expandWithMirrorPartners`, `syncMirrorBatchTransforms`, `paintStrokeToProject`, `eraseShapesWithStroke`) into `internal fun MirrorAndVectorPaintEngine.*Impl(...)` extensions and added matching member forwarding methods inside `object MirrorAndVectorPaintEngine`.

6. **Illegal top-level `companion object` & missing imports (`ShapeBuilderSessionApplyExt.kt`, `VectorBooleanEngine.kt`):**
   - Added 8 missing imports (`ShapeBuilderCell`, `ShapeBuilderSession`, `ShapeBuilderStrokeSegment`, `extractWorldVectorPath`, `flattenPathContours`, `isBooleanSupported`, `isOpenVectorLayer`, `serializeWorldPathToShapeLayer`), converted top-level `companion object { fun create(...) }` into `internal fun createShapeBuilderSessionImpl(...)`, changed `ShapeBuilderSession` constructor from `private` to `internal`, and placed `companion object { fun create(...) }` inside `class ShapeBuilderSession` in `VectorBooleanEngine.kt`.

7. **Missing parameters & local switch wiring (`GridSnapSettingsTab.kt`, `GridSnapAdvanceSection.kt`):**
   - Passed `swGridOverlay`, `onEnableAdvEngineCreated`, and `addCardIntSlider` into `buildGridSnapAdvanceSection(...)`, declared `lateinit var swEnableAdvEngine: TzStretchSwitch` locally, and invoked `onEnableAdvEngineCreated(swEnableAdvEngine)` before returning `syncAdvanceGridUi`.

8. **Missing `com.tzerone.tzphotoedit.view.<fn>` imports across 23 caller files of `CanvasStageViewExt.kt`:**
   - Added exact missing extension imports in `OptionExpandController.kt`, `MainActivityIoAndImportPart2.kt`, `MainActivityLayerActionsPart2.kt`, `MainActivityProjectAndShare.kt`, `MainActivitySettingsAndTheme.kt`, `MainActivityStageAndBars.kt`, `MainActivityTabsAndGridBar.kt`, `MainActivityTabsAndGridBarPart2.kt`, `MainActivityTabsAndGridBarPart3.kt`, `VectorBooleanShapeBuilderTool.kt`, `VectorBooleanTools.kt`, `AutoBgRemoverTool.kt`, `CutoutTool.kt`, `DrawTool.kt`, `ImageEraserTool.kt`, `EyedropperTools.kt`, `CropTool.kt`, `FiltersAndRemoveColorTools.kt`, `OptionExpandCommitCancel.kt`, `RetouchTool.kt`, `ShapeAndArrowTools.kt`, `MirrorAndPaintTools.kt`, and `WarpTool.kt`.

## Non-Fatal Warnings Noted in Log
- `.github/workflows/` is not present in the uploaded project archive, so GitHub Actions deprecation warnings (`actions/setup-java@v4` → `@v5`, Node.js 20 deprecation on `actions/checkout@v4`, `actions/setup-java@v4`, `gradle/actions/setup-gradle@v4`) must be updated directly in your GitHub repository.
- `app/src/main/AndroidManifest.xml` lines 6–7 mark `INTERNET` and `ACCESS_NETWORK_STATE` with `tools:node="remove"` while no other declaration exists (harmless warning, safe to leave or remove if unused).

## Static Verification Results
- **Kotlin files checked:** 339
- **Files > 999 lines:** 0
- **Missing `package` declarations:** 0
- **Duplicate imports:** 0
- **Bracket/paren/brace balance errors:** 0
- **XML parse errors:** 0
- **JSON parse errors:** 0
- **Note:** This environment does not include the Android SDK, `kotlinc`, a Gradle cache, or outbound internet access, so `./gradlew compileDebugKotlin`, `./gradlew testDebugUnitTest`, and `./gradlew lint` could not be executed locally.
