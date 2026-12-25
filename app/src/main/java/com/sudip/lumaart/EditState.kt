package com.sudip.lumaart

import android.graphics.Color
import android.graphics.Path

enum class FxCategory(val label: String) {
    ALL("Trending"),
    LIGHT("Light"),
    RETRO("Retro"),
    ART("Art"),
    BLUR("Blur")
}

enum class FxType(val displayName: String, val category: FxCategory) {
    NONE("None", FxCategory.ALL),
    LIGHT_LEAK("Light Leak", FxCategory.LIGHT),
    GOD_RAYS("God Rays", FxCategory.LIGHT),
    GOLDEN_GLOW("Sun Glow", FxCategory.LIGHT),
    WARM_SUNSET("Sunset", FxCategory.LIGHT),
    SOFT_HAZE("Soft Haze", FxCategory.LIGHT),
    STARLIGHT("Starlight", FxCategory.LIGHT),
    VHS("VHS RGB", FxCategory.RETRO),
    HALFTONE("Halftone", FxCategory.RETRO),
    CRT("CRT TV", FxCategory.RETRO),
    CROSS_PROCESS("Cross Pro", FxCategory.RETRO),
    GLITCH("Glitch", FxCategory.RETRO),
    SEPIA("Old Photo", FxCategory.RETRO),
    PRISM("Prism", FxCategory.ART),
    THERMAL("Thermal", FxCategory.ART),
    NEON("Neon Glow", FxCategory.ART),
    CARTOON("Cartoon", FxCategory.ART),
    SKETCH("Sketch", FxCategory.ART),
    DUOTONE("Duotone", FxCategory.ART),
    EMBOSS("Emboss", FxCategory.ART),
    PIXELATE("Pixelate", FxCategory.ART),
    INVERT("Invert", FxCategory.ART),
    SOFT_BLUR("Soft Blur", FxCategory.BLUR),
    FOCUS_BLUR("Focus Blur", FxCategory.BLUR)
}

enum class FilterCategory(val label: String) {
    ALL("Trending"), FILM("Film"), CINEMA("Cinema"), BW("B&W"), SAVED("Saved")
}

enum class CurveChannel(val label: String, val lineColor: Int) {
    MASTER("RGB", Color.WHITE),
    RED("Red", Color.parseColor("#EF4444")),
    GREEN("Green", Color.parseColor("#10B981")),
    BLUE("Blue", Color.parseColor("#3B82F6"))
}

enum class AiMode(val label: String) {
    OFF("Original"),
    BOKEH("AI Bokeh"),
    WHITE_OUTLINE("White Cutout"),
    LIME_OUTLINE("Neon Cutout"),
    BG_WHITE("Studio White"),
    BG_DARK("Studio Black"),
    BG_GRADIENT("Sunset BG"),
    FACE_RETOUCH("Smart Face")
}

enum class BlendModeOption(val label: String) {
    SCREEN("Screen"),
    OVERLAY("Overlay"),
    MULTIPLY("Multiply"),
    NORMAL("Normal")
}

enum class HslChannel(val label: String, val hueCenter: Float) {
    RED("Red", 0f), ORANGE("Orange", 30f), YELLOW("Yellow", 60f),
    GREEN("Green", 120f), BLUE("Blue", 220f), PURPLE("Purple", 285f)
}

enum class SplashMode(val label: String, val hueCenter: Float) {
    OFF("Off", -1f), RED("Red Pop", 0f), YELLOW("Gold Pop", 50f),
    GREEN("Nature Pop", 120f), BLUE("Sky Pop", 220f)
}

enum class AspectRatioOption(val label: String, val ratio: Float) {
    FREE("Free", 0f), SQUARE("1:1", 1f), PORTRAIT("4:5", 0.8f),
    THREE_FOUR("3:4", 0.75f), STORY("9:16", 9f / 16f),
    LANDSCAPE("16:9", 16f / 9f), CLASSIC("3:2", 1.5f)
}

enum class BgMode(val label: String) {
    NONE("None"), BLUR_PHOTO("Blur BG"), WHITE("White"),
    BLACK("Black"), CREAM("Cream"), LAVENDER("Pastel"), GRADIENT("Sunset")
}

data class EditState(
    val exposure: Int = 0,
    val contrast: Int = 0,
    val highlights: Int = 0,
    val shadows: Int = 0,
    val whites: Int = 0,
    val blacks: Int = 0,
    val warmth: Int = 0,
    val tint: Int = 0,
    val vibrance: Int = 0,
    val saturation: Int = 0,
    val sharpness: Int = 0,
    val vignette: Int = 0,
    val grain: Int = 0,
    val fade: Int = 0,

    // Tone curves (5 Y control points each, 0f..1f)
    val masterCurve: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    val redCurve: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    val greenCurve: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    val blueCurve: FloatArray = floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),

    // AI Studio
    val aiMode: AiMode = AiMode.OFF,
    val aiStrength: Int = 75,

    // Blend / Double Exposure
    val blendMode: BlendModeOption = BlendModeOption.SCREEN,
    val blendOpacity: Int = 60,

    val hslSat: Map<HslChannel, Int> = emptyMap(),
    val splashMode: SplashMode = SplashMode.OFF,
    val skinSmooth: Int = 0,
    val warmGlow: Int = 0,
    val clarityPop: Int = 0,
    val brightenFace: Int = 0,
    val presetId: String = "original",
    val filterIntensity: Int = 100,
    val fxType: FxType = FxType.NONE,
    val fxIntensity: Int = 65,
    val dateStamp: Boolean = false,
    val rotationDegrees: Int = 0,
    val flipHorizontal: Boolean = false,
    val flipVertical: Boolean = false,
    val aspectRatio: AspectRatioOption = AspectRatioOption.FREE,
    val bgMode: BgMode = BgMode.NONE,
    val bgPadding: Int = 0,
    val cornerRadius: Int = 0
)

object RecipeClipboard {
    var savedRecipe: EditState? = null
}

data class FilterPreset(
    val id: String,
    val name: String,
    val category: FilterCategory,
    val apply: (EditState) -> EditState
)

object FilterLibrary {
    val all: List<FilterPreset> = listOf(
        FilterPreset("original", "Original", FilterCategory.ALL) {
            it.copy(
                exposure = 0, contrast = 0, highlights = 0, shadows = 0,
                whites = 0, blacks = 0, warmth = 0, tint = 0, vibrance = 0,
                saturation = 0, sharpness = 0, vignette = 0, grain = 0, fade = 0,
                presetId = "original", filterIntensity = 100
            )
        },
        FilterPreset("old_money", "Old Money", FilterCategory.ALL) {
            it.copy(exposure = -4, contrast = 16, highlights = -18, shadows = 12, warmth = 18, saturation = -22, fade = 22, grain = 18, presetId = "old_money")
        },
        FilterPreset("golden_hour", "Golden Hour", FilterCategory.ALL) {
            it.copy(exposure = 10, contrast = 14, highlights = 8, shadows = 18, warmth = 42, tint = 6, vibrance = 22, fade = 10, presetId = "golden_hour")
        },
        FilterPreset("teal_orange", "Teal Orange", FilterCategory.CINEMA) {
            it.copy(exposure = 4, contrast = 22, highlights = -14, shadows = 16, warmth = 24, tint = -20, vibrance = 28, saturation = 10, vignette = 24, presetId = "teal_orange")
        },
        FilterPreset("vintage_film", "Retro Film", FilterCategory.FILM) {
            it.copy(exposure = 4, contrast = -10, highlights = -16, shadows = 20, warmth = 30, tint = 8, saturation = -20, grain = 34, fade = 36, vignette = 26, presetId = "vintage_film")
        },
        FilterPreset("moody_dark", "Moody", FilterCategory.CINEMA) {
            it.copy(exposure = -18, contrast = 28, highlights = -24, shadows = -16, blacks = -18, warmth = -6, saturation = -24, vignette = 45, fade = 14, presetId = "moody_dark")
        },
        FilterPreset("hdr_lens", "HDR Lens", FilterCategory.ALL) {
            it.copy(exposure = 6, contrast = 26, highlights = -18, shadows = 24, vibrance = 34, sharpness = 36, presetId = "hdr_lens")
        },
        FilterPreset("kodak_gold", "Kodak 400", FilterCategory.FILM) {
            it.copy(exposure = 8, contrast = 12, warmth = 34, tint = -6, saturation = 6, grain = 28, fade = 20, presetId = "kodak_gold")
        },
        FilterPreset("olympus_blue", "Cool Blue", FilterCategory.CINEMA) {
            it.copy(exposure = -4, contrast = 18, warmth = -32, tint = -10, vibrance = 18, saturation = -12, vignette = 22, presetId = "olympus_blue")
        },
        FilterPreset("soft_pastel", "Pastel", FilterCategory.FILM) {
            it.copy(exposure = 16, contrast = -16, highlights = -10, shadows = 24, warmth = 10, tint = 14, saturation = -18, fade = 34, presetId = "soft_pastel")
        },
        FilterPreset("matte_fade", "Matte", FilterCategory.FILM) {
            it.copy(exposure = 8, contrast = -14, shadows = 28, blacks = 24, saturation = -14, fade = 48, presetId = "matte_fade")
        },
        FilterPreset("cyberpunk", "Cyberpunk", FilterCategory.CINEMA) {
            it.copy(exposure = 0, contrast = 32, highlights = 16, warmth = -26, tint = 46, vibrance = 38, saturation = 28, vignette = 32, presetId = "cyberpunk")
        },
        FilterPreset("vivid_pop", "Vivid Pop", FilterCategory.ALL) {
            it.copy(exposure = 10, contrast = 18, vibrance = 40, saturation = 22, sharpness = 22, presetId = "vivid_pop")
        },
        FilterPreset("autumn", "Autumn", FilterCategory.FILM) {
            it.copy(exposure = 4, contrast = 16, warmth = 38, tint = 14, vibrance = 20, saturation = 8, vignette = 20, presetId = "autumn")
        },
        FilterPreset("emerald", "Emerald", FilterCategory.CINEMA) {
            it.copy(exposure = -4, contrast = 20, warmth = -14, tint = -34, vibrance = 20, saturation = -6, vignette = 24, presetId = "emerald")
        },
        FilterPreset("bw_drama", "B&W Drama", FilterCategory.BW) {
            it.copy(exposure = -4, contrast = 42, highlights = 12, shadows = -22, blacks = -20, saturation = -100, sharpness = 28, vignette = 34, grain = 20, presetId = "bw_drama")
        },
        FilterPreset("noir", "Noir 1950", FilterCategory.BW) {
            it.copy(exposure = -12, contrast = 54, whites = 18, blacks = -30, saturation = -100, vignette = 52, grain = 38, presetId = "noir")
        },
        FilterPreset("silver_bw", "Silver", FilterCategory.BW) {
            it.copy(exposure = 8, contrast = 18, shadows = 18, saturation = -100, fade = 26, grain = 16, presetId = "silver_bw")
        }
    )
}

class OverlayLayer(
    val id: Long = System.nanoTime(),
    val isText: Boolean,
    var text: String,
    var xNorm: Float = 0.5f,
    var yNorm: Float = 0.5f,
    var scale: Float = 1.0f,
    var rotation: Float = 0f,
    var color: Int = Color.WHITE,
    var bgColor: Int = Color.TRANSPARENT,
    var bold: Boolean = true,
    var fontStyle: Int = 0
)

class DrawStroke(
    val path: Path,
    val color: Int,
    val strokeWidthNorm: Float,
    val alpha: Int = 255,
    val isNeon: Boolean = false,
    val points: MutableList<Pair<Float, Float>> = mutableListOf()
)
