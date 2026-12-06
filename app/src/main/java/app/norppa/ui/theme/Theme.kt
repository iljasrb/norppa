package app.norppa.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/**
 * Norppa's own palette, used as-is below Android 12 and as the fixed base the app falls back to
 * when dynamic colour is switched off.
 *
 * Every role Material 3 defines is written out, not just the handful the older screens happened to
 * use: a role that is left out is filled in from Material's own baseline scheme, which is a purple
 * that has nothing to do with this app. The player draws with containers, ticks and inverse
 * surfaces, so the whole set has to belong to the same warm orange family.
 */
private val DarkScheme = darkColorScheme(
    primary = Color(0xFFFF8A50),
    onPrimary = Color(0xFF2A1000),
    primaryContainer = Color(0xFF4A2200),
    onPrimaryContainer = Color(0xFFFFDCC6),
    inversePrimary = Color(0xFFB33A00),
    secondary = Color(0xFFD8C2B4),
    onSecondary = Color(0xFF2A1708),
    secondaryContainer = Color(0xFF3A2A20),
    onSecondaryContainer = Color(0xFFF5DED0),
    tertiary = Color(0xFFA6CED4),
    onTertiary = Color(0xFF00363B),
    tertiaryContainer = Color(0xFF004F56),
    onTertiaryContainer = Color(0xFFC1EBF1),
    background = Color(0xFF0E0E0F),
    onBackground = Color(0xFFECECEC),
    surface = Color(0xFF0E0E0F),
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceTint = Color(0xFFFF8A50),
    inverseSurface = Color(0xFFECECEC),
    inverseOnSurface = Color(0xFF141416),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    outline = Color(0xFF3A3A3D),
    outlineVariant = Color(0xFF26262A),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF2A2A2C),
    surfaceDim = Color(0xFF0E0E0F),
    surfaceContainerLowest = Color(0xFF0A0A0B),
    surfaceContainerLow = Color(0xFF121214),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF1A1A1D),
    surfaceContainerHighest = Color(0xFF232327),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFFB33A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCA),
    onPrimaryContainer = Color(0xFF3A0F00),
    inversePrimary = Color(0xFFFF8A50),
    secondary = Color(0xFF6B5545),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFF0DED2),
    onSecondaryContainer = Color(0xFF3A2A20),
    tertiary = Color(0xFF006874),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFF97F0FF),
    onTertiaryContainer = Color(0xFF001F24),
    background = Color(0xFFFDFCFB),
    onBackground = Color(0xFF141212),
    surface = Color(0xFFFDFCFB),
    onSurface = Color(0xFF141212),
    surfaceVariant = Color(0xFFF2EFED),
    onSurfaceVariant = Color(0xFF565150),
    surfaceTint = Color(0xFFB33A00),
    inverseSurface = Color(0xFF323030),
    inverseOnSurface = Color(0xFFF6F0EE),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFFD3CDCB),
    outlineVariant = Color(0xFFE7E2E0),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFDFCFB),
    surfaceDim = Color(0xFFDDD8D6),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF9F6F4),
    surfaceContainer = Color(0xFFF6F3F1),
    surfaceContainerHigh = Color(0xFFF0ECEA),
    surfaceContainerHighest = Color(0xFFEAE5E2),
)

/**
 * Material You from Android 12 up: the whole scheme is read from the wallpaper the way the system
 * player is, so the player's pills, seek bar and cover sit in the same colours as the rest of the
 * phone. Below Android 12 there is no wallpaper palette to read and [DarkScheme]/[LightScheme] stand
 * in, which is exactly what those schemes are for.
 *
 * [pureBlack] keeps the background black in dark mode — on norppa's own palette that is the whole
 * look, and on a dynamic scheme it turns the panels into tinted glass over black rather than a
 * grey wash. It never touches the accent roles, so the wallpaper's colour is still what you see.
 */
@Composable
fun NorppaTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    pureBlack: Boolean = true,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // The bars are recoloured here rather than once in onCreate: following the system theme means
    // dark mode can flip without the activity being recreated, and the first thing that breaks then
    // is a white-on-white status bar.
    val view = LocalView.current
    val activity = view.context.findActivity()
    if (!view.isInEditMode && activity != null) {
        SideEffect {
            WindowCompat.getInsetsController(activity.window, view).apply {
                isAppearanceLightStatusBars = !darkTheme
                isAppearanceLightNavigationBars = !darkTheme
            }
        }
    }
    val dynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val base = if (dynamic) {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (darkTheme) {
        DarkScheme
    } else {
        LightScheme
    }
    val scheme = if (darkTheme && pureBlack) {
        base.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color(0xFF060607),
            surfaceContainerLow = Color(0xFF0A0A0B),
            surfaceContainer = Color(0xFF0A0A0B),
            surfaceContainerHigh = Color(0xFF121214),
            // The panel colour behind chips and the seek bar's empty track: lifted just enough that
            // it is still visible against black, and tinted by the wallpaper when dynamic colour is
            // on.
            surfaceContainerHighest = if (dynamic) base.surfaceContainerHighest else Color(0xFF1B1B1F),
        )
    } else {
        base
    }
    MaterialTheme(
        colorScheme = scheme,
        typography = NorppaTypography,
        shapes = NorppaShapes,
        motionScheme = MotionScheme.expressive(),
        content = content,
    )
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
