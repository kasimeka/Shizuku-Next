package moe.shizuku.manager.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.core.graphics.toColorInt
import androidx.core.view.WindowInsetsControllerCompat
import com.materialkolor.Contrast
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import com.materialkolor.rememberDynamicColorScheme
import moe.shizuku.manager.ShizukuSettings
import moe.shizuku.manager.utils.EnvironmentUtils

/** Shizuku brand indigo, matching the XML theme's primaryColor. */
private val BrandColor = Color(0xFF3F51B5)

/** The indigo seed used until the user chooses another accent. */
const val DEFAULT_ACCENT_COLOR = "#3F51B5"

/**
 * True while the pure black (AMOLED) scheme is in use. Cards and the page are the same colour in that scheme, so
 * surfaces need something else to stay visible see [moe.shizuku.manager.ui.component.SegmentedColumn].
 */
val LocalAmoledTheme = staticCompositionLocalOf { false }

/**
 * True on a television. A TV is driven by a remote's D-pad rather than a finger, so the few places that lay themselves
 * out for a thumb - the floating tab bar above all - read this and do something a remote can reach instead. Everything
 * else is the phone layout as it is.
 */
val LocalTelevision = staticCompositionLocalOf { false }

/**
 * True on a watch. The app is a phone layout, and a watch is roughly 226dp square, so this is also what tells the theme
 * to scale the whole Compose tree down instead of letting the fixed bars and five tabs take more width than the display
 * has. Screens can read it for the few places that need a smaller title or action row.
 */
val LocalWatch = staticCompositionLocalOf { false }

/** The logical width a phone layout is written for. A watch is below it, so it is scaled. */
private const val WATCH_TARGET_WIDTH_DP = 350f

/** Do not shrink so far that text stops being readable on the smallest watch. */
private const val WATCH_MIN_SCALE = 0.65f

/**
 * The state layers on a TV. With a remote, focus is the only cursor there is, and the stock focused layer - a tenth of
 * the content colour - is close to invisible from a sofa. Pressed and dragged stay as they are; only focus is raised to
 * something that can be seen across a room.
 */
// The replacement constructors take a focus style but no alpha, so there is no other way to raise the focused layer.
@Suppress("DEPRECATION")
private val TelevisionRipple =
    RippleConfiguration(
        rippleAlpha =
            RippleAlpha(
                draggedAlpha = 0.16f,
                focusedAlpha = 0.32f,
                hoveredAlpha = 0.08f,
                pressedAlpha = 0.10f,
            )
    )

/** The strongest text and outline roles, for the high contrast switch. */
private data class HighContrastRoles(
    val foreground: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
)

private val HighContrastDark =
    HighContrastRoles(
        foreground = Color.White,
        onSurfaceVariant = Color(0xFFE6E6E6),
        outline = Color(0xFFBDBDBD),
        outlineVariant = Color(0xFF8C8C8C),
    )

private val HighContrastLight =
    HighContrastRoles(
        foreground = Color.Black,
        onSurfaceVariant = Color(0xFF1A1A1A),
        outline = Color(0xFF3A3A3A),
        outlineVariant = Color(0xFF6B6B6B),
    )

/** How much of the dark scheme the pure black switch paints black. */
private enum class Blackness {
    Off,
    /** Every surface role, so cards and the page are one colour. */
    Full,
    /** Only the page, so dialogs and menus still read as raised surfaces. */
    BackgroundOnly,
}

/** Bumped when a theme preference changes so the theme re-reads the prefs. */
object ThemeState {
    var version by mutableIntStateOf(0)
        private set

    fun refresh() {
        version++
    }
}

@Composable
fun ShizukuTheme(content: @Composable () -> Unit) {
    // Read the counter so theme changes recompose the tree.
    ThemeState.version

    val alreadyWatch = LocalWatch.current
    val watch = remember { EnvironmentUtils.isWatch() }
    val density = watchDensity(scale = watch && !alreadyWatch)
    val prefs = ShizukuSettings.getPreferences()

    val darkTheme =
        when (ShizukuSettings.getNightMode()) {
            AppCompatDelegate.MODE_NIGHT_NO -> false
            AppCompatDelegate.MODE_NIGHT_YES -> true
            else -> isSystemInDarkTheme()
        }
    val blackness = readBlackness(prefs, darkTheme)
    val highContrast = prefs.getBoolean(ShizukuSettings.Keys.KEY_HIGH_CONTRAST, false)
    val colorScheme =
        baseColorScheme(prefs, darkTheme, blackness, highContrast).withBlackness(blackness).let {
            if (highContrast) it.withHighContrast(if (darkTheme) HighContrastDark else HighContrastLight) else it
        }

    SystemBarAppearance(darkTheme)

    val television = remember { EnvironmentUtils.isTelevision() }

    CompositionLocalProvider(
        LocalDensity provides density,
        LocalWatch provides (alreadyWatch || watch),
        LocalAmoledTheme provides (blackness != Blackness.Off),
        LocalTelevision provides television,
        LocalRippleConfiguration provides if (television) TelevisionRipple else LocalRippleConfiguration.current,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            motionScheme = MotionScheme.expressive(),
            content = content,
        )
    }
}

/**
 * The density to lay the tree out with: on a watch, scaled down to fit a phone layout. ShizukuTheme is wrapped around
 * the setup screen and again around the main app, and scaling the second one too would shrink the UI twice, so
 * LocalWatch doubles as the marker that this tree has already been scaled and [scale] is false then.
 */
@Composable
private fun watchDensity(scale: Boolean): Density {
    val inherited = LocalDensity.current
    val widthDp = LocalWindowInfo.current.containerDpSize.width.value
    val densityScale = if (scale && widthDp > 0) (widthDp / WATCH_TARGET_WIDTH_DP).coerceIn(WATCH_MIN_SCALE, 1f) else 1f
    return if (densityScale == 1f) inherited else Density(inherited.density * densityScale, inherited.fontScale)
}

private fun readBlackness(prefs: SharedPreferences, darkTheme: Boolean): Blackness =
    when {
        !darkTheme || !prefs.getBoolean(ShizukuSettings.Keys.KEY_BLACK_NIGHT_THEME, false) -> Blackness.Off
        prefs.getBoolean(ShizukuSettings.Keys.KEY_AMOLED_BACKGROUND_ONLY, false) -> Blackness.BackgroundOnly
        else -> Blackness.Full
    }

/**
 * The system's scheme taken whole when it is wanted, so an app that rewrites the system's colour roles (ColorBlendr and
 * the like) is matched rather than merely resembled; otherwise a scheme generated from the accent seed.
 */
@Composable
private fun baseColorScheme(
    prefs: SharedPreferences,
    darkTheme: Boolean,
    blackness: Blackness,
    highContrast: Boolean,
): ColorScheme {
    val useSystemColor =
        prefs.getBoolean(ShizukuSettings.Keys.KEY_USE_SYSTEM_COLOR, true) &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    if (useSystemColor) {
        val context = LocalContext.current
        return if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    }
    val accentHex = prefs.getString(ShizukuSettings.Keys.KEY_ACCENT_COLOR, DEFAULT_ACCENT_COLOR) ?: DEFAULT_ACCENT_COLOR
    val accentColor = remember(accentHex) { parseAccentColor(accentHex) }
    val paletteStyleName =
        prefs.getString(ShizukuSettings.Keys.KEY_PALETTE_STYLE, PaletteStyle.TonalSpot.name)
            ?: PaletteStyle.TonalSpot.name
    val paletteStyle =
        remember(paletteStyleName) {
            runCatching { PaletteStyle.valueOf(paletteStyleName) }.getOrDefault(PaletteStyle.TonalSpot)
        }
    // A fixed seed avoids a washed-out grey palette on a desaturated wallpaper.
    return rememberDynamicColorScheme(
        seedColor = accentColor,
        isDark = darkTheme,
        // material-kolor's AMOLED option blacks every surface, so background-only does not get it.
        isAmoled = blackness == Blackness.Full,
        style = paletteStyle,
        contrastLevel = if (highContrast) Contrast.High.value else Contrast.Default.value,
        specVersion = ColorSpec.SpecVersion.SPEC_2021,
    )
}

/**
 * The container roles the cards and the navigation bar use are not among the base surface roles, so full black spreads
 * across every surface role; row dividers keep the list readable without the card shape.
 */
private fun ColorScheme.withBlackness(blackness: Blackness): ColorScheme =
    when (blackness) {
        Blackness.Off -> this
        Blackness.BackgroundOnly -> copy(background = Color.Black)
        Blackness.Full ->
            copy(
                background = Color.Black,
                surface = Color.Black,
                surfaceDim = Color.Black,
                surfaceBright = Color.Black,
                surfaceContainerLowest = Color.Black,
                surfaceContainerLow = Color.Black,
                surfaceContainer = Color.Black,
                surfaceContainerHigh = Color.Black,
                surfaceContainerHighest = Color.Black,
            )
    }

private fun ColorScheme.withHighContrast(roles: HighContrastRoles): ColorScheme =
    copy(
        onBackground = roles.foreground,
        onSurface = roles.foreground,
        onSurfaceVariant = roles.onSurfaceVariant,
        outline = roles.outline,
        outlineVariant = roles.outlineVariant,
    )

/**
 * Matches the status and navigation bar icons to the app's theme, not the system's; otherwise a white in-app theme gets
 * light icons on a white bar.
 */
@Composable
private fun SystemBarAppearance(darkTheme: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    LaunchedEffect(darkTheme) {
        val window = view.context.findActivity()?.window ?: return@LaunchedEffect
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !darkTheme
            isAppearanceLightNavigationBars = !darkTheme
        }
    }
}

/** The stored #RRGGBB accent, or the brand colour when it cannot be read. */
private fun parseAccentColor(hex: String): Color = runCatching { Color(hex.toColorInt()) }.getOrDefault(BrandColor)

private fun Context.findActivity(): Activity? {
    var context: Context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return context as? Activity
}
