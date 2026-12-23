package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColorScheme = darkColorScheme(
    primary = ElectricTeal,
    onPrimary = Obsidian,
    primaryContainer = TealContainerDark,
    onPrimaryContainer = TealOnContainerDark,
    secondary = AmberSignal,
    onSecondary = Obsidian,
    secondaryContainer = AmberContainerDark,
    onSecondaryContainer = AmberOnContainerDark,
    tertiary = ElectricTealBright,
    onTertiary = Obsidian,
    background = Obsidian,
    onBackground = MistWhite,
    surface = Obsidian,
    onSurface = MistWhite,
    surfaceVariant = SlateSurface,
    onSurfaceVariant = CoolGray,
    surfaceContainerLowest = Obsidian,
    surfaceContainerLow = ObsidianElevated,
    surfaceContainer = SlateSurface,
    surfaceContainerHigh = Color(0xFF232A35),
    surfaceContainerHighest = Color(0xFF2B3340),
    outline = SlateBorder,
    outlineVariant = SlateBorderSubtle,
    error = CoralAlert,
    onError = MistWhite,
    errorContainer = CoralContainerDark,
    onErrorContainer = CoralOnContainerDark
)

private val LightColorScheme = lightColorScheme(
    primary = DeepTeal,
    onPrimary = Color.White,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = TealOnContainerLight,
    secondary = AmberDark,
    onSecondary = Color.White,
    secondaryContainer = AmberContainerLight,
    onSecondaryContainer = AmberDark,
    tertiary = DeepTeal,
    onTertiary = Color.White,
    background = PaperWhite,
    onBackground = InkBlack,
    surface = PaperWhite,
    onSurface = InkBlack,
    surfaceVariant = SoftSlateSurface,
    onSurfaceVariant = InkGray,
    surfaceContainerLowest = PureCard,
    surfaceContainerLow = PureCard,
    surfaceContainer = SoftSlateSurface,
    surfaceContainerHigh = Color(0xFFE2E8F0),
    surfaceContainerHighest = Color(0xFFD5DCE6),
    outline = LightBorder,
    outlineVariant = Color(0xFFE2E8F0),
    error = CoralAlert,
    onError = Color.White
)

private val ScrollSnapShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

@Composable
fun ScrollSnapTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = ScrollSnapTypography,
        shapes = ScrollSnapShapes,
        content = content
    )
}
