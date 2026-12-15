package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.example.R
import com.example.model.AppSkinMode
import com.example.model.SmartPlaylistBundle
import com.example.model.Track
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import java.util.Locale

/**
 * Editorial promo card launching the interactive multi-anchor **Sonic Adventure** builder.
 */
@Composable
fun SonicAdventureLaunchCard(
    onLaunchBuilder: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        modifier = modifier
            .fillMaxWidth()
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    colors = listOf(ZunePink.copy(alpha = 0.55f), ZuneCyan.copy(alpha = 0.45f))
                ),
                shape = RoundedCornerShape(20.dp)
            )
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onLaunchBuilder)
            .testTag("sonic_adventure_launch_card")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(46.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(
                        Brush.linearGradient(
                            colors = listOf(ZunePink, ZuneCyan)
                        )
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Explore,
                    contentDescription = null,
                    tint = ZuneWhite,
                    modifier = Modifier.size(24.dp)
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.sonic_adventure_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = stringResource(R.string.sonic_adventure_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = ZunePink
            ) {
                Text(
                    text = stringResource(R.string.sonic_adventure_launch_button),
                    style = MaterialTheme.typography.labelMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                )
            }
        }
    }
}

/**
 * Interactive multi-anchor **Sonic Adventure** dialog:
 * Pick 2–4 anchor tracks from the library, then weave a smooth acoustic bridge between them
 * using Plex Sonic `/nearest` + ListenBrainz similar artists.
 */
@Composable
fun SonicAdventureBuilderDialog(
    allTracks: List<Track>,
    initialAnchor: Track? = null,
    isBuilding: Boolean,
    resultBundle: SmartPlaylistBundle?,
    skinMode: AppSkinMode,
    onBuildAdventure: (List<Track>) -> Unit,
    onClearResult: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onSaveAsPlaylist: (SmartPlaylistBundle) -> Unit,
    onDismiss: () -> Unit
) {
    // Once a Sonic Adventure finishes building, show the full editorial detail view with anchor/bridge markers!
    if (resultBundle != null && !isBuilding) {
        SmartPlaylistDetailDialog(
            bundle = resultBundle,
            skinMode = skinMode,
            onDismiss = {
                onClearResult()
                onDismiss()
            },
            onPlayTrack = onPlayTrack,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onSaveAsPlaylist = onSaveAsPlaylist,
            onRefresh = null
        )
        return
    }

    val selectedAnchors = remember(initialAnchor) {
        mutableStateListOf<Track>().apply {
            if (initialAnchor != null) add(initialAnchor)
        }
    }
    var searchQuery by remember { mutableStateOf("") }

    val filteredTracks = remember(allTracks, searchQuery, selectedAnchors.size) {
        val selectedKeys = selectedAnchors.map { it.ratingKey.ifBlank { it.id } }.toSet()
        val q = searchQuery.trim().lowercase(Locale.US)
        val candidates = if (q.isBlank()) {
            allTracks.asSequence()
        } else {
            allTracks.asSequence().filter { trk ->
                trk.title.lowercase(Locale.US).contains(q) ||
                    trk.artist.lowercase(Locale.US).contains(q) ||
                    trk.album.lowercase(Locale.US).contains(q)
            }
        }
        candidates
            .filterNot { selectedKeys.contains(it.ratingKey.ifBlank { it.id }) }
            .take(40)
            .toList()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        BackHandler(onBack = onDismiss)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .statusBarsPadding()
                .navigationBarsPadding()
                .testTag("sonic_adventure_builder_dialog"),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 680.dp)
                    .padding(horizontal = 20.dp, vertical = 14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sonic_adventure_title),
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = (-0.7).sp
                        )
                        Text(
                            text = stringResource(R.string.sonic_adventure_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("sonic_adventure_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.sonic_adventure_close_cd),
                            tint = ZuneWhite
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Selected anchors stepper card
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = ZuneSurface,
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ZuneSurfaceHighlight.copy(alpha = 0.7f), RoundedCornerShape(18.dp))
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
                            Text(
                                text = "JOURNEY ANCHORS (${selectedAnchors.size}/4)",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZunePink,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = if (selectedAnchors.size < 2) "Select at least 2 tracks" else "Ready to weave bridge",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary
                            )
                        }

                        if (selectedAnchors.isEmpty()) {
                            Text(
                                text = "Tap any 2 to 4 tracks below to set your acoustic start, waypoints, and destination.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary,
                                modifier = Modifier.padding(vertical = 4.dp)
                            )
                        } else {
                            selectedAnchors.forEachIndexed { idx, anchor ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(ZuneSurfaceVariant)
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("sonic_adventure_anchor_chip_$idx"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        shape = CircleShape,
                                        color = ZunePink
                                    ) {
                                        Text(
                                            text = "${idx + 1}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ZuneWhite,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = anchor.title,
                                            style = MaterialTheme.typography.labelLarge,
                                            color = ZuneWhite,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = anchor.artist,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ZuneTextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(
                                        onClick = { selectedAnchors.removeAt(idx) },
                                        modifier = Modifier.size(40.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.sonic_adventure_remove_anchor_cd),
                                            tint = ZuneTextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = { onBuildAdventure(selectedAnchors.toList()) },
                            enabled = selectedAnchors.size >= 2 && !isBuilding,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ZunePink,
                                contentColor = ZuneWhite
                            ),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("sonic_adventure_build_button")
                        ) {
                            if (isBuilding) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = ZuneWhite,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(text = stringResource(R.string.sonic_adventure_building))
                            } else {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = stringResource(R.string.sonic_adventure_build_action),
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = {
                        Text(
                            text = stringResource(R.string.sonic_adventure_add_anchor_hint),
                            color = ZuneTextTertiary
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = ZuneTextSecondary
                        )
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = ZunePink,
                        unfocusedBorderColor = ZuneSurfaceHighlight,
                        focusedTextColor = ZuneWhite,
                        unfocusedTextColor = ZuneWhite,
                        focusedContainerColor = ZuneSurface,
                        unfocusedContainerColor = ZuneSurface
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("sonic_adventure_search_input")
                )

                Spacer(modifier = Modifier.height(10.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(
                        items = filteredTracks,
                        key = { it.ratingKey.ifBlank { it.id } }
                    ) { track ->
                        val canAdd = selectedAnchors.size < 4
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = ZuneSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .clickable(enabled = canAdd) {
                                    if (selectedAnchors.size < 4) {
                                        selectedAnchors.add(track)
                                    }
                                }
                                .testTag("sonic_adventure_candidate_${track.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(ZuneSurfaceVariant)
                                ) {
                                    AsyncImage(
                                        model = track.thumbUrl.ifBlank { track.artistThumbUrl },
                                        contentDescription = track.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = track.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ZuneTextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${track.artist} • ${track.album}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = "Add anchor track",
                                    tint = if (canAdd) ZunePink else ZuneTextTertiary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
