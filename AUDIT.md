# TZ Photo Edit — Full Project Audit

- **Audit date:** 2027-01-01 09:28:33 +06:00
- **Application ID:** `com.tzerone.tzphotoedit` (v1.0.0, `versionCode = 1`)
- **Offline posture:** `INTERNET` and `ACCESS_NETWORK_STATE` explicitly stripped via `tools:node="remove"` in `AndroidManifest.xml`.

## 1. Tech Stack & Build Configuration
- **Build system:** Gradle `8.9`, AGP `8.7.3`, Kotlin `2.0.21`, JDK `17` (`sourceCompatibility` / `targetCompatibility` / `jvmTarget = 17`)
- **SDK:** `compileSdk = 35`, `targetSdk = 35`, `minSdk = 24`
- **ABIs:** `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64` (`useLegacyPackaging = true`)
- **View layer:** ViewBinding enabled (`activity_main.xml`, `activity_quotes.xml`, `item_layer.xml`) + programmatic custom views/dialogs
- **Core libraries:**
  - `com.google.android.filament:filamat-android:1.75.1` (3D PBR material bridge)
  - `com.google.ai.edge.litert:litert:1.4.2` (`u2netp.tflite` offline background remover)
  - `androidx.core:core-ktx:1.15.0`, `androidx.appcompat:appcompat:1.7.0`, `com.google.android.material:material:1.12.0`
  - `androidx.constraintlayout:constraintlayout:2.2.0`, `androidx.activity:activity-ktx:1.9.3`, `androidx.recyclerview:recyclerview:1.3.2`
  - `androidx.graphics:graphics-path:1.0.1`, `org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0`
  - Vendored: `jp.co.cyberagent.android.gpuimage` (+ `libyuv-decoder.so`), `org.maplibre.earcut4j.Earcut`
  - Native Rust crate (source included, not prebuilt in `jniLibs/`): `app/src/main/rust/vtracer` & `vtracer_jni`
  - Unit tests: `junit:junit:4.13.2`, `org.json:json:20240303` (43 test files)

## 2. Feature & Screen Checklist
- `MainActivity` (singleTask, launcher + share/open aliases for images, PSD, `.tz`)
- `QuotesActivity` (English & Bengali quotes picker with `NotoSansBengali`)
- Studio Tabs: `TEXT`, `IMAGE`, `SHAPE`, `BACKGROUND`, `THEMES` (plus `EFFECTS` tooling)
- Multi-artboard & multi-document tab sessions + universal clipboard
- Layers drawer (drag reorder, folders/groups, multi-select, batch actions, visibility/lock, thumbnails)
- Text tools (edit, font picker w/ search/categories/recents/import, case, align, spacing, padding, curve, background, texture, stroke, shadow, inner shadow, emboss, reflection, 3D text/shadow, text-to-shape)
- Image & drawing tools (crop, grad crop, filters, erase color, auto BG remover `U2NetpEngine`, cutout, bitmap eraser, retouch, warp, perspective, brush picker & pack codec, relight, glow, shining, rim light, color grading, blur, blend mode, mask)
- Vector & shape tools (pathfinder boolean ops, shape builder, shaper, blend tool, bezier node editor, offset path, logo grid, split grid, mirror/vector paint, image trace)
- Project I/O & codecs (`.tz` ZIP archives, JSON presets, PSD codec, SVG import/export, PNG/JPG/SVG export, auto-save & startup recovery)
- Settings & theme manager (light/dark/system, grid/snap settings, tools modifier, backup/reset, credits/guide)

## 3. Issues Found (Ordered by Severity)

### High
1. **Stale closure in `BottomStripController.kt` (`text_font` and `text_case`)** — **FIXED**
   - `nonThemeSig` skips rebuilding the bottom strip when only a layer's `fontName` or `text` changes. The `text_font` listener passed a stale `textTargets` snapshot to `FontPickerDialog`, keeping the blue highlight stuck on the previous font until deselect/reselect. `text_case` had the same stale snapshot bug.

### Medium
2. **Missing high refresh rate request in `QuotesActivity.kt`** — **FIXED**
   - `MainActivity.kt` calls `requestHighRefreshRate()` in `onCreate()` and `onResume()`, while `QuotesActivity.kt` did not. Added matching native-resolution highest refresh rate selection.
3. **116 empty `catch (_: Throwable) {}` blocks** — **DOCUMENTED (not blindly altered)**
   - Present mainly in async executors, OOM guards, and vendored/UI callbacks (e.g., `MainActivity.kt`, `QuotesActivity.kt`, `RenderCacheManager.kt`, `BottomStripController.kt`, `BrushPickerController.kt`, `StickerDialog.kt`). Left intact to avoid altering control flow or error behavior without runtime testing.
4. **Release minification disabled (`isMinifyEnabled = false`)** — **DOCUMENTED (kept safe)**
   - Enabling R8 without device testing risks stripping reflection/JNI classes. All ProGuard keep rules in `app/proguard-rules.pro` were verified against actual Kotlin packages (`com.tzerone.tzphotoedit.engine.U2NetpEngine` resolves accurately via package declaration in `engine/cutout/U2NetpEngine.kt`).

### Low
5. **22 unused Kotlin imports across 17 source files** — **FIXED**
   - Verified no references in file body and safely removed.
6. **Template `TODO` comment in `app/src/main/res/xml/data_extraction_rules.xml`** — **FIXED**
   - Replaced template TODO comment with accurate note matching `android:allowBackup="false"`.
7. **4 potentially unused boolean drawables** — **KEPT (flagged for manual check)**
   - `ic_boolean_crop.xml`, `ic_boolean_merge.xml`, `ic_boolean_minus_back.xml`, `ic_boolean_trim.xml` — kept per Golden Rules so no dynamic lookup or planned tool asset is accidentally lost.
8. **Native `libvtracer_jni.so` not prebuilt in `jniLibs/`** — **DOCUMENTED**
   - Only `libyuv-decoder.so` binaries exist under `app/src/main/jniLibs/`. Rust source (`vtracer` + `vtracer_jni`) builds separately via `app/src/main/rust/build_android.sh`. `VTracerNative` Kotlin stub is not referenced in `app/src/main/java/`.
9. **26 files exceed 999 lines** — **DOCUMENTED (not split blindly)**
   - Top files: `TextFormattingTools.kt` (1864), `GLTextureView.java` (1809, vendored), `MainActivityTabsAndGridBar.kt` (1677), `VectorBooleanTools.kt` (1521), `StageOverlayToolTouch.kt` (1517), `GridSnapSettingsTab.kt` (1478), `PsdCodec.kt` (1463), `ShaperEngine.kt` (1439), `VectorBooleanEngine.kt` (1426), `JsonSelectionExportDialogs.kt` (1325), `MirrorAndVectorPaintEngine.kt` (1310), `CanvasStageView.kt` (1288), `MainActivityIoAndImport.kt` (1248), `MainActivityStageAndBars.kt` (1202), `VectorPathNodeEditor.kt` (1151), `StageCutoutSession.kt` (1110), `ColorGradientSectionBuilders.kt` (1109), `TzPhotoEditModelsSerializationTest.kt` (1100, test), `BottomStripController.kt` (1077), `StageOverlayRenderer.kt` (1059), `GradientCropTool.kt` (1054), `StageSelectTouchMove.kt` (1038), `ShapeAndVectorRenderer.kt` (1032), `MainActivity.kt` (1017), `ProjectsManagerDialogs.kt` (1012), `GradientCustomViews.kt` (1005).
   - Deliberately not split in an offline sandbox without `kotlinc`/Android SDK to avoid introducing cross-file visibility or receiver-scope compile errors.
10. **7 `Log.d`/`Log.v` calls inside vendored `jp.co.cyberagent.android.gpuimage`** — **KEPT (vendored library)**.
