package com.tripwire.app.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.tripwire.app.core.rules.ThemeMode

// Fallback colours, used when dynamic colour is unavailable (below Android 12).
private val LightColors = lightColorScheme(
    primary = Color(0xFF3D5AFE),
    background = Color(0xFFFBFBF8),
    surface = Color(0xFFFFFFFF),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF8C9EFF),
    background = Color(0xFF121212),
    surface = Color(0xFF1E1E1E),
)

/** Status chip colours (allowed / blocked), readable in both themes. */
object StatusColors {
    val allowed: Color @Composable @ReadOnlyComposable get() = if (isSystemInDarkTheme()) Color(0xFF81C784) else Color(0xFF2E7D32)
    val blocked: Color @Composable @ReadOnlyComposable get() = if (isSystemInDarkTheme()) Color(0xFFEF9A9A) else Color(0xFFC62828)
}

@Composable
fun TripwireTheme(
    mode: ThemeMode = ThemeMode.SYSTEM,
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val darkTheme = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colorScheme, content = content)
}
