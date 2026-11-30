package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.animation.zuneHorizontalControl
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite
import kotlin.math.roundToInt

private val RainbowColors = listOf(
    Color(0xFFFF1744), // 0° Red
    Color(0xFFFF9100), // 35° Orange
    Color(0xFFFFEA00), // 60° Yellow
    Color(0xFF00E676), // 140° Green
    Color(0xFF00E5FF), // 190° Cyan
    Color(0xFF2979FF), // 220° Blue
    Color(0xFFD500F9), // 290° Purple
    Color(0xFFFF007F), // 330° Zune Pink
    Color(0xFFFF1744)  // 360° Red
)

private data class QuickSnapColor(
    val id: String,
    val name: String,
    val hue: Float,
    val color: Color
)

private val QuickSnapPalette = listOf(
    QuickSnapColor("pink", "Zune Pink", 330f, Color(0xFFFF007F)),
    QuickSnapColor("orange", "Sunset Orange", 28f, Color(0xFFFF6600)),
    QuickSnapColor("gold", "Amber Gold", 50f, Color(0xFFFFB300)),
    QuickSnapColor("green", "Emerald", 140f, Color(0xFF00E676)),
    QuickSnapColor("cyan", "Electric Cyan", 190f, Color(0xFF00E5FF)),
    QuickSnapColor("blue", "Cobalt", 225f, Color(0xFF2979FF)),
    QuickSnapColor("purple", "Deep Violet", 285f, Color(0xFFD500F9))
)

/**
 * Interactive rainbow accent color slider bar for Settings and Playback options.
 * Allows continuous real-time sliding across the 360-degree color spectrum to
 * instantly customize the accent palette throughout the entire application.
 */
@Composable
fun ZuneRainbowColorBar(
    modifier: Modifier = Modifier
) {
    val isAuto = ZuneThemeColorController.isAutoDynamicEnabled
    val currentHue = ZuneThemeColorController.manualHue
    val animatedPrimary by animateColorAsState(
        targetValue = ZuneThemeColorController.targetPalette.primaryAccent,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "rainbow_card_primary_glow"
    )

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_accent_rainbow_card"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = ZuneSurfaceVariant.copy(alpha = 0.85f)
        ),
        border = CardDefaults.outlinedCardBorder().copy(
            brush = Brush.horizontalGradient(
                colors = listOf(
                    animatedPrimary.copy(alpha = 0.5f),
                    ZuneSurfaceHighlight.copy(alpha = 0.3f)
                )
            )
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            // Header Row: Title, active state subtitle, and Auto toggle pill
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        if (isAuto) {
                            ZuneThemeColorController.setManualHue(currentHue)
                        } else {
                            ZuneThemeColorController.setAutoDynamicMode()
                        }
                    },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .background(animatedPrimary.copy(alpha = 0.2f), CircleShape)
                            .border(1.5.dp, animatedPrimary, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Palette,
                            contentDescription = "Accent Color",
                            tint = animatedPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.padding(end = 8.dp)) {
                        Text(
                            text = "ACCENT COLOR",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = ZuneWhite,
                            letterSpacing = 0.5.sp
                        )
                        Text(
                            text = if (isAuto) {
                                "Artwork Auto • Tap to customize"
                            } else {
                                "Custom • ${ZuneThemeColorController.getHueTitle()} (${currentHue.toInt()}°)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isAuto) animatedPrimary else ZuneTextSecondary
                        )
                    }
                }

                // Auto Dynamic vs Custom Pill
                Surface(
                    onClick = {
                        if (isAuto) {
                            ZuneThemeColorController.setManualHue(currentHue)
                        } else {
                            ZuneThemeColorController.setAutoDynamicMode()
                        }
                    },
                    shape = RoundedCornerShape(20.dp),
                    color = if (isAuto) animatedPrimary.copy(alpha = 0.22f) else ZuneDarkBackground,
                    border = CardDefaults.outlinedCardBorder().copy(
                        brush = Brush.horizontalGradient(
                            listOf(
                                if (isAuto) animatedPrimary else ZuneTextTertiary.copy(alpha = 0.4f),
                                if (isAuto) animatedPrimary.copy(alpha = 0.6f) else ZuneTextTertiary.copy(alpha = 0.2f)
                            )
                        )
                    ),
                    modifier = Modifier.testTag("accent_mode_auto_chip")
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Icon(
                            imageVector = if (isAuto) Icons.Default.AutoAwesome else Icons.Default.Refresh,
                            contentDescription = if (isAuto) "Artwork Auto active, tap to customize" else "Switch back to Artwork Auto",
                            tint = if (isAuto) animatedPrimary else ZuneTextSecondary,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isAuto) "Artwork Auto" else "Use Auto",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = if (isAuto) animatedPrimary else ZuneTextSecondary
                        )
                    }
                }
            }

            // Detailed Manual Color Spectrum & Quick Snap Swatches (hidden when Artwork Auto is ON)
            AnimatedVisibility(visible = !isAuto) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Spacer(modifier = Modifier.height(18.dp))

                    // =========================================================
                    // Rainbow Slide Bar with Smooth Drag & Live Theme Updates
                    // =========================================================
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_accent_rainbow_bar")
                    ) {
                        val density = LocalDensity.current
                        val fullWidthPx = with(density) { maxWidth.toPx() }
                        val thumbSizeDp = 32.dp
                        val thumbSizePx = with(density) { thumbSizeDp.toPx() }
                        val usableWidthPx = (fullWidthPx - thumbSizePx).coerceAtLeast(1f)

                        // Current thumb position fraction
                        val targetFraction = (currentHue / 360f).coerceIn(0f, 1f)
                        val animatedFraction by animateFloatAsState(
                            targetValue = targetFraction,
                            animationSpec = spring(stiffness = Spring.StiffnessHigh),
                            label = "rainbow_thumb_position"
                        )

                        fun updateHueFromX(xPx: Float) {
                            val rawFraction = ((xPx - (thumbSizePx / 2f)) / usableWidthPx).coerceIn(0f, 1f)
                            val newHue = rawFraction * 360f
                            ZuneThemeColorController.setManualHue(newHue)
                        }

                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp) // Accessibility compliant touch target
                                .zuneHorizontalControl("zune_rainbow_color_bar")
                                .pointerInput(Unit) {
                                    detectTapGestures { offset ->
                                        updateHueFromX(offset.x)
                                    }
                                }
                                .pointerInput(Unit) {
                                    detectHorizontalDragGestures(
                                        onDragStart = { offset -> updateHueFromX(offset.x) },
                                        onHorizontalDrag = { change, _ ->
                                            change.consume()
                                            updateHueFromX(change.position.x)
                                        }
                                    )
                                },
                            contentAlignment = Alignment.CenterStart
                        ) {
                            // Continuous rainbow track
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(24.dp)
                                    .clip(CircleShape)
                                    .background(Brush.horizontalGradient(RainbowColors))
                                    .border(1.5.dp, Color.White.copy(alpha = 0.35f), CircleShape)
                                    .testTag("accent_rainbow_slider")
                            )

                            // Floating Sliding Thumb
                            val thumbOffsetPx = (animatedFraction * usableWidthPx).roundToInt()
                            Box(
                                modifier = Modifier
                                    .offset { IntOffset(x = thumbOffsetPx, y = 0) }
                                    .size(thumbSizeDp)
                                    .shadow(elevation = 6.dp, shape = CircleShape)
                                    .background(animatedPrimary, CircleShape)
                                    .border(3.dp, Color.White, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                // Inner dot for tactile visual balance
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(Color.White, CircleShape)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // =========================================================
                    // Quick Snap Preset Dots Row
                    // =========================================================
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        QuickSnapPalette.forEach { snap ->
                            val isSelected = !isAuto && (currentHue - snap.hue).let { kotlin.math.abs(it) < 18f }
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .clickable {
                                        ZuneThemeColorController.setManualHue(snap.hue)
                                    }
                                    .testTag("accent_snap_${snap.id}"),
                                contentAlignment = Alignment.Center
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(if (isSelected) 26.dp else 18.dp)
                                        .background(snap.color, CircleShape)
                                        .border(
                                            width = if (isSelected) 2.5.dp else 1.dp,
                                            color = if (isSelected) Color.White else Color.White.copy(alpha = 0.35f),
                                            shape = CircleShape
                                        )
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
