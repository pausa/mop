package dev.pausa.mop.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

// ACCENTS: main FF9241, secondary 5CBFBB — everything else stays the stock M3 light/dark scheme
private val LightColors = lightColorScheme(primary = Color(0xFFFF9241), secondary = Color(0xFF5CBFBB))
private val DarkColors = darkColorScheme(primary = Color(0xFFFF9241), secondary = Color(0xFF5CBFBB))

@Composable
fun MasterOfPuppetsTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // off: Material You wallpaper colors would hide the fixed accents (ISSUES.org "theme configurable"
    // tracks a user-facing toggle to re-enable)
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val ctx = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
