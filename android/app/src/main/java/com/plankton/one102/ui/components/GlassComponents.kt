package com.plankton.one102.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.plankton.one102.ui.theme.GlassBorder
import com.plankton.one102.ui.theme.GlassGradient1
import com.plankton.one102.ui.theme.GlassShadow
import com.plankton.one102.ui.theme.LocalDensityTokens

data class GlassPrefs(
    val enabled: Boolean,
    val blur: Boolean,
    val opacity: Float,
)

val LocalGlassPrefs = staticCompositionLocalOf { GlassPrefs(enabled = true, blur = true, opacity = 1f) }

@Composable
fun GlassBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val prefs = LocalGlassPrefs.current
    val baseBrush: Brush = if (prefs.enabled) {
        GlassGradient1
    } else {
        SolidColor(MaterialTheme.colorScheme.background)
    }
    Box(
        modifier = modifier
            .fillMaxSize()
            .background(baseBrush),
    ) {
        content()
    }
}

/**
 * iOS Inset Grouped 风格圆角分组容器：
 * 纯白实底保证文字高对比度，0.5dp 极细描边 + 极浅漫射阴影提供克制的层次感。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    glassEnabled: Boolean = LocalGlassPrefs.current.enabled,
    blurEnabled: Boolean = LocalGlassPrefs.current.blur,
    shape: Shape = RoundedCornerShape(LocalDensityTokens.current.cardCorner),
    elevation: Dp = LocalDensityTokens.current.cardElevation,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (glassEnabled) {
        val softElevation = elevation.coerceAtMost(2.dp)
        val shadowModifier = if (softElevation > 0.dp) {
            Modifier.shadow(
                elevation = softElevation,
                shape = shape,
                spotColor = GlassShadow,
                ambientColor = GlassShadow,
            )
        } else {
            Modifier
        }
        Box(
            modifier = modifier
                .then(shadowModifier)
                .clip(shape)
                .background(if (blurEnabled) Color.White else MaterialTheme.colorScheme.surface)
                .border(0.5.dp, GlassBorder, shape),
        ) {
            Column {
                content()
            }
        }
    } else {
        Card(
            modifier = modifier,
            shape = shape,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            elevation = CardDefaults.cardElevation(defaultElevation = elevation.coerceAtMost(1.dp)),
        ) {
            content()
        }
    }
}

@Composable
fun GlassContent(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(
            animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMediumLow),
        ) + fadeIn(
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
        ),
        exit = shrinkVertically(
            animationSpec = spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium),
        ) + fadeOut(
            animationSpec = spring(stiffness = Spring.StiffnessMedium),
        ),
        modifier = modifier,
    ) {
        content()
    }
}
