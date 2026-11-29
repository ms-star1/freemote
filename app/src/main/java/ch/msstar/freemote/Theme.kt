package ch.msstar.freemote

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object C {
    val bg = Color(0xFF0E1116)
    val surface = Color(0xFF161B22)
    val panel = Color(0xFF1C222C)
    val key = Color(0xFF262D39)
    val keyPressed = Color(0xFF36404F)
    val outline = Color(0xFF2E3644)
    val text = Color(0xFFE9EDF3)
    val muted = Color(0xFF8D97A8)
    val accent = Color(0xFF5B8CFF)
    val accentPressed = Color(0xFF7FA6FF)
    val power = Color(0xFFE5484D)
    val powerPressed = Color(0xFFFF6B6F)
    val ir = Color(0xFFFF3B3B)
    val red = Color(0xFFE5484D)
    val green = Color(0xFF30A46C)
    val yellow = Color(0xFFF5C518)
    val blue = Color(0xFF3E7BFA)
    val netflix = Color(0xFFE50914)
    val youtube = Color(0xFFFF0033)
    val prime = Color(0xFF1FA2F3)
}

private val colors = darkColorScheme(
    primary = C.accent, onPrimary = Color.White,
    primaryContainer = Color(0xFF223A6B), onPrimaryContainer = Color(0xFFD9E3FF),
    secondary = Color(0xFF9DB4E0), onSecondary = Color(0xFF0E1A33),
    secondaryContainer = C.key, onSecondaryContainer = C.text,
    background = C.bg, onBackground = C.text,
    surface = C.bg, onSurface = C.text,
    surfaceVariant = Color(0xFF1F2531), onSurfaceVariant = C.muted,
    surfaceContainerLowest = C.bg, surfaceContainerLow = C.surface, surfaceContainer = C.surface,
    surfaceContainerHigh = C.panel, surfaceContainerHighest = C.key,
    outline = C.outline, outlineVariant = C.outline,
    error = C.power, onError = Color.White,
)

private val base = Typography()
private val type = base.copy(
    headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp),
    titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    labelSmall = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Medium, letterSpacing = 0.3.sp),
)

@Composable
fun FreemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = colors, typography = type) {
        // Text ausserhalb von Surface sonst schwarz
        CompositionLocalProvider(LocalContentColor provides C.text, content = content)
    }
}
