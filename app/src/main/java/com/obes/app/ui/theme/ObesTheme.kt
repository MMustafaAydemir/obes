package com.obes.app.ui.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import com.obes.app.domain.profile.ThemeMode
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier

private val LightColors = lightColorScheme(
    primary = Color(0xFF075D55), primaryContainer = Color(0xFFC8EFE5), onPrimaryContainer = Color(0xFF103D37),
    background = Color(0xFFF6F8F6), surface = Color(0xFFF9FBF8), surfaceContainer = Color(0xFFE8F0EB),
    surfaceContainerLow = Color(0xFFF0F5F0), surfaceVariant = Color(0xFFDFE9E2), onSurface = Color(0xFF182520),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFF83DCC8), primaryContainer = Color(0xFF164840), onPrimaryContainer = Color(0xFFC2F4E8),
    background = Color(0xFF101715), surface = Color(0xFF141D19), surfaceContainer = Color(0xFF26312B),
    surfaceContainerLow = Color(0xFF1B2420), surfaceVariant = Color(0xFF35443B),
)

@Composable
fun ObesTheme(mode: ThemeMode, dynamic: Boolean, content: @Composable () -> Unit) {
    val amoled = mode == ThemeMode.AMOLED
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK, ThemeMode.AMOLED -> true
    }
    val context = LocalContext.current
    val colors = when {
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && dark -> dynamicDarkColorScheme(context)
        dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> dynamicLightColorScheme(context)
        dark -> DarkColors
        else -> LightColors
    }
    val scheme = if (amoled) {
        colors.copy(
            background = Color.Black,
            surface = Color.Black,
            surfaceContainerLowest = Color.Black,
            surfaceContainerLow = Color.Black,
            surfaceContainer = Color.Black,
            surfaceContainerHigh = Color.Black,
            surfaceContainerHighest = Color.Black,
        )
    } else {
        colors
    }
    SideEffect {
        (context as? Activity)?.window?.let { window ->
            WindowCompat.getInsetsController(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }
    MaterialTheme(colorScheme = scheme) {
        Surface(Modifier.fillMaxSize(), color = scheme.background, content = content)
    }
}
