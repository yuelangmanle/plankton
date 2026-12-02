package com.plankton.one102.ui.theme

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

// iOS-inspired Semantic Palette (90% neutral + 10% restrained accent)
val IosBlue = Color(0xFF007AFF)
val IosBlueContainer = Color(0xFFEAF3FF)
val IosGreen = Color(0xFF34C759)
val IosOrange = Color(0xFFFF9500)
val IosRed = Color(0xFFFF3B30)
val IosGroupedBackground = Color(0xFFF2F2F7)
val IosSurfaceCard = Color(0xFFFFFFFF)
val IosSeparator = Color(0xFFE5E5EA)
val IosLabelPrimary = Color(0xFF1C1C1E)
val IosLabelSecondary = Color(0xFF6C6C70)

// Backward-compatible Palette Aliases
val AquaBlue = IosBlueContainer
val MintGreen = Color(0xFFE4F7EA)
val SoftYellow = Color(0xFFFFF4DC)
val PaleOrange = Color(0xFFFFEAD4)
val SlateBlue = IosBlue

// Glassmorphism / Frosted Bar Palette
val GlassWhite = Color(0xE6FFFFFF)
val GlassWhiteWeak = Color(0x88FFFFFF)
val GlassWhiteVeryWeak = Color(0x26FFFFFF)
val GlassText = IosLabelPrimary
val GlassTextSecondary = IosLabelSecondary

// Subtle iOS-like Daylight Canvas (minimalist, clean contrast for white cards)
val GlassGradient1 = Brush.verticalGradient(
    colors = listOf(
        Color(0xFFF2F2F7),
        Color(0xFFF5F6FA),
        Color(0xFFF2F2F7),
    ),
)

val GlassGradient2 = Brush.verticalGradient(
    colors = listOf(
        Color(0xFFF2F2F7),
        Color(0xFFF6F7FB),
    ),
)

val GlassBorder = Color(0x14000000)
val GlassShadow = Color(0x0C000000)
