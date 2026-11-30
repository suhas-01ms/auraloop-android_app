package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class AuraSemanticColors(
    val canvas: Color = WarmAlabaster,
    val card: Color = PureWhite,
    val recessed: Color = SoftStone,
    val border: Color = CardBorderStone,
    val dotGrid: Color = DotGridStone,
    val inkPrimary: Color = DeepObsidian,
    val inkSecondary: Color = DarkGraphite,
    val inkMuted: Color = MutedGraphite,
    val signalRed: Color = SignalRed,
    val signalRedSoft: Color = SignalRedSoft,
    val clinicalSage: Color = ClinicalSage,
    val clinicalSageSoft: Color = ClinicalSageSoft,
    val amberCaution: Color = AmberCaution,
    val amberCautionSoft: Color = AmberCautionSoft,
    val onSolid: Color = PureWhite
)

val LocalAuraColors = staticCompositionLocalOf { AuraSemanticColors() }

private val AuraLoopLightColorScheme = lightColorScheme(
    primary = DeepObsidian,
    onPrimary = PureWhite,
    primaryContainer = SoftStone,
    onPrimaryContainer = DeepObsidian,
    secondary = ClinicalSage,
    onSecondary = PureWhite,
    secondaryContainer = ClinicalSageSoft,
    onSecondaryContainer = ClinicalSage,
    tertiary = SignalRed,
    onTertiary = PureWhite,
    tertiaryContainer = SignalRedSoft,
    onTertiaryContainer = SignalRed,
    background = WarmAlabaster,
    onBackground = DeepObsidian,
    surface = PureWhite,
    onSurface = DeepObsidian,
    surfaceVariant = SoftStone,
    onSurfaceVariant = DarkGraphite,
    outline = CardBorderStone,
    outlineVariant = DotGridStone,
    error = SignalRed,
    onError = PureWhite,
    errorContainer = SignalRedSoft,
    onErrorContainer = SignalRed
)

val AuraLoopShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

object AuraTheme {
    val colors: AuraSemanticColors
        @Composable get() = LocalAuraColors.current
}

@Composable
fun AuraLoopTheme(
    content: @Composable () -> Unit
) {
    CompositionLocalProvider(LocalAuraColors provides AuraSemanticColors()) {
        MaterialTheme(
            colorScheme = AuraLoopLightColorScheme,
            typography = AuraLoopTypography,
            shapes = AuraLoopShapes,
            content = content
        )
    }
}
