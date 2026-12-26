package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.LibrarySourceFilter
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary

/**
 * Slim segmented source selector (`ALL · DEVICE · SERVER`) shown only when multiple library
 * sources are active together.
 */
@Composable
fun LibrarySourceFilterBar(
    selectedFilter: LibrarySourceFilter,
    onSelectFilter: (LibrarySourceFilter) -> Unit,
    visible: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible) return

    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(ZuneSurfaceVariant.copy(alpha = 0.72f))
            .padding(2.dp)
            .testTag("library_source_filter_bar"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SourceFilterSegment(
            label = stringResource(R.string.source_filter_all),
            icon = Icons.Default.Layers,
            selected = selectedFilter == LibrarySourceFilter.ALL,
            accentColor = ZunePink,
            tag = "source_filter_all",
            onClick = { onSelectFilter(LibrarySourceFilter.ALL) },
            modifier = Modifier.weight(1f)
        )
        SourceFilterSegment(
            label = stringResource(R.string.source_filter_device),
            icon = Icons.Default.Folder,
            selected = selectedFilter == LibrarySourceFilter.DEVICE,
            accentColor = ZuneCyan,
            tag = "source_filter_device",
            onClick = { onSelectFilter(LibrarySourceFilter.DEVICE) },
            modifier = Modifier.weight(1f)
        )
        SourceFilterSegment(
            label = stringResource(R.string.source_filter_server),
            icon = Icons.Default.Cloud,
            selected = selectedFilter == LibrarySourceFilter.SERVER,
            accentColor = PlexGold,
            tag = "source_filter_server",
            onClick = { onSelectFilter(LibrarySourceFilter.SERVER) },
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun SourceFilterSegment(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    accentColor: Color,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .height(34.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) accentColor.copy(alpha = 0.18f) else Color.Transparent)
            .clickable(onClick = onClick)
            .testTag(tag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) accentColor else ZuneTextSecondary,
            modifier = Modifier.size(14.dp)
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (selected) ZuneTextPrimary else ZuneTextSecondary,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            letterSpacing = 0.6.sp,
            modifier = Modifier.padding(start = 5.dp)
        )
    }
}

/**
 * Subtle origin pill (`DEVICE`, `JELLYFIN`, or `PLEX`) shown on blended rows when multiple sources are visible.
 */
@Composable
fun TrackSourceBadge(
    sourceType: com.example.model.TrackSourceType,
    modifier: Modifier = Modifier
) {
    val accent = when (sourceType) {
        com.example.model.TrackSourceType.LOCAL_DEVICE -> ZuneCyan
        com.example.model.TrackSourceType.JELLYFIN -> JellyfinAccent
        com.example.model.TrackSourceType.PLEX -> PlexGold
    }
    val text = when (sourceType) {
        com.example.model.TrackSourceType.LOCAL_DEVICE -> stringResource(R.string.source_badge_device)
        com.example.model.TrackSourceType.JELLYFIN -> stringResource(R.string.source_badge_jellyfin)
        com.example.model.TrackSourceType.PLEX -> stringResource(R.string.source_badge_plex)
    }
    Surface(
        shape = RoundedCornerShape(4.dp),
        color = accent.copy(alpha = 0.14f),
        border = BorderStroke(0.5.dp, accent.copy(alpha = 0.35f)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 9.sp),
                color = accent,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.5.sp
            )
        }
    }
}

@Composable
fun TrackSourceBadge(
    isLocalDevice: Boolean,
    modifier: Modifier = Modifier
) = TrackSourceBadge(
    sourceType = if (isLocalDevice) com.example.model.TrackSourceType.LOCAL_DEVICE else com.example.model.TrackSourceType.PLEX,
    modifier = modifier
)
