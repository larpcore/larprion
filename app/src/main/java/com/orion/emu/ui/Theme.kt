package com.orion.emu.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import androidx.preference.PreferenceManager
import coil.compose.AsyncImage
import coil.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.orion.emu.i18n.Text
import org.json.JSONObject
import java.io.File

/** Every look of the app a user can change, in one place. Defaults are Midnight Ocean, so a fresh install (and any field
 *  a saved theme blob does not carry) starts there; the old stock Orion look remains as a preset. */
data class ThemeConfig(
    val preset: String = "Midnight Ocean",
    val accent: Long = 0xFF2DD4BF,
    val background: Long = 0xFF04121A,
    val card: Long = 0xFF0A1E28,
    // floating tab bar
    val liquidGlass: Boolean = true,
    val swipeableTabBar: Boolean = true,
    val tabBarGlow: Boolean = true,
    val glassBlurDp: Float = 34f,
    val glassTintAlpha: Float = 0.50f,
    val glassHighlight: Float = 0.35f,
    val tabCornerDp: Float = 24f,
    val tabSizeScale: Float = 1f,
    val tabMarginDp: Float = 14f,
    val tabIndicatorAlpha: Float = 0.28f,
    val customPillColor: Boolean = false,
    val pillColor: Long = 0xFFFFAD66,
    /** The pill's own look, independent of the theme and of the tab bar's liquid glass: Solid / Glass / Gradient / Outline. */
    val pillStyle: String = "Solid",
    /** Where the pill colour comes from: Accent / Custom / White / Black. */
    val pillColorMode: String = "Accent",
    val pillGlow: Boolean = false,
    val pillStretch: Float = 0.5f,
    // background
    val customBackground: Boolean = false,
    val backgroundImagePath: String = "",
    val gradientBackground: Boolean = true,
    val backgroundDim: Float = 0.45f,
    val backgroundBlurDp: Float = 0f,
    val backgroundZoom: Float = 1f,
    val adaptColorsFromBackground: Boolean = false,
    // cards & motion
    val themedCards: Boolean = true,
    val cardOpacity: Float = 0.95f,
    val cardBlur: Boolean = false,
    val cardBlurDp: Float = 18f,
    val customTextColor: Boolean = false,
    val textColor: Long = 0xFFF5F5F7,
    val customHeadingColor: Boolean = false,
    val headingColor: Long = 0xFFF5F5F7,
    val motionBlur: Boolean = false,
    val motionBlurAmount: Float = 12f,
    // Material 3: a seed colour becomes the complete tonal role scheme (light, dark, or following the phone)
    val material3: Boolean = false,
    val material3Seed: Long = 0xFF2DD4BF,
    /** System / Light / Dark. */
    val material3Mode: String = "System",
    /** Tonal Spot / Vibrant / Expressive / Content / Fidelity / Neutral / Monochrome. */
    val material3Style: String = "Tonal Spot",
    val material3AutoBackground: Boolean = true,
    val material3Background: Long = 0xFF101418,
    /** The glass preset active before switching to Material 3, so going back restores it. */
    val glassPreset: String = "Midnight Ocean",
) {
    val accentColor: Color get() = Color(accent)
    val backgroundColor: Color get() = Color(background)
    val cardColor: Color get() = if (themedCards) Color(card).copy(alpha = cardOpacity) else Color(0xF20A0A0C)
    fun asCustom(): ThemeConfig = if (preset == "Custom") this else copy(preset = "Custom")
}

/** A named look: a full config applied in one tap. */
data class ThemePreset(val name: String, val config: ThemeConfig)

val ThemePresets: List<ThemePreset> = listOf(
    // the default look, first so "reset to default" (ThemePresets.first()) lands here
    ThemePreset("Midnight Ocean", ThemeConfig()),
    ThemePreset(
        "Orion",
        ThemeConfig(
            preset = "Orion", accent = 0xFFFFAD66, background = 0xFF000000, card = 0xFF0A0A0C,
            glassBlurDp = 30f, glassTintAlpha = 0.54f, tabCornerDp = 30f, tabIndicatorAlpha = 0.19f,
            gradientBackground = false,
        ),
    ),
    ThemePreset(
        "Liquid Glass",
        ThemeConfig(
            preset = "Liquid Glass", accent = 0xFF7DD3FC, background = 0xFF0B1220, card = 0xFF101826,
            glassBlurDp = 42f, glassTintAlpha = 0.30f, glassHighlight = 0.85f,
            tabCornerDp = 34f, tabSizeScale = 1.08f, tabIndicatorAlpha = 0.35f,
            gradientBackground = true, motionBlur = true, motionBlurAmount = 10f,
        ),
    ),
    ThemePreset(
        "Sunset Ember",
        ThemeConfig(
            preset = "Sunset Ember", accent = 0xFFFF8A5C, background = 0xFF1A0D08, card = 0xFF241210,
            glassBlurDp = 28f, glassTintAlpha = 0.52f, tabCornerDp = 28f, tabIndicatorAlpha = 0.30f,
            gradientBackground = true,
        ),
    ),
    ThemePreset(
        "Forest Mist",
        ThemeConfig(
            preset = "Forest Mist", accent = 0xFF86C98A, background = 0xFF0A140E, card = 0xFF12211A,
            glassBlurDp = 26f, glassTintAlpha = 0.52f, tabCornerDp = 22f, tabIndicatorAlpha = 0.26f,
            gradientBackground = true,
        ),
    ),
    ThemePreset(
        "Sakura Dusk",
        ThemeConfig(
            preset = "Sakura Dusk", accent = 0xFFF9A8D4, background = 0xFF1A0F16, card = 0xFF241722,
            glassBlurDp = 36f, glassTintAlpha = 0.42f, glassHighlight = 0.7f, tabCornerDp = 32f,
            tabIndicatorAlpha = 0.32f, gradientBackground = true,
        ),
    ),
    ThemePreset(
        "Mono Slate",
        ThemeConfig(
            preset = "Mono Slate", accent = 0xFFE8E8EC, background = 0xFF0F1013, card = 0xFF17181C,
            liquidGlass = false, glassBlurDp = 0f, glassTintAlpha = 0.9f, tabCornerDp = 18f,
            tabSizeScale = 0.95f, tabIndicatorAlpha = 0.22f, tabBarGlow = false,
        ),
    ),
)

/** The live theme, read everywhere the look is drawn. */
val LocalTheme = staticCompositionLocalOf { ThemeConfig() }

/** HSV to colour, with the hue wrapped and saturation/value clamped - android.graphics.Color.HSVToColor
 * returns black at hue 360 (its sector index runs off the end), which the hue slider reaches at its far end. */
private fun hsvToColor(h: Float, s: Float, v: Float): Color {
    var hue = h % 360f
    if (hue < 0f) hue += 360f
    val sat = s.coerceIn(0f, 1f)
    val value = v.coerceIn(0f, 1f)
    val c = value * sat
    val x = c * (1f - kotlin.math.abs((hue / 60f) % 2f - 1f))
    val m = value - c
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(red = r + m, green = g + m, blue = b + m, alpha = 1f)
}

private fun rgbToHsl(c: Color): FloatArray {
    val r = c.red; val g = c.green; val b = c.blue
    val max = maxOf(r, g, b); val min = minOf(r, g, b)
    val l = (max + min) / 2f
    if (max == min) return floatArrayOf(0f, 0f, l)
    val d = max - min
    val s = if (l > 0.5f) d / (2f - max - min) else d / (max + min)
    val h = when (max) {
        r -> (g - b) / d + if (g < b) 6f else 0f
        g -> (b - r) / d + 2f
        else -> (r - g) / d + 4f
    } * 60f
    return floatArrayOf(h, s.coerceIn(0f, 1f), l)
}

private fun hslToColor(h: Float, s: Float, l: Float): Color {
    val sat = s.coerceIn(0f, 1f)
    val light = l.coerceIn(0f, 1f)
    val c = (1f - kotlin.math.abs(2f * light - 1f)) * sat
    val hue = ((h % 360f) + 360f) % 360f
    val x = c * (1f - kotlin.math.abs((hue / 60f) % 2f - 1f))
    val m = light - c / 2f
    val (r, g, b) = when {
        hue < 60f -> Triple(c, x, 0f)
        hue < 120f -> Triple(x, c, 0f)
        hue < 180f -> Triple(0f, c, x)
        hue < 240f -> Triple(0f, x, c)
        hue < 300f -> Triple(x, 0f, c)
        else -> Triple(c, 0f, x)
    }
    return Color(red = r + m, green = g + m, blue = b + m, alpha = 1f)
}

/** Ink for a surface, by inverting its lightness (keeping a whisper of its hue): continuous, so dragging
 * a colour through mid-tones never flips the UI between black-on-light and white-on-dark in one step -
 * the threshold version visibly "changed colour" halfway through saturation/brightness drags. */
fun smoothInkOn(surface: Color): Color {
    val hsl = rgbToHsl(surface)
    return hslToColor(hsl[0], hsl[1] * 0.35f, (1f - hsl[2]).coerceIn(0.04f, 0.96f))
}

fun Color.lightened(by: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV((red * 255).toInt(), (green * 255).toInt(), (blue * 255).toInt(), hsv)
    hsv[2] = (hsv[2] + by).coerceIn(0f, 1f)
    return hsvToColor(hsv[0], hsv[1], hsv[2]).copy(alpha = alpha)
}

fun Color.darkened(by: Float): Color = lightened(-by)

/** A readable ink on [bg]: near-black on light colours, near-white on dark ones. */
fun onColor(bg: Color): Color =
    if (0.299f * bg.red + 0.587f * bg.green + 0.114f * bg.blue > 0.6f) Color(0xFF141414) else Color(0xFFF5F5F7)

/** Rewrites the shared palette (Amber/Ink/Night in Glass.kt) from the theme, so every screen that reads
 * those colours - the library, settings, dialogs and the in-game menu alike - follows the theme at once. */
fun applyThemeColors(config: ThemeConfig, scheme: androidx.compose.material3.ColorScheme? = null) {
    if (scheme != null) {
        // Material 3 roles used by the app's own surfaces and controls.
        Amber = scheme.primary
        // The app's buttons take a gradient normally; Material 3 buttons are one tonal primary colour.
        AmberLight = scheme.primary
        AmberDeep = scheme.primary
        OnAmber = scheme.onPrimary
        Night = scheme.surface
        SheetFill = scheme.surfaceContainerHigh
        Ink = scheme.onSurface
        SurfaceInk = scheme.onSurface
        InkSoft = scheme.onSurfaceVariant
        InkFaint = scheme.onSurfaceVariant.copy(alpha = 0.62f)
        Danger = scheme.error
        return
    }
    Amber = config.accentColor
    AmberLight = config.accentColor.lightened(0.16f)
    AmberDeep = config.accentColor.darkened(0.08f)
    OnAmber = onColor(config.accentColor)
    Night = config.backgroundColor
    SheetFill = config.cardColor
    Danger = Color(0xFFFF7B72)
    // text mostly sits on cards and sheets, so ink follows the card colour - deriving it from the
    // background left dark text on dark cards whenever a light background was paired with a dark card
    val ink = if (config.customTextColor) Color(config.textColor) else smoothInkOn(config.cardColor)
    Ink = ink
    SurfaceInk = smoothInkOn(config.cardColor)
    InkSoft = ink.copy(alpha = 0.678f)
    InkFaint = ink.copy(alpha = 0.459f)
}

/** Holds the theme in memory and in the default preferences, as one JSON blob that grows field by field. */
object ThemeStore {
    var config by mutableStateOf(ThemeConfig())
        private set
    /** What is actually drawn now: the saved config, with Material 3's roles resolved for the current light/dark mode. */
    var active by mutableStateOf(ThemeConfig())
        private set
    /** The last preset applied or saved by name, so exports keep a meaningful name after tweaks flip the live config to Custom. */
    var lastPresetName by mutableStateOf("")
        private set
    private var loaded = false

    fun resolveActive(resolved: ThemeConfig) { if (active != resolved) active = resolved }

    /** Reads the saved theme again, after a restore has replaced the preferences under it. */
    fun reload(context: Context) {
        // a slider's save that is still waiting would overwrite the restored theme
        saver.removeCallbacks(pendingSave)
        loaded = false
        config = ThemeConfig()
        init(context)
        val resolved = resolveTheme(config, systemDarkOf(context))
        active = resolved.config
        applyThemeColors(active, resolved.material3)
    }

    fun init(context: Context) {
        if (loaded) return
        loaded = true
        val raw = runCatching { PreferenceManager.getDefaultSharedPreferences(context).getString("theme_config", null) }.getOrNull()
        if (raw != null) config = runCatching { decode(JSONObject(raw)) }.getOrDefault(config)
        active = resolveTheme(config, systemDarkOf(context)).config
        lastPresetName = runCatching { PreferenceManager.getDefaultSharedPreferences(context).getString("theme_last_preset", "").orEmpty() }.getOrDefault("")
    }

    private fun systemDarkOf(context: Context): Boolean =
        (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES

    private var appContext: Context? = null
    private val saver = android.os.Handler(android.os.Looper.getMainLooper())
    private val pendingSave = Runnable {
        val ctx = appContext ?: return@Runnable
        runCatching {
            PreferenceManager.getDefaultSharedPreferences(ctx).edit().putString("theme_config", encode(config)).apply()
        }
    }

    fun update(context: Context, next: ThemeConfig) {
        config = next
        appContext = context.applicationContext
        active = resolveTheme(next, systemDarkOf(context)).config
        // memory updates now; the disk write is coalesced so a slider drag does not queue a prefs
        // flush per move (the Java controls read the same preference for their accent/card colours)
        saver.removeCallbacks(pendingSave)
        saver.postDelayed(pendingSave, 350)
    }

    /** Applies [transform] to the current config and saves the result - the one safe way to write a theme change. */
    fun modify(context: Context, transform: (ThemeConfig) -> ThemeConfig) = update(context, transform(config))

    /** The user's saved presets, from the theme_custom_presets preference (a JSON array of name+config). */
    fun savedPresets(context: Context): List<ThemePreset> {
        val raw = runCatching { PreferenceManager.getDefaultSharedPreferences(context).getString("theme_custom_presets", null) }.getOrNull() ?: return emptyList()
        val array = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull { i ->
            val entry = array.optJSONObject(i) ?: return@mapNotNull null
            val name = entry.optString("name").ifBlank { return@mapNotNull null }
            val cfg = runCatching { decode(entry.getJSONObject("config")) }.getOrNull() ?: return@mapNotNull null
            ThemePreset(name, cfg.copy(preset = name))
        }
    }

    fun savePreset(context: Context, name: String, config: ThemeConfig) {
        val clean = name.trim().ifBlank { return }
        lastPresetName = clean
        runCatching { PreferenceManager.getDefaultSharedPreferences(context).edit().putString("theme_last_preset", clean).apply() }
        val kept = savedPresets(context).filter { it.name != clean }
        // a saved theme carries its own copy of the background picture, so it survives the original being replaced/deleted
        var stored = config.copy(preset = clean, backgroundImagePath = "", adaptColorsFromBackground = false)
        val source = config.backgroundImagePath.takeIf { it.isNotBlank() }?.let { File(it) }
        if (source != null && source.isFile) {
            val dir = File(context.filesDir, "theme_presets").apply { mkdirs() }
            val dest = File(dir, clean.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".img")
            // re-saving the preset whose picture is already applied: source IS dest - truncating it first would wipe the picture
            if (source.absolutePath == dest.absolutePath) {
                stored = stored.copy(backgroundImagePath = dest.absolutePath)
            } else if (runCatching { source.inputStream().use { input -> dest.outputStream().use { input.copyTo(it) } }; dest.isFile && dest.length() > 0 }.getOrDefault(false)) {
                stored = stored.copy(backgroundImagePath = dest.absolutePath)
            }
        }
        val entry = JSONObject().put("name", clean).put("config", encodeObj(stored))
        val array = org.json.JSONArray().put(entry)
        kept.forEach { array.put(JSONObject().put("name", it.name).put("config", encodeObj(it.config))) }
        runCatching { PreferenceManager.getDefaultSharedPreferences(context).edit().putString("theme_custom_presets", array.toString()).apply() }
    }

    fun deletePreset(context: Context, name: String) {
        val array = org.json.JSONArray()
        savedPresets(context).filter { it.name == name }.forEach { saved ->
            saved.config.backgroundImagePath.takeIf { it.contains("theme_presets") }?.let { runCatching { File(it).delete() } }
        }
        savedPresets(context).filter { it.name != name }.forEach {
            array.put(JSONObject().put("name", it.name).put("config", encodeObj(it.config)))
        }
        runCatching { PreferenceManager.getDefaultSharedPreferences(context).edit().putString("theme_custom_presets", array.toString()).apply() }
    }

    /** One theme as JSON for theme.json inside the exported zip (the picture travels as its own entry). */
    fun exportJson(config: ThemeConfig): String =
        JSONObject().put("app", "larpcore-theme").put("version", 1).put("name", config.preset)
            .put("config", encodeObj(config.copy(backgroundImagePath = "", adaptColorsFromBackground = false))).toString()

    /** Themes from exported JSON: a single exported theme (with its embedded picture, if any), a bare
     * config, or a bundle with a presets array. Each result pairs the preset with its base64 picture. */
    fun importJsonDetailed(text: String): List<Pair<ThemePreset, String?>> {
        val root = runCatching { JSONObject(text.trim()) }.getOrNull() ?: return emptyList()
        if (root.optString("app") != "larpcore-theme") return emptyList()
        val out = mutableListOf<Pair<ThemePreset, String?>>()
        if (root.has("presets")) {
            val array = root.optJSONArray("presets") ?: org.json.JSONArray()
            for (i in 0 until array.length()) {
                val entry = array.optJSONObject(i) ?: continue
                val name = entry.optString("name").ifBlank { "Imported theme" }
                val cfg = runCatching { decode(entry.optJSONObject("config") ?: entry) }.getOrNull() ?: continue
                out += ThemePreset(name, cfg.copy(preset = name)) to entry.optString("backgroundImageBase64").ifBlank { null }
            }
        } else {
            val cfgObject = root.optJSONObject("config") ?: root
            val name = root.optString("name").ifBlank { cfgObject.optString("preset", "Imported theme") }.ifBlank { "Imported theme" }
            runCatching { decode(cfgObject) }.getOrNull()?.let {
                out += ThemePreset(name, it.copy(preset = name)) to root.optString("backgroundImageBase64").ifBlank { null }
            }
        }
        return out
    }

    fun importJson(text: String): List<ThemePreset> = importJsonDetailed(text).map { it.first }

    fun applyPreset(context: Context, preset: ThemePreset) {
        lastPresetName = preset.name
        runCatching { PreferenceManager.getDefaultSharedPreferences(context).edit().putString("theme_last_preset", preset.name).apply() }
        // a preset carrying its own picture uses it; a picture-less one (built-ins) keeps the current picture on
        val path = preset.config.backgroundImagePath.ifBlank { config.backgroundImagePath }
        update(context, preset.config.copy(backgroundImagePath = path))
    }

    private fun encode(c: ThemeConfig): String = encodeObj(c).toString()

    private fun encodeObj(c: ThemeConfig): JSONObject = JSONObject().apply {
        put("preset", c.preset); put("accent", c.accent); put("background", c.background); put("card", c.card)
        put("liquidGlass", c.liquidGlass); put("swipeableTabBar", c.swipeableTabBar); put("tabBarGlow", c.tabBarGlow)
        put("glassBlurDp", c.glassBlurDp.toDouble()); put("glassTintAlpha", c.glassTintAlpha.toDouble())
        put("glassHighlight", c.glassHighlight.toDouble()); put("tabCornerDp", c.tabCornerDp.toDouble())
        put("tabSizeScale", c.tabSizeScale.toDouble()); put("tabMarginDp", c.tabMarginDp.toDouble())
        put("tabIndicatorAlpha", c.tabIndicatorAlpha.toDouble())
        put("customPillColor", c.customPillColor); put("pillColor", c.pillColor)
        put("pillStyle", c.pillStyle); put("pillColorMode", c.pillColorMode)
        put("pillGlow", c.pillGlow); put("pillStretch", c.pillStretch.toDouble())
        put("customBackground", c.customBackground); put("backgroundImagePath", c.backgroundImagePath)
        put("gradientBackground", c.gradientBackground); put("backgroundDim", c.backgroundDim.toDouble()); put("adaptColorsFromBackground", c.adaptColorsFromBackground)
        put("backgroundBlurDp", c.backgroundBlurDp.toDouble()); put("backgroundZoom", c.backgroundZoom.toDouble())
        put("themedCards", c.themedCards); put("cardOpacity", c.cardOpacity.toDouble())
        put("cardBlur", c.cardBlur); put("cardBlurDp", c.cardBlurDp.toDouble())
        put("customTextColor", c.customTextColor); put("textColor", c.textColor)
        put("customHeadingColor", c.customHeadingColor); put("headingColor", c.headingColor)
        put("motionBlur", c.motionBlur); put("motionBlurAmount", c.motionBlurAmount.toDouble())
        put("material3", c.material3); put("material3Seed", c.material3Seed); put("material3Mode", c.material3Mode)
        put("material3Style", c.material3Style); put("material3AutoBackground", c.material3AutoBackground)
        put("material3Background", c.material3Background); put("glassPreset", c.glassPreset)
    }

    private fun decode(o: JSONObject): ThemeConfig {
        val d = ThemeConfig()
        fun long(key: String, fallback: Long) = if (o.has(key)) o.optLong(key, fallback) else fallback
        fun bool(key: String, fallback: Boolean) = if (o.has(key)) o.optBoolean(key, fallback) else fallback
        fun float(key: String, fallback: Float) = if (o.has(key)) o.optDouble(key, fallback.toDouble()).toFloat() else fallback
        return ThemeConfig(
            preset = o.optString("preset", d.preset),
            accent = long("accent", d.accent), background = long("background", d.background), card = long("card", d.card),
            liquidGlass = bool("liquidGlass", d.liquidGlass), swipeableTabBar = bool("swipeableTabBar", d.swipeableTabBar),
            tabBarGlow = bool("tabBarGlow", d.tabBarGlow),
            glassBlurDp = float("glassBlurDp", d.glassBlurDp), glassTintAlpha = float("glassTintAlpha", d.glassTintAlpha),
            glassHighlight = float("glassHighlight", d.glassHighlight), tabCornerDp = float("tabCornerDp", d.tabCornerDp),
            tabSizeScale = float("tabSizeScale", d.tabSizeScale), tabMarginDp = float("tabMarginDp", d.tabMarginDp),
            tabIndicatorAlpha = float("tabIndicatorAlpha", d.tabIndicatorAlpha),
            customPillColor = bool("customPillColor", d.customPillColor), pillColor = long("pillColor", d.pillColor),
            pillStyle = o.optString("pillStyle", d.pillStyle),
            pillColorMode = if (o.has("pillColorMode")) o.optString("pillColorMode", d.pillColorMode) else if (bool("customPillColor", d.customPillColor)) "Custom" else d.pillColorMode,
            pillGlow = bool("pillGlow", d.pillGlow), pillStretch = float("pillStretch", d.pillStretch),
            customBackground = bool("customBackground", d.customBackground),
            backgroundImagePath = o.optString("backgroundImagePath", d.backgroundImagePath),
            gradientBackground = bool("gradientBackground", d.gradientBackground),
            backgroundDim = float("backgroundDim", d.backgroundDim), backgroundBlurDp = float("backgroundBlurDp", d.backgroundBlurDp),
            backgroundZoom = float("backgroundZoom", d.backgroundZoom),
            adaptColorsFromBackground = bool("adaptColorsFromBackground", d.adaptColorsFromBackground),
            themedCards = bool("themedCards", d.themedCards), cardOpacity = float("cardOpacity", d.cardOpacity),
            cardBlur = bool("cardBlur", d.cardBlur), cardBlurDp = float("cardBlurDp", d.cardBlurDp),
            customTextColor = bool("customTextColor", d.customTextColor), textColor = long("textColor", d.textColor),
            customHeadingColor = bool("customHeadingColor", d.customHeadingColor), headingColor = long("headingColor", d.headingColor),
            motionBlur = bool("motionBlur", d.motionBlur), motionBlurAmount = float("motionBlurAmount", d.motionBlurAmount),
            material3 = bool("material3", d.material3), material3Seed = long("material3Seed", d.material3Seed),
            material3Mode = o.optString("material3Mode", d.material3Mode).takeIf { it == "System" || it == "Light" || it == "Dark" } ?: d.material3Mode,
            material3Style = o.optString("material3Style", d.material3Style).takeIf { it in Material3PaletteStyles } ?: d.material3Style,
            material3AutoBackground = bool("material3AutoBackground", d.material3AutoBackground),
            material3Background = long("material3Background", d.material3Background),
            glassPreset = o.optString("glassPreset", d.glassPreset).ifBlank { d.glassPreset },
        )
    }
}

/** Colours taken from a picture: a vivid accent, and the picture's overall tone darkened into a background and a card. */
private data class AdaptedColors(val accent: Long, val background: Long, val card: Long)

/**
 * Downsamples the picture and buckets its pixels (4 bits a channel), then reads a palette off the buckets:
 * the accent is the *weighted average hue* of every saturated, visible colour in the picture - not whichever
 * single bucket happens to spike, which made the old result jump to some small bright detail. Crushed-black
 * pixels (letterbox bars, deep shadow) are skipped so they cannot drag the tone muddy. Off the UI thread.
 */
private fun extractAdaptedColors(path: String): AdaptedColors? {
    val file = File(path)
    if (!file.isFile) return null
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(path, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 256) sample *= 2
    val decoded = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val side = 96
    val scaled = Bitmap.createScaledBitmap(decoded, side, side, true)
    if (scaled !== decoded) decoded.recycle()
    val pixels = IntArray(side * side)
    scaled.getPixels(pixels, 0, side, 0, 0, side, side)
    scaled.recycle()
    val buckets = HashMap<Int, IntArray>()
    var sumR = 0L; var sumG = 0L; var sumB = 0L; var count = 0L
    for (px in pixels) {
        if (android.graphics.Color.alpha(px) < 128) continue
        val r = android.graphics.Color.red(px); val g = android.graphics.Color.green(px); val b = android.graphics.Color.blue(px)
        val hi = maxOf(r, g, b)
        if (hi < 10) continue
        sumR += r; sumG += g; sumB += b; count++
        val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
        val acc = buckets.getOrPut(key) { IntArray(4) }
        acc[0]++; acc[1] += r; acc[2] += g; acc[3] += b
    }
    if (count == 0L || buckets.isEmpty()) return null
    val overall = intArrayOf((sumR / count).toInt(), (sumG / count).toInt(), (sumB / count).toInt())
    // weighted circular hue of the saturated, clearly visible buckets
    var sinSum = 0.0; var cosSum = 0.0; var satWeighted = 0.0; var valWeighted = 0.0; var weight = 0.0
    val hsv = FloatArray(3)
    for (acc in buckets.values) {
        val r = acc[1] / acc[0]; val g = acc[2] / acc[0]; val b = acc[3] / acc[0]
        android.graphics.Color.RGBToHSV(r, g, b, hsv)
        if (hsv[1] < 0.18f || hsv[2] < 0.12f || hsv[2] > 0.96f) continue
        val w = acc[0] * hsv[1]
        val rad = Math.toRadians(hsv[0].toDouble())
        sinSum += w * kotlin.math.sin(rad); cosSum += w * kotlin.math.cos(rad)
        satWeighted += w * hsv[1]; valWeighted += w * hsv[2]; weight += w
    }
    val accent = if (weight > 0.0) {
        val hue = Math.toDegrees(kotlin.math.atan2(sinSum, cosSum)).toFloat().let { if (it < 0f) it + 360f else it }
        val sat = (satWeighted / weight).toFloat().coerceIn(0.38f, 0.78f)
        val value = (valWeighted / weight).toFloat().coerceIn(0.55f, 0.82f)
        hsvToColor(hue, sat, value)
    } else {
        android.graphics.Color.RGBToHSV(overall[0], overall[1], overall[2], hsv)
        hsv[1] = maxOf(hsv[1], 0.45f); hsv[2] = hsv[2].coerceIn(0.55f, 0.82f)
        hsvToColor(hsv[0], hsv[1], hsv[2])
    }
    fun tinted(target: Int): Long {
        val hi = maxOf(overall[0], overall[1], overall[2]).toFloat()
        val f = if (hi <= 0f) 0f else (target / hi).coerceAtMost(1f)
        return argbOf(Color(overall[0] * f / 255f, overall[1] * f / 255f, overall[2] * f / 255f))
    }
    return AdaptedColors(argbOf(accent), tinted(24), tinted(44))
}

/** Shows the chosen background picture or gradient behind everything. The stock star sky is kept when neither is on. */
@Composable
fun ThemeBackground(config: ThemeConfig) {
    val context = LocalContext.current
    val file = remember(config.backgroundImagePath) { config.backgroundImagePath.takeIf { it.isNotBlank() }?.let { File(it) }?.takeIf { it.isFile } }
    val blurred = config.backgroundBlurDp > 0f
    val request = remember(file, blurred) {
        file?.let {
            val builder = ImageRequest.Builder(context).data(it)
                .memoryCacheKey(it.absolutePath + "_" + it.lastModified())
                .diskCacheKey(it.absolutePath + "_" + it.lastModified())
                .crossfade(300)
            if (blurred) {
                // under a blur nobody can tell half resolution from full, but the bitmap is a quarter the size
                val metrics = context.resources.displayMetrics
                builder.size(maxOf(1, metrics.widthPixels / 2), maxOf(1, metrics.heightPixels / 2)).scale(coil.size.Scale.FIT)
            }
            builder.build()
        }
    }
    when {
        config.material3 && !(config.customBackground && file != null && request != null) ->
            Box(Modifier.fillMaxSize().background(config.backgroundColor))
        config.customBackground && file != null && request != null -> {
            AsyncImage(
                model = request, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
                    .graphicsLayer { scaleX = config.backgroundZoom; scaleY = config.backgroundZoom }
                    .blur(config.backgroundBlurDp.dp),
            )
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = config.backgroundDim)))
        }
        config.gradientBackground -> Box(
            Modifier.fillMaxSize().background(
                Brush.verticalGradient(
                    listOf(config.backgroundColor.lightened(0.10f), config.backgroundColor, config.accentColor.copy(alpha = 0.22f)),
                ),
            ),
        )
    }
}

/**
 * Motion blur for the whole UI: while the screen or tab changes, the page is briefly smeared and settles.
 * A no-op where the toggle is off, and (inside [blur]) before Android 12.
 */
@Composable
fun Modifier.motionBlurred(key: Any?): Modifier {
    val config = LocalTheme.current
    if (config.material3 || !config.motionBlur || config.motionBlurAmount <= 0.01f) return this
    val anim = remember { Animatable(0f) }
    LaunchedEffect(key, config.motionBlurAmount) {
        anim.snapTo(config.motionBlurAmount)
        anim.animateTo(0f, tween(380))
    }
    val radius = anim.value
    return if (radius < 0.4f) this else this.blur(radius.dp)
}

// ---------------------------------------------------------------------------
// The settings page
// ---------------------------------------------------------------------------

@Composable
private fun SliderRow(
    title: String, value: Float, range: ClosedFloatingPointRange<Float>, display: String,
    enabled: Boolean = true, onChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).graphicsLayer { alpha = if (enabled) 1f else 0.45f }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
            Text(display, color = InkSoft, style = MaterialTheme.typography.bodyMedium)
        }
        GlassSlider(value, onChange, Modifier.fillMaxWidth(), range, enabled = enabled)
    }
}

@Composable
private fun ToggleRow(title: String, detail: String?, icon: androidx.compose.ui.graphics.vector.ImageVector, value: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    SettingRow(title, detail = detail, icon = icon, enabled = enabled, trailing = { Toggle(value, enabled = enabled) { onChange(it) } })
}

private val QuickColors = listOf(
    0xFFFFAD66, 0xFFFF8A5C, 0xFFF9A8D4, 0xFF7DD3FC, 0xFF2DD4BF, 0xFF86C98A, 0xFFE8E8EC, 0xFFFF7B72,
)

/** One colour, by hue/saturation/value sliders, a strip of quick swatches and a hex field. */
@Composable
private fun ColorPicker(title: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, onChange: (Color) -> Unit) {
    // HSV is kept locally while dragging: re-deriving it from the stored 8-bit colour on every move made
    // hue jump around at low saturation/value. An outside change (preset, swatch, hex, adapted colours)
    // is detected because it is not the colour this picker last emitted, and re-syncs the sliders.
    val derived = remember(color) {
        FloatArray(3).also { android.graphics.Color.RGBToHSV((color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt(), it) }
    }
    var localHsv by remember { mutableStateOf<FloatArray?>(null) }
    var lastEmitted by remember { mutableStateOf<Color?>(null) }
    val hsv = if (color == lastEmitted && localHsv != null) localHsv!! else derived
    fun emit(h: Float, s: Float, v: Float) {
        val next = hsvToColor(h, s, v)
        localHsv = floatArrayOf(h, s, v)
        // compare against the colour as it comes back from storage (8-bit bytes), not the float original:
        // truncating on save shifted channels by a step, the equality then failed mid-drag, and the sliders
        // fell back to re-derived HSV - very jumpy on dark colours like the card colour
        lastEmitted = Color(argbOf(next.copy(alpha = 1f)))
        onChange(next)
    }
    val hex = "%02X%02X%02X".format((color.red * 255).toInt(), (color.green * 255).toInt(), (color.blue * 255).toInt())
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(CircleShape).background(color).border(1.dp, Color(0x33FFFFFF), CircleShape))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Ink, style = MaterialTheme.typography.bodyLarge, maxLines = 1)
                Text("#$hex", color = InkFaint, style = MaterialTheme.typography.bodySmall)
            }
            Icon(icon, null, Modifier.size(20.dp), tint = InkSoft)
        }
        Spacer(Modifier.height(6.dp))
        Text("Hue", color = InkFaint, style = MaterialTheme.typography.bodySmall)
        GlassSlider(hsv[0], { emit(it, hsv[1], hsv[2]) }, Modifier.fillMaxWidth(), 0f..360f)
        Text("Saturation", color = InkFaint, style = MaterialTheme.typography.bodySmall)
        GlassSlider(hsv[1], { emit(hsv[0], it, hsv[2]) }, Modifier.fillMaxWidth(), 0f..1f)
        Text("Brightness", color = InkFaint, style = MaterialTheme.typography.bodySmall)
        GlassSlider(hsv[2], { emit(hsv[0], hsv[1], it) }, Modifier.fillMaxWidth(), 0f..1f)
        Spacer(Modifier.height(4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickColors.forEach { argb ->
                val c = Color(argb)
                Box(
                    Modifier.size(30.dp).clip(CircleShape).background(c)
                        .border(if (c == color.copy(alpha = 1f)) 2.dp else 1.dp, if (c == color.copy(alpha = 1f)) Color.White else Color(0x33FFFFFF), CircleShape)
                        .clickable { onChange(c) },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        var typed by remember(hex) { mutableStateOf(hex) }
        GlassField(
            value = typed,
            onChange = { raw ->
                typed = raw.filter { it.isDigit() || it.lowercaseChar() in 'a'..'f' }.uppercase().take(6)
                if (typed.length == 6) runCatching { onChange(Color(android.graphics.Color.parseColor("#$typed"))) }
            },
            hint = "Hex, e.g. FFAD66",
        )
    }
}

/** One of the two primary appearance modes. */
@Composable
private fun ModeCard(title: String, detail: String, selected: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier = Modifier, onPick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(20.dp))
            .background(if (selected) Amber.copy(alpha = 0.16f) else SurfaceInk.copy(alpha = 0.07f))
            .border(1.5.dp, if (selected) Amber else SurfaceInk.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
            .clickable { onPick() }.padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(20.dp), tint = if (selected) Amber else InkSoft)
            Spacer(Modifier.width(8.dp))
            Text(title, Modifier.weight(1f), color = Ink, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            if (selected) Icon(Icons.Check, "Active", Modifier.size(18.dp), tint = Amber)
        }
        Text(detail, color = InkFaint, style = MaterialTheme.typography.bodySmall)
    }
}

/** A preset as a little preview: its background, its accent and the floating bar it would give. */
@Composable
private fun PresetCard(preset: ThemePreset, selected: Boolean, onDelete: (() -> Unit)? = null, onPick: () -> Unit) {
    val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
    val c = remember(preset.config, systemDark) { resolveTheme(preset.config, systemDark).config }
    Box {
    Column(
        Modifier.width(132.dp).clip(RoundedCornerShape(20.dp))
            .background(if (selected) c.accentColor.copy(alpha = 0.18f) else SurfaceInk.copy(alpha = 0.08f))
            .border(1.dp, if (selected) c.accentColor else Color(0x24FFFFFF), RoundedCornerShape(20.dp))
            .clickable { onPick() }.padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(14.dp)).background(c.backgroundColor)) {
            Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).width(74.dp).height(16.dp)
                    .clip(CircleShape).background(c.cardColor).border(1.dp, Color.White.copy(alpha = 0.25f * c.glassHighlight + 0.08f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(c.accentColor))
            }
        }
        Text(preset.name, color = Ink, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        Text(if (selected) "Active" else "Tap to use", color = if (selected) c.accentColor else InkFaint, style = MaterialTheme.typography.bodySmall)
    }
    if (onDelete != null) Icon(
        Icons.Trash, "Delete ${preset.name}",
        Modifier.align(Alignment.TopEnd).padding(4.dp).size(30.dp).clip(CircleShape).background(Ink.copy(alpha = 0.12f)).clickable { onDelete() }.padding(7.dp),
        tint = Danger,
    )
    }
}

@Composable
private fun RoleSwatch(label: String, background: Color, foreground: Color, modifier: Modifier = Modifier) {
    Box(
        modifier.height(42.dp).clip(RoundedCornerShape(12.dp)).background(background)
            .border(1.dp, foreground.copy(alpha = 0.18f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground, style = MaterialTheme.typography.labelMedium, maxLines = 1)
    }
}

/** The Material 3 roles as they are currently drawn, so a seed change is visible at a glance. */
@Composable
private fun Material3RolePreview(modifier: Modifier = Modifier) {
    val s = MaterialTheme.colorScheme
    Column(modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoleSwatch("Primary", s.primary, s.onPrimary, Modifier.weight(1f))
            RoleSwatch("Secondary", s.secondary, s.onSecondary, Modifier.weight(1f))
            RoleSwatch("Tertiary", s.tertiary, s.onTertiary, Modifier.weight(1f))
            RoleSwatch("Error", s.error, s.onError, Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoleSwatch("Surface", s.surface, s.onSurface, Modifier.weight(1f))
            RoleSwatch("Container", s.primaryContainer, s.onPrimaryContainer, Modifier.weight(1f))
            RoleSwatch("Outline", s.outlineVariant, s.onSurfaceVariant, Modifier.weight(1f))
            RoleSwatch("Inverse", s.inverseSurface, s.inverseOnSurface, Modifier.weight(1f))
        }
    }
}

/** Settings → Theme and appearance: presets, custom colours, the floating bar, the background, cards and motion blur. */
@Composable
fun ThemeSettingsScreen(model: LibraryViewModel, host: Host) {
    val context = LocalContext.current
    val config = ThemeStore.config
    fun update(next: ThemeConfig) = ThemeStore.update(context.applicationContext, next)
    // every write transforms the *latest* config, never a copy captured when a lambda was composed:
    // a stale copy silently reverted everything changed since (the motion-blur toggle resetting themes)
    fun patch(fromAdapt: Boolean = false, transform: (ThemeConfig) -> ThemeConfig) = ThemeStore.modify(context.applicationContext) { cfg ->
        val next = transform(cfg).asCustom()
        // manual changes turn adapt off (so a later re-entry cannot re-extract over them), but the toggle
        // that turns adapt on is itself a manual change - let that one transition through
        if (fromAdapt || (next.adaptColorsFromBackground && !cfg.adaptColorsFromBackground)) next
        else next.copy(adaptColorsFromBackground = false)
    }

    var confirmReset by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var savedPresets by remember { mutableStateOf(ThemeStore.savedPresets(context)) }
    val scope = rememberCoroutineScope()
    fun refreshSaved() { savedPresets = ThemeStore.savedPresets(context) }
    fun importFrom(text: String?, imageFile: File? = null) {
        val imported = text?.let { ThemeStore.importJsonDetailed(it) }.orEmpty()
        if (imported.isEmpty()) {
            model.message = "No theme JSON found there"
            return
        }
        scope.launch(Dispatchers.IO) {
            val names = mutableListOf<String>()
            for ((preset, imageBase64) in imported) {
                var cfg = preset.config
                if (imageFile != null && imageFile.isFile) {
                    cfg = cfg.copy(customBackground = true, backgroundImagePath = imageFile.absolutePath)
                } else if (!imageBase64.isNullOrBlank()) {
                    val bytes = runCatching { android.util.Base64.decode(imageBase64, android.util.Base64.DEFAULT) }.getOrNull()
                    if (bytes != null) {
                        val dest = File(context.filesDir, "theme_background_${System.currentTimeMillis()}.img")
                        if (runCatching { dest.writeBytes(bytes); dest.isFile }.getOrDefault(false)) {
                            cfg = cfg.copy(customBackground = true, backgroundImagePath = dest.absolutePath)
                        }
                    }
                }
                ThemeStore.savePreset(context, preset.name, cfg)
                names += preset.name
            }
            withContext(Dispatchers.Main) {
                refreshSaved()
                model.message = if (names.size == 1) "Imported theme ${names[0]}" else "Imported ${names.size} themes"
            }
        }
    }
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            // a fresh filename every pick: reusing one path let the image loader serve its stale cached bitmap
            val dest = File(context.filesDir, "theme_background_${System.currentTimeMillis()}.img")
            scope.launch(Dispatchers.IO) {
                val ok = runCatching { context.contentResolver.openInputStream(uri)?.use { input -> dest.outputStream().use { input.copyTo(it) } } != null && dest.length() > 0 }.getOrDefault(false)
                if (ok) {
                    withContext(Dispatchers.Main) {
                        val latest = ThemeStore.config
                        latest.backgroundImagePath.takeIf { it.contains("theme_background_") && it != dest.absolutePath }?.let { runCatching { File(it).delete() } }
                        patch { it.copy(customBackground = true, backgroundImagePath = dest.absolutePath) }
                    }
                } else dest.delete()
            }
        }
    }

    // adapting colours from the picture: runs when the switch goes on or a new picture is chosen
    LaunchedEffect(config.adaptColorsFromBackground, config.backgroundImagePath) {
        if (config.adaptColorsFromBackground && config.backgroundImagePath.isNotBlank()) {
            val adapted = withContext(Dispatchers.IO) { extractAdaptedColors(config.backgroundImagePath) }
            if (adapted != null) patch(fromAdapt = true) { it.copy(accent = adapted.accent, background = adapted.background, card = adapted.card) }
        }
    }

    val list = rememberLazyListState()
    val screen = LocalScreenful.current
    val safe = WindowInsets.safeDrawing.asPaddingValues()
    val direction = LocalLayoutDirection.current
    val page = PaddingValues(
        start = safe.calculateStartPadding(direction) + screen.gutter, end = safe.calculateEndPadding(direction) + screen.gutter,
        top = safe.calculateTopPadding() + 10.dp, bottom = safe.calculateBottomPadding() + 16.dp,
    )
    val wide = Modifier.widthIn(max = 620.dp)

    PinnedPage(page, scrolled = { list.canScrollBackward }, header = { ScreenTitle("Theme and appearance", modifier = wide, onBack = { model.back() }) }) { inner ->
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = inner, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
            item {
                SettingsGroup("Appearance mode", wide) {
                    Text(
                        "Choose the whole design language. Material 3 is a true Material 3 layout and colour scheme; Glass unlocks Orion's glass themes and customisations.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                    )
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        ModeCard(
                            "Material 3", "Tonal colour roles, M3 components and surfaces", config.material3, Icons.Layers, Modifier.weight(1f),
                        ) {
                            if (!config.material3) update(config.copy(material3 = true, glassPreset = config.preset, preset = "Material 3"))
                        }
                        ModeCard(
                            "Glass mode", "Floating glass dock, blur, presets and full customisation", !config.material3, Icons.Drop, Modifier.weight(1f),
                        ) {
                            if (config.material3) update(config.copy(material3 = false, preset = config.glassPreset.ifBlank { "Midnight Ocean" }))
                        }
                    }
                }
            }
            if (config.material3) {
                item {
                    SettingsGroup("Material 3", wide) {
                        Text(
                            "One seed colour generates the complete Material 3 scheme: primary, secondary, tertiary, surfaces, containers, outlines and error colours, with matching on-colours. Light and dark each get their own tonal roles.",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                        )
                        ColorPicker("Seed color", Icons.Palette, Color(config.material3Seed)) { patch { cfg -> cfg.copy(material3Seed = argbOf(it.copy(alpha = 1f))) } }
                        Material3RolePreview(Modifier.fillMaxWidth())
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text("Appearance", color = Ink, style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(8.dp))
                            val modes = listOf("System", "Light", "Dark")
                            Segmented(modes, modes.indexOf(config.material3Mode).coerceAtLeast(0), Modifier.fillMaxWidth()) { index ->
                                patch { cfg -> cfg.copy(material3Mode = modes[index]) }
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text("Palette style", color = Ink, style = MaterialTheme.typography.bodyLarge)
                            Text("How Material 3 derives the tonal roles from the seed.", color = InkFaint, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Segmented(Material3PaletteStyles, Material3PaletteStyles.indexOf(config.material3Style).coerceAtLeast(0), Modifier.fillMaxWidth()) { index ->
                                patch { cfg -> cfg.copy(material3Style = Material3PaletteStyles[index]) }
                            }
                        }
                    }
                }
                item {
                    SettingsGroup("Background", wide) {
                        ToggleRow("Automatic background", "Uses the generated Material 3 surface colour as the page background", Icons.Layers, config.material3AutoBackground) { patch { cfg -> cfg.copy(material3AutoBackground = it) } }
                        if (!config.material3AutoBackground) {
                            ColorPicker("Background", Icons.Picture, Color(config.material3Background)) { patch { cfg -> cfg.copy(material3Background = argbOf(it.copy(alpha = 1f)), material3AutoBackground = false) } }
                        }
                        ToggleRow("Custom background picture", if (config.backgroundImagePath.isBlank()) "Your picture, behind everything" else "Your picture is chosen", Icons.Picture, config.customBackground) { patch { cfg -> cfg.copy(customBackground = it) } }
                        SettingRow("Choose a picture", detail = "Replaces the Material background while the switch above is on", icon = Icons.Picture, onClick = { imagePicker.launch("image/*") })
                        if (config.customBackground) {
                            SliderRow("Dim", config.backgroundDim, 0f..0.95f, "${(config.backgroundDim * 100).toInt()}%") { patch { cfg -> cfg.copy(backgroundDim = it) } }
                            SliderRow("Blur", config.backgroundBlurDp, 0f..40f, "${config.backgroundBlurDp.toInt()} dp") { patch { cfg -> cfg.copy(backgroundBlurDp = it) } }
                            SliderRow("Zoom", config.backgroundZoom, 1f..2.5f, "${(config.backgroundZoom * 100).toInt()}%") { patch { cfg -> cfg.copy(backgroundZoom = it) } }
                            SettingRow("Remove picture", icon = Icons.Trash, onClick = {
                                config.backgroundImagePath.takeIf { it.contains("theme_background_") }?.let { runCatching { File(it).delete() } }
                                patch { cfg -> cfg.copy(customBackground = false, backgroundImagePath = "") }
                            })
                        }
                    }
                }
            } else {
                item {
                    SettingsGroup("Theme presets", wide) {
                        Text(
                            "A whole look in one tap. Changing anything below afterwards makes it Custom — your own mix.",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            ThemePresets.forEach { preset ->
                                PresetCard(preset, selected = config.preset == preset.name) { ThemeStore.applyPreset(context, preset) }
                            }
                        }
                        if (savedPresets.isNotEmpty()) {
                            Text(
                                "My themes",
                                Modifier.padding(start = 16.dp, top = 8.dp, bottom = 2.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                            )
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                savedPresets.forEach { preset ->
                                    PresetCard(
                                        preset, selected = config.preset == preset.name,
                                        onPick = { ThemeStore.applyPreset(context, preset) },
                                        onDelete = {
                                            ThemeStore.deletePreset(context, preset.name)
                                            refreshSaved()
                                            model.message = "Deleted theme ${preset.name}"
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    SettingsGroup("Colors", wide) {
                        Text(
                            "Accent drives buttons, sliders and the tab-bar pill. Background and card colors tint every surface.",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                        )
                        ColorPicker("Accent", Icons.Palette, config.accentColor) { patch { cfg -> cfg.copy(accent = argbOf(it.copy(alpha = 1f)))  } }
                        ColorPicker("Background", Icons.Picture, config.backgroundColor) { patch { cfg -> cfg.copy(background = argbOf(it.copy(alpha = 1f)))  } }
                        ColorPicker("Cards", Icons.Layers, config.cardColor.copy(alpha = 1f)) { patch { cfg -> cfg.copy(card = argbOf(it.copy(alpha = 1f)))  } }
                        ToggleRow("Custom text color", "Text everywhere uses your color instead of one picked for the cards", Icons.Lines, config.customTextColor) { patch { cfg -> cfg.copy(customTextColor = it)  } }
                        if (config.customTextColor) ColorPicker("Text", Icons.Lines, Color(config.textColor)) { patch { cfg -> cfg.copy(textColor = argbOf(it.copy(alpha = 1f)))  } }
                        ToggleRow("Custom heading color", "Page titles, section titles and dialog titles", Icons.Pencil, config.customHeadingColor) { patch { cfg -> cfg.copy(customHeadingColor = it)  } }
                        if (config.customHeadingColor) ColorPicker("Headings", Icons.Pencil, Color(config.headingColor)) { patch { cfg -> cfg.copy(headingColor = argbOf(it.copy(alpha = 1f)))  } }
                    }
                }
                item {
                    SettingsGroup("Liquid glass tab bar", wide) {
                        Text(
                            "Frosted-glass blur behind the floating tab bar, like Apple's Liquid Glass.",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                        )
                        ToggleRow("Liquid glass", "Blurs what passes behind the bar, like frosted glass", Icons.Drop, config.liquidGlass) { patch { cfg -> cfg.copy(liquidGlass = it)  } }
                        SliderRow("Glass blur", config.glassBlurDp, 0f..48f, "${config.glassBlurDp.toInt()} dp", config.liquidGlass) { patch { cfg -> cfg.copy(glassBlurDp = it)  } }
                        SliderRow("Glass tint", config.glassTintAlpha, 0f..0.95f, "${(config.glassTintAlpha * 100).toInt()}%", config.liquidGlass) { patch { cfg -> cfg.copy(glassTintAlpha = it)  } }
                        SliderRow("Edge highlight", config.glassHighlight, 0f..1f, "${(config.glassHighlight * 100).toInt()}%", config.liquidGlass) { patch { cfg -> cfg.copy(glassHighlight = it)  } }
                    }
                }
                item {
                    SettingsGroup("Tab bar", wide) {
                        ToggleRow("Swipeable tab bar", "Swipe the bar sideways to change tabs - in liquid glass and in solid", Icons.Stretch, config.swipeableTabBar) { patch { cfg -> cfg.copy(swipeableTabBar = it)  } }
                        ToggleRow("Glow", "A soft accent shadow under the bar and the add button", Icons.Sun, config.tabBarGlow) { patch { cfg -> cfg.copy(tabBarGlow = it)  } }
                        SliderRow("Corner radius", config.tabCornerDp, 6f..40f, "${config.tabCornerDp.toInt()} dp") { patch { cfg -> cfg.copy(tabCornerDp = it)  } }
                        SliderRow("Bar size", config.tabSizeScale, 0.8f..1.4f, "${(config.tabSizeScale * 100).toInt()}%") { patch { cfg -> cfg.copy(tabSizeScale = it)  } }
                        SliderRow("Bottom margin", config.tabMarginDp, 0f..44f, "${config.tabMarginDp.toInt()} dp") { patch { cfg -> cfg.copy(tabMarginDp = it)  } }
                        SliderRow("Pill background opacity", config.tabIndicatorAlpha, 0f..0.8f, "${(config.tabIndicatorAlpha * 100).toInt()}%") { patch { cfg -> cfg.copy(tabIndicatorAlpha = it)  } }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text("Pill style", color = Ink, style = MaterialTheme.typography.bodyLarge)
                            Text("Glass blurs behind the pill itself - it does not need the bar's liquid glass.", color = InkFaint, style = MaterialTheme.typography.bodySmall)
                            Spacer(Modifier.height(8.dp))
                            Segmented(listOf("Solid", "Glass", "Gradient", "Outline"), listOf("Solid", "Glass", "Gradient", "Outline").indexOf(config.pillStyle).coerceAtLeast(0), Modifier.fillMaxWidth()) { index ->
                                patch { cfg -> cfg.copy(pillStyle = listOf("Solid", "Glass", "Gradient", "Outline")[index]) }
                            }
                        }
                        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Text("Pill color source", color = Ink, style = MaterialTheme.typography.bodyLarge)
                            Spacer(Modifier.height(8.dp))
                            Segmented(listOf("Accent", "Custom", "White", "Black"), listOf("Accent", "Custom", "White", "Black").indexOf(config.pillColorMode).coerceAtLeast(0), Modifier.fillMaxWidth()) { index ->
                                val mode = listOf("Accent", "Custom", "White", "Black")[index]
                                patch { cfg -> cfg.copy(pillColorMode = mode, customPillColor = mode == "Custom", pillColor = if (mode == "Custom" && cfg.pillColorMode != "Custom") cfg.accent else cfg.pillColor) }
                            }
                        }
                        if (config.pillColorMode == "Custom") ColorPicker("Selection pill", Icons.Drop, Color(config.pillColor)) { patch { cfg -> cfg.copy(pillColor = argbOf(it.copy(alpha = 1f)))  } }
                        ToggleRow("Pill glow", "A soft shadow of the pill's own colour under it", Icons.Sun, config.pillGlow) { patch { cfg -> cfg.copy(pillGlow = it)  } }
                        SliderRow("Pill stretch", config.pillStretch, 0f..1f, "${(config.pillStretch * 100).toInt()}%") { patch { cfg -> cfg.copy(pillStretch = it)  } }
                    }
                }
                item {
                    SettingsGroup("Background wallpaper", wide) {
                        ToggleRow("Custom background picture", if (config.backgroundImagePath.isBlank()) "Your picture, behind everything" else "Your picture is chosen", Icons.Picture, config.customBackground) { patch { cfg -> cfg.copy(customBackground = it)  } }
                        SettingRow("Choose a picture", detail = "Replaces the star sky while the switch above is on", icon = Icons.Picture, onClick = { imagePicker.launch("image/*") })
                        if (config.customBackground) {
                            ToggleRow("Adapt colours from background", "Picks the accent and tinted background and cards from your picture", Icons.Palette, config.adaptColorsFromBackground) { patch { cfg -> cfg.copy(adaptColorsFromBackground = it)  } }
                            SliderRow("Dim", config.backgroundDim, 0f..0.95f, "${(config.backgroundDim * 100).toInt()}%") { patch { cfg -> cfg.copy(backgroundDim = it)  } }
                            SliderRow("Blur", config.backgroundBlurDp, 0f..40f, "${config.backgroundBlurDp.toInt()} dp") { patch { cfg -> cfg.copy(backgroundBlurDp = it)  } }
                            SliderRow("Zoom", config.backgroundZoom, 1f..2.5f, "${(config.backgroundZoom * 100).toInt()}%") { patch { cfg -> cfg.copy(backgroundZoom = it)  } }
                            SettingRow("Remove picture", icon = Icons.Trash, onClick = {
                                config.backgroundImagePath.takeIf { it.contains("theme_background_") }?.let { runCatching { File(it).delete() } }
                                patch { cfg -> cfg.copy(customBackground = false, backgroundImagePath = "") }
                            })
                        }
                        ToggleRow("Gradient background", "Your background colour melting into the accent, instead of the sky", Icons.Layers, config.gradientBackground && !config.customBackground) { patch { cfg -> cfg.copy(gradientBackground = it)  } }
                    }
                }
                item {
                    SettingsGroup("Cards and dialogs", wide) {
                        ToggleRow("Themed cards", "Cards take your card colour and opacity", Icons.Card, config.themedCards) { patch { cfg -> cfg.copy(themedCards = it)  } }
                        SliderRow("Card opacity", config.cardOpacity, 0.2f..1f, "${(config.cardOpacity * 100).toInt()}%", config.themedCards) { patch { cfg -> cfg.copy(cardOpacity = it)  } }
                        ToggleRow("Blur cards", "Frosted-glass blur behind option cards and dialogs - costs some GPU while scrolling", Icons.Drop, config.cardBlur) { patch { cfg -> cfg.copy(cardBlur = it)  } }
                        SliderRow("Card blur radius", config.cardBlurDp.coerceIn(0f, 24f), 0f..24f, "${config.cardBlurDp.coerceIn(0f, 24f).toInt()} dp", config.cardBlur) { patch { cfg -> cfg.copy(cardBlurDp = it)  } }
                    }
                }
            }
            item {
                val motionEnabled = !config.material3
                SettingsGroup("Motion blur", wide) {
                    ToggleRow(
                        "Motion blur",
                        if (config.material3) "Available in Glass mode — Material 3 uses standard motion" else "The whole UI smears briefly while screens and tabs change",
                        Icons.Bolt, config.motionBlur, enabled = motionEnabled,
                    ) { patch { cfg -> cfg.copy(motionBlur = it) } }
                    SliderRow("Blur intensity", config.motionBlurAmount, 0f..24f, "${config.motionBlurAmount.toInt()} dp", config.motionBlur && motionEnabled) { patch { cfg -> cfg.copy(motionBlurAmount = it) } }
                }
            }
            item {
                SettingsGroup("Theme backup and sharing", wide) {
                    Text(
                        "Presets, exported theme files and backups keep Material 3 seeds, palette styles, light/dark choice, backgrounds and glass settings together.",
                        Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = InkFaint, style = MaterialTheme.typography.bodySmall,
                    )
                    SettingRow("Save current theme", detail = "Keep this mix as a preset of your own", icon = Icons.Save, onClick = { saving = true })
                    SettingRow("Export current theme", detail = "Saves a .zip file with theme.json and your background picture", icon = Icons.Save, onClick = {
                        val exportName = config.preset.takeIf { it != "Custom" } ?: ThemeStore.lastPresetName.ifBlank { if (config.material3) "Material 3" else "My theme" }
                        val fileName = "theme-" + exportName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "theme" } + ".zip"
                        host.createFile(fileName) { uri ->
                            scope.launch(Dispatchers.IO) {
                                val ok = runCatching {
                                    val current = ThemeStore.config.copy(preset = exportName)
                                    context.contentResolver.openOutputStream(uri)?.use { out ->
                                        java.util.zip.ZipOutputStream(out).use { zip ->
                                            zip.putNextEntry(java.util.zip.ZipEntry("theme.json"))
                                            zip.write(ThemeStore.exportJson(current).toByteArray(Charsets.UTF_8))
                                            zip.closeEntry()
                                            val picture = current.backgroundImagePath.takeIf { it.isNotBlank() }?.let { File(it) }
                                            if (current.customBackground && picture != null && picture.isFile) {
                                                zip.putNextEntry(java.util.zip.ZipEntry("background." + picture.extension.ifBlank { "jpg" }))
                                                picture.inputStream().use { it.copyTo(zip) }
                                                zip.closeEntry()
                                            }
                                        }
                                    } != null
                                }.getOrDefault(false)
                                withContext(Dispatchers.Main) {
                                    val missedPicture = ThemeStore.config.customBackground &&
                                        ThemeStore.config.backgroundImagePath.takeIf { it.isNotBlank() }?.let { File(it).isFile } != true
                                    model.message = when {
                                        !ok -> "Could not save the theme file"
                                        missedPicture -> "Theme saved as $fileName (background picture was missing)"
                                        else -> "Theme saved as $fileName"
                                    }
                                }
                            }
                        }
                    })
                    SettingRow("Import theme", detail = "A theme .zip file on the phone, saved as your preset", icon = Icons.Download, onClick = {
                        host.pickFile { uri ->
                            val displayName = runCatching {
                                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                                    ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
                            }.getOrNull().orEmpty()
                            if (!displayName.endsWith(".zip", ignoreCase = true) && !displayName.endsWith(".otheme", ignoreCase = true)) {
                                model.message = "Not a theme file"
                                return@pickFile
                            }
                            scope.launch(Dispatchers.IO) {
                                var text: String? = null
                                var image: File? = null
                                runCatching {
                                    context.contentResolver.openInputStream(uri)?.use { raw ->
                                        val peekable = java.io.PushbackInputStream(raw, 4)
                                        val head = ByteArray(4)
                                        var read = 0
                                        while (read < 4) {
                                            val r = peekable.read(head, read, 4 - read)
                                            if (r < 0) break
                                            read += r
                                        }
                                        val isZip = read >= 2 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()
                                        if (isZip) {
                                            peekable.unread(head, 0, read)
                                            java.util.zip.ZipInputStream(peekable).use { zip ->
                                                var entry = zip.nextEntry
                                                while (entry != null) {
                                                    when {
                                                        entry.name == "theme.json" -> text = zip.readBytes().toString(Charsets.UTF_8)
                                                        entry.name.startsWith("background") -> {
                                                            val dest = File(context.filesDir, "theme_background_${System.currentTimeMillis()}." + entry.name.substringAfter('.', "jpg"))
                                                            dest.outputStream().use { zip.copyTo(it) }
                                                            if (dest.isFile && dest.length() > 0) image = dest
                                                        }
                                                    }
                                                    entry = zip.nextEntry
                                                }
                                            }
                                        } else {
                                            peekable.unread(head, 0, read)
                                            text = peekable.bufferedReader().readText()
                                        }
                                    }
                                }
                                val imageFile = image
                                val themeText = text
                                withContext(Dispatchers.Main) { importFrom(themeText, imageFile) }
                            }
                        }
                    })
                }
            }
            item {
                SettingsGroup("Reset theme", wide) {
                    SettingRow("Reset to default", detail = "Midnight Ocean glass: deep-sea background, teal accent, gradient sky", icon = Icons.Undo, onClick = { confirmReset = true })
                }
            }
        }
    }

    if (confirmReset) GlassDialog(
        "Reset the theme?", { confirmReset = false },
        actions = {
            ButtonRow {
                GlassButton("Cancel") { confirmReset = false }
                GlassButton("Reset", tint = Danger) {
                    confirmReset = false
                    ThemeStore.applyPreset(context, ThemePresets.first())
                }
            }
        },
    ) { SettingRow("Your picture stays chosen, but switched off", detail = "Presets, colours, glass and motion blur go back to the default (Midnight Ocean)", trailing = {}) }

    if (saving) TextDialog(
        "Save theme", if (config.preset != "Custom") config.preset else "", "Theme name", "Save", { saving = false },
    ) { name ->
        saving = false
        val before = ThemeStore.config
        val hadPicture = before.customBackground && before.backgroundImagePath.takeIf { it.isNotBlank() }?.let { File(it).isFile } == true
        ThemeStore.savePreset(context, name, ThemeStore.config)
        refreshSaved()
        val carried = savedPresets.firstOrNull { it.name == name.trim() }?.config?.backgroundImagePath?.isNotBlank() == true
        model.message = when {
            hadPicture && !carried -> "Saved theme ${name.trim()} (background picture could not be saved)"
            else -> "Saved theme ${name.trim()}"
        }
    }
}

internal fun argbOf(color: Color): Long =
    ((color.alpha * 255).toLong() shl 24) or ((color.red * 255).toLong() shl 16) or
        ((color.green * 255).toLong() shl 8) or (color.blue * 255).toLong()
