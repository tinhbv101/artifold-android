package app.artifold.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight

enum class ThemeMode { System, Light, Dark }

// Neutral tokens, matching the web and iOS apps.
private val Light = lightColorScheme(
    primary = Color(0xFFB94E28),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFBE8DF),
    onPrimaryContainer = Color(0xFF1B1B1F),
    secondaryContainer = Color(0xFFFBE8DF),
    onSecondaryContainer = Color(0xFF1B1B1F),
    background = Color(0xFFF7F7F8),
    onBackground = Color(0xFF1B1B1F),
    surface = Color(0xFFF7F7F8),
    onSurface = Color(0xFF1B1B1F),
    surfaceVariant = Color(0xFFEFEFF2),
    onSurfaceVariant = Color(0xFF5F5F69),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFFFFFF),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFEFEFF2),
    outline = Color(0xFFE4E4E8),
    outlineVariant = Color(0xFFE4E4E8),
    error = Color(0xFFB94E28),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE07A52),
    onPrimary = Color(0xFF17120F),
    primaryContainer = Color(0xFF3A241B),
    onPrimaryContainer = Color(0xFFECECEF),
    secondaryContainer = Color(0xFF3A241B),
    onSecondaryContainer = Color(0xFFECECEF),
    background = Color(0xFF141416),
    onBackground = Color(0xFFECECEF),
    surface = Color(0xFF141416),
    onSurface = Color(0xFFECECEF),
    surfaceVariant = Color(0xFF27272B),
    onSurfaceVariant = Color(0xFFA5A5AF),
    surfaceContainerLowest = Color(0xFF1C1C1F),
    surfaceContainerLow = Color(0xFF1C1C1F),
    surfaceContainer = Color(0xFF1C1C1F),
    surfaceContainerHigh = Color(0xFF1C1C1F),
    surfaceContainerHighest = Color(0xFF27272B),
    outline = Color(0xFF2F2F34),
    outlineVariant = Color(0xFF2F2F34),
    error = Color(0xFFE07A52),
)

private val Base = Typography()
private val AppType = Base.copy(
    headlineLarge = Base.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
    headlineMedium = Base.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
    headlineSmall = Base.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
    titleLarge = Base.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    displaySmall = Base.displaySmall.copy(fontWeight = FontWeight.SemiBold),
)

/** Card surface: one step lighter than the paper background. */
val cardColor @Composable get() = MaterialTheme.colorScheme.surfaceContainerLowest

@Composable
fun ArtifoldTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = AppType, content = content)
}
