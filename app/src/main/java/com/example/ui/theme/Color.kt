package com.example.ui.theme

import androidx.compose.ui.graphics.Color
import com.example.model.AppSkinMode

// Iconic Zune + Plexamp Base Palette Constants
val ZuneBlack = Color(0xFF000000)

private val ClassicZuneDarkBackground = Color(0xFF0A090D)
private val ClassicZuneSurface = Color(0xFF131117)
private val ClassicZuneSurfaceVariant = Color(0xFF1D1A24)
private val ClassicZuneSurfaceHighlight = Color(0xFF2B2636)

// DuneAmp: Arrakis Field Deck Palette Constants
val DuneSietchBasalt = Color(0xFF0B0806)          // Deep Sietch Basalt Void
val DuneCarvedShale = Color(0xFF16110D)           // Carved Arrakeen Shale
val DuneOrnithopterHull = Color(0xFF241B14)       // Oxidized Ornithopter Hull
val DuneOrnithopterHighlight = Color(0xFF35281E)  // Sun-Baked Hull Bevel

val DuneSpiceOrange = Color(0xFFE05A1B)           // Spice Mélange Cinnamon-Orange
val DuneSpiceGlow = Color(0xFFFF7F38)             // Active Holtzman / Spice Thermal Glow
val DuneErgSandstone = Color(0xFFDFA858)          // Sun-Bleached Erg Sandstone
val DunePoisonBlue = Color(0xFF00D8FF)            // Water of Life Poison Blue (Eyes of Ibad Outer)
val DuneWaterPoisonBlue = DunePoisonBlue          // Alias for Water of Life Poison Blue
val DuneIbadIndigo = Color(0xFF0066CC)            // Eyes of Ibad Deep Core
val DuneOasisVerdigris = Color(0xFF2CE59B)        // Arrakis Botanical Testing Station Verdigris

val DuneCalciteWhite = Color(0xFFF6EFE6)          // Bleached Calcite Sand
val DuneWeatheredSand = Color(0xFFB8A38E)         // Weathered Erg Dust
val DuneFadedShale = Color(0xFF7D6B5A)            // Faded Basalt Dust

val DefaultZunePink = Color(0xFFEC008C)           // Iconic Zune Magenta/Pink Default
val DefaultZunePinkGlow = Color(0xFFFF2EAA)
val DefaultZuneOrange = Color(0xFFFF5500)         // Iconic Zune Sunset Orange Default

private val isDuneSkinActive: Boolean
    get() = ZuneThemeColorController.activeSkinMode == AppSkinMode.DUNE_ARRAKIS

val ZuneDarkBackground: Color
    get() = if (isDuneSkinActive) DuneSietchBasalt else ClassicZuneDarkBackground

val ZuneSurface: Color
    get() = if (isDuneSkinActive) DuneCarvedShale else ClassicZuneSurface

val ZuneSurfaceVariant: Color
    get() = if (isDuneSkinActive) DuneOrnithopterHull else ClassicZuneSurfaceVariant

val ZuneSurfaceHighlight: Color
    get() = if (isDuneSkinActive) DuneOrnithopterHighlight else ClassicZuneSurfaceHighlight

// Dynamic Artwork-Driven Theme Accents (smoothly transition as album/artist artwork or skin changes)
val ZunePink: Color
    get() = ZuneThemeColorController.animatedPrimary

val ZunePinkGlow: Color
    get() = ZuneThemeColorController.animatedGlow

val ZuneOrange: Color
    get() = ZuneThemeColorController.animatedSecondary

val ZuneAmber: Color
    get() = if (isDuneSkinActive) DuneErgSandstone else Color(0xFFFFA200)

val PlexGold: Color
    get() = if (isDuneSkinActive) DuneErgSandstone else Color(0xFFE5A00D)

val ZuneWhite = Color(0xFFFFFFFF)

val ZuneTextPrimary: Color
    get() = if (isDuneSkinActive) DuneCalciteWhite else Color(0xFFF2F2F5)

val ZuneTextSecondary: Color
    get() = if (isDuneSkinActive) DuneWeatheredSand else Color(0xFF9E9AA8)

val ZuneTextTertiary: Color
    get() = if (isDuneSkinActive) DuneFadedShale else Color(0xFF6B6775)

val ZuneAccentGradientStart: Color
    get() = ZuneThemeColorController.animatedPrimary

val ZuneAccentGradientEnd: Color
    get() = ZuneThemeColorController.animatedSecondary

val ZuneGreen: Color
    get() = if (isDuneSkinActive) DuneOasisVerdigris else Color(0xFF1ED760)

/**
 * In DuneAmp mode, [ZuneCyan] maps directly to the high-contrast Water of Life Poison Blue (`#00D8FF`)
 * used for Stillsuit Offline Water Reserve, Holtzman Bit-Perfect Purity, Sandwalk Cadence Guest DJ,
 * and the Scrubber Playhead Needle.
 */
val ZuneCyan: Color
    get() = if (isDuneSkinActive) DunePoisonBlue else Color(0xFF00C7FF)
