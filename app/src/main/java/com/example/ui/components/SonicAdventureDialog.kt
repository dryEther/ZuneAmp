package com.example.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.PlexSonicCapabilityState
import com.example.model.SmartPlaylistBundle
import com.example.model.SonicAdventurePickerState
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

private const val MAX_SONIC_ADVENTURE_ANCHORS = 6
private const val LOCAL_FALLBACK_PAGE_SIZE = 100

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
 * Interactive multi-anchor **Sonic Adventure** dialog following Plex / Plexamp's original flow:
 * - Pick 2–6 anchor tracks using full Plex server + Room SQLite paginated search & infinite scroll
 *   (no 40-track cap!).
 * - Computes the journey via Plex Media Server `GET /library/sections/{id}/computePath?startID=...&endID=...`.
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
    onDismiss: () -> Unit,
    pickerState: SonicAdventurePickerState? = null,
    onOpenPicker: (() -> Unit)? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    onLoadMoreCandidates: (() -> Unit)? = null,
    sonicCapabilityState: PlexSonicCapabilityState = PlexSonicCapabilityState(
        status = PlexSonicAnalysisStatus.ENABLED
    ),
    onRecheckSonicAnalysis: (() -> Unit)? = null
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

    val isExternalPicker = pickerState != null && onSearchQueryChange != null
    LaunchedEffect(isExternalPicker) {
        if (isExternalPicker &&
            pickerState!!.tracks.isEmpty() &&
            !pickerState.isLoading &&
            pickerState.query.isBlank()
        ) {
            onOpenPicker?.invoke()
        }
    }

    val selectedAnchors = remember(initialAnchor) {
        mutableStateListOf<Track>().apply {
            if (initialAnchor != null) add(initialAnchor)
        }
    }
    var localSearchQuery by remember { mutableStateOf("") }
    var localVisibleLimit by remember { mutableIntStateOf(LOCAL_FALLBACK_PAGE_SIZE) }
    val activeQuery = if (isExternalPicker) pickerState!!.query else localSearchQuery

    val localFilteredAll = remember(allTracks, localSearchQuery, isExternalPicker) {
        if (isExternalPicker) {
            emptyList()
        } else {
            val q = localSearchQuery.trim().lowercase(Locale.US)
            if (q.isBlank()) {
                allTracks
            } else {
                allTracks.filter { trk ->
                    trk.title.lowercase(Locale.US).contains(q) ||
                        trk.artist.lowercase(Locale.US).contains(q) ||
                        trk.album.lowercase(Locale.US).contains(q)
                }
            }
        }
    }

    val selectedKeys = remember(selectedAnchors.toList()) {
        selectedAnchors.map { it.ratingKey.ifBlank { it.id } }.toSet()
    }

    val candidateTracks = remember(
        isExternalPicker,
        pickerState?.tracks,
        localFilteredAll,
        localVisibleLimit,
        selectedKeys
    ) {
        val raw = if (isExternalPicker) {
            pickerState!!.tracks
        } else {
            localFilteredAll.take(localVisibleLimit)
        }
        raw.filterNot { selectedKeys.contains(it.ratingKey.ifBlank { it.id }) }
    }

    val isLoadingInitial = isExternalPicker && pickerState!!.isLoading
    val isLoadingMore = isExternalPicker && pickerState!!.isLoadingMore
    val hasMoreCandidates = if (isExternalPicker) {
        pickerState!!.hasMore
    } else {
        localVisibleLimit < localFilteredAll.size
    }
    val totalMatchesCount = if (isExternalPicker) {
        pickerState!!.totalCount.coerceAtLeast(pickerState.tracks.size)
    } else {
        localFilteredAll.size
    }

    val isSonicEnabled = sonicCapabilityState.isGuestDjEnabled
    val isSonicChecking = sonicCapabilityState.status == PlexSonicAnalysisStatus.CHECKING
    val listState = rememberLazyListState()

    // Reset scroll to top when search query changes so new matches start at the top
    LaunchedEffect(activeQuery) {
        if (listState.firstVisibleItemIndex > 0) {
            listState.scrollToItem(0)
        }
    }

    // Infinite scroll trigger: automatically request next page when user nears the bottom
    val shouldLoadMore by remember(candidateTracks.size, hasMoreCandidates, isLoadingInitial, isLoadingMore) {
        derivedStateOf {
            if (!hasMoreCandidates || isLoadingInitial || isLoadingMore) return@derivedStateOf false
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: return@derivedStateOf false
            val totalItems = listState.layoutInfo.totalItemsCount
            totalItems > 0 && lastVisible >= (totalItems - 10).coerceAtLeast(0)
        }
    }

    LaunchedEffect(shouldLoadMore, candidateTracks.size) {
        if (shouldLoadMore) {
            if (isExternalPicker) {
                onLoadMoreCandidates?.invoke()
            } else {
                localVisibleLimit += LOCAL_FALLBACK_PAGE_SIZE
            }
        }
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
                        modifier = Modifier.testTag("sonic_adventure_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.sonic_adventure_close_cd),
                            tint = ZuneWhite
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Sonic Analysis server status banner when Sonic Analysis is unavailable
                if (!isSonicEnabled) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = if (isSonicChecking) ZuneCyan.copy(alpha = 0.10f) else ZunePink.copy(alpha = 0.12f),
                        border = BorderStroke(
                            width = 1.dp,
                            color = if (isSonicChecking) ZuneCyan.copy(alpha = 0.35f) else ZunePink.copy(alpha = 0.45f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("sonic_adventure_sonic_disabled_banner")
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (isSonicChecking) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = ZuneCyan
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = null,
                                        tint = ZunePink,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Text(
                                    text = if (isSonicChecking) {
                                        stringResource(R.string.guest_dj_sonic_checking_title)
                                    } else {
                                        stringResource(R.string.sonic_adventure_sonic_disabled_title)
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSonicChecking) ZuneCyan else ZuneWhite,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Text(
                                text = sonicCapabilityState.detailMessage.ifBlank {
                                    stringResource(R.string.sonic_adventure_sonic_disabled_desc)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                            if (!isSonicChecking && onRecheckSonicAnalysis != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End
                                ) {
                                    TextButton(
                                        onClick = onRecheckSonicAnalysis,
                                        modifier = Modifier.testTag("sonic_adventure_recheck_sonic_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Refresh,
                                            contentDescription = null,
                                            tint = ZuneCyan,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = stringResource(R.string.guest_dj_recheck_server),
                                            color = ZuneCyan,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                }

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
                                text = "JOURNEY ANCHORS (${selectedAnchors.size}/$MAX_SONIC_ADVENTURE_ANCHORS)",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZunePink,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = when {
                                    !isSonicEnabled -> "Requires Plex Sonic Analysis"
                                    selectedAnchors.size < 2 -> "Select at least 2 tracks"
                                    else -> "Ready for Plex Sonic Path"
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary
                            )
                        }

                        if (selectedAnchors.isEmpty()) {
                            Text(
                                text = "Tap any 2 to $MAX_SONIC_ADVENTURE_ANCHORS tracks below to set your acoustic start, waypoints, and destination.",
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
                                        .padding(start = 10.dp, end = 2.dp, top = 4.dp, bottom = 4.dp)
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
                                        modifier = Modifier.testTag("sonic_adventure_remove_anchor_$idx")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(R.string.sonic_adventure_remove_anchor_cd),
                                            tint = ZuneTextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Button(
                            onClick = { onBuildAdventure(selectedAnchors.toList()) },
                            enabled = isSonicEnabled && selectedAnchors.size >= 2 && !isBuilding,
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

                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = activeQuery,
                    onValueChange = { next ->
                        if (isExternalPicker) {
                            onSearchQueryChange?.invoke(next)
                        } else {
                            localSearchQuery = next
                            localVisibleLimit = LOCAL_FALLBACK_PAGE_SIZE
                        }
                    },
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
                    trailingIcon = {
                        if (isLoadingInitial) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = ZunePink
                            )
                        } else if (activeQuery.isNotEmpty()) {
                            IconButton(
                                onClick = {
                                    if (isExternalPicker) {
                                        onSearchQueryChange?.invoke("")
                                    } else {
                                        localSearchQuery = ""
                                        localVisibleLimit = LOCAL_FALLBACK_PAGE_SIZE
                                    }
                                },
                                modifier = Modifier.testTag("sonic_adventure_clear_search_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = stringResource(R.string.sonic_adventure_clear_search_cd),
                                    tint = ZuneTextSecondary
                                )
                            }
                        }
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

                Spacer(modifier = Modifier.height(8.dp))

                // Live library/search status line
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val statusText = when {
                        isLoadingInitial && candidateTracks.isEmpty() && activeQuery.isNotBlank() ->
                            stringResource(R.string.sonic_adventure_searching)
                        activeQuery.isNotBlank() ->
                            "Showing ${candidateTracks.size} of $totalMatchesCount matches"
                        totalMatchesCount > 0 ->
                            "Showing ${candidateTracks.size} of $totalMatchesCount library tracks"
                        else -> "Library tracks"
                    }
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextSecondary,
                        modifier = Modifier.testTag("sonic_adventure_results_count")
                    )
                    if (isExternalPicker && pickerState?.isServerBacked == true) {
                        Text(
                            text = "PLEX LIBRARY",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneCyan,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                if (isLoadingInitial && candidateTracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(color = ZunePink)
                            Text(
                                text = stringResource(R.string.sonic_adventure_searching),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                        }
                    }
                } else if (candidateTracks.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = pickerState?.statusNote
                                ?: stringResource(R.string.sonic_adventure_no_matches),
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sonic_adventure_candidates_list"),
                        contentPadding = PaddingValues(bottom = 20.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(
                            items = candidateTracks,
                            key = { it.ratingKey.ifBlank { it.id } }
                        ) { track ->
                            val canAdd = selectedAnchors.size < MAX_SONIC_ADVENTURE_ANCHORS
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ZuneSurface,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(14.dp))
                                    .clickable(enabled = canAdd) {
                                        if (selectedAnchors.size < MAX_SONIC_ADVENTURE_ANCHORS) {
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

                        if (isLoadingMore) {
                            item(key = "sonic_adventure_loading_more_footer") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 14.dp)
                                        .testTag("sonic_adventure_loading_more_footer"),
                                    horizontalArrangement = Arrangement.Center,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        strokeWidth = 2.dp,
                                        color = ZunePink
                                    )
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text(
                                        text = stringResource(R.string.sonic_adventure_loading_more),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                            }
                        } else if (hasMoreCandidates) {
                            item(key = "sonic_adventure_load_more_footer") {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            if (isExternalPicker) {
                                                onLoadMoreCandidates?.invoke()
                                            } else {
                                                localVisibleLimit += LOCAL_FALLBACK_PAGE_SIZE
                                            }
                                        },
                                        border = BorderStroke(1.dp, ZuneSurfaceHighlight),
                                        modifier = Modifier.testTag("sonic_adventure_load_more_button")
                                    ) {
                                        Text(
                                            text = stringResource(R.string.sonic_adventure_load_more_action),
                                            color = ZuneCyan,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
