package com.tzerone.tzphotoedit.model

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TzPhotoEditModelsSerializationExtraTest {

    @Test
    fun shapeFillOpacityAndEnhancedStroke_roundTripAndLegacyDefaults() {
        val strokeGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 135f,
            stops = listOf(
                GradientStop(0f, 0xFF00E5FF.toInt()),
                GradientStop(1f, 0xFF6366F1.toInt())
            )
        )
        val styledShape = ShapeLayer(
            id = "shp_styled_1",
            name = "Round Square",
            x = 540f,
            y = 540f,
            width = 380f,
            height = 380f,
            shapeLabel = BoundedShapeLabel.RECT,
            cornerRadius = 28,
            fillOpacity = 42,
            stroke = StrokeConfig(
                enabled = true,
                color = 0xFFEF4444.toInt(),
                width = 18f,
                opacity = 85,
                fillType = FillType.GRADIENT,
                gradient = strokeGrad,
                blurRadius = 9f,
                joinStyle = 2
            )
        )
        val proj = ProjectState(
            id = "p_shape_stroke",
            name = "ShapeStroke",
            width = 1080,
            height = 1080,
            layers = listOf(styledShape)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as ShapeLayer
        assertEquals(42, restored.fillOpacity)
        assertTrue(restored.stroke.enabled)
        assertEquals(18f, restored.stroke.width, 0.01f)
        assertEquals(85, restored.stroke.opacity)
        assertEquals(FillType.GRADIENT, restored.stroke.fillType)
        assertEquals(0xFF00E5FF.toInt(), restored.stroke.gradient.stops[0].color)
        assertEquals(9f, restored.stroke.blurRadius, 0.01f)
        assertEquals(2, restored.stroke.joinStyle)

        val sObj = json.getJSONArray("layers").getJSONObject(0)
        sObj.remove("fillOp")
        sObj.remove("stFill")
        sObj.remove("stGrad")
        sObj.remove("stBlur")
        sObj.remove("stJoin")
        val legacy = ProjectState.fromJson(json).layers[0] as ShapeLayer
        assertEquals(100, legacy.fillOpacity)
        assertEquals(FillType.COLOR, legacy.stroke.fillType)
        assertEquals(0f, legacy.stroke.blurRadius, 0.01f)
        assertEquals(0, legacy.stroke.joinStyle)
    }

    @Test
    fun threeDViewMode_andThreeDShadowOffsetX_roundTripAndLegacyFloatingFallback() {
        val t = TextLayer(
            id = "td_mode_txt",
            name = "3D Oblique",
            x = 400f,
            y = 400f,
            text = "DEPTH",
            threeD = ThreeDConfig(enabled = true, depth = 18, viewMode = ThreeDViewMode.OBLIQUE),
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                preset = ThreeDShadowPreset.EXTRUDED_PROJECTION,
                offsetX = 24f,
                offsetY = 36f
            )
        )
        val proj = ProjectState(
            id = "p_td_view",
            name = "TDView",
            width = 1080,
            height = 1080,
            layers = listOf(t)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as TextLayer
        assertEquals(ThreeDViewMode.OBLIQUE, restored.threeD.viewMode)
        assertEquals(24f, restored.threeDShadow.offsetX, 0.01f)
        assertEquals(36f, restored.threeDShadow.offsetY, 0.01f)

        // Legacy FLOATING preset safely maps to ATTACHED, missing tdView defaults to PERSPECTIVE, missing dx defaults to 0f
        val tObj = json.getJSONArray("layers").getJSONObject(0)
        tObj.remove("tdView")
        tObj.getJSONObject("tdSh").put("preset", "FLOATING")
        tObj.getJSONObject("tdSh").remove("dx")
        val legacy = ProjectState.fromJson(json).layers[0] as TextLayer
        assertEquals(ThreeDViewMode.PERSPECTIVE, legacy.threeD.viewMode)
        assertEquals(ThreeDShadowPreset.ATTACHED, legacy.threeDShadow.preset)
        assertEquals(0f, legacy.threeDShadow.offsetX, 0.01f)
    }

    @Test
    fun threeDDepthGradient_andThreeDShadowHardness_roundTripWithDefaults() {
        val depthGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 120f,
            stops = listOf(
                GradientStop(0f, 0xFF06B6D4.toInt()),
                GradientStop(1f, 0xFF3B82F6.toInt())
            )
        )
        val tdTxt = TextLayer(
            id = "td_grad_txt",
            name = "3D Grad",
            x = 400f,
            y = 400f,
            text = "GRADIENT 3D",
            threeD = ThreeDConfig(
                enabled = true,
                depth = 20,
                colorAuto = false,
                fillType = FillType.GRADIENT,
                gradient = depthGrad
            ),
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                hardness = 90,
                blur = 0f,
                offsetX = 12f,
                offsetY = 18f
            )
        )
        val proj = ProjectState(
            id = "p_td_grad",
            name = "TDGrad",
            width = 1080,
            height = 1080,
            layers = listOf(tdTxt)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers[0] as TextLayer
        assertFalse(restored.threeD.colorAuto)
        assertEquals(FillType.GRADIENT, restored.threeD.fillType)
        assertEquals(0xFF06B6D4.toInt(), restored.threeD.gradient.stops[0].color)
        assertEquals(120f, restored.threeD.gradient.angle, 0.01f)
        assertEquals(ThreeDShadowPreset.ATTACHED, restored.threeDShadow.preset)
        assertEquals(90, restored.threeDShadow.hardness)
        assertEquals(0f, restored.threeDShadow.blur, 0.01f)

        val tObj = json.getJSONArray("layers").getJSONObject(0)
        tObj.remove("tdFillType")
        tObj.remove("tdGrad")
        tObj.getJSONObject("tdSh").remove("hard")
        val legacy = ProjectState.fromJson(json).layers[0] as TextLayer
        assertEquals(FillType.COLOR, legacy.threeD.fillType)
        assertEquals(65, legacy.threeDShadow.hardness)
    }

    @Test
    fun blurDefaultAndThreeDShadowStretchAndAutoColor_roundTripAndLegacyFallbacks() {
        assertEquals(BlurMode.NORMAL, BlurConfig().mode)
        assertTrue(ThreeDShadowConfig().colorAuto)
        assertEquals(100, ThreeDShadowConfig().stretch)
        assertEquals(236f, ThreeDShadowConfig().shadowAngle, 0.01f)

        val autoLayer = TextLayer(
            id = "auto_sh_txt",
            name = "AutoSh",
            x = 200f,
            y = 200f,
            text = "AUTO",
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                stretch = 210,
                colorAuto = true,
                shadowAngle = 310f
            )
        )
        val clampedLayer = TextLayer(
            id = "clamp_sh_txt",
            name = "ClampSh",
            x = 200f,
            y = 200f,
            text = "MANUAL",
            threeDShadow = ThreeDShadowConfig(
                enabled = true,
                color = 0xFFFF2244.toInt(),
                stretch = 999,
                colorAuto = false,
                shadowAngle = 45f
            )
        )
        val proj = ProjectState(
            id = "p_blur_stretch",
            name = "BlurStretch",
            width = 1080,
            height = 1080,
            background = BackgroundState(blur = BlurConfig(enabled = true)),
            layers = listOf(autoLayer, clampedLayer)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))
        assertEquals(BlurMode.NORMAL, restored.background.blur.mode)

        val rAuto = restored.layers[0] as TextLayer
        assertTrue(rAuto.threeDShadow.colorAuto)
        assertEquals(210, rAuto.threeDShadow.stretch)
        assertEquals(310f, rAuto.threeDShadow.shadowAngle, 0.01f)

        val rManual = restored.layers[1] as TextLayer
        assertFalse(rManual.threeDShadow.colorAuto)
        assertEquals(350, rManual.threeDShadow.stretch)
        assertEquals(45f, rManual.threeDShadow.shadowAngle, 0.01f)

        // Missing bgBlur.mode falls back to BlurMode.NORMAL
        json.getJSONObject("bgBlur").remove("mode")
        // Legacy tdSh missing cAuto + str + shAng: explicit color falls back to colorAuto=false; empty {} falls back to colorAuto=true & 236f
        val layersArr = json.getJSONArray("layers")
        val manualTdSh = layersArr.getJSONObject(1).getJSONObject("tdSh")
        manualTdSh.remove("cAuto")
        manualTdSh.remove("str")
        manualTdSh.remove("shAng")

        val emptyLayerObj = layersArr.getJSONObject(0)
        emptyLayerObj.put("tdSh", JSONObject())

        val legacyRestored = ProjectState.fromJson(json)
        assertEquals(BlurMode.NORMAL, legacyRestored.background.blur.mode)
        val lEmpty = legacyRestored.layers[0] as TextLayer
        assertTrue(lEmpty.threeDShadow.colorAuto)
        assertEquals(100, lEmpty.threeDShadow.stretch)
        assertEquals(236f, lEmpty.threeDShadow.shadowAngle, 0.01f)
        val lExplicit = legacyRestored.layers[1] as TextLayer
        assertFalse(lExplicit.threeDShadow.colorAuto)
        assertEquals(100, lExplicit.threeDShadow.stretch)
        assertEquals(236f, lExplicit.threeDShadow.shadowAngle, 0.01f)
    }

    @Test
    fun imageLayerRemoveColorExtended_roundTripAndLegacyDefaults() {
        val img = ImageLayer(
            id = "img_rc_ext",
            name = "Cutout Photo",
            x = 500f,
            y = 500f,
            width = 400f,
            height = 400f,
            uriString = "file:///tmp/photo.png",
            removeColorEnabled = true,
            removeColorTarget = 0xFF00FF00.toInt(),
            removeColorTolerance = 28,
            removeColorSmoothEdges = 64,
            removeColorAdditional = listOf(0xFF102030.toInt(), 0xFFAABBCC.toInt()),
            details = 42,
            grain = 27
        )
        val proj = ProjectState(
            id = "p_rc_ext",
            name = "EraseColorExt",
            width = 1080,
            height = 1080,
            layers = listOf(img)
        )
        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString())).layers.first() as ImageLayer
        assertTrue(restored.removeColorEnabled)
        assertEquals(0xFF00FF00.toInt(), restored.removeColorTarget)
        assertEquals(28, restored.removeColorTolerance)
        assertEquals(64, restored.removeColorSmoothEdges)
        assertEquals(listOf(0xFF102030.toInt(), 0xFFAABBCC.toInt()), restored.removeColorAdditional)
        assertEquals(42, restored.details)
        assertEquals(27, restored.grain)

        val imgObj = json.getJSONArray("layers").getJSONObject(0)
        imgObj.remove("rcSmooth")
        imgObj.remove("rcExtraCols")
        imgObj.remove("det")
        imgObj.remove("grn")
        val legacy = ProjectState.fromJson(json).layers.first() as ImageLayer
        assertEquals(0, legacy.removeColorSmoothEdges)
        assertTrue(legacy.removeColorAdditional.isEmpty())
        assertEquals(0, legacy.details)
        assertEquals(0, legacy.grain)
    }

    @Test
    fun newLightingColorGradingAndBlendModes_roundTripAcrossAllLayerTypesAndEffects() {
        val fxGrad = GradientFill(
            type = GradientDirection.LINEAR_DIAG,
            angle = 60f,
            stops = listOf(GradientStop(0f, 0xFF38BDF8.toInt()), GradientStop(1f, 0xFFF472B6.toInt()))
        )
        val shining = ShiningConfig(
            enabled = true,
            style = ShiningStyle.STARBURST,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFFFEF08A.toInt(),
            gradient = fxGrad,
            angle = 125,
            intensity = 90,
            width = 48,
            softness = 36,
            position = 62,
            specularBoost = 82,
            opacity = 88
        )
        val glow = GlowConfig(
            enabled = true,
            mode = GlowMode.BOTH,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFF22D3EE.toInt(),
            gradient = fxGrad,
            radius = 34f,
            spread = 28,
            intensity = 84,
            opacity = 92
        )
        val relight = RelightConfig(
            enabled = true,
            keyColor = 0xFFFFB74D.toInt(),
            keyAngle = 310,
            keyIntensity = 86,
            fillColor = 0xFF38BDF8.toInt(),
            fillAngle = 140,
            fillIntensity = 64,
            ambientColor = 0xFF1E1B4B.toInt(),
            ambientStrength = 38,
            falloff = 44,
            colorMatch = 52,
            opacity = 91
        )
        val rimLight = RimLightConfig(
            enabled = true,
            colorAuto = false,
            fillType = FillType.GRADIENT,
            color = 0xFF00E5FF.toInt(),
            gradient = fxGrad,
            angle = 215,
            width = 32,
            softness = 26,
            coverage = 68,
            intensity = 94,
            outerHalo = 40,
            opacity = 89
        )
        val colorGrading = ColorGradingConfig(
            enabled = true,
            shadowHue = 205,
            shadowSat = 42,
            shadowLum = -18,
            midtoneHue = 32,
            midtoneSat = 26,
            midtoneLum = 12,
            highlightHue = 48,
            highlightSat = 48,
            highlightLum = 22,
            balance = 16,
            blending = 64,
            temperature = 28,
            tint = -14,
            vibrance = 34,
            fade = 18
        )
        assertTrue(colorGrading.hasEffectiveAdjustments())
        assertFalse(ColorGradingConfig(enabled = true).hasEffectiveAdjustments())

        val textLayer = TextLayer(
            id = "t_fx",
            name = "Lit Text",
            x = 200f,
            y = 200f,
            text = "GLOW",
            blendMode = LayerBlendMode.SCREEN,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val shapeLayer = ShapeLayer(
            id = "s_fx",
            name = "Lit Shape",
            x = 400f,
            y = 400f,
            blendMode = LayerBlendMode.OVERLAY,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val imgLayer = ImageLayer(
            id = "i_fx",
            name = "Lit Img",
            x = 600f,
            y = 600f,
            width = 400f,
            height = 400f,
            uriString = "file:///tmp/lit.png",
            blendMode = LayerBlendMode.SOFT_LIGHT,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading
        )
        val drawLayer = DrawingLayer(
            id = "d_fx",
            name = "Blend Draw",
            x = 500f,
            y = 500f,
            width = 500f,
            height = 500f,
            sourceWidth = 500f,
            sourceHeight = 500f,
            strokes = emptyList(),
            blendMode = LayerBlendMode.MULTIPLY
        )
        val bezLayer = BezierLayer(id = "b_fx", name = "Blend Bez", x = 100f, y = 100f, blendMode = LayerBlendMode.COLOR_DODGE)
        val arrLayer = ArrowLayer(id = "a_fx", name = "Blend Arr", x = 120f, y = 120f, blendMode = LayerBlendMode.DIFFERENCE)

        val proj = ProjectState(
            id = "p_all_fx",
            name = "AllFx",
            width = 1080,
            height = 1080,
            effects = EffectsState(colorGrading = colorGrading),
            layers = listOf(textLayer, shapeLayer, imgLayer, drawLayer, bezLayer, arrLayer)
        )

        val json = proj.toJson()
        val restored = ProjectState.fromJson(JSONObject(json.toString()))

        assertTrue(restored.effects.colorGrading.enabled)
        assertEquals(205, restored.effects.colorGrading.shadowHue)
        assertEquals(18, restored.effects.colorGrading.fade)
        assertEquals(28, restored.effects.colorGrading.temperature)

        val rt = restored.layers[0] as TextLayer
        assertEquals(LayerBlendMode.SCREEN, rt.blendMode)
        assertEquals(ShiningStyle.STARBURST, rt.shining.style)
        assertEquals(FillType.GRADIENT, rt.shining.fillType)
        assertEquals(82, rt.shining.specularBoost)
        assertEquals(GlowMode.BOTH, rt.glow.mode)
        assertEquals(34f, rt.glow.radius, 0.01f)
        assertEquals(310, rt.relight.keyAngle)
        assertEquals(52, rt.relight.colorMatch)
        assertEquals(215, rt.rimLight.angle)
        assertEquals(40, rt.rimLight.outerHalo)
        assertEquals(34, rt.colorGrading.vibrance)

        val rs = restored.layers[1] as ShapeLayer
        assertEquals(LayerBlendMode.OVERLAY, rs.blendMode)
        assertEquals(ShiningStyle.STARBURST, rs.shining.style)
        assertEquals(GlowMode.BOTH, rs.glow.mode)
        assertEquals(64, rs.relight.fillIntensity)
        assertEquals(68, rs.rimLight.coverage)
        assertEquals(16, rs.colorGrading.balance)

        val ri = restored.layers[2] as ImageLayer
        assertEquals(LayerBlendMode.SOFT_LIGHT, ri.blendMode)
        assertTrue(ri.shining.enabled)
        assertTrue(ri.glow.enabled)
        assertTrue(ri.relight.enabled)
        assertTrue(ri.rimLight.enabled)
        assertTrue(ri.colorGrading.enabled)

        assertEquals(LayerBlendMode.MULTIPLY, (restored.layers[3] as DrawingLayer).blendMode)
        assertEquals(LayerBlendMode.COLOR_DODGE, (restored.layers[4] as BezierLayer).blendMode)
        assertEquals(LayerBlendMode.DIFFERENCE, (restored.layers[5] as ArrowLayer).blendMode)

        // SavedTextStyle + JsonPresetCodec round-trip
        val savedStyle = SavedTextStyle.fromTextLayer(rt, id = "lit_style_1")
        val codecJson = JsonPresetCodec.exportStylesJson(listOf(savedStyle))
        val importedStyle = JsonPresetCodec.importStylesJson(codecJson).single()
        val appliedText = importedStyle.applyTo(TextLayer(id = "dst_lit", name = "Dst", x = 0f, y = 0f, text = "Target"))
        assertEquals(LayerBlendMode.SCREEN, appliedText.blendMode)
        assertEquals(ShiningStyle.STARBURST, appliedText.shining.style)
        assertEquals(GlowMode.BOTH, appliedText.glow.mode)
        assertEquals(310, appliedText.relight.keyAngle)
        assertEquals(215, appliedText.rimLight.angle)
        assertEquals(205, appliedText.colorGrading.shadowHue)

        // Missing new JSON keys on legacy files safely default cleanly
        val firstObj = json.getJSONArray("layers").getJSONObject(0)
        firstObj.remove("blend")
        firstObj.remove("shin")
        firstObj.remove("glow")
        firstObj.remove("rlgt")
        firstObj.remove("rimL")
        firstObj.remove("cg")
        json.getJSONObject("effects").remove("cg")
        val legacyProj = ProjectState.fromJson(json)
        assertFalse(legacyProj.effects.colorGrading.enabled)
        val legacyText = legacyProj.layers[0] as TextLayer
        assertEquals(LayerBlendMode.NORMAL, legacyText.blendMode)
        assertFalse(legacyText.shining.enabled)
        assertFalse(legacyText.glow.enabled)
        assertFalse(legacyText.relight.enabled)
        assertFalse(legacyText.rimLight.enabled)
        assertFalse(legacyText.colorGrading.enabled)
        assertFalse(legacyText.gradientCrop.enabled)
        assertFalse(legacyText.realisticShadow.enabled)
    }

    @Test
    fun gradientCropAndRealisticShadow_roundTripPreservesAllFields() {
        val gradCropCfg = GradientCropConfig(
            enabled = true,
            mode = GradCropMode.MIRRORED,
            angleDeg = 135f,
            inverted = true,
            startPos = 18,
            endPos = 82,
            feather = 36,
            curve = GradCropCurve.CUSTOM,
            bezierX1 = 0.20f,
            bezierY1 = 0.85f,
            bezierX2 = 0.72f,
            bezierY2 = 0.14f,
            startOpacity = 95,
            endOpacity = 8,
            hardness = 35,
            dither = true,
            radialCenterX = 0.42f,
            radialCenterY = 0.58f,
            radialInnerRadius = 22,
            radialOuterRadius = 76,
            radialEllipseRatio = 145,
            radialRotationDeg = -25f,
            edgeTop = 30,
            edgeBottom = 45,
            edgeLeft = 15,
            edgeRight = 60,
            strength = 88
        )
        val realShadowCfg = RealisticShadowConfig(
            enabled = true,
            mode = RealisticShadowMode.MANUAL,
            preset = RealisticShadowPreset.LONG_CAST,
            intensity = 84,
            softness = 48,
            angleDeg = 128,
            spread = 38,
            elevation = 24,
            contactStrength = 76,
            ambientStrength = 52,
            perspective = 64,
            groundOffset = 14,
            autoTint = false,
            color = 0xFF1A2238.toInt(),
            blendMode = RealisticShadowBlendMode.DARKEN,
            variationSeed = 777,
            analysisEpoch = 3
        )

        val t = TextLayer(id = "gc_t", name = "GC Text", x = 100f, y = 100f, text = "Fade", gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)
        val s = ShapeLayer(id = "gc_s", name = "GC Shape", x = 200f, y = 200f, gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)
        val i = ImageLayer(id = "gc_i", name = "GC Img", x = 300f, y = 300f, width = 400f, height = 300f, uriString = "file:///tmp/a.png", gradientCrop = gradCropCfg, realisticShadow = realShadowCfg)

        val proj = ProjectState(id = "gc_rs", name = "GC+RS", width = 1080, height = 1080, layers = listOf(t, s, i))
        val restored = ProjectState.fromJson(JSONObject(proj.toJson().toString()))

        for (layer in restored.layers) {
            val gc = when (layer) {
                is TextLayer -> layer.gradientCrop
                is ShapeLayer -> layer.gradientCrop
                is ImageLayer -> layer.gradientCrop
                else -> error("Unexpected layer")
            }
            val rs = when (layer) {
                is TextLayer -> layer.realisticShadow
                is ShapeLayer -> layer.realisticShadow
                is ImageLayer -> layer.realisticShadow
                else -> error("Unexpected layer")
            }
            assertTrue(gc.enabled)
            assertEquals(GradCropMode.MIRRORED, gc.mode)
            assertEquals(135f, gc.angleDeg, 0.01f)
            assertTrue(gc.inverted)
            assertEquals(18, gc.startPos)
            assertEquals(82, gc.endPos)
            assertEquals(36, gc.feather)
            assertEquals(GradCropCurve.CUSTOM, gc.curve)
            assertEquals(0.20f, gc.bezierX1, 0.01f)
            assertEquals(0.85f, gc.bezierY1, 0.01f)
            assertEquals(22, gc.radialInnerRadius)
            assertEquals(145, gc.radialEllipseRatio)
            assertEquals(45, gc.edgeBottom)
            assertEquals(88, gc.strength)

            assertTrue(rs.enabled)
            assertEquals(RealisticShadowMode.MANUAL, rs.mode)
            assertEquals(RealisticShadowPreset.LONG_CAST, rs.preset)
            assertEquals(84, rs.intensity)
            assertEquals(128, rs.angleDeg)
            assertEquals(64, rs.perspective)
            assertEquals(14, rs.groundOffset)
            assertFalse(rs.autoTint)
            assertEquals(0xFF1A2238.toInt(), rs.color)
            assertEquals(RealisticShadowBlendMode.DARKEN, rs.blendMode)
            assertEquals(777, rs.variationSeed)
            assertEquals(3, rs.analysisEpoch)
        }
    }
}
