package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.ParametricEqConfig
import com.example.model.PeqBand
import com.example.model.PeqFilterType
import com.example.model.PeqMath
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZunePinkGlow
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.roundToInt

private val PEQ_BAND_COLORS = listOf(
    Color(0xFFEC008C), // B1 Sub-Bass
    Color(0xFFFF5500), // B2 Bass
    Color(0xFFE5A00D), // B3 Low-Mid
    Color(0xFF1ED760), // B4 Mid
    Color(0xFF00C7FF), // B5 Upper-Mid
    Color(0xFF8B5CF6), // B6 Presence
    Color(0xFFFF4DA6), // B7 Brilliance
    Color(0xFF38BDF8)  // B8 Air
)

private val GRID_FREQUENCIES_HZ = listOf(30f, 60f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)
private val GRID_LABELS = listOf("30", "60", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

/**
 * Full-featured interactive 8-band Graphical Parametric Equalizer (PEQ) modal sheet.
 *
 * Features a live touch-draggable logarithmic frequency-response canvas backed by the exact same
 * RBJ biquad math running in ExoPlayer's audio pipeline, selectable filter topologies (LS/PK/HS/HP/LP),
 * Q-factor precision tuning, curated audiophile presets, and automatic anti-clip preamp headroom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphicalPeqModalSheet(
    config: ParametricEqConfig,
    isBitPerfectActive: Boolean,
    skinMode: AppSkinMode = AppSkinMode.ZUNE_CLASSIC,
    visualizerBands: List<Float> = emptyList(),
    zuneEffectLevel: Int = 0,
    onCycleZuneEffect: (() -> Unit)? = null,
    onUpdateConfig: (ParametricEqConfig) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedBandIndex by remember { mutableIntStateOf(0) }
    val safeIndex = selectedBandIndex.coerceIn(0, (config.bands.size - 1).coerceAtLeast(0))
    val selectedBand = config.bands.getOrElse(safeIndex) { ParametricEqConfig.defaultPeqBands().first() }
    val isDuneSkin = skinMode == AppSkinMode.DUNE_ARRAKIS
    val accentPrimary = if (isDuneSkin) DuneSpiceOrange else ZunePink
    val accentSecondary = if (isDuneSkin) DunePoisonBlue else ZuneOrange

    fun updateBand(index: Int, transform: (PeqBand) -> PeqBand) {
        val updated = config.bands.mapIndexed { i, band ->
            if (i == index) transform(band).clamped() else band
        }
        onUpdateConfig(
            config.copy(
                enabled = true,
                activePresetId = "custom",
                bands = updated
            )
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZuneDarkBackground,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 10.dp, bottom = 4.dp)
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
                .padding(horizontal = 18.dp, vertical = 8.dp)
                .testTag("graphical_peq_sheet_root")
        ) {
            // --- HEADER ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.peq_title),
                        style = MaterialTheme.typography.headlineSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Light,
                        letterSpacing = (-0.5).sp
                    )
                    Text(
                        text = stringResource(R.string.peq_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (onCycleZuneEffect != null) {
                        ZuneEffectStatusPill(
                            level = zuneEffectLevel,
                            isBitPerfectBypassed = isBitPerfectActive,
                            skinMode = skinMode,
                            onCycleLevel = onCycleZuneEffect
                        )
                    }

                    Surface(
                        color = ZuneSurfaceVariant,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                onUpdateConfig(
                                    config.copy(
                                        activePresetId = "flat",
                                        preampDb = 0f,
                                        bands = ParametricEqConfig.defaultPeqBands()
                                    )
                                )
                            }
                            .testTag("peq_reset_flat_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.peq_reset_flat),
                                tint = ZuneTextSecondary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = stringResource(R.string.peq_reset_flat),
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Switch(
                        checked = config.enabled,
                        onCheckedChange = { enabled ->
                            onUpdateConfig(config.copy(enabled = enabled))
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ZuneWhite,
                            checkedTrackColor = accentPrimary,
                            uncheckedThumbColor = ZuneTextSecondary,
                            uncheckedTrackColor = ZuneSurfaceHighlight
                        ),
                        modifier = Modifier.testTag("peq_master_enable_switch")
                    )

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("peq_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close",
                            tint = ZuneTextSecondary
                        )
                    }
                }
            }

            // Bit-Perfect Bypass Notice
            AnimatedVisibility(visible = isBitPerfectActive) {
                Surface(
                    color = ZuneCyan.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, ZuneCyan.copy(alpha = 0.38f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .testTag("peq_bit_perfect_bypass_banner")
                ) {
                    Text(
                        text = stringResource(R.string.peq_bit_perfect_bypass_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneCyan,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            // Mutual Exclusion Notice when Zune Effect is Active
            AnimatedVisibility(visible = zuneEffectLevel > 0 && !isBitPerfectActive) {
                Surface(
                    color = accentPrimary.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, accentPrimary.copy(alpha = 0.42f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 8.dp)
                        .testTag("peq_zune_exclusive_banner")
                ) {
                    Text(
                        text = stringResource(R.string.peq_zune_exclusive_note),
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneWhite,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // --- INTERACTIVE GRAPHICAL FREQUENCY RESPONSE CANVAS ---
            val effectivePreamp = remember(config) { config.computeEffectivePreampDb() }
            GraphicalPeqCanvas(
                config = config,
                selectedBandIndex = safeIndex,
                effectivePreampDb = effectivePreamp,
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                isDuneSkin = isDuneSkin,
                visualizerBands = visualizerBands,
                onSelectBand = { selectedBandIndex = it },
                onDragBand = { index, newFreqHz, newGainDb ->
                    updateBand(index) { b ->
                        val snappedGain = (newGainDb * 10f).roundToInt() / 10f
                        b.copy(frequencyHz = newFreqHz, gainDb = snappedGain)
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(224.dp)
            )

            Spacer(modifier = Modifier.height(12.dp))

            // --- AUDIOPHILE PRESET STRIP ---
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(ParametricEqConfig.PRESETS, key = { it.id }) { preset ->
                    val isSelected = config.activePresetId == preset.id
                    Surface(
                        color = if (isSelected) accentPrimary.copy(alpha = 0.22f) else ZuneSurface,
                        shape = if (isDuneSkin) CutCornerShape(8.dp) else RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSelected) accentPrimary else Color.White.copy(alpha = 0.08f)
                        ),
                        modifier = Modifier
                            .clip(if (isDuneSkin) CutCornerShape(8.dp) else RoundedCornerShape(12.dp))
                            .clickable {
                                onUpdateConfig(
                                    config.copy(
                                        enabled = if (preset.id == "flat") config.enabled else true,
                                        activePresetId = preset.id,
                                        preampDb = preset.preampDb,
                                        bands = preset.bands
                                    )
                                )
                            }
                            .testTag("peq_preset_${preset.id}")
                    ) {
                        Text(
                            text = preset.name,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // --- 8-BAND QUICK SELECTOR STRIP ---
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(config.bands.size) { idx ->
                    val band = config.bands[idx]
                    val isSelected = idx == safeIndex
                    val bandColor = PEQ_BAND_COLORS[idx % PEQ_BAND_COLORS.size]
                    val gainSign = if (band.gainDb > 0.05f) "+" else ""
                    val gainStr = String.format(java.util.Locale.US, "%s%.1f", gainSign, band.gainDb)
                    Surface(
                        color = if (isSelected) bandColor.copy(alpha = 0.22f) else ZuneSurface,
                        shape = RoundedCornerShape(11.dp),
                        border = BorderStroke(
                            width = if (isSelected) 1.2.dp else 0.75.dp,
                            color = if (isSelected) bandColor else Color.White.copy(alpha = 0.07f)
                        ),
                        modifier = Modifier
                            .clip(RoundedCornerShape(11.dp))
                            .clickable { selectedBandIndex = idx }
                            .testTag("peq_band_chip_$idx")
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(6.dp)
                                        .clip(CircleShape)
                                        .background(if (band.enabled) bandColor else ZuneTextTertiary)
                                )
                                Text(
                                    text = "B${idx + 1}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 10.sp
                                )
                            }
                            Text(
                                text = PeqMath.formatFrequency(band.frequencyHz),
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary,
                                fontSize = 9.sp
                            )
                            Text(
                                text = if (band.filterType == PeqFilterType.HIGH_PASS || band.filterType == PeqFilterType.LOW_PASS) {
                                    band.filterType.shortCode
                                } else {
                                    "${gainStr}dB"
                                },
                                fontFamily = FontFamily.Monospace,
                                color = if (band.enabled) bandColor else ZuneTextTertiary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // --- SELECTED BAND PRECISION INSPECTOR ---
            val selectedColor = PEQ_BAND_COLORS[safeIndex % PEQ_BAND_COLORS.size]
            Card(
                colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(24.dp)
                                    .clip(CircleShape)
                                    .background(selectedColor),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${safeIndex + 1}",
                                    color = ZuneWhite,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = "Band ${safeIndex + 1} • ${selectedBand.filterType.displayName}",
                                style = MaterialTheme.typography.titleSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "0 dB",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextSecondary,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(ZuneSurfaceVariant)
                                    .clickable {
                                        updateBand(safeIndex) { it.copy(gainDb = 0f) }
                                    }
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                            Switch(
                                checked = selectedBand.enabled,
                                onCheckedChange = { bandOn ->
                                    updateBand(safeIndex) { it.copy(enabled = bandOn) }
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ZuneWhite,
                                    checkedTrackColor = selectedColor,
                                    uncheckedThumbColor = ZuneTextSecondary,
                                    uncheckedTrackColor = ZuneSurfaceHighlight
                                )
                            )
                        }
                    }

                    // Filter Topology Pills (LS / PK / HS / HP / LP)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        PeqFilterType.entries.forEach { fType ->
                            val active = selectedBand.filterType == fType
                            Surface(
                                color = if (active) selectedColor.copy(alpha = 0.24f) else ZuneSurfaceVariant,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(
                                    1.dp,
                                    if (active) selectedColor else Color.Transparent
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        updateBand(safeIndex) { it.copy(filterType = fType) }
                                    }
                                    .testTag("peq_filter_type_${fType.shortCode}")
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 7.dp)
                                ) {
                                    Text(
                                        text = fType.shortCode,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (active) ZuneWhite else ZuneTextSecondary,
                                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }

                    // Frequency Slider (Logarithmic 20 Hz .. 20 kHz)
                    val normFreq = PeqMath.frequencyToNormalizedX(selectedBand.frequencyHz)
                    PeqSliderRow(
                        label = "Frequency",
                        valueLabel = PeqMath.formatFrequencyFull(selectedBand.frequencyHz),
                        value = normFreq,
                        valueRange = 0f..1f,
                        accentColor = selectedColor,
                        onValueChange = { norm ->
                            val newHz = PeqMath.normalizedXToFrequency(norm)
                            updateBand(safeIndex) { it.copy(frequencyHz = newHz) }
                        }
                    )

                    // Gain Slider (-12 dB .. +12 dB)
                    val isPassFilter = selectedBand.filterType == PeqFilterType.HIGH_PASS ||
                        selectedBand.filterType == PeqFilterType.LOW_PASS
                    val gainSign = if (selectedBand.gainDb > 0.05f) "+" else ""
                    PeqSliderRow(
                        label = "Gain",
                        valueLabel = if (isPassFilter) "N/A" else String.format(java.util.Locale.US, "%s%.1f dB", gainSign, selectedBand.gainDb),
                        value = selectedBand.gainDb,
                        valueRange = PeqBand.MIN_GAIN_DB..PeqBand.MAX_GAIN_DB,
                        accentColor = selectedColor,
                        enabled = !isPassFilter,
                        onValueChange = { g ->
                            val snapped = (g * 10f).roundToInt() / 10f
                            updateBand(safeIndex) { it.copy(gainDb = snapped) }
                        }
                    )

                    // Q-Factor Slider (Logarithmic 0.30 .. 10.0)
                    val minLogQ = ln(PeqBand.MIN_Q.toDouble())
                    val maxLogQ = ln(PeqBand.MAX_Q.toDouble())
                    val normQ = ((ln(selectedBand.qFactor.coerceIn(PeqBand.MIN_Q, PeqBand.MAX_Q).toDouble()) - minLogQ) / (maxLogQ - minLogQ)).toFloat().coerceIn(0f, 1f)
                    PeqSliderRow(
                        label = "Q-Factor",
                        valueLabel = String.format(java.util.Locale.US, "Q %.2f", selectedBand.qFactor),
                        value = normQ,
                        valueRange = 0f..1f,
                        accentColor = selectedColor,
                        onValueChange = { nq ->
                            val qVal = exp(minLogQ + nq.coerceIn(0f, 1f) * (maxLogQ - minLogQ)).toFloat()
                            val snappedQ = (qVal * 100f).roundToInt() / 100f
                            updateBand(safeIndex) { it.copy(qFactor = snappedQ) }
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // --- PREAMP & AUTO ANTI-CLIP HEADROOM CARD ---
            Card(
                colors = CardDefaults.cardColors(containerColor = ZuneSurface),
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.peq_auto_preamp_label),
                                style = MaterialTheme.typography.titleSmall,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = String.format(
                                    java.util.Locale.US,
                                    "Effective headroom: %+.1f dB",
                                    effectivePreamp
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (effectivePreamp < -0.1f) PlexGold else ZuneGreen
                            )
                        }
                        Switch(
                            checked = config.autoPreamp,
                            onCheckedChange = { auto ->
                                onUpdateConfig(config.copy(autoPreamp = auto))
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = ZuneWhite,
                                checkedTrackColor = ZuneGreen,
                                uncheckedThumbColor = ZuneTextSecondary,
                                uncheckedTrackColor = ZuneSurfaceHighlight
                            ),
                            modifier = Modifier.testTag("peq_auto_preamp_switch")
                        )
                    }

                    PeqSliderRow(
                        label = "Preamp",
                        valueLabel = String.format(java.util.Locale.US, "%+.1f dB", config.preampDb),
                        value = config.preampDb,
                        valueRange = -12f..6f,
                        accentColor = accentPrimary,
                        onValueChange = { p ->
                            val snapped = (p * 10f).roundToInt() / 10f
                            onUpdateConfig(config.copy(preampDb = snapped))
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun PeqSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    accentColor: Color,
    enabled: Boolean = true,
    onValueChange: (Float) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (enabled) ZuneTextSecondary else ZuneTextTertiary
            )
            Text(
                text = valueLabel,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (enabled) accentColor else ZuneTextTertiary
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            enabled = enabled,
            colors = SliderDefaults.colors(
                thumbColor = ZuneWhite,
                activeTrackColor = accentColor,
                inactiveTrackColor = ZuneSurfaceHighlight
            ),
            modifier = Modifier.height(32.dp)
        )
    }
}

/**
 * Interactive touch-draggable logarithmic Frequency Response Graph (20 Hz .. 20 kHz, -12 .. +12 dB).
 */
@Composable
fun GraphicalPeqCanvas(
    config: ParametricEqConfig,
    selectedBandIndex: Int,
    effectivePreampDb: Float,
    accentPrimary: Color,
    accentSecondary: Color,
    isDuneSkin: Boolean = false,
    visualizerBands: List<Float> = emptyList(),
    interactive: Boolean = true,
    onSelectBand: (Int) -> Unit = {},
    onDragBand: (index: Int, newFreqHz: Float, newGainDb: Float) -> Unit = { _, _, _ -> },
    modifier: Modifier = Modifier
) {
    val latestConfig by rememberUpdatedState(config)
    val latestOnSelect by rememberUpdatedState(onSelectBand)
    val latestOnDrag by rememberUpdatedState(onDragBand)

    // Precompute exact biquad coefficients once per config change
    val bandCoeffs = remember(config.bands) {
        config.bands.map { PeqMath.computeCoefficients(it, 48_000.0) }
    }
    val selectedBand = config.bands.getOrNull(selectedBandIndex)
    val selectedBandColor = PEQ_BAND_COLORS[selectedBandIndex.coerceAtLeast(0) % PEQ_BAND_COLORS.size]

    val containerShape = if (isDuneSkin) CutCornerShape(16.dp) else RoundedCornerShape(18.dp)

    Box(
        modifier = modifier
            .clip(containerShape)
            .background(Color(0xFF0A0910))
            .border(
                width = 1.dp,
                brush = Brush.horizontalGradient(
                    listOf(
                        accentPrimary.copy(alpha = if (config.enabled) 0.45f else 0.16f),
                        accentSecondary.copy(alpha = if (config.enabled) 0.35f else 0.12f)
                    )
                ),
                shape = containerShape
            )
            .then(
                if (interactive) {
                    Modifier.pointerInput(Unit) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val padL = 22.dp.toPx()
                            val padR = 12.dp.toPx()
                            val padT = 26.dp.toPx()
                            val padB = 22.dp.toPx()
                            val plotW = (size.width - padL - padR).coerceAtLeast(1f)
                            val plotH = (size.height - padT - padB).coerceAtLeast(1f)

                            // Find nearest band node within generous touch radius
                            val bands = latestConfig.bands
                            var activeIdx = -1
                            var minDist = Float.MAX_VALUE
                            val grabRadiusPx = 42.dp.toPx()

                            bands.forEachIndexed { idx, band ->
                                val nx = PeqMath.frequencyToNormalizedX(band.frequencyHz)
                                val ny = (1f - ((band.gainDb - PeqBand.MIN_GAIN_DB) / (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))).coerceIn(0f, 1f)
                                val bx = padL + nx * plotW
                                val by = padT + ny * plotH
                                val d = hypot(down.position.x - bx, down.position.y - by)
                                if (d < minDist && d <= grabRadiusPx) {
                                    minDist = d
                                    activeIdx = idx
                                }
                            }

                            if (activeIdx == -1 && bands.isNotEmpty()) {
                                // Select closest band horizontally if user tapped curve area
                                var closestH = Float.MAX_VALUE
                                bands.forEachIndexed { idx, band ->
                                    val bx = padL + PeqMath.frequencyToNormalizedX(band.frequencyHz) * plotW
                                    val dh = kotlin.math.abs(down.position.x - bx)
                                    if (dh < closestH) {
                                        closestH = dh
                                        activeIdx = idx
                                    }
                                }
                            }

                            if (activeIdx >= 0) {
                                latestOnSelect(activeIdx)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull() ?: break
                                    if (!change.pressed) break
                                    val nx = ((change.position.x - padL) / plotW).coerceIn(0f, 1f)
                                    val ny = ((change.position.y - padT) / plotH).coerceIn(0f, 1f)
                                    val newFreq = PeqMath.normalizedXToFrequency(nx)
                                    val newGain = (PeqBand.MAX_GAIN_DB - ny * (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))
                                        .coerceIn(PeqBand.MIN_GAIN_DB, PeqBand.MAX_GAIN_DB)
                                    latestOnDrag(activeIdx, newFreq, newGain)
                                    change.consume()
                                }
                            }
                        }
                    }
                } else {
                    Modifier
                }
            )
            .testTag(if (interactive) "graphical_peq_canvas" else "graphical_peq_preview_canvas")
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val padL = if (interactive) 22.dp.toPx() else 8.dp.toPx()
            val padR = if (interactive) 12.dp.toPx() else 8.dp.toPx()
            val padT = if (interactive) 26.dp.toPx() else 8.dp.toPx()
            val padB = if (interactive) 22.dp.toPx() else 8.dp.toPx()
            val plotW = (size.width - padL - padR).coerceAtLeast(1f)
            val plotH = (size.height - padT - padB).coerceAtLeast(1f)
            val zeroY = padT + plotH * 0.5f

            // 1. Subtle live audio spectrum backdrop behind the PEQ curve
            if (visualizerBands.isNotEmpty() && interactive) {
                val barCount = visualizerBands.size.coerceAtMost(32)
                val barSlot = plotW / barCount.coerceAtLeast(1)
                for (i in 0 until barCount) {
                    val v = visualizerBands[i].coerceIn(0f, 1f)
                    val bh = v * plotH * 0.65f
                    drawRect(
                        color = accentPrimary.copy(alpha = 0.08f),
                        topLeft = Offset(padL + i * barSlot + 1f, padT + plotH - bh),
                        size = androidx.compose.ui.geometry.Size((barSlot - 2f).coerceAtLeast(1f), bh)
                    )
                }
            }

            // 2. Logarithmic vertical frequency grid lines
            for (freq in GRID_FREQUENCIES_HZ) {
                val x = padL + PeqMath.frequencyToNormalizedX(freq) * plotW
                drawLine(
                    color = Color.White.copy(alpha = 0.07f),
                    start = Offset(x, padT),
                    end = Offset(x, padT + plotH),
                    strokeWidth = 1f
                )
            }

            // 3. Horizontal dB grid rails (+12, +6, 0, -6, -12)
            val dbLevels = listOf(12f, 6f, 0f, -6f, -12f)
            for (db in dbLevels) {
                val ny = 1f - ((db - PeqBand.MIN_GAIN_DB) / (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))
                val y = padT + ny * plotH
                val isZero = db == 0f
                drawLine(
                    color = if (isZero) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.07f),
                    start = Offset(padL, y),
                    end = Offset(padL + plotW, y),
                    strokeWidth = if (isZero) 1.5f else 1f
                )
            }

            val samples = if (interactive) 112 else 56
            val activeCurveAlpha = if (config.enabled) 1f else 0.35f

            // 4. Selected band individual ghost bell/shelf curve
            if (interactive && selectedBandIndex in bandCoeffs.indices && config.bands[selectedBandIndex].enabled) {
                val selCoeffs = bandCoeffs[selectedBandIndex]
                if (!selCoeffs.isIdentity) {
                    val bandPath = Path()
                    for (i in 0..samples) {
                        val t = i.toFloat() / samples.toFloat()
                        val f = PeqMath.normalizedXToFrequency(t).toDouble()
                        val db = PeqMath.evaluateBiquadMagnitudeDb(selCoeffs, f, 48_000.0)
                            .coerceIn(PeqBand.MIN_GAIN_DB, PeqBand.MAX_GAIN_DB)
                        val x = padL + t * plotW
                        val ny = 1f - ((db - PeqBand.MIN_GAIN_DB) / (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))
                        val y = padT + ny * plotH
                        if (i == 0) bandPath.moveTo(x, y) else bandPath.lineTo(x, y)
                    }
                    drawPath(
                        path = bandPath,
                        color = selectedBandColor.copy(alpha = 0.42f * activeCurveAlpha),
                        style = Stroke(
                            width = 1.6.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f), 0f)
                        )
                    )
                }
            }

            // 5. Composite frequency response curve + glowing fill to 0 dB axis
            val strokePath = Path()
            val fillPath = Path()
            fillPath.moveTo(padL, zeroY)

            for (i in 0..samples) {
                val t = i.toFloat() / samples.toFloat()
                val f = PeqMath.normalizedXToFrequency(t).toDouble()
                var totalDb = 0f
                for (bIdx in bandCoeffs.indices) {
                    val c = bandCoeffs[bIdx]
                    if (!c.isIdentity) {
                        totalDb += PeqMath.evaluateBiquadMagnitudeDb(c, f, 48_000.0)
                    }
                }
                val clampedDb = totalDb.coerceIn(PeqBand.MIN_GAIN_DB, PeqBand.MAX_GAIN_DB)
                val x = padL + t * plotW
                val ny = 1f - ((clampedDb - PeqBand.MIN_GAIN_DB) / (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))
                val y = padT + ny * plotH
                if (i == 0) {
                    strokePath.moveTo(x, y)
                } else {
                    strokePath.lineTo(x, y)
                }
                fillPath.lineTo(x, y)
            }
            fillPath.lineTo(padL + plotW, zeroY)
            fillPath.close()

            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        accentPrimary.copy(alpha = 0.30f * activeCurveAlpha),
                        accentSecondary.copy(alpha = 0.14f * activeCurveAlpha),
                        ZuneCyan.copy(alpha = 0.16f * activeCurveAlpha)
                    ),
                    startY = padT,
                    endY = padT + plotH
                )
            )

            // Outer soft glow behind curve
            drawPath(
                path = strokePath,
                brush = Brush.horizontalGradient(
                    listOf(
                        accentPrimary.copy(alpha = 0.32f * activeCurveAlpha),
                        accentSecondary.copy(alpha = 0.32f * activeCurveAlpha)
                    )
                ),
                style = Stroke(
                    width = if (interactive) 6.dp.toPx() else 3.5.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Main razor-crisp frequency response beam
            drawPath(
                path = strokePath,
                brush = Brush.horizontalGradient(
                    listOf(
                        accentPrimary.copy(alpha = activeCurveAlpha),
                        accentSecondary.copy(alpha = activeCurveAlpha)
                    )
                ),
                style = Stroke(
                    width = if (interactive) 2.5.dp.toPx() else 1.8.dp.toPx(),
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // 6. Draggable Band Control Nodes
            if (interactive) {
                config.bands.forEachIndexed { idx, band ->
                    val nx = PeqMath.frequencyToNormalizedX(band.frequencyHz)
                    val displayGain = if (band.filterType == PeqFilterType.HIGH_PASS || band.filterType == PeqFilterType.LOW_PASS) {
                        0f
                    } else {
                        band.gainDb
                    }
                    val ny = 1f - ((displayGain - PeqBand.MIN_GAIN_DB) / (PeqBand.MAX_GAIN_DB - PeqBand.MIN_GAIN_DB))
                    val cx = padL + nx * plotW
                    val cy = padT + ny * plotH
                    val nodeColor = PEQ_BAND_COLORS[idx % PEQ_BAND_COLORS.size]
                    val isSelected = idx == selectedBandIndex
                    val nodeAlpha = if (band.enabled && config.enabled) 1f else 0.40f

                    if (isSelected) {
                        // Subtle crosshair guides for selected node
                        drawLine(
                            color = nodeColor.copy(alpha = 0.28f),
                            start = Offset(cx, padT),
                            end = Offset(cx, padT + plotH),
                            strokeWidth = 1.dp.toPx()
                        )
                        drawCircle(
                            color = nodeColor.copy(alpha = 0.28f),
                            radius = 15.dp.toPx(),
                            center = Offset(cx, cy)
                        )
                    }

                    drawCircle(
                        color = Color(0xFF100E18),
                        radius = if (isSelected) 9.5.dp.toPx() else 7.dp.toPx(),
                        center = Offset(cx, cy)
                    )
                    drawCircle(
                        color = nodeColor.copy(alpha = nodeAlpha),
                        radius = if (isSelected) 7.5.dp.toPx() else 5.2.dp.toPx(),
                        center = Offset(cx, cy)
                    )
                    if (isSelected) {
                        drawCircle(
                            color = ZuneWhite,
                            radius = 9.5.dp.toPx(),
                            center = Offset(cx, cy),
                            style = Stroke(width = 1.6.dp.toPx())
                        )
                    }
                }
            }
        }

        // Top HUD readouts inside the canvas (Interactive mode only)
        if (interactive && selectedBand != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val sign = if (selectedBand.gainDb > 0.05f) "+" else ""
                val bandTelemetry = String.format(
                    java.util.Locale.US,
                    "B%d • %s • %s%.1fdB • Q%.2f • %s",
                    selectedBandIndex + 1,
                    PeqMath.formatFrequency(selectedBand.frequencyHz),
                    sign,
                    selectedBand.gainDb,
                    selectedBand.qFactor,
                    selectedBand.filterType.shortCode
                )
                Text(
                    text = bandTelemetry,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = selectedBandColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Text(
                    text = String.format(java.util.Locale.US, "PRE %+.1fdB", effectivePreampDb),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (effectivePreampDb < -0.1f) PlexGold else ZuneTextTertiary
                )
            }

            // Left dB axis labels
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 4.dp, top = 20.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                Text("+12", fontFamily = FontFamily.Monospace, fontSize = 8.sp, color = ZuneTextTertiary)
                Spacer(modifier = Modifier.weight(1f))
                Text("0", fontFamily = FontFamily.Monospace, fontSize = 8.sp, color = ZuneTextSecondary)
                Spacer(modifier = Modifier.weight(1f))
                Text("-12", fontFamily = FontFamily.Monospace, fontSize = 8.sp, color = ZuneTextTertiary)
            }

            // Bottom frequency axis labels
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.BottomCenter)
                    .padding(start = 22.dp, end = 10.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                GRID_LABELS.forEach { lbl ->
                    Text(
                        text = lbl,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 8.sp,
                        color = ZuneTextTertiary
                    )
                }
            }
        }
    }
}

/**
 * Compact live PEQ preview card shown inside Playback Settings so users can toggle PEQ on/off
 * or tap straight into the full interactive Graphical PEQ editor.
 */
@Composable
fun GraphicalPeqPreviewCard(
    config: ParametricEqConfig,
    isBitPerfectActive: Boolean,
    skinMode: AppSkinMode,
    onToggleEnabled: (Boolean) -> Unit,
    onOpenEditor: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isDuneSkin = skinMode == AppSkinMode.DUNE_ARRAKIS
    val accentPrimary = if (isDuneSkin) DuneSpiceOrange else ZunePink
    val accentSecondary = if (isDuneSkin) DunePoisonBlue else ZuneOrange
    val presetName = ParametricEqConfig.PRESETS.find { it.id == config.activePresetId }?.name ?: "Custom"

    Card(
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenEditor)
            .testTag("playback_settings_peq_card")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(RoundedCornerShape(11.dp))
                            .background(
                                if (config.enabled) accentPrimary.copy(alpha = 0.20f)
                                else ZuneSurfaceVariant
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.GraphicEq,
                            contentDescription = stringResource(R.string.peq_open_button_cd),
                            tint = if (config.enabled) accentPrimary else ZuneTextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Graphical Parametric EQ",
                            style = MaterialTheme.typography.titleSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = when {
                                isBitPerfectActive -> "Bypassed in Bit-Perfect mode"
                                config.enabled -> "Active • $presetName • Tap to shape curve"
                                else -> "8-band biquad DSP • Tap to open graph"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isBitPerfectActive) ZuneCyan else ZuneTextSecondary
                        )
                    }
                }

                Switch(
                    checked = config.enabled,
                    onCheckedChange = onToggleEnabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = ZuneWhite,
                        checkedTrackColor = accentPrimary,
                        uncheckedThumbColor = ZuneTextSecondary,
                        uncheckedTrackColor = ZuneSurfaceHighlight
                    ),
                    modifier = Modifier.testTag("playback_settings_peq_switch")
                )
            }

            GraphicalPeqCanvas(
                config = config,
                selectedBandIndex = -1,
                effectivePreampDb = config.computeEffectivePreampDb(),
                accentPrimary = accentPrimary,
                accentSecondary = accentSecondary,
                isDuneSkin = isDuneSkin,
                interactive = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
            )
        }
    }
}
