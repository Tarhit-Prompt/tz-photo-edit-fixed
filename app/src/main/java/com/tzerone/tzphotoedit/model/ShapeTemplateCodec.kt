package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.max
import kotlin.math.min

data class SavedShapeTemplate(
    val id: String,
    val name: String = "Shape Template",
    val shapeLabel: BoundedShapeLabel = BoundedShapeLabel.RECT,
    val customVectorPath: SerializedVectorPath? = null,
    val width: Float = 260f,
    val height: Float = 260f,
    val cornerRadius: Int = 0,
    val cornerRadii: List<Float>? = null,
    val cornerEnabled: List<Boolean> = listOf(true, true, true, true),
    val cornerLocked: Boolean = true,
    val opacity: Int = 100,
    val fillType: FillType = FillType.COLOR,
    val colorEnabled: Boolean = true,
    val color: Int = Color.WHITE,
    val gradient: GradientFill = GradientFill(),
    val textureUri: String? = null,
    val stroke: StrokeConfig = StrokeConfig(),
    val shadow: ShadowConfig = ShadowConfig(enabled = false),
    val innerShadow: ShadowConfig = ShadowConfig(enabled = false),
    val realisticShadow: RealisticShadowConfig = RealisticShadowConfig(),
    val emboss: EmbossConfig = EmbossConfig(),
    val threeD: ThreeDConfig = ThreeDConfig(),
    val threeDShadow: ThreeDShadowConfig = ThreeDShadowConfig(),
    val blendMode: LayerBlendMode = LayerBlendMode.NORMAL,
    val shining: ShiningConfig = ShiningConfig(),
    val glow: GlowConfig = GlowConfig(),
    val relight: RelightConfig = RelightConfig(),
    val rimLight: RimLightConfig = RimLightConfig(),
    val colorGrading: ColorGradingConfig = ColorGradingConfig(),
    val gradientCrop: GradientCropConfig = GradientCropConfig(),
    val relX: Float = 0f,
    val relY: Float = 0f,
    val rotation: Float = 0f,
    val groupShapes: List<SavedShapeTemplate> = emptyList()
) {
    val isGroupedTemplate: Boolean
        get() = groupShapes.isNotEmpty()

    fun applyTo(layer: ShapeLayer): ShapeLayer {
        val targetWidth = layer.width.coerceAtLeast(16f)
        val tplAspect = (height / width.coerceAtLeast(1f)).coerceIn(0.15f, 6.0f)
        val targetHeight = if (customVectorPath != null) {
            (targetWidth * tplAspect).coerceIn(16f, 4096f)
        } else {
            layer.height
        }
        return layer.copy(
            width = targetWidth,
            height = targetHeight,
            shapeLabel = shapeLabel,
            customVectorPath = customVectorPath,
            cornerRadius = cornerRadius,
            cornerRadii = cornerRadii,
            cornerEnabled = cornerEnabled,
            cornerLocked = cornerLocked,
            opacity = opacity.coerceIn(0, 100),
            fillType = fillType,
            colorEnabled = colorEnabled,
            color = color,
            gradient = gradient,
            textureUri = textureUri,
            stroke = stroke,
            shadow = shadow,
            innerShadow = innerShadow,
            realisticShadow = realisticShadow,
            emboss = emboss,
            threeD = threeD,
            threeDShadow = threeDShadow,
            blendMode = blendMode,
            shining = shining,
            glow = glow,
            relight = relight,
            rimLight = rimLight,
            colorGrading = colorGrading,
            gradientCrop = gradientCrop
        )
    }

    fun toNewShapeLayer(
        x: Float,
        y: Float,
        id: String = "shape_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
    ): ShapeLayer = ShapeLayer(
        id = id,
        name = name.ifBlank { shapeLabel.label },
        x = x,
        y = y,
        width = width.coerceAtLeast(24f),
        height = height.coerceAtLeast(24f),
        rotation = rotation,
        opacity = opacity.coerceIn(0, 100),
        blendMode = blendMode,
        shapeLabel = shapeLabel,
        customVectorPath = customVectorPath,
        cornerRadius = cornerRadius,
        cornerRadii = cornerRadii,
        cornerEnabled = cornerEnabled,
        cornerLocked = cornerLocked,
        fillType = fillType,
        colorEnabled = colorEnabled,
        color = color,
        gradient = gradient,
        textureUri = textureUri,
        stroke = stroke,
        shadow = shadow,
        innerShadow = innerShadow,
        realisticShadow = realisticShadow,
        emboss = emboss,
        threeD = threeD,
        threeDShadow = threeDShadow,
        shining = shining,
        glow = glow,
        relight = relight,
        rimLight = rimLight,
        colorGrading = colorGrading,
        gradientCrop = gradientCrop
    )

    fun toNewGroupedLayers(
        cx: Float,
        cy: Float,
        groupId: String = "grp_${System.currentTimeMillis()}_${MediaImportHelper.nextSequenceId()}"
    ): Pair<LayerGroup, List<ShapeLayer>> {
        val group = LayerGroup(
            id = groupId,
            name = name.ifBlank { "Grouped Shapes" },
            kind = LayerContainerKind.GROUP,
            expanded = true
        )
        val items = if (groupShapes.isNotEmpty()) groupShapes else listOf(this)
        val created = items.map { item ->
            item.toNewShapeLayer(
                x = cx + item.relX,
                y = cy + item.relY
            ).copy(
                rotation = item.rotation,
                groupId = groupId
            )
        }
        return group to created
    }

    companion object {
        fun fromShapeLayer(
            layer: ShapeLayer,
            id: String = "shp_tpl_${System.currentTimeMillis()}"
        ): SavedShapeTemplate = SavedShapeTemplate(
            id = id,
            name = layer.name.ifBlank { layer.shapeLabel.label },
            shapeLabel = layer.shapeLabel,
            customVectorPath = layer.customVectorPath,
            width = layer.width,
            height = layer.height,
            cornerRadius = layer.cornerRadius,
            cornerRadii = layer.cornerRadii,
            cornerEnabled = layer.cornerEnabled,
            cornerLocked = layer.cornerLocked,
            opacity = layer.opacity.coerceIn(0, 100),
            fillType = layer.effectiveFillType(),
            colorEnabled = layer.colorEnabled,
            color = layer.color,
            gradient = layer.gradient,
            textureUri = layer.textureUri,
            stroke = layer.stroke,
            shadow = layer.shadow,
            innerShadow = layer.innerShadow,
            realisticShadow = layer.realisticShadow,
            emboss = layer.emboss,
            threeD = layer.threeD,
            threeDShadow = layer.threeDShadow,
            blendMode = layer.blendMode,
            shining = layer.shining,
            glow = layer.glow,
            relight = layer.relight,
            rimLight = layer.rimLight,
            colorGrading = layer.colorGrading,
            gradientCrop = layer.gradientCrop,
            rotation = layer.rotation
        )

        fun fromGroupedShapes(
            layers: List<ShapeLayer>,
            groupName: String = "Grouped Shapes",
            id: String = "shp_grp_tpl_${System.currentTimeMillis()}"
        ): SavedShapeTemplate {
            require(layers.isNotEmpty()) { "Grouped shape template requires at least one ShapeLayer" }
            if (layers.size == 1) {
                return fromShapeLayer(layers.first(), id = id).copy(
                    name = groupName.ifBlank { layers.first().name }
                )
            }
            var minX = Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            for (l in layers) {
                val hw = l.width * 0.5f
                val hh = l.height * 0.5f
                minX = min(minX, l.x - hw)
                minY = min(minY, l.y - hh)
                maxX = max(maxX, l.x + hw)
                maxY = max(maxY, l.y + hh)
            }
            val groupCx = (minX + maxX) * 0.5f
            val groupCy = (minY + maxY) * 0.5f
            val groupW = (maxX - minX).coerceAtLeast(24f)
            val groupH = (maxY - minY).coerceAtLeast(24f)
            val members = layers.mapIndexed { idx, l ->
                fromShapeLayer(l, id = "${id}_$idx").copy(
                    relX = l.x - groupCx,
                    relY = l.y - groupCy,
                    rotation = l.rotation
                )
            }
            return SavedShapeTemplate(
                id = id,
                name = groupName.ifBlank { "Grouped Shapes (${layers.size})" },
                shapeLabel = layers.first().shapeLabel,
                width = groupW,
                height = groupH,
                groupShapes = members
            )
        }
    }
}

object ShapeTemplateCodec {
    private const val FILE_MY_SHAPE_TEMPLATES = "my_shape_templates.json"

    val referenceDefaultTemplates: List<SavedShapeTemplate> by lazy {
        listOf(
            // 1. User Reference Template 1 — Crest Diamond (slate linear-V rounded bar)
            SavedShapeTemplate(
                id = "shp_tpl_1798343948902",
                name = "Crest Diamond",
                shapeLabel = BoundedShapeLabel.RECT,
                width = 231.38527f,
                height = 88.51215f,
                cornerRadius = 18,
                cornerRadii = listOf(18f, 18f, 18f, 18f),
                cornerEnabled = listOf(true, true, true, true),
                cornerLocked = true,
                opacity = 100,
                fillType = FillType.GRADIENT,
                colorEnabled = true,
                color = Color.WHITE,
                gradient = GradientFill(type = GradientDirection.LINEAR_V, angle = 180f, stops = listOf(GradientStop(0f, Color.parseColor("#334155")), GradientStop(1f, Color.parseColor("#1E293B")))),
                stroke = StrokeConfig(enabled = true, width = 1f, fillType = FillType.COLOR, color = Color.parseColor("#E2E8F0"), joinStyle = 2, capStyle = 0),
                shadow = ShadowConfig(enabled = false)
            ),
            // 2. User Reference Template 2 — Rectangle (white-to-slate linear-V bar, no stroke)
            SavedShapeTemplate(
                id = "shp_tpl_1798343982076",
                name = "Rectangle",
                shapeLabel = BoundedShapeLabel.RECT,
                width = 274f,
                height = 112.760315f,
                cornerRadius = 50,
                cornerRadii = listOf(0f, 0f, 0f, 0f),
                cornerEnabled = listOf(true, true, true, true),
                cornerLocked = true,
                opacity = 100,
                fillType = FillType.GRADIENT,
                colorEnabled = true,
                color = Color.WHITE,
                gradient = GradientFill(type = GradientDirection.LINEAR_V, angle = 180f, stops = listOf(GradientStop(0f, Color.parseColor("#FFFFFF")), GradientStop(1f, Color.parseColor("#CBD5E1")))),
                stroke = StrokeConfig(enabled = false, width = 1f, fillType = FillType.COLOR, color = Color.BLACK, joinStyle = 2, capStyle = 0),
                shadow = ShadowConfig(enabled = false)
            ),
            // 3. User Reference Template 3 — Noir Glass (gold hairline + shadow + outer gold glow)
            SavedShapeTemplate(
                id = "shp_tpl_1798344377606",
                name = "Noir Glass",
                shapeLabel = BoundedShapeLabel.RECT,
                width = 300f,
                height = 190f,
                cornerRadius = 24,
                cornerRadii = listOf(24f, 24f, 24f, 24f),
                cornerEnabled = listOf(true, true, true, true),
                cornerLocked = true,
                opacity = 100,
                fillType = FillType.GRADIENT,
                colorEnabled = true,
                color = Color.WHITE,
                gradient = GradientFill(type = GradientDirection.LINEAR_DIAG, angle = 180f, stops = listOf(GradientStop(0f, Color.parseColor("#27272A")), GradientStop(1f, Color.parseColor("#09090B")))),
                stroke = StrokeConfig(enabled = true, width = 1f, fillType = FillType.COLOR, color = Color.parseColor("#FFD700"), joinStyle = 2, capStyle = 0),
                shadow = ShadowConfig(enabled = true, color = Color.argb(115, 0, 0, 0), blur = 22f, offsetX = 0f, offsetY = 10f, opacity = 52),
                glow = GlowConfig(
                    enabled = true,
                    mode = GlowMode.OUTER,
                    colorAuto = false,
                    fillType = FillType.COLOR,
                    color = Color.parseColor("#FFD700"),
                    radius = 10f,
                    spread = 0,
                    intensity = 0,
                    opacity = 40
                )
            ),
            // 4. User Reference Template 4 — Crest Diamond (radial gradient, rotated 45°)
            SavedShapeTemplate(
                id = "shp_tpl_1798344422279",
                name = "Crest Diamond",
                shapeLabel = BoundedShapeLabel.RECT,
                width = 88.51215f,
                height = 88.51215f,
                rotation = 45f,
                cornerRadius = 18,
                cornerRadii = listOf(18f, 18f, 18f, 18f),
                cornerEnabled = listOf(true, true, true, true),
                cornerLocked = true,
                opacity = 100,
                fillType = FillType.GRADIENT,
                colorEnabled = true,
                color = Color.WHITE,
                gradient = GradientFill(
                    type = GradientDirection.RADIAL,
                    angle = 0f,
                    stops = listOf(
                        GradientStop(0f, Color.parseColor("#D1DCE3")),
                        GradientStop(1f, Color.parseColor("#7B888F"))
                    ),
                    startX = 0.5f,
                    startY = 0.5f,
                    endX = 0.96f,
                    endY = 0.96f
                ),
                stroke = StrokeConfig(enabled = true, width = 1f, fillType = FillType.COLOR, color = Color.parseColor("#E2E8F0"), joinStyle = 2, capStyle = 0),
                shadow = ShadowConfig(enabled = false)
            )
        )
    }

    fun loadMyTemplates(context: Context): List<SavedShapeTemplate> {
        val file = File(context.filesDir, FILE_MY_SHAPE_TEMPLATES)
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            importTemplatesJson(raw)
        }.getOrDefault(emptyList())
    }

    fun saveMyTemplates(context: Context, templates: List<SavedShapeTemplate>) {
        val root = JSONObject().apply {
            put("app", "tzphotoedit")
            put("type", "shape-templates")
            put("version", 1)
            put("templates", JSONArray().apply {
                templates.forEach { put(templateToJson(it)) }
            })
        }
        File(context.filesDir, FILE_MY_SHAPE_TEMPLATES).writeText(root.toString(2), Charsets.UTF_8)
    }

    fun appendMyTemplate(context: Context, template: SavedShapeTemplate): List<SavedShapeTemplate> {
        val updated = loadMyTemplates(context) + template
        saveMyTemplates(context, updated)
        return updated
    }

    fun exportSingleTemplateJson(template: SavedShapeTemplate): String =
        exportTemplatesJson(listOf(template))

    fun exportTemplatesJson(templates: List<SavedShapeTemplate>): String {
        val root = JSONObject().apply {
            put("app", "tzphotoedit")
            put("type", "shape-templates")
            put("version", 1)
            put("templates", JSONArray().apply {
                templates.forEach { put(templateToJson(it)) }
            })
        }
        return root.toString(2)
    }

    fun importTemplatesJson(rawJson: String): List<SavedShapeTemplate> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return emptyList()
        val out = ArrayList<SavedShapeTemplate>()
        val baseId = System.currentTimeMillis()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until arr.length()) {
                parseTemplateJson(arr.optJSONObject(i), "shp_tpl_${baseId}_$i")?.let(out::add)
            }
            return out
        }
        val obj = JSONObject(trimmed)
        val arr = obj.optJSONArray("templates") ?: obj.optJSONArray("styles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                parseTemplateJson(arr.optJSONObject(i), "shp_tpl_${baseId}_$i")?.let(out::add)
            }
        } else {
            parseTemplateJson(obj, "shp_tpl_${baseId}_0")?.let(out::add)
        }
        return out
    }

    fun templateToJson(t: SavedShapeTemplate): JSONObject = JSONObject().apply {
        put("id", t.id)
        put("name", t.name)
        put("shapeLabel", t.shapeLabel.name)
        t.customVectorPath?.let { cvp ->
            put("customVectorPath", JSONObject().apply {
                put("fillEvenOdd", cvp.fillEvenOdd)
                put("commands", cvp.commands)
            })
        }
        put("width", t.width.toDouble())
        put("height", t.height.toDouble())
        put("cornerRadius", t.cornerRadius)
        put("cornerRadii", floatsToJson((t.cornerRadii ?: listOf(0f, 0f, 0f, 0f))))
        put("cornerEnabled", boolsToJson(t.cornerEnabled))
        put("cornerLocked", t.cornerLocked)
        put("opacity", t.opacity.coerceIn(0, 100))
        put("fillType", t.fillType.name)
        put("colorEnabled", t.colorEnabled)
        put("color", t.color)
        put("gradient", gradToJson(t.gradient))
        t.textureUri?.let { put("textureUri", it) }
        put("stroke", JSONObject().apply {
            put("en", t.stroke.enabled)
            put("w", t.stroke.width.toDouble())
            put("ft", t.stroke.fillType.name)
            put("c", t.stroke.color)
            put("grad", gradToJson(t.stroke.gradient))
        })
        put("shadow", JSONObject().apply {
            put("en", t.shadow.enabled)
            put("bl", t.shadow.blur.toDouble())
            put("dx", t.shadow.offsetX.toDouble())
            put("dy", t.shadow.offsetY.toDouble())
            put("c", t.shadow.color)
            put("op", t.shadow.opacity)
            put("sp", t.shadow.spread)
            put("glow", t.shadow.outerGlow)
            put("gradEn", t.shadow.isGradient)
            put("grad", gradToJson(t.shadow.gradient))
        })
        put("innerShadow", JSONObject().apply {
            put("en", t.innerShadow.enabled)
            put("bl", t.innerShadow.blur.toDouble())
            put("dx", t.innerShadow.offsetX.toDouble())
            put("dy", t.innerShadow.offsetY.toDouble())
            put("c", t.innerShadow.color)
            put("op", t.innerShadow.opacity)
            put("sp", t.innerShadow.spread)
            put("glow", t.innerShadow.outerGlow)
            put("gradEn", t.innerShadow.isGradient)
            put("grad", gradToJson(t.innerShadow.gradient))
        })
        put("realisticShadow", realisticShadowToJson(t.realisticShadow))
        put("emboss", JSONObject().apply {
            put("en", t.emboss.enabled)
            put("ang", t.emboss.lightAngle)
            put("int", t.emboss.intensity)
            put("amb", t.emboss.ambient)
            put("hard", t.emboss.hardness)
            put("bev", t.emboss.bevel)
            put("sim", t.emboss.simulateLighting)
        })
        put("threeD", JSONObject().apply {
            put("en", t.threeD.enabled)
            put("vm", t.threeD.viewMode.name)
            put("d", t.threeD.depth)
            put("dark", t.threeD.darken)
            put("ang", t.threeD.angle)
            put("auto", t.threeD.colorAuto)
            put("c", t.threeD.color)
            put("sim", t.threeD.simulateLighting)
            put("la", t.threeD.lightAngle)
            put("li", t.threeD.lightIntensity)
        })
        put("threeDShadow", threeDShadowToJson(t.threeDShadow))
        put("blendMode", t.blendMode.name)
        put("shining", shiningToJson(t.shining))
        put("glow", glowToJson(t.glow))
        put("relight", relightToJson(t.relight))
        put("rimLight", rimLightToJson(t.rimLight))
        put("colorGrading", colorGradingToJson(t.colorGrading))
        put("gradientCrop", gradCropToJson(t.gradientCrop))
        if (t.relX != 0f) put("relX", t.relX.toDouble())
        if (t.relY != 0f) put("relY", t.relY.toDouble())
        if (t.rotation != 0f) put("rotation", t.rotation.toDouble())
        if (t.groupShapes.isNotEmpty()) {
            put("groupShapes", JSONArray().apply {
                t.groupShapes.forEach { put(templateToJson(it)) }
            })
        }
    }

    fun parseTemplateJson(obj: JSONObject?, fallbackId: String): SavedShapeTemplate? {
        if (obj == null) return null
        val shapeLabelName = obj.optString("shapeLabel", "")
        val groupArr = obj.optJSONArray("groupShapes")
        if (shapeLabelName.isBlank() && !obj.has("fillType") && !obj.has("color") && groupArr == null) return null
        val shapeLabel = runCatching { BoundedShapeLabel.valueOf(shapeLabelName) }
            .getOrDefault(BoundedShapeLabel.RECT)
        val cvpObj = obj.optJSONObject("customVectorPath")
        val cvp = if (cvpObj != null) {
            val cmds = cvpObj.optString("commands", "")
            if (cmds.isNotBlank()) SerializedVectorPath(cvpObj.optBoolean("fillEvenOdd", false), cmds) else null
        } else null
        val stJ = obj.optJSONObject("stroke")
        val stroke = if (stJ != null) {
            StrokeConfig(
                enabled = stJ.optBoolean("en", false),
                width = stJ.optDouble("w", 4.0).toFloat(),
                fillType = runCatching { FillType.valueOf(stJ.optString("ft", FillType.COLOR.name)) }
                    .getOrDefault(FillType.COLOR),
                color = stJ.optInt("c", Color.BLACK),
                gradient = jsonToGrad(stJ.optJSONObject("grad"))
            )
        } else StrokeConfig()

        fun parseSh(shJ: JSONObject?): ShadowConfig = if (shJ != null) {
            ShadowConfig(
                enabled = shJ.optBoolean("en", false),
                blur = shJ.optDouble("bl", 12.0).toFloat(),
                offsetX = shJ.optDouble("dx", 0.0).toFloat(),
                offsetY = shJ.optDouble("dy", 0.0).toFloat(),
                color = shJ.optInt("c", Color.BLACK),
                opacity = shJ.optInt("op", 100),
                spread = shJ.optInt("sp", 0),
                outerGlow = shJ.optBoolean("glow", false),
                isGradient = shJ.optBoolean("gradEn", false),
                gradient = jsonToGrad(shJ.optJSONObject("grad"))
            )
        } else ShadowConfig(enabled = false)

        val emJ = obj.optJSONObject("emboss")
        val emboss = if (emJ != null) {
            EmbossConfig(
                enabled = emJ.optBoolean("en", false),
                lightAngle = emJ.optInt("ang", 90),
                intensity = emJ.optInt("int", 60),
                ambient = emJ.optInt("amb", 50),
                hardness = emJ.optInt("hard", 40),
                bevel = emJ.optInt("bev", 30),
                simulateLighting = emJ.optBoolean("sim", true)
            )
        } else EmbossConfig()

        val tdJ = obj.optJSONObject("threeD")
        val threeD = if (tdJ != null) {
            ThreeDConfig(
                enabled = tdJ.optBoolean("en", false),
                viewMode = runCatching { ThreeDViewMode.valueOf(tdJ.optString("vm", ThreeDViewMode.PERSPECTIVE.name)) }
                    .getOrDefault(ThreeDViewMode.PERSPECTIVE),
                depth = tdJ.optInt("d", 10),
                darken = tdJ.optInt("dark", 30),
                angle = tdJ.optInt("ang", 315),
                colorAuto = tdJ.optBoolean("auto", true),
                color = tdJ.optInt("c", Color.BLACK),
                simulateLighting = tdJ.optBoolean("sim", true),
                lightAngle = tdJ.optInt("la", 45),
                lightIntensity = tdJ.optInt("li", 60)
            )
        } else ThreeDConfig()

        val parsedGroupShapes = if (groupArr != null && groupArr.length() > 0) {
            val list = ArrayList<SavedShapeTemplate>(groupArr.length())
            for (i in 0 until groupArr.length()) {
                parseTemplateJson(groupArr.optJSONObject(i), "${fallbackId}_$i")?.let(list::add)
            }
            list
        } else {
            emptyList()
        }

        val rawOp = obj.optInt("opacity", 100)
        val normalizedOp = if (rawOp > 100) 100 else rawOp.coerceIn(0, 100)

        return SavedShapeTemplate(
            id = obj.optString("id", fallbackId).ifBlank { fallbackId },
            name = obj.optString("name", shapeLabel.label).ifBlank { shapeLabel.label },
            shapeLabel = shapeLabel,
            customVectorPath = cvp,
            width = obj.optDouble("width", 260.0).toFloat().coerceAtLeast(24f),
            height = obj.optDouble("height", 260.0).toFloat().coerceAtLeast(24f),
            cornerRadius = obj.optInt("cornerRadius", obj.optInt("radiusPct", 0)),
            cornerRadii = jsonToFloats(obj.optJSONArray("cornerRadii"), 4) ?: listOf(0f, 0f, 0f, 0f),
            cornerEnabled = jsonToBools(obj.optJSONArray("cornerEnabled"), 4),
            cornerLocked = obj.optBoolean("cornerLocked", true),
            opacity = normalizedOp,
            fillType = runCatching { FillType.valueOf(obj.optString("fillType", FillType.COLOR.name)) }
                .getOrDefault(FillType.COLOR),
            colorEnabled = obj.optBoolean("colorEnabled", true),
            color = obj.optInt("color", Color.WHITE),
            gradient = jsonToGrad(obj.optJSONObject("gradient")),
            textureUri = obj.optString("textureUri", "").takeIf { it.isNotBlank() },
            stroke = stroke,
            shadow = parseSh(obj.optJSONObject("shadow")),
            innerShadow = parseSh(obj.optJSONObject("innerShadow")),
            realisticShadow = jsonToRealisticShadow(obj.optJSONObject("realisticShadow")),
            emboss = emboss,
            threeD = threeD,
            threeDShadow = jsonToThreeDShadow(obj.optJSONObject("threeDShadow")),
            blendMode = runCatching { LayerBlendMode.valueOf(obj.optString("blendMode", LayerBlendMode.NORMAL.name)) }
                .getOrDefault(LayerBlendMode.NORMAL),
            shining = jsonToShining(obj.optJSONObject("shining")),
            glow = jsonToGlow(obj.optJSONObject("glow")),
            relight = jsonToRelight(obj.optJSONObject("relight")),
            rimLight = jsonToRimLight(obj.optJSONObject("rimLight")),
            colorGrading = jsonToColorGrading(obj.optJSONObject("colorGrading")),
            gradientCrop = jsonToGradCrop(obj.optJSONObject("gradientCrop")),
            relX = obj.optDouble("relX", 0.0).toFloat(),
            relY = obj.optDouble("relY", 0.0).toFloat(),
            rotation = obj.optDouble("rotation", 0.0).toFloat(),
            groupShapes = parsedGroupShapes
        )
    }
}
