package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

@Immutable
data class CrmSemanticColors(
    val statusNew: Color,
    val statusApproached: Color,
    val statusNoReply: Color,
    val statusRejected: Color,
    val statusAccepted: Color,
    val cardBorder: Color,
)

val LocalCrmColors = staticCompositionLocalOf {
    CrmSemanticColors(
        statusNew = StatusNewLight,
        statusApproached = StatusApproachedLight,
        statusNoReply = StatusNoReplyLight,
        statusRejected = StatusRejectedLight,
        statusAccepted = StatusAcceptedLight,
        cardBorder = LineBorderLight,
    )
}

private val LightColorScheme = lightColorScheme(
    primary = SagePrimaryLight,
    onPrimary = OnSageLight,
    primaryContainer = SageContainerLight,
    onPrimaryContainer = OnSageContainerLight,
    secondary = AmberSecondaryLight,
    onSecondary = Color.White,
    secondaryContainer = AmberContainerLight,
    onSecondaryContainer = InkPrimaryLight,
    tertiary = CobaltTertiaryLight,
    onTertiary = Color.White,
    background = WarmBgLight,
    onBackground = InkPrimaryLight,
    surface = CardSurfaceLight,
    onSurface = InkPrimaryLight,
    surfaceVariant = SurfaceVariantLight,
    onSurfaceVariant = InkMutedLight,
    outline = LineBorderLight,
    outlineVariant = LineBorderLight,
    error = StatusRejectedLight,
    onError = Color.White,
)

private val DarkColorScheme = darkColorScheme(
    primary = SagePrimaryDark,
    onPrimary = OnSageDark,
    primaryContainer = SageContainerDark,
    onPrimaryContainer = OnSageContainerDark,
    secondary = AmberSecondaryDark,
    onSecondary = OnSageDark,
    secondaryContainer = AmberContainerDark,
    onSecondaryContainer = InkPrimaryDark,
    tertiary = CobaltTertiaryDark,
    onTertiary = OnSageDark,
    background = WarmBgDark,
    onBackground = InkPrimaryDark,
    surface = CardSurfaceDark,
    onSurface = InkPrimaryDark,
    surfaceVariant = SurfaceVariantDark,
    onSurfaceVariant = InkMutedDark,
    outline = LineBorderDark,
    outlineVariant = LineBorderDark,
    error = StatusRejectedDark,
    onError = OnSageDark,
)

private val AppShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun FreelanceCrmTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    val crmColors = if (darkTheme) {
        CrmSemanticColors(
            statusNew = StatusNewDark,
            statusApproached = StatusApproachedDark,
            statusNoReply = StatusNoReplyDark,
            statusRejected = StatusRejectedDark,
            statusAccepted = StatusAcceptedDark,
            cardBorder = LineBorderDark,
        )
    } else {
        CrmSemanticColors(
            statusNew = StatusNewLight,
            statusApproached = StatusApproachedLight,
            statusNoReply = StatusNoReplyLight,
            statusRejected = StatusRejectedLight,
            statusAccepted = StatusAcceptedLight,
            cardBorder = LineBorderLight,
        )
    }

    CompositionLocalProvider(LocalCrmColors provides crmColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = AppTypography,
            shapes = AppShapes,
            content = content,
        )
    }
}
