package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Grain
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.VinylFilterConfig
import com.example.model.VinylFilterPreset
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.roundToInt

/**
 * Special Audio Filter card for **Vinyl Warmth & Crackle** inside the Sound & Atmosphere drawer.
 *
 * Designed as a sibling to [ZuneEffectSettingsCard]: offers instant preset pills
 * (`OFF | WARM | MIDNIGHT | VINTAGE`), real-time continuous sliders for **Analog Warmth**
 * and **Vinyl Crackle**, Bit-Perfect bypass awareness, and one-tap pairing with the
 * complementary **Midnight Vinyl** live generative atmosphere.
 */
@Composable
fun VinylWarmthSettingsCard(
    config: VinylFilterConfig,
    isBitPerfectBypassed: Boolean,
    isMidnightVinylAtmosphereActive: Boolean,
    skinMode: AppSkinMode,
    onUpdateConfig: (VinylFilterConfig) -> Unit,
    onPairMidnightVinylAtmosphere: () -> Unit,
    modifier: Modifier = Modifier
) {
    val normalized = config.normalized()
    val enabled = normalized.enabled
    val isActive = enabled && !isBitPerfectBypassed
    val matchedPreset = normalized.matchedPreset()
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS

    val primaryGlow = if (isDune) DuneErgSandstone else PlexGold
    val secondaryGlow = if (isDune) DuneSpiceOrange else ZunePink

    val cardBorderColor by animateColorAsState(
        targetValue = when {
            isActive -> primaryGlow.copy(alpha = 0.65f)
            enabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.45f)
            else -> Color.Transparent
        },
        label = "vinyl_filter_card_border"
    )

    // Gentle 33⅓ RPM platter rotation on the vinyl emblem while active
    val platterTransition = rememberInfiniteTransition(label = "vinyl_emblem_spin")
    val platterDegrees by platterTransition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 5400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "vinyl_emblem_angle"
    )

    val subtitleText = when {
        enabled && isBitPerfectBypassed -> stringResource(R.string.vinyl_filter_bit_perfect_bypass)
        !enabled -> stringResource(R.string.vinyl_filter_off_subtitle)
        matchedPreset != null -> matchedPreset.description
        else -> "Custom analog curve • ${(normalized.warmth * 100).roundToInt()}% warmth, ${(normalized.crackle * 100).roundToInt()}% crackle"
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        shape = RoundedCornerShape(20.dp),
        border = if (cardBorderColor != Color.Transparent) BorderStroke(1.dp, cardBorderColor) else null,
        modifier = modifier
            .fillMaxWidth()
            .testTag("playback_settings_vinyl_filter_card")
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
                                    secondaryGlow.copy(alpha = 0.15f)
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
                // Header row (tap toggles on/off using Midnight Vinyl default preset)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            if (enabled) {
                                onUpdateConfig(normalized.copy(enabled = false))
                            } else {
                                onUpdateConfig(VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT))
                            }
                        }
                        .testTag("vinyl_filter_header_toggle"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Warm vinyl platter emblem
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isActive) {
                                    Brush.linearGradient(listOf(primaryGlow, ZuneOrange, secondaryGlow))
                                } else {
                                    Brush.linearGradient(listOf(ZuneSurfaceVariant, ZuneSurfaceHighlight))
                                }
                            )
                    ) {
                        Icon(
                            imageVector = Icons.Default.Album,
                            contentDescription = stringResource(R.string.vinyl_filter_toggle_cd),
                            tint = if (isActive) ZuneWhite else ZuneTextSecondary,
                            modifier = Modifier
                                .size(24.dp)
                                .rotate(if (isActive) platterDegrees else 0f)
                        )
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
                                text = stringResource(R.string.vinyl_filter_title),
                                style = MaterialTheme.typography.titleSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = when {
                                    isActive -> primaryGlow.copy(alpha = 0.24f)
                                    enabled && isBitPerfectBypassed -> PlexGold.copy(alpha = 0.20f)
                                    else -> ZuneSurfaceVariant
                                }
                            ) {
                                Text(
                                    text = when {
                                        enabled && isBitPerfectBypassed -> "BYPASSED"
                                        else -> normalized.statusBadgeLabel()
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = when {
                                        isActive -> primaryGlow
                                        enabled && isBitPerfectBypassed -> PlexGold
                                        else -> ZuneTextTertiary
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 9.sp,
                                    modifier = Modifier
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                        .testTag("vinyl_filter_status_badge")
                                )
                            }
                        }

                        Text(
                            text = subtitleText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (enabled && isBitPerfectBypassed) PlexGold else ZuneTextSecondary
                        )
                    }
                }

                // 4-segment tactile mode selector strip: OFF | WARM | MIDNIGHT | VINTAGE
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    VinylPresetPill(
                        label = "OFF",
                        selected = !enabled,
                        isPrimaryActive = false,
                        primaryGlow = primaryGlow,
                        secondaryGlow = secondaryGlow,
                        onClick = { onUpdateConfig(normalized.copy(enabled = false)) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("vinyl_filter_preset_off")
                    )
                    VinylFilterPreset.entries.forEach { preset ->
                        val isPresetSelected = enabled && matchedPreset == preset
                        VinylPresetPill(
                            label = preset.label.uppercase(),
                            selected = isPresetSelected,
                            isPrimaryActive = isPresetSelected && !isBitPerfectBypassed,
                            primaryGlow = primaryGlow,
                            secondaryGlow = secondaryGlow,
                            onClick = { onUpdateConfig(VinylFilterConfig.fromPreset(preset)) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("vinyl_filter_preset_${preset.id}")
                        )
                    }
                }

                // Continuous Warmth & Crackle sliders + Midnight Vinyl atmosphere pairing
                AnimatedVisibility(
                    visible = enabled,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
                        )

                        // Slider 1: Analog Warmth & Cartridge Roll-Off
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Waves,
                                        contentDescription = null,
                                        tint = primaryGlow,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.vinyl_filter_warmth_label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextPrimary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${(normalized.warmth * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = primaryGlow,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.testTag("vinyl_filter_warmth_value")
                                )
                            }

                            Slider(
                                value = normalized.warmth,
                                onValueChange = { nextWarmth ->
                                    onUpdateConfig(
                                        normalized.copy(
                                            enabled = true,
                                            warmth = nextWarmth.coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = primaryGlow,
                                    activeTrackColor = primaryGlow,
                                    inactiveTrackColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vinyl_filter_warmth_slider")
                            )
                        }

                        // Slider 2: Vinyl Crackle & Dust Texture
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Grain,
                                        contentDescription = null,
                                        tint = secondaryGlow,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.vinyl_filter_crackle_label),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextPrimary,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${(normalized.crackle * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = secondaryGlow,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.testTag("vinyl_filter_crackle_value")
                                )
                            }

                            Slider(
                                value = normalized.crackle,
                                onValueChange = { nextCrackle ->
                                    onUpdateConfig(
                                        normalized.copy(
                                            enabled = true,
                                            crackle = nextCrackle.coerceIn(0f, 1f)
                                        )
                                    )
                                },
                                valueRange = 0f..1f,
                                colors = SliderDefaults.colors(
                                    thumbColor = secondaryGlow,
                                    activeTrackColor = secondaryGlow,
                                    inactiveTrackColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("vinyl_filter_crackle_slider")
                            )
                        }

                        // One-tap complementary pairing with Midnight Vinyl generative atmosphere
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isMidnightVinylAtmosphereActive) {
                                primaryGlow.copy(alpha = 0.16f)
                            } else {
                                ZuneSurfaceVariant
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isMidnightVinylAtmosphereActive) {
                                    primaryGlow.copy(alpha = 0.55f)
                                } else {
                                    ZuneSurfaceHighlight
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .clickable(enabled = !isMidnightVinylAtmosphereActive) {
                                    onPairMidnightVinylAtmosphere()
                                }
                                .testTag("vinyl_filter_pair_atmosphere_button")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (isMidnightVinylAtmosphereActive) {
                                        Icons.Default.CheckCircle
                                    } else {
                                        Icons.Default.Album
                                    },
                                    contentDescription = null,
                                    tint = primaryGlow,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = if (isMidnightVinylAtmosphereActive) {
                                        stringResource(R.string.vinyl_filter_paired_midnight_vinyl)
                                    } else {
                                        stringResource(R.string.vinyl_filter_pair_midnight_vinyl)
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isMidnightVinylAtmosphereActive) primaryGlow else ZuneWhite,
                                    fontWeight = FontWeight.SemiBold,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }

                        if (!isBitPerfectBypassed) {
                            Text(
                                text = stringResource(R.string.vinyl_filter_exclusive_note),
                                style = MaterialTheme.typography.labelSmall,
                                color = primaryGlow.copy(alpha = 0.86f),
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VinylPresetPill(
    label: String,
    selected: Boolean,
    isPrimaryActive: Boolean,
    primaryGlow: Color,
    secondaryGlow: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val pillBrush = when {
        !selected -> Brush.horizontalGradient(listOf(ZuneSurfaceVariant, ZuneSurfaceVariant))
        !isPrimaryActive -> Brush.horizontalGradient(listOf(ZuneSurfaceHighlight, ZuneSurfaceHighlight))
        else -> Brush.horizontalGradient(listOf(primaryGlow.copy(alpha = 0.90f), secondaryGlow.copy(alpha = 0.84f)))
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(pillBrush)
            .border(
                width = 1.dp,
                color = if (selected && isPrimaryActive) ZuneWhite.copy(alpha = 0.45f) else Color.Transparent,
                shape = RoundedCornerShape(10.dp)
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) ZuneWhite else ZuneTextSecondary,
            fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
