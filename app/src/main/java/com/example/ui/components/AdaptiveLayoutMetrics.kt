package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.model.AppSkinMode
import com.example.model.PivotSection
import com.example.ui.theme.DuneErgSandstone
import com.example.ui.theme.DunePoisonBlue
import com.example.ui.theme.DuneSpiceOrange
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

/**
 * Container-based Material 3 Window Width Class derived strictly from `BoxWithConstraints`
 * (never `LocalConfiguration` pixel sizes) so ZuneAmp adapts fluidly across phones,
 * unfolded foldables, tablets, ChromeOS windows, and landscape DAPs.
 */
enum class ZuneWindowWidthClass {
    COMPACT,   // < 600.dp (phones in portrait)
    MEDIUM,    // 600.dp .. 839.dp (foldables unfolded, small tablets, landscape DAPs)
    EXPANDED   // >= 840.dp (tablets, desktop/ChromeOS windows)
}

/**
 * Pure-Kotlin adaptive layout decisions calculated from container dimensions in dp.
 */
data class ZuneAdaptiveLayoutInfo(
    val widthClass: ZuneWindowWidthClass,
    val useNavigationRail: Boolean,
    val useTwoPaneListDetail: Boolean,
    val useWidescreenNowPlaying: Boolean,
    val usePersistentNowPlayingPane: Boolean,
    val persistentSidePaneWidthDp: Float,
    val listPaneWeight: Float,
    val detailPaneWeight: Float,
    val recommendedGridColumns: Int
) {
    /**
     * Determines whether the persistent tablet Now Playing side pane should be rendered alongside
     * the main browse content. Automatically yields whenever full-screen Now Playing or a
     * two-pane detail screen is open so the viewport stays balanced and uncluttered.
     */
    fun shouldShowPersistentNowPlayingPane(
        isNowPlayingExpanded: Boolean,
        isTwoPaneListDetailVisible: Boolean,
        settingEnabled: Boolean
    ): Boolean = usePersistentNowPlayingPane &&
        settingEnabled &&
        !isNowPlayingExpanded &&
        !isTwoPaneListDetailVisible

    companion object {
        fun fromDimensionsDp(widthDp: Float, heightDp: Float): ZuneAdaptiveLayoutInfo {
            val widthClass = when {
                widthDp >= 840f -> ZuneWindowWidthClass.EXPANDED
                widthDp >= 600f -> ZuneWindowWidthClass.MEDIUM
                else -> ZuneWindowWidthClass.COMPACT
            }
            val isLandscape = widthDp > heightDp
            val useNavigationRail = widthDp >= 840f
            val useTwoPaneListDetail = widthDp >= 720f || (isLandscape && widthDp >= 640f)
            val useWidescreenNowPlaying = (isLandscape && widthDp >= 520f) || widthDp >= 720f
            val usePersistentNowPlayingPane = widthDp >= 840f
            val persistentSidePaneWidthDp = when {
                widthDp >= 1120f -> 348f
                widthDp >= 960f -> 320f
                else -> 296f
            }
            val listWeight = if (widthDp >= 1000f) 0.42f else 0.45f
            val gridColumns = when {
                widthDp >= 1100f -> 4
                widthDp >= 720f -> 3
                else -> 2
            }
            return ZuneAdaptiveLayoutInfo(
                widthClass = widthClass,
                useNavigationRail = useNavigationRail,
                useTwoPaneListDetail = useTwoPaneListDetail,
                useWidescreenNowPlaying = useWidescreenNowPlaying,
                usePersistentNowPlayingPane = usePersistentNowPlayingPane,
                persistentSidePaneWidthDp = persistentSidePaneWidthDp,
                listPaneWeight = listWeight,
                detailPaneWeight = 1f - listWeight,
                recommendedGridColumns = gridColumns
            )
        }

        fun fromConstraints(maxWidth: Dp, maxHeight: Dp): ZuneAdaptiveLayoutInfo =
            fromDimensionsDp(maxWidth.value, maxHeight.value)
    }
}

/**
 * Pure policy determining when the display should remain awake (via `FLAG_KEEP_SCREEN_ON` and
 * `View.keepScreenOn`) across Portrait Now Playing, horizontal Dock Mode, Car Mode, and Video Mode.
 */
object DockDisplayWakeLockPolicy {
    fun shouldKeepDisplayAwake(
        keepScreenOnNowPlaying: Boolean,
        keepScreenOnDockMode: Boolean,
        isCarModeActive: Boolean,
        isDockLayout: Boolean,
        isVideoModeActive: Boolean
    ): Boolean {
        return keepScreenOnNowPlaying ||
            isVideoModeActive ||
            (keepScreenOnDockMode && (isCarModeActive || isDockLayout))
    }
}

/**
 * Sleek Zune-styled Navigation Rail displayed on Expanded screens (tablets & widescreen DAPs)
 * for instant single-tap switching across all Pivot sections alongside side-by-side browsing.
 */
@Composable
fun ZuneAdaptiveNavigationRail(
    selectedSection: PivotSection,
    skinMode: AppSkinMode,
    onSelectSection: (PivotSection) -> Unit,
    modifier: Modifier = Modifier
) {
    val isDune = skinMode == AppSkinMode.DUNE_ARRAKIS
    val accentPrimary = if (isDune) DuneSpiceOrange else ZunePink
    val accentSecondary = if (isDune) DunePoisonBlue else ZuneOrange

    Column(
        modifier = modifier
            .width(86.dp)
            .fillMaxHeight()
            .background(ZuneSurface.copy(alpha = 0.92f))
            .padding(vertical = 14.dp, horizontal = 8.dp)
            .testTag("adaptive_navigation_rail"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "ZUNE",
            style = MaterialTheme.typography.labelSmall,
            color = accentPrimary,
            fontWeight = FontWeight.Bold,
            letterSpacing = 2.sp,
            fontSize = 10.sp
        )

        Spacer(modifier = Modifier.height(6.dp))

        PivotSection.entries.forEach { section ->
            val isSelected = section == selectedSection
            val icon = sectionIcon(section)
            val shortLabel = when (section) {
                PivotSection.MUSIC -> "music"
                PivotSection.RECENTLY_ADDED -> "recent"
                PivotSection.ARTISTS -> "artists"
                PivotSection.ALBUMS -> "albums"
                PivotSection.SONGS -> "songs"
                PivotSection.PLAYLISTS -> "lists"
                PivotSection.SETTINGS -> "rig"
            }

            Column(
                modifier = Modifier
                    .width(70.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        if (isSelected) {
                            Brush.verticalGradient(
                                listOf(accentPrimary.copy(alpha = 0.24f), accentSecondary.copy(alpha = 0.10f))
                            )
                        } else {
                            Brush.verticalGradient(listOf(Color.Transparent, Color.Transparent))
                        }
                    )
                    .border(
                        width = if (isSelected) 1.dp else 0.dp,
                        color = if (isSelected) accentPrimary.copy(alpha = 0.55f) else Color.Transparent,
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable { onSelectSection(section) }
                    .padding(vertical = 12.dp, horizontal = 4.dp)
                    .testTag("nav_rail_item_${section.name.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = section.title,
                    tint = if (isSelected) {
                        if (isDune) DuneErgSandstone else ZuneWhite
                    } else {
                        ZuneTextTertiary
                    },
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = shortLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                    fontSize = 9.5.sp,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun sectionIcon(section: PivotSection): ImageVector = when (section) {
    PivotSection.MUSIC -> Icons.Default.Home
    PivotSection.RECENTLY_ADDED -> Icons.Default.NewReleases
    PivotSection.ARTISTS -> Icons.Default.Person
    PivotSection.ALBUMS -> Icons.Default.Album
    PivotSection.SONGS -> Icons.Default.MusicNote
    PivotSection.PLAYLISTS -> Icons.AutoMirrored.Filled.QueueMusic
    PivotSection.SETTINGS -> Icons.Default.Settings
}
