package app.artifold.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

enum class ThemeMode { System, Light, Dark }

// Paper tokens, matching the web and iOS apps.
private val Light = lightColorScheme(
    primary = Color(0xFFB94E28),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF3DCCF),
    onPrimaryContainer = Color(0xFF2B2622),
    secondaryContainer = Color(0xFFF3DCCF),
    onSecondaryContainer = Color(0xFF2B2622),
    background = Color(0xFFF7F3EC),
    onBackground = Color(0xFF2B2622),
    surface = Color(0xFFF7F3EC),
    onSurface = Color(0xFF2B2622),
    surfaceVariant = Color(0xFFF1EBE1),
    onSurfaceVariant = Color(0xFF7A6F63),
    surfaceContainerLowest = Color(0xFFFFFDF9),
    surfaceContainerLow = Color(0xFFFFFDF9),
    surfaceContainer = Color(0xFFFFFDF9),
    surfaceContainerHigh = Color(0xFFFFFDF9),
    surfaceContainerHighest = Color(0xFFF1EBE1),
    outline = Color(0xFFE6DCCD),
    outlineVariant = Color(0xFFE6DCCD),
    error = Color(0xFFB94E28),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFE07A52),
    onPrimary = Color(0xFF1B1815),
    primaryContainer = Color(0xFF3D2A20),
    onPrimaryContainer = Color(0xFFEDE6DB),
    secondaryContainer = Color(0xFF3D2A20),
    onSecondaryContainer = Color(0xFFEDE6DB),
    background = Color(0xFF1B1815),
    onBackground = Color(0xFFEDE6DB),
    surface = Color(0xFF1B1815),
    onSurface = Color(0xFFEDE6DB),
    surfaceVariant = Color(0xFF2B2621),
    onSurfaceVariant = Color(0xFFA3978A),
    surfaceContainerLowest = Color(0xFF24201C),
    surfaceContainerLow = Color(0xFF24201C),
    surfaceContainer = Color(0xFF24201C),
    surfaceContainerHigh = Color(0xFF24201C),
    surfaceContainerHighest = Color(0xFF2B2621),
    outline = Color(0xFF3A332C),
    outlineVariant = Color(0xFF3A332C),
    error = Color(0xFFE07A52),
)

private val Serif = FontFamily.Serif

private val Base = Typography()
private val PaperType = Base.copy(
    headlineLarge = Base.headlineLarge.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
    headlineMedium = Base.headlineMedium.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
    headlineSmall = Base.headlineSmall.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
    titleLarge = Base.titleLarge.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
    titleMedium = Base.titleMedium.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
    displaySmall = Base.displaySmall.copy(fontFamily = Serif, fontWeight = FontWeight.SemiBold),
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
    MaterialTheme(colorScheme = if (dark) Dark else Light, typography = PaperType, content = content)
}
