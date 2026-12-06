package com.kachat.app.ui.theme

import android.app.Activity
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
// iOS's AccentColor asset exactly: sRGB (0.439, 0.780, 0.729) = #70C7BA.
val KaspaTeal    = Color(0xFF70C7BA)
val KaspaSubtext = Color(0xFF8D8D93)

// K is always dark (iOS 345a03c3, owner 2026-12-03): no light scheme, no light palette.
private val DarkColorScheme = darkColorScheme(
    primary          = KaspaTeal,
    onPrimary        = Color.Black,
    primaryContainer = KaspaTeal.copy(alpha = 0.2f),
    secondary        = KaspaTeal,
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
    inversePrimary   = KaspaTeal,
    tertiary         = KaspaTeal,
    onTertiary       = Color.Black,
    outline          = Color(0xFF38383A),
    outlineVariant   = Color(0xFF38383A),
    error            = Color(0xFFFF4245),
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
    /** The other person's chat bubble - iOS's `systemGray5`. */
    val incomingBubble: Color,
    /** Always true (iOS 345a03c3, owner 2026-12-03): the screens that ask still ask. */
    val isDark: Boolean = true,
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
    accent         = KaspaTeal,
    textOnAccent   = Color.Black,
    success        = Color(0xFF30D158),
    warning        = Color(0xFFFF9230),
    danger         = Color(0xFFFF4245),
    outgoingBubble = Color(0xFF167368),
    onOutgoingBubble = Color.White,
    incomingBubble = Color(0xFF2C2C2E),
)

/**
 * What a screen inside an iOS sheet is drawn with: the sheet itself is the elevated grouped
 * background (#1C1C1E) and its cards the elevated secondary (#2C2C2E), one step lighter than a tab.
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
 * Draws [content] with the iOS sheet palette, the raised sheet colours ([DarkSheetAppColors]).
 * [grouped] (a List or Form in the sheet) only mattered in light mode; the callers still say it.
 */
@Composable
fun IosSheetColors(@Suppress("UNUSED_PARAMETER") grouped: Boolean = false, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalAppColors provides DarkSheetAppColors, content = content)
}

val LocalAppColors = staticCompositionLocalOf { DarkAppColors }

/** K's theme: dark, whatever the phone is set to (iOS 345a03c3, owner 2026-12-03). */
@Composable
fun KaChatTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as Activity).window
            // Edge-to-edge is enabled in MainActivity via enableEdgeToEdge(): the system bars are
            // transparent and content draws behind them, so the app's own background shows through.
            // Setting window.statusBarColor/navigationBarColor is deprecated (a no-op under
            // edge-to-edge on Android 15+/API 35) and is what Play's pre-launch report flags, so we
            // only drive the system-bar icon contrast here: white icons.
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }

    CompositionLocalProvider(LocalAppColors provides DarkAppColors) {
        MaterialTheme(
            colorScheme = DarkColorScheme,
            typography = KaChatTypography,
            content = content
        )
    }
}
