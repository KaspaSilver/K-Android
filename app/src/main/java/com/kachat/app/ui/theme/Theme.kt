package com.kachat.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat

// KaChat brand colors — inspired by Kaspa's blue/teal palette
// iOS's AccentColor asset exactly (iOS 63daa3ed, owner 2026-12-10): sRGB (0.439, 0.780, 0.729) =
// #70C7BA in Dark, and sRGB (0.055, 0.549, 0.502) = #0E8C80 in Light - the pale teal is too faint
// for text on white.
val KaspaTealDark  = Color(0xFF70C7BA)
val KaspaTealLight = Color(0xFF0E8C80)

/** Which accent [KaspaTeal] is: set by [KaChatTheme] as the theme changes. Snapshot state, so a
 *  screen, a sheet already open or a drawing that read it repaints when the theme does. */
private val accentIsLight = androidx.compose.runtime.mutableStateOf(false)

/**
 * The accent, as iOS's AccentColor: #0E8C80 in Light, #70C7BA in Dark. A getter over snapshot state
 * rather than a CompositionLocal, so the code that reads it outside a composable (drawing, default
 * arguments) follows the theme too. Black text on it reads in both; white text belongs only on a
 * coloured fill.
 */
val KaspaTeal: Color get() = if (accentIsLight.value) KaspaTealLight else KaspaTealDark
val KaspaSubtext = Color(0xFF8D8D93)

private val DarkColorScheme = darkColorScheme(
    primary          = KaspaTealDark,
    onPrimary        = Color.Black,
    primaryContainer = KaspaTealDark.copy(alpha = 0.2f),
    secondary        = KaspaTealDark,
    onSecondary      = Color.Black,
    background       = Color.Black,
    onBackground     = Color.White,
    surface          = Color(0xFF1C1C1E),
    onSurface        = Color.White,
    surfaceVariant   = Color(0xFF2C2C2E),
    onSurfaceVariant = Color(0xFF8D8D93),
    // Sheets, menus and dialogs read these; Material's defaults are its purple-tinted baseline.
    surfaceTint      = Color.Transparent,
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF1C1C1E),
    surfaceContainer = Color(0xFF1C1C1E),
    surfaceContainerHigh = Color(0xFF2C2C2E),
    surfaceContainerHighest = Color(0xFF2C2C2E),
    surfaceBright    = Color(0xFF2C2C2E),
    surfaceDim       = Color.Black,
    inverseSurface   = Color.White,
    inverseOnSurface = Color.Black,
    inversePrimary   = KaspaTealDark,
    tertiary         = KaspaTealDark,
    onTertiary       = Color.Black,
    outline          = Color(0xFF38383A),
    outlineVariant   = Color(0xFF38383A),
    error            = Color(0xFFFF4245),
)

// Light is back beside Dark (iOS 63daa3ed, owner 2026-12-10): whatever Material component still
// reads the scheme gets iOS's light colours - the light accent, the grouped backgrounds, label
// colours and systemRed.
private val LightColorScheme = lightColorScheme(
    primary          = KaspaTealLight,
    onPrimary        = Color.Black,
    primaryContainer = KaspaTealLight.copy(alpha = 0.2f),
    secondary        = KaspaTealLight,
    onSecondary      = Color.Black,
    background       = Color(0xFFF2F2F7),
    onBackground     = Color.Black,
    surface          = Color.White,
    onSurface        = Color.Black,
    surfaceVariant   = Color(0xFFE5E5EA),
    onSurfaceVariant = Color(0xFF8A8A8E),
    surfaceTint      = Color.Transparent,
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color.White,
    surfaceContainer = Color.White,
    surfaceContainerHigh = Color(0xFFF2F2F7),
    surfaceContainerHighest = Color(0xFFE5E5EA),
    surfaceBright    = Color.White,
    surfaceDim       = Color(0xFFF2F2F7),
    inverseSurface   = Color(0xFF1C1C1E),
    inverseOnSurface = Color.White,
    inversePrimary   = KaspaTealLight,
    tertiary         = KaspaTealLight,
    onTertiary       = Color.Black,
    outline          = Color(0xFFC6C6C8),
    outlineVariant   = Color(0xFFC6C6C8),
    error            = Color(0xFFFF383C),
)

/**
 * App-specific semantic color roles, alongside (not instead of) Material3's [ColorScheme] — this
 * app's screens were all built against a fixed small palette of dark-mode literals (`Color.Black`,
 * `Color(0xFF1C1C1E)` cards, `Color.White`/`Color.Gray` text) rather than `MaterialTheme.colorScheme`.
 */
data class AppColors(
    val background: Color,
    val surface: Color,
    val surfaceVariant: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    /** iOS `tertiaryLabel` - placeholders and the faintest captions. */
    val textTertiary: Color,
    val divider: Color,
    val accent: Color,
    val textOnAccent: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    /** Your own chat bubble. Deliberately NOT [accent]: a deep teal, as a bright teal block behind
     *  white text is a glare on a black screen (iOS `OutgoingBubble.color`, copied exactly). */
    val outgoingBubble: Color,
    /** Text and icons drawn on [outgoingBubble]: white, as on iOS. */
    val onOutgoingBubble: Color,
    /** The other person's chat bubble - iOS's `systemGray5` in each theme. */
    val incomingBubble: Color,
    /** Which appearance these colours are for - the sheet palette below keeps it. */
    val isDark: Boolean = false,
)

// iOS system colours, dark appearance: systemGroupedBackground / secondarySystemGroupedBackground /
// tertiary, label / secondaryLabel / tertiaryLabel (as they render on black), the opaque separator,
// and systemGreen / systemOrange / systemRed (iOS 26's values, read off the simulator).
val DarkAppColors = AppColors(
    background     = Color.Black,
    surface        = Color(0xFF1C1C1E),
    surfaceVariant = Color(0xFF2C2C2E),
    textPrimary    = Color.White,
    textSecondary  = Color(0xFF8D8D93),
    textTertiary   = Color(0x4DEBEBF5), // iOS tertiaryLabel: see-through, so it lifts on a sheet
    divider        = Color(0xFF38383A),
    accent         = KaspaTealDark,
    textOnAccent   = Color.Black,
    success        = Color(0xFF30D158),
    warning        = Color(0xFFFF9230),
    danger         = Color(0xFFFF4245),
    outgoingBubble = Color(0xFF167368),
    onOutgoingBubble = Color.White,
    incomingBubble = Color(0xFF2C2C2E),
    isDark         = true,
)

/**
 * What a screen inside an iOS sheet is drawn with in dark mode: the sheet itself is the elevated
 * grouped background (#1C1C1E) and its cards the elevated secondary (#2C2C2E), one step lighter
 * than a tab. Light mode's sheets are [LightPlainSheetAppColors] or, for a List or Form, the
 * grouped #F2F2F7 behind white rows.
 */
val DarkSheetAppColors = DarkAppColors.copy(
    background     = Color(0xFF1C1C1E),
    surface        = Color(0xFF2C2C2E),
    surfaceVariant = Color(0xFF3A3A3C),
    divider        = Color(0xFF3D3D41),
)

/**
 * The top corners of every sheet. iOS 26 rounds a sheet's corners to match the screen's own
 * (about 36pt on the iPhone 17, measured), where earlier iOS used 10pt and Material 28dp.
 */
val IosSheetShape = androidx.compose.foundation.shape.RoundedCornerShape(topStart = 36.dp, topEnd = 36.dp)

/**
 * The tonal elevation every sheet passes to ModalBottomSheet. Material tints a sheet whose colour
 * is the scheme's surface by its elevation, and with this app's transparent surfaceTint that tint
 * is 5% black: #1C1C1E ([DarkSheetAppColors]) would read #1A1A1C. iOS's is exactly #1C1C1E, so
 * sheets take none.
 */
val IosSheetTonalElevation: androidx.compose.ui.unit.Dp
    @Composable get() = 0.dp

/** The dim behind an iOS sheet: white text behind it reads 133 on the iPhone (measured) - black
 *  at 48% - where Material's default scrim (32%) left it at 173. */
val IosSheetScrim = androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.48f)

/**
 * iOS's `.regularMaterial` as it reads on a white sheet in light mode: a faint neutral grey. iOS
 * blurs whatever lies beneath the card; older Android cannot blur the content under a view, so
 * this solid colour stands in for it.
 */
val IosRegularMaterialLight = Color(0xFFF4F4F4)

/**
 * Draws [content] with the iOS sheet palette. Dark mode: the raised sheet colours
 * ([DarkSheetAppColors]) either way. Light mode: a sheet of plain content is white with
 * material-coloured cards ([LightPlainSheetAppColors]); a [grouped] one - iOS's List or Form in a
 * sheet - keeps the grouped background (#F2F2F7) behind white rows.
 */
@Composable
fun IosSheetColors(grouped: Boolean = false, content: @Composable () -> Unit) {
    val current = LocalAppColors.current
    val colors = when {
        current.isDark -> DarkSheetAppColors
        grouped -> LightAppColors
        else -> LightPlainSheetAppColors
    }
    CompositionLocalProvider(LocalAppColors provides colors, content = content)
}

/**
 * A page's colours in Light. iOS draws a page of plain views, or a plain list, on white with cards a shade under it
 * ([white]: Wallet, Chats, Kaspa Hub, Posts, covenants, a chat); a grouped list or form (Settings, Portfolio, Explorer,
 * chess) is #F2F2F7 behind white rows. Dark is the same black for both.
 */
@Composable
fun PageColors(white: Boolean, content: @Composable () -> Unit) {
    val current = LocalAppColors.current
    val colors = if (current.isDark) current else if (white) LightPlainSheetAppColors else LightAppColors
    CompositionLocalProvider(LocalAppColors provides colors) {
        androidx.compose.foundation.layout.Box(
            if (current.isDark) androidx.compose.ui.Modifier else androidx.compose.ui.Modifier.background(colors.background),
            propagateMinConstraints = true,
        ) { content() }
    }
}

// The same iOS system colours, light appearance (iOS 63daa3ed, owner 2026-12-10).
val LightAppColors = AppColors(
    background     = Color(0xFFF2F2F7),
    surface        = Color.White,
    surfaceVariant = Color(0xFFE5E5EA),
    textPrimary    = Color.Black,
    textSecondary  = Color(0xFF8A8A8E),
    textTertiary   = Color(0x4D3C3C43), // iOS tertiaryLabel
    divider        = Color(0xFFC6C6C8),
    accent         = KaspaTealLight,
    textOnAccent   = Color.Black,
    success        = Color(0xFF34C759),
    warning        = Color(0xFFFF8D28),
    danger         = Color(0xFFFF383C),
    // iOS `OutgoingBubble.color` is the one deep teal in both themes
    outgoingBubble = Color(0xFF167368),
    onOutgoingBubble = Color.White,
    incomingBubble = Color(0xFFE5E5EA),
    isDark         = false,
)

/**
 * Light mode inside a sheet whose content is plain views (a VStack or ScrollView, not a List or
 * Form): iOS draws such a sheet on `systemBackground` - white - and its frosted cards and tiles
 * (`.regularMaterial`) a shade under it ([IosRegularMaterialLight]).
 */
val LightPlainSheetAppColors = LightAppColors.copy(
    background = Color.White,
    surface = IosRegularMaterialLight,
)

val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

/**
 * Colours that follow the theme (iOS 63daa3ed `KPalette`, owner 2026-12-10). Code written while K
 * was dark only used near-black and faint white for these; on a white screen those vanished.
 */
object KPalette {
    /** A card's base, under its tint (Wallet's squares, Kaspa Hub's cards, the Welcome Guide's
     *  cards): white 0.08 in Dark, white in Light. */
    val cardBase: Color
        @Composable @androidx.compose.runtime.ReadOnlyComposable
        get() = if (LocalAppColors.current.isDark) Color(0xFF141414) else Color.White

    /** A faint line around a card, field or button: white at 12% in Dark, black at 10% in Light. */
    val hairline: Color
        @Composable @androidx.compose.runtime.ReadOnlyComposable
        get() = if (LocalAppColors.current.isDark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.10f)

    /** A faint fill behind a field, a row or a quiet button: white at 6% in Dark, black at 5% in Light. */
    val subtleFill: Color
        @Composable @androidx.compose.runtime.ReadOnlyComposable
        get() = if (LocalAppColors.current.isDark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.05f)
}

/**
 * K's theme: Settings > Appearance > Theme - System (the default, follows the phone), Light or Dark
 * (iOS 63daa3ed, owner 2026-12-10; K was dark only from 2026-12-03). MainActivity works out
 * [darkTheme] from the setting and the phone's own; [com.kachat.app.ui.WindowAppearance] puts the
 * same on the window, its system dialogs and the next launch's splash screen.
 */
@Composable
fun KaChatTheme(darkTheme: Boolean = true, content: @Composable () -> Unit) {
    // The accent every screen reads (KaspaTeal), set before anything below reads it.
    if (accentIsLight.value == darkTheme) accentIsLight.value = !darkTheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            // Edge-to-edge is enabled in MainActivity via enableEdgeToEdge(): the system bars are
            // transparent and content draws behind them, so the app's own background shows through.
            // Setting window.statusBarColor/navigationBarColor is deprecated (a no-op under
            // edge-to-edge on Android 15+/API 35) and is what Play's pre-launch report flags, so we
            // only drive the system-bar icon contrast here: white icons in Dark, dark in Light.
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalAppColors provides if (darkTheme) DarkAppColors else LightAppColors) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
            typography = KaChatTypography,
            content = content
        )
    }
}
