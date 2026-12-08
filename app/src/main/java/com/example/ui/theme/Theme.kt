package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.unit.dp

private val JaniDarkColorScheme = darkColorScheme(
    primary = HudCyan,
    onPrimary = VoidBlack,
    primaryContainer = DeepPanel,
    onPrimaryContainer = NeonIce,
    secondary = HudBlue,
    onSecondary = TextPrimary,
    secondaryContainer = GlassPanel,
    onSecondaryContainer = TextPrimary,
    tertiary = PulseGreen,
    onTertiary = VoidBlack,
    background = VoidBlack,
    onBackground = TextPrimary,
    surface = VoidNavy,
    onSurface = TextPrimary,
    surfaceVariant = DeepPanel,
    onSurfaceVariant = TextSecondary,
    outline = HudCyanDim,
    outlineVariant = GlassPanelLight,
    error = DangerRed,
    onError = VoidBlack,
)

private val JaniShapes = Shapes(
    small = RoundedCornerShape(6.dp),
    medium = RoundedCornerShape(10.dp),
    large = RoundedCornerShape(14.dp),
)

@Composable
fun JaniAiTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = JaniDarkColorScheme,
        typography = JaniTypography,
        shapes = JaniShapes,
        content = content,
    )
}
