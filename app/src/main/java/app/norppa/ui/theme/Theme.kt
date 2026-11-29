package app.norppa.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

val SoundCloudOrange = Color(0xFFFF5500)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFFFF8A50),
    onPrimary = Color(0xFF2A1000),
    primaryContainer = Color(0xFF4A2200),
    onPrimaryContainer = Color(0xFFFFDCC6),
    secondary = Color(0xFFD8C2B4),
    onSecondary = Color(0xFF2A1708),
    background = Color(0xFF0E0E0F),
    onBackground = Color(0xFFECECEC),
    surface = Color(0xFF0E0E0F),
    onSurface = Color(0xFFECECEC),
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFFA8A8A8),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF1A1A1D),
    outline = Color(0xFF3A3A3D),
    outlineVariant = Color(0xFF26262A),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFFB33A00),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFFFDBCA),
    onPrimaryContainer = Color(0xFF3A0F00),
    secondary = Color(0xFF6B5545),
    onSecondary = Color(0xFFFFFFFF),
    background = Color(0xFFFDFCFB),
    onBackground = Color(0xFF141212),
    surface = Color(0xFFFDFCFB),
    onSurface = Color(0xFF141212),
    surfaceVariant = Color(0xFFF2EFED),
    onSurfaceVariant = Color(0xFF565150),
    surfaceContainer = Color(0xFFF6F3F1),
    surfaceContainerHigh = Color(0xFFF0ECEA),
    outline = Color(0xFFD3CDCB),
    outlineVariant = Color(0xFFE7E2E0),
)

private val LocalPureBlack = staticCompositionLocalOf { false }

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
    val base = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        darkTheme -> DarkScheme
        else -> LightScheme
    }
    val scheme = if (darkTheme && pureBlack) {
        base.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainer = Color(0xFF0A0A0B),
            surfaceContainerHigh = Color(0xFF121214),
        )
    } else {
        base
    }
    CompositionLocalProvider(LocalPureBlack provides pureBlack) {
        MaterialTheme(
            colorScheme = scheme,
            typography = NorppaTypography,
            shapes = NorppaShapes,
            content = content,
        )
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
