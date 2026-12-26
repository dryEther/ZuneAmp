package com.example.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Air
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.animation.core.LinearEasing
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.VinylFilterConfig
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Returns the human-readable mode name for [level] (`0 = Off`, `1 = Zune Effect`, `2 = Zune Effect +`).
 */
fun zuneEffectLevelTitle(level: Int, isDune: Boolean = false): String {
    return when (level.coerceIn(0, 2)) {
        1 -> "Zune Effect"
        2 -> "Zune Effect +"
        else -> "Off"
    }
}

/**
 * Returns a concise acoustic summary of what each Zune Effect mode delivers.
 */
fun zuneEffectLevelDescription(level: Int): String {
    return when (level.coerceIn(0, 2)) {
        1 -> "Natural open-air stage, crisp BBE separation & tight Mach3Bass punch"
        2 -> "Enhanced Feel the Wind — wider 3D Haas stage, airy highs & fuller clean bass"
        else -> "Tap to toggle Zune Effect or Zune Effect + (mutually exclusive with PEQ)"
    }
}

/**
 * Unified Special Audio Filter icon button used on Now Playing (portrait & horizontal Dock Mode).
 * - **Single tap** cycles The Zune Effect (`Off -> Zune Effect -> Zune Effect + -> Off`), or when
 *   Vinyl Effects are active, cycles Vinyl presets (`Warm -> Midnight -> Vintage -> Off`).
 * - **Double tap** shifts directly between **The Zune Effect** and **Vinyl Warmth & Crackle**
 *   (users can further tweak Warmth & Crackle sliders inside Sound & Atmosphere settings).
 * - **Long press** (optional) opens Sound & Atmosphere settings for immediate slider tweaking.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ZuneEffectIconButton(
    level: Int,
    isBitPerfectBypassed: Boolean,
    skinMode: AppSkinMode,
    onCycleLevel: () -> Unit,
    modifier: Modifier = Modifier,
    vinylFilter: VinylFilterConfig = VinylFilterConfig(),
    onDoubleTapVinylShift: (() -> Unit)? = null,
    onLongPressSettings: (() -> Unit)? = null,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 22.dp
) {
    val clampedLevel = level.coerceIn(0, 2)
    val isVinylEnabled = vinylFilter.enabled
    val isVinylActive = isVinylEnabled && !isBitPerfectBypassed
    val isZuneEnabled = !isVinylEnabled && clampedLevel > 0
    val isPlus = !isVinylEnabled && clampedLevel == 2
    val isZuneActive = isZuneEnabled && !isBitPerfectBypassed
    val isAnyEnabled = isVinylEnabled || isZuneEnabled
    val isAnyActive = isVinylActive || isZuneActive

    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryGlow = when {
        isVinylEnabled -> if (isDune) DuneErgSandstone else PlexGold
        else -> if (isDune) DuneSpiceOrange else ZunePink
    }
    val secondaryGlow = when {
        isVinylEnabled -> if (isDune) DuneSpiceOrange else ZunePink
        else -> if (isDune) DunePoisonBlue else ZuneCyan
    }
    val levelIntensity = when {
        isVinylEnabled -> 0.78f
        isPlus -> 0.9f
        else -> 0.45f
    }

    val iconTint by animateColorAsState(
        targetValue = when {
            isVinylActive -> primaryGlow
            isZuneActive -> if (isPlus) primaryGlow else secondaryGlow
            isAnyEnabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.72f)
            else -> ZuneTextSecondary
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "zune_effect_icon_tint"
    )
    val iconScale by animateFloatAsState(
        targetValue = when {
            isVinylActive -> 1.09f
            isZuneActive && isPlus -> 1.10f
            isZuneActive -> 1.05f
            else -> 1.0f
        },
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium),
        label = "zune_effect_icon_scale"
    )

    val auraAlpha = if (isAnyActive) {
        val pulseTransition = rememberInfiniteTransition(label = "zune_effect_aura")
        pulseTransition.animateFloat(
            initialValue = 0.14f + levelIntensity * 0.12f,
            targetValue = 0.28f + levelIntensity * 0.20f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = if (isPlus || isVinylEnabled) 1350 else 1650, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "zune_effect_aura_alpha"
        ).value
    } else {
        0f
    }
    val vinylSpinDeg = if (isVinylActive) {
        val spinTransition = rememberInfiniteTransition(label = "zune_effect_vinyl_spin")
        spinTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 4800, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "zune_effect_vinyl_icon_spin"
        ).value
    } else {
        0f
    }

    val accessibilityLabel = if (isVinylEnabled) {
        stringResource(R.string.vinyl_effect_button_cd, vinylFilter.statusBadgeLabel())
    } else {
        "${stringResource(R.string.zune_effect_toggle_cd)} (${zuneEffectLevelTitle(clampedLevel, isDune)})"
    }

    val interactionSource = remember { MutableInteractionSource() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(buttonSize.coerceAtLeast(48.dp))
            .clip(CircleShape)
            .semantics { contentDescription = accessibilityLabel }
            .combinedClickable(
                interactionSource = interactionSource,
                indication = ripple(bounded = false, radius = 24.dp),
                role = Role.Button,
                onClick = onCycleLevel,
                onDoubleClick = onDoubleTapVinylShift,
                onLongClick = onLongPressSettings
            )
            .testTag("now_playing_zune_effect_button")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(36.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .then(
                        if (isAnyActive) {
                            Modifier
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            primaryGlow.copy(alpha = auraAlpha),
                                            secondaryGlow.copy(alpha = auraAlpha)
                                        )
                                    )
                                )
                                .border(
                                    width = if (isPlus || isVinylActive) 1.5.dp else 1.dp,
                                    brush = Brush.linearGradient(
                                        colors = listOf(
                                            primaryGlow.copy(alpha = 0.85f),
                                            secondaryGlow.copy(alpha = 0.90f)
                                        )
                                    ),
                                    shape = CircleShape
                                )
                        } else if (isAnyEnabled && isBitPerfectBypassed) {
                            Modifier.border(
                                width = 1.dp,
                                color = PlexGold.copy(alpha = 0.45f),
                                shape = CircleShape
                            )
                        } else {
                            Modifier
                        }
                    )
            ) {
                Icon(
                    imageVector = if (isVinylEnabled) Icons.Default.Album else Icons.Default.Air,
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier
                        .size(iconSize)
                        .scale(iconScale)
                        .rotate(if (isVinylActive) vinylSpinDeg else 0f)
                )
            }

            if (isPlus) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 1.dp)
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(
                            if (isBitPerfectBypassed) PlexGold else primaryGlow
                        )
                        .border(1.dp, Color(0xFF0A0A0E), CircleShape)
                        .testTag("now_playing_zune_effect_plus_badge")
                ) {
                    Text(
                        text = "+",
                        color = ZuneWhite,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 11.sp,
                        textAlign = TextAlign.Center
                    )
                }
            } else if (isVinylEnabled) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 2.dp, y = 1.dp)
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(
                            if (isBitPerfectBypassed) PlexGold else primaryGlow
                        )
                        .border(1.dp, Color(0xFF0A0A0E), CircleShape)
                        .testTag("now_playing_vinyl_effect_badge")
                ) {
                    Text(
                        text = "V",
                        color = Color(0xFF0A0A0E),
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        lineHeight = 9.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

/**
 * One-tap Bit-Perfect Audio toggle icon placed immediately to the right of [ZuneEffectIconButton]
 * as part of the mutually exclusive `[PEQ] [Zune Effect] [Bit-Perfect]` audio group.
 * Displays a luminous gold/cyan audiophile aura when active.
 */
@Composable
fun BitPerfectIconButton(
    isActive: Boolean,
    skinMode: AppSkinMode,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 22.dp
) {
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryGlow = if (isDune) DunePoisonBlue else PlexGold
    val secondaryGlow = if (isDune) DuneSpiceOrange else ZuneCyan

    val iconTint by animateColorAsState(
        targetValue = if (isActive) primaryGlow else ZuneTextSecondary,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "bit_perfect_icon_tint"
    )
    val iconScale by animateFloatAsState(
        targetValue = if (isActive) 1.07f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "bit_perfect_icon_scale"
    )

    val pulseTransition = rememberInfiniteTransition(label = "bit_perfect_aura")
    val auraAlpha by pulseTransition.animateFloat(
        initialValue = 0.16f,
        targetValue = 0.34f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "bit_perfect_aura_alpha"
    )

    IconButton(
        onClick = onToggle,
        modifier = modifier
            .size(buttonSize)
            .testTag("now_playing_bit_perfect_button")
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .then(
                    if (isActive) {
                        Modifier
                            .background(
                                Brush.linearGradient(
                                    colors = listOf(
                                        primaryGlow.copy(alpha = auraAlpha),
                                        secondaryGlow.copy(alpha = auraAlpha * 0.72f)
                                    )
                                )
                            )
                            .border(
                                width = 1.2.dp,
                                brush = Brush.linearGradient(
                                    colors = listOf(
                                        primaryGlow.copy(alpha = 0.90f),
                                        secondaryGlow.copy(alpha = 0.75f)
                                    )
                                ),
                                shape = CircleShape
                            )
                    } else {
                        Modifier
                    }
                )
        ) {
            Icon(
                imageVector = Icons.Default.HighQuality,
                contentDescription = "${stringResource(R.string.bit_perfect_toggle_cd)} (${if (isActive) "On" else "Off"})",
                tint = iconTint,
                modifier = Modifier
                    .size(iconSize)
                    .scale(iconScale)
            )
        }
    }
}

/**
 * Unified mutually exclusive 3-icon audio processing group: **[PEQ] [Zune Effect] [Bit-Perfect]**.
 * Because all three slots have identical width and symmetric spacing, placing this composable in a
 * horizontally centered container aligns [ZuneEffectIconButton] dead-center directly beneath the
 * Now Playing Play/Pause button, with PEQ to its left and [BitPerfectIconButton] to its right.
 */
@Composable
fun NowPlayingAudioModeGroup(
    isPeqEnabled: Boolean,
    zuneEffectLevel: Int,
    isBitPerfectActive: Boolean,
    skinMode: AppSkinMode,
    onOpenPeq: () -> Unit,
    onCycleZuneEffect: () -> Unit,
    onToggleBitPerfect: () -> Unit,
    modifier: Modifier = Modifier,
    vinylFilter: VinylFilterConfig = VinylFilterConfig(),
    onDoubleTapVinylShift: (() -> Unit)? = null,
    onLongPressSpecialFilterSettings: (() -> Unit)? = null,
    buttonSize: Dp = 48.dp,
    iconSize: Dp = 22.dp
) {
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val isPeqActive = isPeqEnabled && !isBitPerfectActive
    val clampedZune = zuneEffectLevel.coerceIn(0, 2)
    val isVinylActive = vinylFilter.enabled && !isBitPerfectActive
    val isZuneActive = !vinylFilter.enabled && clampedZune > 0 && !isBitPerfectActive

    val peqAccent = if (isDune) DuneSpiceOrange else ZunePink
    val vinylAccent = if (isDune) DuneErgSandstone else PlexGold
    val zuneAccent = when {
        clampedZune == 2 -> if (isDune) DuneSpiceOrange else ZunePink
        else -> if (isDune) DunePoisonBlue else ZuneCyan
    }
    val bitPerfectAccent = if (isDune) DunePoisonBlue else PlexGold

    val capsuleBorderColor by animateColorAsState(
        targetValue = when {
            isPeqActive -> peqAccent.copy(alpha = 0.45f)
            isVinylActive -> vinylAccent.copy(alpha = 0.56f)
            isZuneActive -> zuneAccent.copy(alpha = 0.48f)
            isBitPerfectActive -> bitPerfectAccent.copy(alpha = 0.50f)
            else -> Color.White.copy(alpha = 0.10f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "audio_mode_group_border"
    )
    val peqTint by animateColorAsState(
        targetValue = if (isPeqActive) peqAccent else ZuneTextSecondary,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "peq_group_icon_tint"
    )
    val peqScale by animateFloatAsState(
        targetValue = if (isPeqActive) 1.06f else 1.0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "peq_group_icon_scale"
    )

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(26.dp))
            .background(ZuneSurfaceVariant.copy(alpha = 0.36f))
            .border(
                width = 1.dp,
                color = capsuleBorderColor,
                shape = RoundedCornerShape(26.dp)
            )
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("now_playing_audio_dsp_group"),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // 1. PEQ (Left)
        IconButton(
            onClick = onOpenPeq,
            modifier = Modifier
                .size(buttonSize)
                .testTag("now_playing_peq_button")
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .then(
                        if (isPeqActive) {
                            Modifier
                                .background(peqAccent.copy(alpha = 0.22f))
                                .border(
                                    width = 1.2.dp,
                                    color = peqAccent.copy(alpha = 0.85f),
                                    shape = CircleShape
                                )
                        } else {
                            Modifier
                        }
                    )
            ) {
                Icon(
                    imageVector = Icons.Default.GraphicEq,
                    contentDescription = stringResource(R.string.peq_open_button_cd),
                    tint = peqTint,
                    modifier = Modifier
                        .size(iconSize)
                        .scale(peqScale)
                )
            }
        }

        // 2. Zune Effect / Double-Tap Vinyl Effects (Center — aligned directly beneath Play/Pause)
        ZuneEffectIconButton(
            level = clampedZune,
            isBitPerfectBypassed = isBitPerfectActive,
            skinMode = skinMode,
            onCycleLevel = onCycleZuneEffect,
            vinylFilter = vinylFilter,
            onDoubleTapVinylShift = onDoubleTapVinylShift,
            onLongPressSettings = onLongPressSpecialFilterSettings,
            buttonSize = buttonSize,
            iconSize = iconSize
        )

        // 3. Bit-Perfect (Right)
        BitPerfectIconButton(
            isActive = isBitPerfectActive,
            skinMode = skinMode,
            onToggle = onToggleBitPerfect,
            buttonSize = buttonSize,
            iconSize = iconSize
        )
    }
}

/**
 * Compact one-tap `ZUNE FX` cycling pill shown inside the Graphical PEQ sheet header.
 * Displays `ZUNE FX` when off or standard active, and `ZUNE FX +` when enhanced mode is active;
 * tapping cycles `Off -> Zune Effect -> Zune Effect + -> Off` (mutually exclusive with PEQ).
 */
@Composable
fun ZuneEffectStatusPill(
    level: Int,
    isBitPerfectBypassed: Boolean,
    skinMode: AppSkinMode,
    onCycleLevel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val clampedLevel = level.coerceIn(0, 2)
    val enabled = clampedLevel > 0
    val isPlus = clampedLevel == 2
    val isActive = enabled && !isBitPerfectBypassed
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryGlow = if (isDune) DuneSpiceOrange else ZunePink
    val secondaryGlow = if (isDune) DunePoisonBlue else ZuneCyan

    val borderColor by animateColorAsState(
        targetValue = when {
            isActive && isPlus -> primaryGlow.copy(alpha = 0.90f)
            isActive -> secondaryGlow.copy(alpha = 0.88f)
            enabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.55f)
            else -> ZuneSurfaceHighlight
        },
        label = "zune_fx_pill_border"
    )
    val contentTint by animateColorAsState(
        targetValue = when {
            isActive -> ZuneWhite
            enabled && isBitPerfectBypassed -> PlexGold
            else -> ZuneTextSecondary
        },
        label = "zune_fx_pill_tint"
    )

    Surface(
        shape = RoundedCornerShape(10.dp),
        color = Color.Transparent,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(
                if (isActive) {
                    Brush.horizontalGradient(
                        colors = listOf(
                            primaryGlow.copy(alpha = if (isPlus) 0.46f else 0.34f),
                            secondaryGlow.copy(alpha = if (isPlus) 0.36f else 0.30f)
                        )
                    )
                } else {
                    Brush.horizontalGradient(
                        colors = listOf(ZuneSurfaceVariant, ZuneSurfaceVariant)
                    )
                }
            )
            .clickable(onClick = onCycleLevel)
            .testTag("peq_zune_effect_pill")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Air,
                contentDescription = stringResource(R.string.zune_effect_toggle_cd),
                tint = if (isActive) {
                    if (isPlus) primaryGlow else secondaryGlow
                } else {
                    contentTint
                },
                modifier = Modifier.size(14.dp)
            )
            Text(
                text = when (clampedLevel) {
                    2 -> "ZUNE FX +"
                    1 -> "ZUNE FX • ON"
                    else -> stringResource(R.string.zune_effect_pill_label)
                },
                style = MaterialTheme.typography.labelSmall,
                color = contentTint,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }
    }
}

/**
 * Featured mode selector card for **The Zune Effect** displayed in Sound & Atmosphere settings.
 * Lets users tap the card to cycle `Off -> Zune Effect -> Zune Effect + -> Off` or select any of
 * the 3 pills (`OFF`, `ZUNE EFFECT`, `ZUNE EFFECT +`) directly, while noting mutual exclusion with PEQ.
 */
@Composable
fun ZuneEffectSettingsCard(
    level: Int,
    isBitPerfectBypassed: Boolean,
    skinMode: AppSkinMode,
    onSelectLevel: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val clampedLevel = level.coerceIn(0, 2)
    val enabled = clampedLevel > 0
    val isPlus = clampedLevel == 2
    val isActive = enabled && !isBitPerfectBypassed
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val primaryGlow = if (isDune) DuneSpiceOrange else ZunePink
    val secondaryGlow = if (isDune) DunePoisonBlue else ZuneCyan

    val cardBorderColor by animateColorAsState(
        targetValue = when {
            isActive && isPlus -> primaryGlow.copy(alpha = 0.65f)
            isActive -> secondaryGlow.copy(alpha = 0.60f)
            enabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.45f)
            else -> Color.Transparent
        },
        label = "zune_fx_card_border"
    )

    Card(
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        shape = RoundedCornerShape(20.dp),
        border = if (cardBorderColor != Color.Transparent) BorderStroke(1.dp, cardBorderColor) else null,
        modifier = modifier
            .fillMaxWidth()
            .clickable {
                val next = when (clampedLevel) {
                    0 -> 1
                    1 -> 2
                    else -> 0
                }
                onSelectLevel(next)
            }
            .testTag("playback_settings_zune_effect_card")
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isActive) {
                        Modifier.background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    primaryGlow.copy(alpha = 0.16f),
                                    Color.Transparent,
                                    secondaryGlow.copy(alpha = 0.16f)
                                )
                            )
                        )
                    } else {
                        Modifier
                    }
                )
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Luminous emblem with optional + indicator
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(44.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isActive) {
                                        Brush.linearGradient(listOf(primaryGlow, secondaryGlow))
                                    } else {
                                        Brush.linearGradient(listOf(ZuneSurfaceVariant, ZuneSurfaceHighlight))
                                    }
                                )
                        ) {
                            Icon(
                                imageVector = Icons.Default.Air,
                                contentDescription = stringResource(R.string.zune_effect_toggle_cd),
                                tint = if (isActive) ZuneWhite else ZuneTextSecondary,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                        if (isPlus) {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.BottomEnd)
                                    .offset(x = 3.dp, y = 3.dp)
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(if (isBitPerfectBypassed) PlexGold else primaryGlow)
                                    .border(1.dp, Color(0xFF0A0A0E), CircleShape)
                            ) {
                                Text(
                                    text = "+",
                                    color = ZuneWhite,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    lineHeight = 11.sp
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(14.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.zune_effect_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = when {
                                    isActive && isPlus -> primaryGlow.copy(alpha = 0.24f)
                                    isActive -> secondaryGlow.copy(alpha = 0.22f)
                                    enabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.20f)
                                    else -> ZuneSurfaceVariant
                                }
                            ) {
                                Text(
                                    text = when {
                                        isActive -> zuneEffectLevelTitle(clampedLevel, isDune).uppercase()
                                        enabled && isBitPerfectBypassed -> if (isPlus) "BYPASSED (+)" else "BYPASSED"
                                        else -> stringResource(R.string.zune_effect_off_status).uppercase()
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        isActive && isPlus -> primaryGlow
                                        isActive -> secondaryGlow
                                        enabled && isBitPerfectBypassed -> PlexGold
                                        else -> ZuneTextTertiary
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                )
                            }
                        }

                        Text(
                            text = if (enabled && isBitPerfectBypassed) {
                                stringResource(R.string.zune_effect_bit_perfect_bypass)
                            } else {
                                zuneEffectLevelDescription(clampedLevel)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (enabled && isBitPerfectBypassed) PlexGold else ZuneTextSecondary
                        )
                    }
                }

                // 3-segment tactile mode selector strip: OFF | ZUNE EFFECT | ZUNE EFFECT +
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val modes = listOf(0 to "OFF", 1 to "ZUNE EFFECT", 2 to "ZUNE EFFECT +")
                    modes.forEach { (lvl, label) ->
                        val selected = clampedLevel == lvl
                        val pillBrush = when {
                            !selected -> Brush.horizontalGradient(listOf(ZuneSurfaceVariant, ZuneSurfaceVariant))
                            lvl == 0 -> Brush.horizontalGradient(listOf(ZuneSurfaceHighlight, ZuneSurfaceHighlight))
                            lvl == 2 -> Brush.horizontalGradient(listOf(primaryGlow, secondaryGlow))
                            else -> Brush.horizontalGradient(listOf(secondaryGlow.copy(alpha = 0.85f), primaryGlow.copy(alpha = 0.78f)))
                        }
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(pillBrush)
                                .border(
                                    width = 1.dp,
                                    color = if (selected && lvl > 0) ZuneWhite.copy(alpha = 0.45f) else Color.Transparent,
                                    shape = RoundedCornerShape(10.dp)
                                )
                                .clickable { onSelectLevel(lvl) }
                                .testTag("zune_effect_level_pill_$lvl")
                        ) {
                            Text(
                                text = label,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (selected) ZuneWhite else ZuneTextSecondary,
                                fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                fontSize = 10.sp,
                                maxLines = 1
                            )
                        }
                    }
                }

                Text(
                    text = if (enabled && !isBitPerfectBypassed) {
                        stringResource(R.string.zune_effect_peq_exclusive_note)
                    } else {
                        stringResource(R.string.zune_effect_double_tap_vinyl_hint)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled && !isBitPerfectBypassed) secondaryGlow.copy(alpha = 0.88f) else ZuneTextTertiary,
                    fontSize = 10.sp
                )
            }
        }
    }
}
