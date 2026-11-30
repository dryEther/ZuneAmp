package com.example.ui.theme

import androidx.compose.ui.graphics.Color

// Iconic Zune + Plexamp Base Palette Constants
val ZuneBlack = Color(0xFF000000)
val ZuneDarkBackground = Color(0xFF0A090D)
val ZuneSurface = Color(0xFF131117)
val ZuneSurfaceVariant = Color(0xFF1D1A24)
val ZuneSurfaceHighlight = Color(0xFF2B2636)

val DefaultZunePink = Color(0xFFEC008C)        // Iconic Zune Magenta/Pink Default
val DefaultZunePinkGlow = Color(0xFFFF2EAA)
val DefaultZuneOrange = Color(0xFFFF5500)      // Iconic Zune Sunset Orange Default

// Dynamic Artwork-Driven Zune Theme Accents (smoothly transition as album/artist artwork changes)
val ZunePink: Color
    get() = ZuneThemeColorController.animatedPrimary

val ZunePinkGlow: Color
    get() = ZuneThemeColorController.animatedGlow

val ZuneOrange: Color
    get() = ZuneThemeColorController.animatedSecondary

val ZuneAmber = Color(0xFFFFA200)              // Zune Tangerine
val PlexGold = Color(0xFFE5A00D)               // Plexamp Signature Amber/Gold

val ZuneWhite = Color(0xFFFFFFFF)
val ZuneTextPrimary = Color(0xFFF2F2F5)
val ZuneTextSecondary = Color(0xFF9E9AA8)
val ZuneTextTertiary = Color(0xFF6B6775)

val ZuneAccentGradientStart: Color
    get() = ZuneThemeColorController.animatedPrimary

val ZuneAccentGradientEnd: Color
    get() = ZuneThemeColorController.animatedSecondary

val ZuneGreen = Color(0xFF1ED760)
val ZuneCyan = Color(0xFF00C7FF)
