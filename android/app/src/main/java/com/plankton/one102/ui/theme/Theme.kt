package com.plankton.one102.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val LightColorScheme = lightColorScheme(
    primary = IosBlue,
    onPrimary = Color.White,
    primaryContainer = IosBlueContainer,
    onPrimaryContainer = Color(0xFF00408A),
    secondary = IosGreen,
    onSecondary = Color.White,
    secondaryContainer = MintGreen,
    onSecondaryContainer = Color(0xFF0F4C22),
    tertiary = IosOrange,
    onTertiary = Color.White,
    tertiaryContainer = SoftYellow,
    onTertiaryContainer = Color(0xFF6B3D00),
    error = IosRed,
    onError = Color.White,
    background = IosGroupedBackground,
    onBackground = IosLabelPrimary,
    surface = IosSurfaceCard,
    onSurface = IosLabelPrimary,
    surfaceVariant = Color(0xFFE9E9EE),
    onSurfaceVariant = IosLabelSecondary,
    outline = IosSeparator,
    outlineVariant = Color(0x1F000000),
)

/** 全局统一 iOS 连续圆角体系，覆盖全部按钮、输入框、菜单、弹窗与卡片。 */
private val IosShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp),
)

@Composable
fun PlanktonTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LightColorScheme,
        typography = Typography,
        shapes = IosShapes,
        content = content,
    )
}
