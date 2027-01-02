package com.example.ui.components

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.core.content.ContextCompat
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import com.example.data.player.AtmosphereEngineSnapshot
import com.example.data.player.PlaybackDiagnosticsLog
import com.example.data.player.PlaybackDiagnosticsSnapshot
import com.example.data.player.UsbDacSignalSnapshot
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import com.example.model.DjMode
import com.example.model.PlaybackSettings
import com.example.ui.theme.DefaultZuneOrange
import com.example.ui.theme.DefaultZunePink
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.DuneWaterPoisonBlue
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneAmber
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite
import com.example.ui.screens.ZuneAccentChoice
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlaybackSettingsSheet(
    settings: PlaybackSettings,
    onUpdateSettings: (PlaybackSettings) -> Unit,
    onTestTransition: () -> Unit,
    onDismiss: () -> Unit,
    usbDacSnapshot: UsbDacSignalSnapshot = UsbDacSignalSnapshot(),
    onRescanUsbDac: () -> Unit = {},
    atmosphereSnapshot: AtmosphereEngineSnapshot = AtmosphereEngineSnapshot(),
    onCollectAtmospherePacks: () -> Unit = {},
    onPreviewSecondaryEffect: () -> Unit = {},
    onDownloadAndEnableSkinPack: ((String) -> Unit)? = null,
    playbackDiagnostics: PlaybackDiagnosticsSnapshot = PlaybackDiagnosticsSnapshot(),
    isHealingServerRoute: Boolean = false,
    onHealServerRoute: () -> Unit = {},
    onClearDiagnostics: () -> Unit = {},
    savedDeviceAudioProfiles: List<com.example.model.DeviceAudioProfile> = emptyList(),
    onDeleteDeviceAudioProfile: (String) -> Unit = {},
    onClearAllDeviceAudioProfiles: () -> Unit = {}
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()
    val dismissWithAnimation: () -> Unit = {
        coroutineScope.launch {
            try {
                sheetState.hide()
            } finally {
                onDismiss()
            }
        }
    }
    val context = LocalContext.current
    var showGraphicalPeq by remember { mutableStateOf(false) }
    val isBitPerfectActive = settings.isEffectiveBitPerfect(usbDacSnapshot.isUsbDacConnected)
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZuneDarkBackground,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 6.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ZuneSurfaceVariant)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag("sound_and_atmosphere_sheet")
        ) {
            // --- HEADER (swipe down anywhere on header closes sheet smoothly) ---
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .pointerInput(Unit) {
                        var dragAccumulator = 0f
                        detectVerticalDragGestures(
                            onDragStart = { dragAccumulator = 0f },
                            onVerticalDrag = { _, dragAmount ->
                                if (dragAmount > 0f) dragAccumulator += dragAmount
                            },
                            onDragEnd = {
                                if (dragAccumulator >= 56.dp.toPx()) {
                                    dismissWithAnimation()
                                }
                                dragAccumulator = 0f
                            },
                            onDragCancel = { dragAccumulator = 0f }
                        )
                    },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                            "Arrakis Field Deck & Acoustics"
                        } else {
                            "Sound & Atmosphere"
                        },
                        style = MaterialTheme.typography.headlineSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                            "Fremen stillsuit acoustics, 3D Arrakis soundscapes & Holtzman DAC"
                        } else {
                            "Ambient background, transitions & audio quality"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("close_playback_settings_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = ZuneTextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // =========================================================================
            // 00. INSTALLED SKIN SELECTOR (ONLY SHOWN WHEN AN EXTRA PACK IS INSTALLED)
            // =========================================================================
            val installedSkins = AppSkinMode.entries.filter {
                it.isBuiltInDefault || settings.installedSkinPackIds.contains(it.id)
            }
            if (installedSkins.size > 1) {
                SheetSectionHeader(title = "Active Player Skin")
                Card(
                    colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("playback_sheet_skin_selector_card")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        installedSkins.forEach { skinMode ->
                            val isSelected = settings.activeSkinMode == skinMode
                            val accentColor = if (skinMode == AppSkinMode.DUNE_ARRAKIS) DuneSpiceOrange else DefaultZunePink
                            val displayTitle = skinMode.title.substringBefore(":").trim().ifBlank { skinMode.title }
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        val nextAtm = settings.selectedAtmosphere.mapToSkin(skinMode)
                                        onUpdateSettings(
                                            settings.copy(
                                                activeSkinMode = skinMode,
                                                selectedAtmosphere = nextAtm
                                            )
                                        )
                                    }
                                    .testTag("playback_sheet_skin_option_${skinMode.id}"),
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) accentColor.copy(alpha = 0.20f) else ZuneSurfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) accentColor else Color.Transparent,
                                            shape = RoundedCornerShape(14.dp)
                                        )
                                        .padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = displayTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f).padding(end = 10.dp)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = if (isSelected) ZuneSurfaceHighlight else accentColor
                                    ) {
                                        Text(
                                            text = if (isSelected) "APPLIED" else "APPLY",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (isSelected) ZuneTextTertiary else ZuneWhite,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))
            }

            // =========================================================================
            // 0A-0. SPECIAL AUDIO FILTERS (THE ZUNE EFFECT & VINYL WARMTH / CRACKLE)
            // =========================================================================
            SheetSectionHeader(
                title = stringResource(com.example.R.string.special_audio_filters_header)
            )
            ZuneEffectSettingsCard(
                level = settings.zuneEffectLevel,
                isBitPerfectBypassed = isBitPerfectActive,
                skinMode = settings.activeSkinMode,
                onSelectLevel = { level ->
                    onUpdateSettings(settings.withZuneEffectLevel(level))
                }
            )

            Spacer(modifier = Modifier.height(12.dp))

            VinylWarmthSettingsCard(
                config = settings.vinylFilter,
                isBitPerfectBypassed = isBitPerfectActive,
                isMidnightVinylAtmosphereActive = settings.selectedAtmosphere == AtmosphereType.MIDNIGHT_VINYL,
                skinMode = settings.activeSkinMode,
                onUpdateConfig = { updated ->
                    onUpdateSettings(settings.withVinylFilter(updated))
                },
                onPairMidnightVinylAtmosphere = {
                    val ensuredFilter = if (settings.vinylFilter.enabled) {
                        settings.vinylFilter
                    } else {
                        com.example.model.VinylFilterConfig.fromPreset(com.example.model.VinylFilterPreset.MIDNIGHT)
                    }
                    onUpdateSettings(
                        settings
                            .withVinylFilter(ensuredFilter)
                            .copy(
                                selectedAtmosphere = AtmosphereType.MIDNIGHT_VINYL,
                                atmosphereVolume = settings.atmosphereVolume.coerceAtLeast(0.35f)
                            )
                    )
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            // =========================================================================
            // 0A. GRAPHICAL PARAMETRIC EQ (8-BAND REAL-TIME BIQUAD DSP)
            // =========================================================================
            SheetSectionHeader(
                title = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                    "Holtzman Graphical Parametric EQ"
                } else {
                    "Graphical Parametric EQ"
                }
            )
            GraphicalPeqPreviewCard(
                config = settings.parametricEq,
                isBitPerfectActive = isBitPerfectActive,
                skinMode = settings.activeSkinMode,
                onToggleEnabled = { enabled ->
                    onUpdateSettings(
                        settings.withParametricEq(
                            settings.parametricEq.copy(enabled = enabled)
                        )
                    )
                },
                onOpenEditor = { showGraphicalPeq = true }
            )

            Spacer(modifier = Modifier.height(14.dp))

            AutoEqPerDeviceCard(
                settings = settings,
                usbDacSnapshot = usbDacSnapshot,
                savedProfiles = savedDeviceAudioProfiles,
                onToggleEnabled = { enabled ->
                    onUpdateSettings(settings.copy(autoEqPerDeviceEnabled = enabled))
                },
                onDeleteProfile = onDeleteDeviceAudioProfile,
                onClearAllProfiles = onClearAllDeviceAudioProfiles
            )

            Spacer(modifier = Modifier.height(18.dp))

            // =========================================================================
            // 0. ACCENT COLOR (Interactive Rainbow Bar)
            // =========================================================================
            SheetSectionHeader(title = "Appearance & Accent Color")
            ZuneRainbowColorBar(modifier = Modifier.fillMaxWidth())

            Spacer(modifier = Modifier.height(18.dp))

            // =========================================================================
            // 0B. PROGRESS BAR DESIGN (Simple, Pixel Wavy, Plexamp Pitch Diagram)
            // =========================================================================
            SheetSectionHeader(
                title = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                    "Acoustic Telemetry Waveform"
                } else {
                    "Progress Bar Design"
                }
            )
            ProgressBarStyleSelectorCard(
                selectedStyle = settings.progressBarStyle,
                onSelectStyle = { style ->
                    onUpdateSettings(settings.copy(progressBarStyle = style))
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            // =========================================================================
            // 1. AMBIENT SOUNDSCAPE (Strictly linked to active skin)
            // =========================================================================
            SheetSectionHeader(
                title = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                    "Arrakis 3D Binaural Soundscapes"
                } else {
                    "Ambient Soundscape"
                }
            )

            Card(
                colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AtmosphereType.entriesForSkin(settings.activeSkinMode).forEach { atm ->
                            val isSelected = settings.selectedAtmosphere == atm
                            val iconEmoji = atm.iconEmoji
                            val label = if (atm == AtmosphereType.NONE) "Off" else atm.tag
                            Surface(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable {
                                        onUpdateSettings(settings.copy(selectedAtmosphere = atm))
                                    }
                                    .testTag("sheet_atmosphere_option_${atm.id}"),
                                shape = RoundedCornerShape(14.dp),
                                color = if (isSelected) ZunePink else ZuneSurfaceVariant
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(text = iconEmoji, fontSize = 16.sp)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = if (isSelected) ZuneWhite else ZuneTextPrimary,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }

                    AnimatedVisibility(visible = settings.selectedAtmosphere != AtmosphereType.NONE) {
                        Column(modifier = Modifier.padding(top = 16.dp)) {
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
                            )
                            Spacer(modifier = Modifier.height(14.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                        contentDescription = null,
                                        tint = ZuneTextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Atmosphere Volume",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneTextPrimary
                                    )
                                }
                                Text(
                                    text = "${(settings.atmosphereVolume * 100).roundToInt()}%",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = PlexGold,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }

                            Slider(
                                value = settings.atmosphereVolume,
                                onValueChange = { vol ->
                                    onUpdateSettings(settings.copy(atmosphereVolume = vol))
                                },
                                valueRange = 0.05f..1.0f,
                                colors = SliderDefaults.colors(
                                    thumbColor = PlexGold,
                                    activeTrackColor = PlexGold,
                                    inactiveTrackColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier.testTag("atmosphere_volume_slider")
                            )

                            Spacer(modifier = Modifier.height(6.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                    Text(
                                        text = "Visual Effects",
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "Subtle weather animations and soft artwork glow",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                                Switch(
                                    checked = settings.dynamicEffectsEnabled,
                                    onCheckedChange = { dyn ->
                                        onUpdateSettings(
                                            settings.copy(
                                                dynamicEffectsEnabled = dyn,
                                                dynamicBackdropBlurEnabled = dyn
                                            )
                                        )
                                    },
                                    colors = SwitchDefaults.colors(
                                        checkedThumbColor = ZuneWhite,
                                        checkedTrackColor = ZunePink,
                                        uncheckedThumbColor = ZuneTextTertiary,
                                        uncheckedTrackColor = ZuneSurfaceHighlight
                                    ),
                                    modifier = Modifier.testTag("dynamic_effects_switch")
                                )
                            }

                            Spacer(modifier = Modifier.height(8.dp))

                            val isLiveGen = settings.selectedAtmosphere.usesLiveGenerativeEngine
                            val statusPrefix = if (isLiveGen) {
                                "LIVE GENERATIVE (${(atmosphereSnapshot.activeWeatherIntensity * 100).roundToInt()}%)"
                            } else if (settings.crossfadeEnabled) {
                                "Crossfade Mix: ${settings.crossfadeDurationSeconds}s Bridge Swell"
                            } else {
                                "Track Boundary Mix"
                            }
                            Text(
                                text = "$statusPrefix • ${atmosphereSnapshot.activePatternLabel}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneCyan,
                                modifier = Modifier
                                    .padding(bottom = 4.dp)
                                    .testTag("atmosphere_crossfade_mix_status")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                val triggerButtonLabel = when (settings.selectedAtmosphere) {
                                    AtmosphereType.RAINING -> "Trigger Lightning"
                                    AtmosphereType.BEACH_SIDE -> "Trigger Wave Set"
                                    AtmosphereType.MIDNIGHT_VINYL -> stringResource(com.example.R.string.midnight_vinyl_trigger_label)
                                    else -> "Preview Variation"
                                }
                                TextButton(
                                    onClick = onTestTransition,
                                    modifier = Modifier.testTag("test_transition_effect_button")
                                ) {
                                    Text(
                                        text = triggerButtonLabel,
                                        color = ZunePink,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                }
                                if (!isLiveGen) {
                                    TextButton(
                                        onClick = onCollectAtmospherePacks,
                                        modifier = Modifier.testTag("collect_atmosphere_packs_button")
                                    ) {
                                        Text(
                                            text = if (atmosphereSnapshot.isCollectingPacks) "Updating Audio…" else "Refresh Audio",
                                            color = ZuneTextSecondary,
                                            style = MaterialTheme.typography.labelMedium
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "Non-repeating 44.1 kHz",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextTertiary
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // =========================================================================
            // 2. SOUND & PLAYBACK
            // =========================================================================
            SheetSectionHeader(title = "Sound & Playback")

            Card(
                colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("playback_sheet_bit_perfect_dac_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Row 1: Smooth Crossfade
                    SheetToggleRow(
                        icon = Icons.Default.GraphicEq,
                        iconColor = ZunePink,
                        title = "Smooth Crossfade",
                        subtitle = "Blend songs together seamlessly",
                        checked = settings.crossfadeEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(crossfadeEnabled = enabled))
                        },
                        switchTestTag = "crossfade_toggle_switch"
                    )

                    AnimatedVisibility(visible = settings.crossfadeEnabled) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 64.dp, end = 16.dp, bottom = 14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(2, 4, 6, 8, 12).forEach { seconds ->
                                    val isSelected = settings.crossfadeDurationSeconds == seconds
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (isSelected) ZunePink else ZuneSurfaceVariant)
                                            .clickable {
                                                onUpdateSettings(settings.copy(crossfadeDurationSeconds = seconds))
                                            }
                                            .padding(vertical = 8.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${seconds}s",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }

                            Slider(
                                value = settings.crossfadeDurationSeconds.toFloat(),
                                onValueChange = { dur ->
                                    onUpdateSettings(settings.copy(crossfadeDurationSeconds = dur.roundToInt()))
                                },
                                valueRange = 2f..12f,
                                steps = 9,
                                colors = SliderDefaults.colors(
                                    thumbColor = ZunePink,
                                    activeTrackColor = ZunePink,
                                    inactiveTrackColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier.testTag("crossfade_duration_slider")
                            )
                        }
                    }

                    SheetDivider()

                    // Row 2: Smart Shuffle
                    SheetToggleRow(
                        icon = Icons.Default.Shuffle,
                        iconColor = ZuneGreen,
                        title = "Smart Shuffle",
                        subtitle = "Prioritize songs you love when shuffling",
                        checked = settings.smartShuffleEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(smartShuffleEnabled = enabled))
                        },
                        switchTestTag = "smart_shuffle_toggle_switch"
                    )

                    SheetDivider()

                    // Row 3: ReplayGain / Loudness Normalization (auto-bypassed in Bit-Perfect mode)
                    val isBitPerfectActive = settings.isEffectiveBitPerfect(usbDacSnapshot.isUsbDacConnected)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("replay_gain_settings_section"),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ZuneCyan.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.GraphicEq,
                                    contentDescription = "ReplayGain Loudness Normalization",
                                    tint = if (isBitPerfectActive) ZuneTextTertiary else ZuneCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ReplayGain Normalization",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = if (isBitPerfectActive) {
                                        "Bypassed automatically while Bit-Perfect audio is active"
                                    } else {
                                        "Keep shuffled playlists & albums volume-balanced"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isBitPerfectActive) PlexGold else ZuneTextSecondary
                                )
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 48.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            com.example.data.player.ReplayGainMode.entries.forEach { mode ->
                                val isSelected = settings.replayGainMode == mode
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            when {
                                                isSelected && isBitPerfectActive -> ZuneSurfaceHighlight
                                                isSelected -> ZuneCyan.copy(alpha = 0.24f)
                                                else -> ZuneSurfaceVariant
                                            }
                                        )
                                        .clickable {
                                            onUpdateSettings(settings.copy(replayGainMode = mode))
                                        }
                                        .padding(vertical = 8.dp)
                                        .testTag("replay_gain_mode_${mode.id}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = mode.displayName,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = when {
                                            isSelected && isBitPerfectActive -> ZuneTextSecondary
                                            isSelected -> ZuneCyan
                                            else -> ZuneTextSecondary
                                        },
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    SheetDivider()

                    // Row 2b: Guest DJ Modes (Plexamp-inspired queue sequencing)
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("guest_dj_modes_section")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ZuneCyan.copy(alpha = 0.16f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = "Guest DJ Modes",
                                    tint = ZuneCyan,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (settings.activeSkinMode == AppSkinMode.DUNE_ARRAKIS) {
                                        "Fremen Acoustic Navigator"
                                    } else {
                                        "Guest DJ Mode"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = settings.djMode.displaySubtitle(settings.activeSkinMode),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextSecondary,
                                    fontSize = 11.sp,
                                    maxLines = 1
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(
                                        if (settings.djMode != DjMode.OFF) ZuneCyan.copy(alpha = 0.20f) else ZuneSurfaceVariant
                                    )
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = settings.djMode.displayShortLabel(settings.activeSkinMode),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (settings.djMode != DjMode.OFF) ZuneCyan else ZuneTextSecondary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(DjMode.entries) { mode ->
                                val isSelected = settings.djMode == mode
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (isSelected) ZuneCyan.copy(alpha = 0.22f) else ZuneSurfaceVariant
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) ZuneCyan else Color.Transparent,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            onUpdateSettings(settings.copy(djMode = mode))
                                        }
                                        .padding(horizontal = 12.dp, vertical = 8.dp)
                                        .testTag("dj_mode_option_${mode.id}")
                                ) {
                                    Text(
                                        text = mode.displayTitle(settings.activeSkinMode),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (isSelected) ZuneCyan else ZuneTextSecondary,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    SheetDivider()

                    // Row 3: Lossless Audio
                    SheetToggleRow(
                        icon = Icons.Default.HighQuality,
                        iconColor = PlexGold,
                        title = "Lossless Audio",
                        subtitle = if (settings.bitPerfectStreamingEnabled) {
                            "Direct bit-perfect playback with EQ & effects bypassed"
                        } else {
                            "Original quality on Wi-Fi; allows Zune Effect, Vinyl & EQ"
                        },
                        checked = settings.bitPerfectStreamingEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.withBitPerfectStreaming(enabled))
                        },
                        switchTestTag = "bit_perfect_streaming_toggle_switch"
                    )

                    SheetDivider()

                    // Row 3b: Adaptive Server-Side Transcoding (when Lossless is not forced)
                    AnimatedVisibility(visible = !settings.bitPerfectStreamingEnabled) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SheetToggleRow(
                                icon = Icons.Default.CloudSync,
                                iconColor = ZuneCyan,
                                title = "Adaptive Server-Side Transcoding",
                                subtitle = if (settings.adaptiveAudioStreamingEnabled) {
                                    "Ask Plex server to transcode to Ogg only when bandwidth is severely congested"
                                } else {
                                    "Off — Stream original quality directly from server with no bitrate switching"
                                },
                                checked = settings.adaptiveAudioStreamingEnabled,
                                onCheckedChange = { enabled ->
                                    onUpdateSettings(settings.copy(adaptiveAudioStreamingEnabled = enabled))
                                },
                                switchTestTag = "adaptive_network_quality_switch"
                            )
                            SheetDivider()
                        }
                    }

                    // Row 3c: Automatic Server-Side Transcoding on Mobile Data (saves data unless track is available offline)
                    SheetToggleRow(
                        icon = Icons.Default.CloudSync,
                        iconColor = ZuneGreen,
                        title = "Automatic Server-Side Transcoding on Mobile Data",
                        subtitle = if (settings.alwaysTranscodeOnMobileData) {
                            "Plex server transcodes non-offline tracks to ${settings.mobileDataMaxBitrateKbps} kbps Ogg on mobile data (original quality on Wi-Fi)"
                        } else {
                            "Off — Stream original quality directly from server on Wi-Fi and mobile data"
                        },
                        checked = settings.alwaysTranscodeOnMobileData,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(alwaysTranscodeOnMobileData = enabled))
                        },
                        switchTestTag = "mobile_data_always_transcode_switch"
                    )

                    AnimatedVisibility(visible = settings.alwaysTranscodeOnMobileData) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Mobile Data Bitrate Cap",
                                    color = ZuneTextSecondary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${settings.mobileDataMaxBitrateKbps} kbps Ogg",
                                    color = ZuneGreen,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                val bitrateOptions = listOf(64, 96, 128, 192, 256, 320)
                                bitrateOptions.forEach { kbps ->
                                    val isSelected = settings.mobileDataMaxBitrateKbps == kbps
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(
                                                if (isSelected) ZuneGreen.copy(alpha = 0.22f)
                                                else Color.White.copy(alpha = 0.05f)
                                            )
                                            .border(
                                                width = 1.dp,
                                                color = if (isSelected) ZuneGreen else Color.White.copy(alpha = 0.1f),
                                                shape = RoundedCornerShape(8.dp)
                                            )
                                            .clickable {
                                                onUpdateSettings(settings.copy(mobileDataMaxBitrateKbps = kbps))
                                            }
                                            .padding(vertical = 8.dp)
                                            .testTag("mobile_data_bitrate_${kbps}"),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "${kbps}k",
                                            color = if (isSelected) ZuneGreen else ZuneWhite.copy(alpha = 0.75f),
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SheetDivider()

                    // Row 4: USB Audio Accessory
                    val usbSubtitle = if (usbDacSnapshot.isUsbDacConnected) {
                        "Connected: ${usbDacSnapshot.activeDeviceName}"
                    } else {
                        "Automatically switch to USB-C headphones or external DACs"
                    }
                    SheetToggleRow(
                        icon = Icons.Default.Headphones,
                        iconColor = ZuneCyan,
                        title = "USB Audio Accessory",
                        subtitle = usbSubtitle,
                        checked = settings.usbDacSupportEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(usbDacSupportEnabled = enabled))
                        },
                        switchTestTag = "usb_dac_support_toggle_switch"
                    )

                    AnimatedVisibility(visible = settings.usbDacSupportEnabled) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SheetDivider()
                            SheetToggleRow(
                                icon = Icons.Default.AutoAwesome,
                                iconColor = ZuneGreen,
                                title = "Automatic Lossless on USB",
                                subtitle = "Use original quality automatically when USB audio is connected",
                                checked = settings.usbDacAutoBitPerfect,
                                onCheckedChange = { enabled ->
                                    onUpdateSettings(settings.copy(usbDacAutoBitPerfect = enabled))
                                },
                                switchTestTag = "usb_dac_auto_bit_perfect_switch"
                            )
                            SheetDivider()
                            SheetToggleRow(
                                icon = Icons.Default.Headphones,
                                iconColor = ZunePink,
                                title = "Pause When Unplugged",
                                subtitle = "Pause music immediately if headphones are disconnected",
                                checked = settings.usbDacUnplugAutoPause,
                                onCheckedChange = { enabled ->
                                    onUpdateSettings(settings.copy(usbDacUnplugAutoPause = enabled))
                                },
                                switchTestTag = "usb_dac_unplug_pause_switch"
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // =========================================================================
            // 3. LOCK SCREEN & CONTROLS
            // =========================================================================
            SheetSectionHeader(title = "Lock Screen & Controls")

            Card(
                colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("playback_sheet_system_media_card")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    SheetToggleRow(
                        icon = Icons.Default.Notifications,
                        iconColor = ZunePink,
                        title = "Playback Notification",
                        subtitle = "Control music from your phone's notification shade",
                        checked = settings.notificationPlayerEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(notificationPlayerEnabled = enabled))
                            if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.POST_NOTIFICATIONS
                                ) == PackageManager.PERMISSION_GRANTED
                                if (!granted) {
                                    try {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } catch (_: Exception) {}
                                }
                            }
                        },
                        switchTestTag = "notification_player_toggle_switch"
                    )

                    SheetDivider()

                    SheetToggleRow(
                        icon = Icons.Default.Lock,
                        iconColor = ZuneCyan,
                        title = "Show on Lock Screen",
                        subtitle = "Display album artwork and current song on your lock screen",
                        checked = settings.lockScreenInfoEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(lockScreenInfoEnabled = enabled))
                        },
                        switchTestTag = "lock_screen_info_toggle_switch"
                    )

                    SheetDivider()

                    SheetToggleRow(
                        icon = Icons.Default.Visibility,
                        iconColor = PlexGold,
                        title = "Keep Screen On (Now Playing)",
                        subtitle = "Prevent the display from sleeping while on the Now Playing screen",
                        checked = settings.keepScreenOnNowPlaying,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(keepScreenOnNowPlaying = enabled))
                        },
                        switchTestTag = "keep_screen_on_now_playing_switch"
                    )

                    SheetDivider()

                    SheetToggleRow(
                        icon = Icons.Default.Watch,
                        iconColor = ZuneGreen,
                        title = "Watch & Headphone Controls",
                        subtitle = "Play, pause, and skip songs from your watch or headphones",
                        checked = settings.watchControlEnabled,
                        onCheckedChange = { enabled ->
                            onUpdateSettings(settings.copy(watchControlEnabled = enabled))
                        },
                        switchTestTag = "watch_control_toggle_switch"
                    )
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            // =========================================================================
            // 4. CAR & MOBILE PLAYBACK DIAGNOSTICS
            // =========================================================================
            SheetSectionHeader(title = stringResource(com.example.R.string.diagnostics_section_title))
            PlaybackDiagnosticsCard(
                snapshot = playbackDiagnostics,
                isHealingServerRoute = isHealingServerRoute,
                onHealServerRoute = onHealServerRoute,
                onClearDiagnostics = onClearDiagnostics,
                onCopyReport = {
                    val report = PlaybackDiagnosticsLog.formatShareableReport()
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("ZuneAmp Diagnostics", report))
                }
            )

            Spacer(modifier = Modifier.height(24.dp))
        }
    }

    if (showGraphicalPeq) {
        GraphicalPeqModalSheet(
            config = settings.parametricEq,
            isBitPerfectActive = isBitPerfectActive,
            skinMode = settings.activeSkinMode,
            zuneEffectLevel = settings.zuneEffectLevel,
            onCycleZuneEffect = {
                onUpdateSettings(settings.cycleZuneEffectLevel())
            },
            onUpdateConfig = { updatedPeq ->
                onUpdateSettings(settings.withParametricEq(updatedPeq))
            },
            onDismiss = { showGraphicalPeq = false }
        )
    }
}

@Composable
private fun SheetSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = ZuneTextSecondary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

@Composable
private fun SheetDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
    )
}

@Composable
private fun SheetSettingIcon(
    icon: ImageVector,
    backgroundColor: Color
) {
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(backgroundColor.copy(alpha = 0.20f))
            .border(
                width = 1.dp,
                color = backgroundColor.copy(alpha = 0.35f),
                shape = RoundedCornerShape(9.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = backgroundColor,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun SheetToggleRow(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SheetSettingIcon(icon = icon, backgroundColor = iconColor)
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ZuneWhite,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ZuneTextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ZuneWhite,
                checkedTrackColor = iconColor,
                uncheckedThumbColor = ZuneTextTertiary,
                uncheckedTrackColor = ZuneSurfaceHighlight
            ),
            modifier = Modifier.testTag(switchTestTag)
        )
    }
}

@Composable
private fun PlaybackDiagnosticsCard(
    snapshot: PlaybackDiagnosticsSnapshot,
    isHealingServerRoute: Boolean,
    onHealServerRoute: () -> Unit,
    onClearDiagnostics: () -> Unit,
    onCopyReport: () -> Unit
) {
    var copiedFeedback by remember { mutableStateOf(false) }
    val timeFmt = remember { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US) }

    Card(
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("playback_diagnostics_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Live status summary chips
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiagnosticStatusChip(
                    label = "NETWORK",
                    value = snapshot.networkLabel.ifBlank { "Unknown" },
                    accent = if (snapshot.networkLabel.contains("Cell", ignoreCase = true) || snapshot.networkLabel.contains("Mobile", ignoreCase = true)) PlexGold else ZuneCyan,
                    modifier = Modifier.weight(1f)
                )
                DiagnosticStatusChip(
                    label = "SERVER ROUTE",
                    value = snapshot.activeServerRouteType.ifBlank { "Pending" },
                    accent = when (snapshot.activeServerRouteType) {
                        "Local LAN" -> ZuneAmber
                        "Remote WAN" -> ZuneGreen
                        "Plex Relay" -> ZuneCyan
                        else -> ZuneTextSecondary
                    },
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DiagnosticStatusChip(
                    label = "HOST",
                    value = snapshot.activeServerHost.ifBlank { "None" },
                    accent = ZuneTextSecondary,
                    modifier = Modifier.weight(1.2f)
                )
                DiagnosticStatusChip(
                    label = "AUDIO OUTPUT",
                    value = snapshot.audioOutputLabel.ifBlank { "Default" },
                    accent = ZunePink,
                    modifier = Modifier.weight(1f)
                )
            }

            if (snapshot.lastErrorSummary.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(ZunePink.copy(alpha = 0.14f))
                        .border(1.dp, ZunePink.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 9.dp)
                        .testTag("diagnostics_last_error_box")
                ) {
                    Text(
                        text = snapshot.lastErrorSummary,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneWhite,
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }
            }

            // Action row: Heal Route + Copy Report + Clear
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ZuneCyan.copy(alpha = 0.20f),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !isHealingServerRoute) { onHealServerRoute() }
                        .testTag("diagnostics_heal_route_button")
                ) {
                    Box(
                        modifier = Modifier
                            .border(1.dp, ZuneCyan.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (isHealingServerRoute) {
                                stringResource(com.example.R.string.diagnostics_healing_route)
                            } else {
                                stringResource(com.example.R.string.diagnostics_heal_route)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = ZuneCyan,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ZuneSurfaceVariant,
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable {
                            onCopyReport()
                            copiedFeedback = true
                        }
                        .testTag("diagnostics_copy_report_button")
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 10.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = if (copiedFeedback) {
                                stringResource(com.example.R.string.diagnostics_report_copied)
                            } else {
                                stringResource(com.example.R.string.diagnostics_copy_report)
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = if (copiedFeedback) ZuneGreen else ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                if (snapshot.recentEvents.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            copiedFeedback = false
                            onClearDiagnostics()
                        },
                        modifier = Modifier.testTag("diagnostics_clear_log_button")
                    ) {
                        Text(
                            text = stringResource(com.example.R.string.diagnostics_clear_log),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextTertiary
                        )
                    }
                }
            }

            // Recent diagnostic event log (token-redacted, newest first)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color.Black.copy(alpha = 0.36f))
                    .padding(10.dp)
                    .testTag("diagnostics_event_log_box")
            ) {
                val recent = snapshot.recentEvents.takeLast(14).asReversed()
                if (recent.isEmpty()) {
                    Text(
                        text = stringResource(com.example.R.string.diagnostics_no_events),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextTertiary,
                        fontSize = 11.sp
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        recent.forEach { entry ->
                            val ts = remember(entry.timestampMs) { timeFmt.format(java.util.Date(entry.timestampMs)) }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.Top,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "$ts ${entry.category.label}",
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 9.sp,
                                    color = if (entry.isError) ZunePink else ZuneCyan,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = entry.message,
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp,
                                    lineHeight = 13.sp,
                                    color = if (entry.isError) ZuneWhite else ZuneTextSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiagnosticStatusChip(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(ZuneSurfaceVariant)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextTertiary,
            fontSize = 9.sp,
            letterSpacing = 0.8.sp
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = accent,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}
