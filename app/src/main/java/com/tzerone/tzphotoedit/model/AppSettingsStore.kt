package com.tzerone.tzphotoedit.model

import android.content.Context
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject

data class AppSettingsData(
    val snapEnabled: Boolean = true,
    val artboardSnapEnabled: Boolean = true,
    val rotationSnapEnabled: Boolean = true,
    val positionSnapEnabled: Boolean = true,
    val advancedGridTool: Boolean = false,
    val fpsMeterEnabled: Boolean = false,
    val autoHidePanelsWhileDrawing: Boolean = false,
    val cutoutHighContrastAnts: Boolean = true,
    val confirmBeforeDeleteLayer: Boolean = false,
    val dragToSelectEnabled: Boolean = true,
    val markToSelectEnabled: Boolean = true,
    val defaultGridSize: Int = 50,
    val defaultGridOpacity: Int = 85,
    val defaultGridColor: Int = Color.parseColor("#808080"),
    val defaultSnapStrength: Int = 70,
    val defaultMagneticField: Int = 14,
    val exportDefaultPreset: String = "ORIGINAL", // ORIGINAL, DEFAULT, LOW, MEDIUM, HIGH, VERY_HIGH, ULTRA
    val exportDefaultFormat: String = "AUTO", // AUTO, JPG, PNG, WEBP
    val saveFileDefaultFormat: String = "PSD", // PSD, SVG
    val footerShowTemplates: Boolean = true,
    val footerShowText: Boolean = true,
    val footerShowImage: Boolean = true,
    val footerShowShapes: Boolean = true,
    val footerShowBg: Boolean = true,
    val footerShowEffectsTab: Boolean = true,
    val effectsEnabled: Boolean = true,
    val defaultAdvancedGrid: AdvancedGridConfig = AdvancedGridConfig()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("snapEnabled", snapEnabled)
        put("artboardSnapEnabled", artboardSnapEnabled)
        put("rotationSnapEnabled", rotationSnapEnabled)
        put("positionSnapEnabled", positionSnapEnabled)
        put("advancedGridTool", advancedGridTool)
        put("fpsMeterEnabled", fpsMeterEnabled)
        put("autoHidePanelsWhileDrawing", autoHidePanelsWhileDrawing)
        put("cutoutHighContrastAnts", cutoutHighContrastAnts)
        put("confirmBeforeDeleteLayer", confirmBeforeDeleteLayer)
        put("dragToSelectEnabled", dragToSelectEnabled)
        put("markToSelectEnabled", markToSelectEnabled)
        put("defaultGridSize", defaultGridSize.coerceIn(8, 400))
        put("defaultGridOpacity", defaultGridOpacity.coerceIn(5, 100))
        put("defaultGridColor", defaultGridColor)
        put("defaultSnapStrength", defaultSnapStrength.coerceIn(0, 100))
        put("defaultMagneticField", defaultMagneticField.coerceIn(2, 60))
        put("exportDefaultPreset", exportDefaultPreset)
        put("exportDefaultFormat", exportDefaultFormat)
        put("saveFileDefaultFormat", saveFileDefaultFormat)
        put("footerShowTemplates", footerShowTemplates)
        put("footerShowText", footerShowText)
        put("footerShowImage", footerShowImage)
        put("footerShowShapes", footerShowShapes)
        put("footerShowBg", footerShowBg)
        put("footerShowEffectsTab", footerShowEffectsTab)
        put("effectsEnabled", effectsEnabled)
        put("defaultAdvancedGrid", defaultAdvancedGrid.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject?): AppSettingsData {
            if (obj == null) return AppSettingsData()
            val def = AppSettingsData()
            return AppSettingsData(
                snapEnabled = obj.optBoolean("snapEnabled", def.snapEnabled),
                artboardSnapEnabled = obj.optBoolean("artboardSnapEnabled", def.artboardSnapEnabled),
                rotationSnapEnabled = obj.optBoolean("rotationSnapEnabled", def.rotationSnapEnabled),
                positionSnapEnabled = obj.optBoolean("positionSnapEnabled", def.positionSnapEnabled),
                advancedGridTool = obj.optBoolean("advancedGridTool", def.advancedGridTool),
                fpsMeterEnabled = obj.optBoolean("fpsMeterEnabled", def.fpsMeterEnabled),
                autoHidePanelsWhileDrawing = obj.optBoolean("autoHidePanelsWhileDrawing", def.autoHidePanelsWhileDrawing),
                cutoutHighContrastAnts = obj.optBoolean("cutoutHighContrastAnts", def.cutoutHighContrastAnts),
                confirmBeforeDeleteLayer = obj.optBoolean("confirmBeforeDeleteLayer", def.confirmBeforeDeleteLayer),
                dragToSelectEnabled = obj.optBoolean("dragToSelectEnabled", def.dragToSelectEnabled),
                markToSelectEnabled = obj.optBoolean("markToSelectEnabled", def.markToSelectEnabled),
                defaultGridSize = obj.optInt("defaultGridSize", def.defaultGridSize).coerceIn(8, 400),
                defaultGridOpacity = obj.optInt("defaultGridOpacity", def.defaultGridOpacity).coerceIn(5, 100),
                defaultGridColor = obj.optInt("defaultGridColor", def.defaultGridColor),
                defaultSnapStrength = obj.optInt("defaultSnapStrength", def.defaultSnapStrength).coerceIn(0, 100),
                defaultMagneticField = obj.optInt("defaultMagneticField", def.defaultMagneticField).coerceIn(2, 60),
                exportDefaultPreset = when (
                    obj.optString("exportDefaultPreset", def.exportDefaultPreset).ifBlank { def.exportDefaultPreset }
                ) {
                    "1K" -> "MEDIUM"
                    "2K" -> "HIGH"
                    "4K" -> "VERY_HIGH"
                    "8K" -> "ULTRA"
                    else -> obj.optString("exportDefaultPreset", def.exportDefaultPreset).ifBlank { def.exportDefaultPreset }
                },
                exportDefaultFormat = obj.optString("exportDefaultFormat", def.exportDefaultFormat).ifBlank { def.exportDefaultFormat },
                saveFileDefaultFormat = obj.optString("saveFileDefaultFormat", def.saveFileDefaultFormat).ifBlank { def.saveFileDefaultFormat },
                footerShowTemplates = obj.optBoolean("footerShowTemplates", def.footerShowTemplates),
                footerShowText = obj.optBoolean("footerShowText", def.footerShowText),
                footerShowImage = obj.optBoolean("footerShowImage", def.footerShowImage),
                footerShowShapes = obj.optBoolean("footerShowShapes", def.footerShowShapes),
                footerShowBg = obj.optBoolean("footerShowBg", def.footerShowBg),
                footerShowEffectsTab = obj.optBoolean("footerShowEffectsTab", def.footerShowEffectsTab),
                effectsEnabled = obj.optBoolean("effectsEnabled", def.effectsEnabled),
                defaultAdvancedGrid = AdvancedGridConfig.fromJson(obj.optJSONObject("defaultAdvancedGrid"))
            )
        }
    }
}

object AppSettingsStore {
    private const val PREFS_NAME = "tz_photo_edit_prefs"
    private const val KEY_APP_SETTINGS = "app_settings_v1"
    private const val KEY_SELECTION_DEFAULTS_V2 = "selection_defaults_migrated_v2"
    private const val KEY_REMEMBERED_SHAPE_STYLE = "remembered_shape_style_v1"

    @Volatile
    private var cached: AppSettingsData? = null

    @Volatile
    private var cachedShapeStyle: RememberedShapeStyle? = null

    @Synchronized
    fun get(context: Context): AppSettingsData {
        cached?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = runCatching { prefs.getString(KEY_APP_SETTINGS, null) }.getOrNull()
        var parsed = if (!raw.isNullOrBlank()) {
            runCatching { AppSettingsData.fromJson(JSONObject(raw)) }.getOrNull()
        } else null
        if (!prefs.getBoolean(KEY_SELECTION_DEFAULTS_V2, false)) {
            val upgraded = (parsed ?: AppSettingsData()).copy(
                dragToSelectEnabled = true,
                markToSelectEnabled = true
            )
            parsed = upgraded
            runCatching {
                prefs.edit()
                    .putString(KEY_APP_SETTINGS, upgraded.toJson().toString())
                    .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                    .apply()
            }
        }
        return (parsed ?: AppSettingsData()).also { cached = it }
    }

    @Synchronized
    fun update(context: Context, transform: (AppSettingsData) -> AppSettingsData): AppSettingsData {
        val next = transform(get(context))
        cached = next
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_SETTINGS, next.toJson().toString())
                .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                .apply()
        }
        return next
    }

    @Synchronized
    fun replace(context: Context, value: AppSettingsData): AppSettingsData {
        cached = value
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_APP_SETTINGS, value.toJson().toString())
                .putBoolean(KEY_SELECTION_DEFAULTS_V2, true)
                .apply()
        }
        return value
    }

    @Synchronized
    fun reset(context: Context): AppSettingsData {
        cachedShapeStyle = null
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .remove(KEY_REMEMBERED_SHAPE_STYLE)
                .apply()
        }
        return replace(context, AppSettingsData())
    }

    @Synchronized
    fun getRememberedShapeStyle(context: Context): RememberedShapeStyle {
        cachedShapeStyle?.let { return it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = runCatching { prefs.getString(KEY_REMEMBERED_SHAPE_STYLE, null) }.getOrNull()
        val parsed = if (!raw.isNullOrBlank()) {
            runCatching { RememberedShapeStyle.fromJson(JSONObject(raw)) }.getOrNull()
        } else null
        return (parsed ?: RememberedShapeStyle()).also { cachedShapeStyle = it }
    }

    @Synchronized
    fun saveRememberedShapeStyle(context: Context, style: RememberedShapeStyle) {
        cachedShapeStyle = style
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_REMEMBERED_SHAPE_STYLE, style.toJson().toString())
                .apply()
        }
    }
}

data class RememberedShapeStyle(
    val fillType: FillType = AppDefaults.DEFAULT_SHAPE_FILL_TYPE,
    val fillColor: Int = AppDefaults.DEFAULT_SHAPE_FILL_COLOR,
    val fillGradient: GradientFill = GradientFill(),
    val strokeEnabled: Boolean = AppDefaults.DEFAULT_SHAPE_STROKE_ENABLED,
    val strokeColor: Int = AppDefaults.DEFAULT_STROKE_COLOR,
    val strokeWidth: Float = AppDefaults.DEFAULT_STROKE_WIDTH_PX
) {
    fun toStrokeConfig(joinStyle: Int = 2, capStyle: Int = 0): StrokeConfig = StrokeConfig(
        enabled = strokeEnabled,
        color = strokeColor,
        width = strokeWidth.coerceIn(1f, 150f),
        joinStyle = joinStyle,
        capStyle = capStyle
    )

    fun toJson(): JSONObject = JSONObject().apply {
        put("fillType", fillType.name)
        put("fillColor", fillColor)
        put("gradType", fillGradient.type.name)
        put("gradAngle", fillGradient.angle.toDouble())
        val stopsArr = JSONArray()
        for (st in fillGradient.stops) {
            stopsArr.put(JSONObject().apply {
                put("o", st.offset.toDouble())
                put("c", st.color)
            })
        }
        put("gradStops", stopsArr)
        put("strokeEnabled", strokeEnabled)
        put("strokeColor", strokeColor)
        put("strokeWidth", strokeWidth.coerceIn(1f, 150f).toDouble())
    }

    companion object {
        fun fromJson(obj: JSONObject?): RememberedShapeStyle {
            if (obj == null) return RememberedShapeStyle()
            val ft = runCatching {
                FillType.valueOf(obj.optString("fillType", AppDefaults.DEFAULT_SHAPE_FILL_TYPE.name))
            }.getOrDefault(AppDefaults.DEFAULT_SHAPE_FILL_TYPE)
            val gradType = runCatching {
                GradientDirection.valueOf(obj.optString("gradType", GradientDirection.LINEAR_V.name))
            }.getOrDefault(GradientDirection.LINEAR_V)
            val gradAngle = obj.optDouble("gradAngle", 180.0).toFloat()
            val stopsArr = obj.optJSONArray("gradStops")
            val stops = mutableListOf<GradientStop>()
            if (stopsArr != null) {
                for (i in 0 until stopsArr.length()) {
                    val so = stopsArr.optJSONObject(i) ?: continue
                    stops.add(GradientStop(so.optDouble("o", 0.0).toFloat().coerceIn(0f, 1f), so.optInt("c", Color.WHITE)))
                }
            }
            val grad = if (stops.size >= 2) {
                GradientFill(type = gradType, angle = gradAngle, stops = stops)
            } else {
                GradientFill()
            }
            val stEnabled = obj.optBoolean("strokeEnabled", AppDefaults.DEFAULT_SHAPE_STROKE_ENABLED)
            val stWidth = obj.optDouble("strokeWidth", AppDefaults.DEFAULT_STROKE_WIDTH_PX.toDouble())
                .toFloat().coerceIn(1f, 150f)
            return RememberedShapeStyle(
                fillType = ft,
                fillColor = obj.optInt("fillColor", AppDefaults.DEFAULT_SHAPE_FILL_COLOR),
                fillGradient = grad,
                strokeEnabled = stEnabled,
                strokeColor = obj.optInt("strokeColor", AppDefaults.DEFAULT_STROKE_COLOR),
                strokeWidth = stWidth
            )
        }

        fun fromShapeLayer(layer: ShapeLayer): RememberedShapeStyle = RememberedShapeStyle(
            fillType = layer.effectiveFillType(),
            fillColor = if (layer.effectiveFillType() == FillType.NONE) AppDefaults.DEFAULT_SHAPE_FILL_COLOR else layer.effectiveFillColor(),
            fillGradient = layer.gradient,
            strokeEnabled = layer.stroke.enabled && layer.stroke.width > 0f,
            strokeColor = layer.stroke.color,
            strokeWidth = if (layer.stroke.width > 0f) layer.stroke.width.coerceIn(1f, 150f) else AppDefaults.DEFAULT_STROKE_WIDTH_PX
        )
    }
}
