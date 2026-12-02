package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import com.example.model.AppSkinMode

@Composable
fun MyApplicationTheme(
    skinMode: AppSkinMode = ZuneThemeColorController.activeSkinMode,
    content: @Composable () -> Unit
) {
    val targetPalette = ZuneThemeColorController.targetPalette

    val animatedPrimary by animateColorAsState(
        targetValue = targetPalette.primaryAccent,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "zune_theme_primary_accent"
    )
    val animatedSecondary by animateColorAsState(
        targetValue = targetPalette.secondaryAccent,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "zune_theme_secondary_accent"
    )
    val animatedGlow by animateColorAsState(
        targetValue = targetPalette.primaryGlow,
        animationSpec = tween(durationMillis = 650, easing = FastOutSlowInEasing),
        label = "zune_theme_primary_glow"
    )

    SideEffect {
        ZuneThemeColorController.animatedPrimary = animatedPrimary
        ZuneThemeColorController.animatedSecondary = animatedSecondary
        ZuneThemeColorController.animatedGlow = animatedGlow
    }

    val dynamicColorScheme = remember(animatedPrimary, animatedSecondary, animatedGlow, skinMode) {
        darkColorScheme(
            primary = animatedPrimary,
            onPrimary = ZuneWhite,
            primaryContainer = ZuneSurfaceVariant,
            onPrimaryContainer = animatedGlow,
            secondary = animatedSecondary,
            onSecondary = ZuneWhite,
            secondaryContainer = ZuneSurfaceHighlight,
            onSecondaryContainer = ZuneAmber,
            tertiary = if (skinMode == AppSkinMode.DUNE_ARRAKIS) DunePoisonBlue else PlexGold,
            onTertiary = ZuneBlack,
            background = ZuneDarkBackground,
            onBackground = ZuneTextPrimary,
            surface = ZuneSurface,
            onSurface = ZuneTextPrimary,
            surfaceVariant = ZuneSurfaceVariant,
            onSurfaceVariant = ZuneTextSecondary,
            outline = ZuneTextTertiary
        )
    }

    MaterialTheme(
        colorScheme = dynamicColorScheme,
        typography = typographyForSkin(skinMode),
        content = content
    )
}
