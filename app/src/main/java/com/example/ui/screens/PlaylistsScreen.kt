package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlaylistAdd
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import com.example.data.local.FavoriteTrackEntity
import com.example.data.player.GeneratedAiPlaylistResult
import com.example.data.player.LibraryDistributionDigest
import com.example.data.player.LibraryDistributionPromptEngine
import com.example.model.OpenAiProviderConfig
import com.example.model.Playlist
import com.example.model.Track
import com.example.ui.animation.rememberZuneKineticFlingBehavior
import com.example.ui.animation.rememberZuneKineticScrollState
import com.example.ui.animation.zuneHorizontalScrollStrip
import com.example.ui.animation.zuneKineticScrollContainer
import com.example.ui.animation.zuneParallaxLayer
import com.example.ui.animation.zuneTilt
import com.example.ui.components.ZuneProgressiveLoadingFooter
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.formatTime
import com.example.ui.components.rememberProgressiveLazyListLimit
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

@Composable
fun PlaylistsScreen(
    playlists: List<Playlist>,
    favoriteTracks: List<FavoriteTrackEntity>,
    allTracks: List<Track>,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit = {},
    onAddToQueue: (Track) -> Unit = {},
    libraryDistributionDigest: LibraryDistributionDigest? = null,
    lastGeneratedAiPlaylist: GeneratedAiPlaylistResult? = null,
    onGenerateAiPlaylist: ((String, Boolean) -> Unit)? = null,
    onEvolvePromptDigest: ((String) -> Unit)? = null,
    openAiProviderConfig: OpenAiProviderConfig = OpenAiProviderConfig(),
    isGeneratingAiPlaylist: Boolean = false,
    onEditPlaylist: ((playlistId: String, title: String, description: String, tracks: List<Track>) -> Unit)? = null,
    onAddTrackToPlaylist: ((playlistId: String, track: Track) -> Unit)? = null,
    onRemoveTrackFromPlaylist: ((playlistId: String, trackKey: String) -> Unit)? = null,
    onDeletePlaylist: ((playlistId: String) -> Unit)? = null,
    onCreatePlaylist: ((title: String, description: String, tracks: List<Track>) -> Unit)? = null,
    onOpenAiSettings: (() -> Unit)? = null,
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    smartPlaylists: List<com.example.model.SmartPlaylistBundle> = emptyList(),
    isRefreshingSmartPlaylists: Boolean = false,
    onRefreshSmartPlaylists: () -> Unit = {},
    onSaveSmartPlaylist: (com.example.model.SmartPlaylistBundle) -> Unit = {},
    sonicAdventureResult: com.example.model.SmartPlaylistBundle? = null,
    isBuildingSonicAdventure: Boolean = false,
    onBuildSonicAdventure: (List<Track>) -> Unit = {},
    onClearSonicAdventureResult: () -> Unit = {},
    sonicAdventurePickerState: com.example.model.SonicAdventurePickerState? = null,
    onOpenSonicAdventurePicker: () -> Unit = {},
    onSonicAdventureSearchQueryChange: ((String) -> Unit)? = null,
    onLoadMoreSonicAdventureCandidates: () -> Unit = {},
    playlistEditorPickerState: com.example.model.SonicAdventurePickerState? = null,
    onOpenPlaylistEditorPicker: () -> Unit = {},
    onPlaylistEditorSearchQueryChange: ((String) -> Unit)? = null,
    onLoadMorePlaylistEditorCandidates: () -> Unit = {},
    sonicCapabilityState: com.example.model.PlexSonicCapabilityState = com.example.model.PlexSonicCapabilityState(
        status = com.example.model.PlexSonicAnalysisStatus.ENABLED
    ),
    onRecheckSonicAnalysis: () -> Unit = {},
    lastSonicSageBundle: com.example.model.SmartPlaylistBundle? = null,
    currentTrack: Track? = null,
    isSyncingPlaylists: Boolean = false,
    pendingPlaylistSyncCount: Int = 0,
    failedPlaylistSyncCount: Int = 0,
    onSyncPlaylistsWithPlex: (() -> Unit)? = null,
    onRetryPlaylistSync: ((playlistId: String) -> Unit)? = null,
    onDiscardPlaylistSyncError: ((playlistId: String) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val kineticState = rememberZuneKineticScrollState()
    val kineticFling = rememberZuneKineticFlingBehavior(kineticState)

    var promptQuery by rememberSaveable { mutableStateOf("") }
    var showCompressedDigestInspector by rememberSaveable { mutableStateOf(false) }
    var editingPlaylistId by remember { mutableStateOf<String?>(null) }
    var expandedPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    var showCreatePlaylistDialog by remember { mutableStateOf(false) }
    var pendingDeletePlaylist by remember { mutableStateOf<Playlist?>(null) }
    var activeSmartPlaylist by remember { mutableStateOf<com.example.model.SmartPlaylistBundle?>(null) }
    var showSonicAdventureDialog by remember { mutableStateOf(false) }
    val editingPlaylist = remember(playlists, editingPlaylistId) {
        editingPlaylistId?.let { targetId -> playlists.firstOrNull { it.id == targetId } }
    }

    val isAiConnected = openAiProviderConfig.isReadyForRequests()

    val effectiveDigest = remember(libraryDistributionDigest, allTracks, isAiConnected, showCompressedDigestInspector) {
        libraryDistributionDigest ?: if (isAiConnected && showCompressedDigestInspector) {
            LibraryDistributionPromptEngine.evolveDistributionDigest(
                tracks = allTracks.take(500)
            )
        } else {
            LibraryDistributionPromptEngine.evolveDistributionDigest(tracks = emptyList())
        }
    }

    val progressiveState = rememberProgressiveLazyListLimit(
        listState = listState,
        totalCount = playlists.size,
        initialLimit = 30,
        pageSize = 30,
        prefetchThreshold = 8
    )

    val progressivePlaylists = remember(playlists, progressiveState.visibleCount) {
        playlists.take(progressiveState.visibleCount)
    }

    val favTracksMapped = remember(favoriteTracks, playlists, allTracks) {
        val tracksByKey = allTracks.associateBy { it.ratingKey.ifBlank { it.id } }
        val fromEntities = favoriteTracks.map { fav ->
            tracksByKey[fav.ratingKey]
                ?: Track(
                    id = fav.ratingKey,
                    ratingKey = fav.ratingKey,
                    title = fav.title,
                    artist = fav.artist,
                    album = fav.album,
                    durationMs = fav.durationMs,
                    streamUrl = fav.streamUrl,
                    thumbUrl = fav.thumbUrl,
                    isFavorite = true
                )
        }
        val fromFavPlaylist = playlists.firstOrNull { it.id == "pl-favorites" }?.tracks.orEmpty()
        val fromCatalog = allTracks.filter { it.isFavorite }
        (fromEntities + fromFavPlaylist + fromCatalog)
            .distinctBy { it.ratingKey.ifBlank { it.id } }
    }

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh,
        testTag = "playlists_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyColumn(
            state = listState,
            flingBehavior = kineticFling,
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .zuneKineticScrollContainer(kineticState)
                .testTag("playlists_kinetic_list"),
            contentPadding = PaddingValues(bottom = 96.dp)
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "playlists",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = if (isAiConnected) {
                                "curated sound collections & AI mix studio"
                            } else {
                                "curated sound collections"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextTertiary
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onSyncPlaylistsWithPlex != null) {
                            OutlinedButton(
                                onClick = onSyncPlaylistsWithPlex,
                                enabled = !isSyncingPlaylists,
                                shape = RoundedCornerShape(50),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .heightIn(min = 48.dp)
                                    .testTag("sync_plex_playlists_button")
                            ) {
                                if (isSyncingPlaylists) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(14.dp),
                                        strokeWidth = 2.dp,
                                        color = PlexGold
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Sync,
                                        contentDescription = stringResource(com.example.R.string.playlists_sync_plex_cd),
                                        tint = PlexGold,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = stringResource(
                                        if (isSyncingPlaylists) {
                                            com.example.R.string.playlists_syncing_plex
                                        } else {
                                            com.example.R.string.playlists_sync_plex_action
                                        }
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }

                        OutlinedButton(
                            onClick = { showCreatePlaylistDialog = true },
                            shape = RoundedCornerShape(50),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("create_playlist_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.PlaylistAdd,
                                contentDescription = "Create New Playlist",
                                tint = ZuneCyan,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "New",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            if (pendingPlaylistSyncCount > 0) {
                item(key = "playlists_pending_sync_banner") {
                    Surface(
                        color = ZuneOrange.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .border(1.dp, ZuneOrange.copy(alpha = 0.35f), RoundedCornerShape(10.dp))
                            .testTag("playlists_pending_sync_banner")
                    ) {
                        Text(
                            text = stringResource(
                                com.example.R.string.playlists_pending_sync_banner,
                                pendingPlaylistSyncCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneOrange,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            if (failedPlaylistSyncCount > 0) {
                item(key = "playlists_failed_sync_banner") {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.error.copy(alpha = 0.6f),
                                RoundedCornerShape(10.dp)
                            )
                            .testTag("playlists_failed_sync_banner")
                    ) {
                        Text(
                            text = stringResource(
                                com.example.R.string.playlists_failed_sync_banner,
                                failedPlaylistSyncCount
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }
            }

            // Sonic Adventure Multi-Anchor Bridge Builder Launcher
            if (allTracks.size >= 2) {
                item(key = "playlists_sonic_adventure_launcher") {
                    com.example.ui.components.SonicAdventureLaunchCard(
                        onLaunchBuilder = { showSonicAdventureDialog = true },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }

            // Hybrid Sonic Sage Studio — works always via Plex Sonic + ListenBrainz + Local Sage, enhanced with optional AI provider
            if (allTracks.isNotEmpty()) {
                item(key = "playlists_on_device_ai_studio_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .zuneParallaxLayer(depthFactor = 0.65f)
                            .testTag("ai_playlist_studio_card"),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
                    ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                Brush.verticalGradient(
                                    listOf(
                                        ZuneCyan.copy(alpha = 0.16f),
                                        ZunePink.copy(alpha = 0.10f),
                                        ZuneSurfaceVariant
                                    )
                                )
                            )
                            .padding(16.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Brush.linearGradient(listOf(ZuneCyan, ZunePink))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = "AI Mix Studio",
                                        tint = ZuneWhite,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                                Column {
                                    Text(
                                        text = "Sonic Sage Studio",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = if (isAiConnected) {
                                            "Plex Sonic + ListenBrainz + ${openAiProviderConfig.providerLabel}"
                                        } else {
                                            "Plex Sonic + ListenBrainz • Zero-setup Hybrid Sage"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneCyan
                                    )
                                }
                            }

                            Surface(
                                shape = RoundedCornerShape(8.dp),
                                color = ZuneSurfaceHighlight,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable {
                                        showCompressedDigestInspector = !showCompressedDigestInspector
                                        if (!showCompressedDigestInspector && promptQuery.isNotBlank()) {
                                            onEvolvePromptDigest?.invoke(promptQuery)
                                        }
                                    }
                                    .testTag("toggle_cldd_digest_button")
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Code,
                                        contentDescription = "Inspect Compressed Digest",
                                        tint = PlexGold,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (showCompressedDigestInspector) "Hide CLDD/1" else "CLDD/1",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        // Active AI Provider Status Chip (OpenAI-compatible or local CLDD/1)
                        val isRemoteAiActive = openAiProviderConfig.isReadyForRequests()
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (isRemoteAiActive) ZuneCyan.copy(alpha = 0.14f) else ZuneSurface,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(enabled = onOpenAiSettings != null) {
                                    onOpenAiSettings?.invoke()
                                }
                                .testTag("ai_provider_status_chip")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(if (isRemoteAiActive) ZuneCyan else PlexGold)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = if (isRemoteAiActive) {
                                            "Hybrid AI: ${openAiProviderConfig.providerLabel} • ${openAiProviderConfig.model} + Plex Sonic"
                                        } else {
                                            "Engine: Plex Sonic + ListenBrainz • Tap to add optional AI key"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isRemoteAiActive) ZuneCyan else ZuneTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (onOpenAiSettings != null) {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "Open AI Provider Settings",
                                        tint = ZuneTextSecondary,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = "Prompt evolves on catalog sync, listening habit shifts, and artist queries—automatically including both solo tracks and multi-artist collaborations.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = promptQuery,
                            onValueChange = {
                                promptQuery = it
                                onEvolvePromptDigest?.invoke(it)
                            },
                            placeholder = {
                                Text(
                                    text = "e.g., Artist solo + collaborations mix, 90s chill...",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextTertiary
                                )
                            },
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = ZuneWhite,
                                unfocusedTextColor = ZuneWhite,
                                focusedBorderColor = ZuneCyan,
                                unfocusedBorderColor = ZuneSurfaceHighlight,
                                cursorColor = ZuneCyan
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("ai_playlist_prompt_input")
                        )

                        if (effectiveDigest.suggestedPrompts.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            val suggestionsScrollState = rememberScrollState()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zuneHorizontalScrollStrip(
                                        state = suggestionsScrollState,
                                        id = "playlists_ai_suggestions"
                                    )
                                    .horizontalScroll(suggestionsScrollState),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                effectiveDigest.suggestedPrompts.forEachIndexed { idx, suggestion ->
                                    Surface(
                                        shape = RoundedCornerShape(50),
                                        color = ZuneSurface,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(50))
                                            .clickable {
                                                promptQuery = suggestion
                                                onEvolvePromptDigest?.invoke(suggestion)
                                            }
                                            .testTag("ai_prompt_suggestion_$idx")
                                    ) {
                                        Text(
                                            text = suggestion,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ZuneTextSecondary,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Button(
                                onClick = {
                                    val queryToRun = promptQuery.ifBlank {
                                        effectiveDigest.suggestedPrompts.firstOrNull() ?: "Dynamic Library Mix"
                                    }
                                    onGenerateAiPlaylist?.invoke(queryToRun, true)
                                },
                                enabled = allTracks.isNotEmpty() && !isGeneratingAiPlaylist,
                                colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("generate_and_play_ai_playlist_button")
                            ) {
                                if (isGeneratingAiPlaylist) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = ZuneWhite
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isGeneratingAiPlaylist) "Generating Mix…" else "Generate & Play Mix",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (lastSonicSageBundle != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(ZuneSurface)
                                    .clickable { activeSmartPlaylist = lastSonicSageBundle }
                                    .padding(10.dp)
                                    .testTag("last_sonic_sage_preview_card"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                com.example.ui.components.GenerativePlaylistCover(
                                    spec = lastSonicSageBundle.coverSpec,
                                    skinMode = com.example.ui.theme.ZuneThemeColorController.activeSkinMode,
                                    compact = true,
                                    modifier = Modifier.size(64.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = lastSonicSageBundle.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = lastSonicSageBundle.subtitle,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${lastSonicSageBundle.tracks.size} tracks • Tap to inspect",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                            }
                        } else if (lastGeneratedAiPlaylist != null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Last generated (${lastGeneratedAiPlaylist.providerUsedLabel}): ${lastGeneratedAiPlaylist.playlist.title} (${lastGeneratedAiPlaylist.soloTrackCount} solo + ${lastGeneratedAiPlaylist.multiArtistTrackCount} multi-artist tracks)",
                                style = MaterialTheme.typography.labelSmall,
                                color = PlexGold
                            )
                        }

                        AnimatedVisibility(visible = showCompressedDigestInspector) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 12.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ZuneSurface)
                                    .padding(12.dp)
                                    .testTag("cldd_digest_inspector_box")
                            ) {
                                Text(
                                    text = "COMPRESSED LIBRARY DISTRIBUTION DIGEST (${effectiveDigest.schemaVersion})",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexGold,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = effectiveDigest.compressedMachineReadableDigest,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 11.sp,
                                        lineHeight = 15.sp
                                    ),
                                    color = ZuneCyan
                                )
                                Spacer(modifier = Modifier.height(6.dp))
                                Text(
                                    text = "Trigger: ${effectiveDigest.lastTrigger.description}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextTertiary
                                )
                            }
                        }
                    }
                }
                }
            }

            // Favorites Special Card — clicking opens the Favorites playlist tracklist
            item(key = "playlists_favorites_card") {
                val isFavoritesExpanded = expandedPlaylistId == "favorites_special_card"
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .zuneTilt(scaleDown = 0.96f, onClick = {
                            expandedPlaylistId = if (expandedPlaylistId == "favorites_special_card") null else "favorites_special_card"
                        })
                        .testTag("favorites_playlist_card"),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(ZunePink.copy(alpha = 0.4f), ZuneSurfaceVariant)
                                    )
                                )
                                .padding(16.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(56.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(Brush.linearGradient(listOf(ZunePink, ZuneOrange))),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Favorite,
                                        contentDescription = null,
                                        tint = ZuneWhite,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }

                                Spacer(modifier = Modifier.width(16.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Favorites & Starred",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "${favTracksMapped.size} saved tracks  •  ${if (isFavoritesExpanded) "tap to close" else "tap to open playlist"}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                }

                                if (favTracksMapped.isNotEmpty()) {
                                    IconButton(
                                        onClick = {
                                            onPlayTrack(favTracksMapped.first(), favTracksMapped)
                                        },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("play_favorites_playlist_button")
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(ZunePink),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = "Play Favorites",
                                                tint = ZuneWhite,
                                                modifier = Modifier.size(22.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = isFavoritesExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ZuneDarkBackground.copy(alpha = 0.55f))
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("favorites_playlist_tracks_section")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "FAVORITE TRACKS (${favTracksMapped.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        fontWeight = FontWeight.Bold
                                    )
                                    if (favTracksMapped.isNotEmpty()) {
                                        TextButton(
                                            onClick = {
                                                onPlayTrack(favTracksMapped.first(), favTracksMapped)
                                            },
                                            modifier = Modifier.testTag("favorites_play_all_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.PlayArrow,
                                                contentDescription = null,
                                                tint = ZunePink,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Play All",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZunePink,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                if (favTracksMapped.isEmpty()) {
                                    Text(
                                        text = "No favorite tracks yet. Tap the heart icon on any track to add it to Favorites.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextTertiary,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                } else {
                                    favTracksMapped.forEachIndexed { idx, track ->
                                        val trackKey = track.ratingKey.ifBlank { track.id }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onPlayTrack(track, favTracksMapped) }
                                                .padding(vertical = 6.dp)
                                                .testTag("favorites_track_row_$trackKey"),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${idx + 1}.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextTertiary,
                                                modifier = Modifier.width(24.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = track.title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${track.artist} • ${track.album}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneTextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            com.example.ui.components.TrackQueueActionMenuButton(
                                                track = track,
                                                onPlayNext = onPlayNext,
                                                onAddToQueue = onAddToQueue,
                                                buttonSize = 36.dp,
                                                testTagPrefix = "favorites_queue_menu"
                                            )
                                            if (onRemoveTrackFromPlaylist != null) {
                                                IconButton(
                                                    onClick = {
                                                        onRemoveTrackFromPlaylist("pl-favorites", trackKey)
                                                    },
                                                    modifier = Modifier
                                                        .minimumInteractiveComponentSize()
                                                        .testTag("favorites_remove_track_$trackKey")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Default.Close,
                                                        contentDescription = "Remove ${track.title} from Favorites",
                                                        tint = ZunePink,
                                                        modifier = Modifier.size(16.dp)
                                                    )
                                                }
                                            }
                                        }
                                        if (idx < favTracksMapped.lastIndex) {
                                            HorizontalDivider(
                                                color = ZuneSurfaceHighlight.copy(alpha = 0.35f),
                                                thickness = 0.5.dp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Standard, Custom, and AI-Generated Playlists (all editable & deletable)
            items(
                items = progressivePlaylists,
                key = { "playlist_row_${it.id}" }
            ) { playlist ->
                val isAiPlaylist = playlist.isAiGenerated || playlist.id.startsWith("ai_")
                val isExpanded = expandedPlaylistId == playlist.id
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .zuneTilt(scaleDown = 0.96f, onClick = {
                            expandedPlaylistId = if (expandedPlaylistId == playlist.id) null else playlist.id
                        })
                        .testTag("playlist_card_${playlist.id}"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = ZuneSurfaceVariant)
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(54.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ZuneSurfaceHighlight)
                            ) {
                                val firstTrack = playlist.tracks.firstOrNull()
                                com.example.ui.components.ZuneArtworkImage(
                                    primaryUrl = playlist.thumbUrl.ifBlank { firstTrack?.thumbUrl.orEmpty() },
                                    contentDescription = playlist.title,
                                    modifier = Modifier.matchParentSize(),
                                    contentScale = ContentScale.Crop,
                                    artworkType = com.example.ui.components.ZuneArtworkType.TRACK,
                                    ratingKey = firstTrack?.ratingKey.orEmpty(),
                                    title = firstTrack?.title.orEmpty(),
                                    artistName = firstTrack?.artist.orEmpty(),
                                    albumTitle = firstTrack?.album.orEmpty()
                                ) {
                                    Box(
                                        modifier = Modifier.matchParentSize(),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.PlaylistPlay,
                                            contentDescription = null,
                                            tint = PlexGold,
                                            modifier = Modifier.size(28.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.width(12.dp))

                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = playlist.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isAiPlaylist) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = ZuneCyan.copy(alpha = 0.22f)
                                        ) {
                                            Text(
                                                text = "AI",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneCyan,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                    val isSyncError = playlist.syncState == Playlist.SYNC_STATE_ERROR
                                    val isPendingSync = playlist.syncState == Playlist.SYNC_STATE_PENDING_UPLOAD ||
                                        playlist.syncState == Playlist.SYNC_STATE_PENDING_UPDATE
                                    when {
                                        isSyncError -> {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = MaterialTheme.colorScheme.errorContainer,
                                                modifier = Modifier.testTag("playlist_sync_badge_${playlist.id}")
                                            ) {
                                                Text(
                                                    text = stringResource(com.example.R.string.playlist_badge_sync_failed),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        isPendingSync -> {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = ZuneOrange.copy(alpha = 0.22f),
                                                modifier = Modifier.testTag("playlist_sync_badge_${playlist.id}")
                                            ) {
                                                Text(
                                                    text = stringResource(com.example.R.string.playlist_badge_sync_pending),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneOrange,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        playlist.isSmartPlexPlaylist -> {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = PlexGold.copy(alpha = 0.22f),
                                                modifier = Modifier.testTag("playlist_sync_badge_${playlist.id}")
                                            ) {
                                                Text(
                                                    text = stringResource(com.example.R.string.playlist_badge_plex_smart),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PlexGold,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                        playlist.plexRatingKey.isNotBlank() -> {
                                            Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = PlexGold.copy(alpha = 0.20f),
                                                modifier = Modifier.testTag("playlist_sync_badge_${playlist.id}")
                                            ) {
                                                Text(
                                                    text = stringResource(com.example.R.string.playlist_badge_plex_synced),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PlexGold,
                                                    fontWeight = FontWeight.Bold,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                Text(
                                    text = playlist.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextSecondary,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${playlist.tracks.size} tracks  •  ${formatTime(playlist.durationTotalMs)}  •  ${if (isExpanded) "tap to hide tracks" else "tap to manage tracks"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = PlexGold,
                                    fontSize = 10.sp
                                )
                            }

                            if (!playlist.isSmartPlexPlaylist) {
                                // Add Songs / Edit Button
                                IconButton(
                                    onClick = { editingPlaylistId = playlist.id },
                                    modifier = Modifier.testTag("edit_playlist_${playlist.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Edit,
                                        contentDescription = "Edit playlist ${playlist.title}",
                                        tint = ZuneCyan,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }

                                // Delete Button
                                IconButton(
                                    onClick = { pendingDeletePlaylist = playlist },
                                    modifier = Modifier.testTag("delete_playlist_${playlist.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = "Delete playlist ${playlist.title}",
                                        tint = ZunePink,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            // Play Icon Indicator
                            IconButton(
                                onClick = {
                                    if (playlist.tracks.isNotEmpty()) {
                                        onPlayTrack(playlist.tracks.first(), playlist.tracks)
                                    }
                                },
                                enabled = playlist.tracks.isNotEmpty(),
                                modifier = Modifier.testTag("play_playlist_${playlist.id}")
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(ZuneSurfaceHighlight),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.PlayArrow,
                                        contentDescription = "Play Playlist ${playlist.title}",
                                        tint = ZuneWhite,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        val hasSyncError = playlist.syncState == Playlist.SYNC_STATE_ERROR
                        AnimatedVisibility(visible = hasSyncError) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.32f))
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("playlist_sync_error_strip_${playlist.id}"),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = playlist.syncErrorMessage.ifBlank {
                                        stringResource(com.example.R.string.playlist_sync_error_default)
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (onRetryPlaylistSync != null) {
                                        Button(
                                            onClick = { onRetryPlaylistSync(playlist.id) },
                                            enabled = !isSyncingPlaylists,
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.error,
                                                contentColor = MaterialTheme.colorScheme.onError
                                            ),
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .heightIn(min = 48.dp)
                                                .testTag("retry_playlist_sync_${playlist.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Sync,
                                                contentDescription = stringResource(
                                                    com.example.R.string.playlist_sync_retry_cd,
                                                    playlist.title
                                                ),
                                                modifier = Modifier.size(16.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(com.example.R.string.playlist_sync_retry_action),
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                    if (onDiscardPlaylistSyncError != null) {
                                        OutlinedButton(
                                            onClick = { onDiscardPlaylistSyncError(playlist.id) },
                                            enabled = !isSyncingPlaylists,
                                            shape = RoundedCornerShape(50),
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .heightIn(min = 48.dp)
                                                .testTag("discard_playlist_sync_${playlist.id}")
                                        ) {
                                            Text(
                                                text = stringResource(com.example.R.string.playlist_sync_discard_action),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.onErrorContainer,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(visible = isExpanded) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(ZuneDarkBackground.copy(alpha = 0.55f))
                                    .padding(horizontal = 14.dp, vertical = 10.dp)
                                    .testTag("playlist_opened_tracks_${playlist.id}")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "PLAYLIST TRACKS (${playlist.tracks.size})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = PlexGold,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (playlist.tracks.isNotEmpty()) {
                                            TextButton(
                                                onClick = {
                                                    onPlayTrack(playlist.tracks.first(), playlist.tracks)
                                                },
                                                modifier = Modifier.testTag("playlist_opened_play_all_${playlist.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.PlayArrow,
                                                    contentDescription = null,
                                                    tint = PlexGold,
                                                    modifier = Modifier.size(15.dp)
                                                )
                                                Spacer(modifier = Modifier.width(4.dp))
                                                Text(
                                                    text = "Play All",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = PlexGold,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                        TextButton(
                                            onClick = { editingPlaylistId = playlist.id },
                                            modifier = Modifier.testTag("playlist_inline_add_tracks_${playlist.id}")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Add,
                                                contentDescription = null,
                                                tint = ZuneCyan,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(4.dp))
                                            Text(
                                                text = "Add / Reorder Songs",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneCyan,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                }

                                if (playlist.tracks.isEmpty()) {
                                    Text(
                                        text = "No tracks in this playlist yet. Tap 'Add / Reorder Songs' to add tracks from your library.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextTertiary,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                } else {
                                    playlist.tracks.forEachIndexed { idx, track ->
                                        val trackKey = track.ratingKey.ifBlank { track.id }
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { onPlayTrack(track, playlist.tracks) }
                                                .padding(vertical = 4.dp)
                                                .testTag("playlist_${playlist.id}_track_row_$trackKey"),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "${idx + 1}.",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextTertiary,
                                                modifier = Modifier.width(24.dp)
                                            )
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = track.title,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = ZuneWhite,
                                                    fontWeight = FontWeight.Medium,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = "${track.artist} • ${track.album}",
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneTextSecondary,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            com.example.ui.components.TrackQueueActionMenuButton(
                                                track = track,
                                                onPlayNext = onPlayNext,
                                                onAddToQueue = onAddToQueue,
                                                buttonSize = 36.dp,
                                                testTagPrefix = "playlist_queue_menu"
                                            )
                                            IconButton(
                                                onClick = {
                                                    if (onRemoveTrackFromPlaylist != null) {
                                                        onRemoveTrackFromPlaylist(playlist.id, trackKey)
                                                    } else {
                                                        val updated = playlist.tracks.filterNot {
                                                            it.ratingKey.ifBlank { it.id } == trackKey
                                                        }
                                                        onEditPlaylist?.invoke(
                                                            playlist.id,
                                                            playlist.title,
                                                            playlist.description,
                                                            updated
                                                        )
                                                    }
                                                },
                                                modifier = Modifier
                                                    .minimumInteractiveComponentSize()
                                                    .testTag("playlist_${playlist.id}_remove_track_$trackKey")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Default.Close,
                                                    contentDescription = "Remove ${track.title} from ${playlist.title}",
                                                    tint = ZunePink,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            }
                                        }
                                        if (idx < playlist.tracks.lastIndex) {
                                            HorizontalDivider(
                                                color = ZuneSurfaceHighlight.copy(alpha = 0.35f),
                                                thickness = 0.5.dp
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (progressiveState.hasMore) {
                item(key = "playlists_progressive_footer") {
                    ZuneProgressiveLoadingFooter(
                        loadedCount = progressivePlaylists.size,
                        totalCount = playlists.size,
                        onLoadMoreClick = { progressiveState.loadMore(30) }
                    )
                }
            }
        }
    }

    // Delete confirmation dialog (for both AI-generated and standard playlists)
    val toDelete = pendingDeletePlaylist
    if (toDelete != null) {
        val isAi = toDelete.isAiGenerated || toDelete.id.startsWith("ai_")
        AlertDialog(
            onDismissRequest = { pendingDeletePlaylist = null },
            containerColor = ZuneSurfaceVariant,
            titleContentColor = ZuneWhite,
            textContentColor = ZuneTextSecondary,
            title = {
                Text(
                    text = if (isAi) "Delete AI Playlist?" else "Delete Playlist?",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "Remove \"${toDelete.title}\" (${toDelete.tracks.size} tracks)?${if (isAi) " This AI-generated list will be permanently removed." else ""}"
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDeletePlaylist?.invoke(toDelete.id)
                        if (editingPlaylistId == toDelete.id) {
                            editingPlaylistId = null
                        }
                        if (expandedPlaylistId == toDelete.id) {
                            expandedPlaylistId = null
                        }
                        pendingDeletePlaylist = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                    modifier = Modifier.testTag("confirm_delete_playlist_button")
                ) {
                    Text("Delete", color = ZuneWhite, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pendingDeletePlaylist = null },
                    modifier = Modifier.testTag("cancel_delete_playlist_button")
                ) {
                    Text("Cancel", color = ZuneTextSecondary)
                }
            }
        )
    }

    // Playlist Editor / Creator Modal Dialog
    val activeEditorPlaylist = editingPlaylist
    if (activeEditorPlaylist != null || showCreatePlaylistDialog) {
        val combinedAvailableCatalog = remember(allTracks, playlists) {
            (allTracks + playlists.flatMap { it.tracks })
                .distinctBy { it.ratingKey.ifBlank { it.id } }
        }
        PlaylistEditorDialog(
            initialPlaylist = activeEditorPlaylist,
            allLibraryTracks = combinedAvailableCatalog,
            onDismiss = {
                editingPlaylistId = null
                showCreatePlaylistDialog = false
            },
            onSave = { title, description, tracks ->
                if (activeEditorPlaylist != null) {
                    onEditPlaylist?.invoke(activeEditorPlaylist.id, title, description, tracks)
                } else {
                    onCreatePlaylist?.invoke(title, description, tracks)
                }
                editingPlaylistId = null
                showCreatePlaylistDialog = false
            },
            onDirectAddTrack = if (activeEditorPlaylist != null && onAddTrackToPlaylist != null) {
                { track -> onAddTrackToPlaylist(activeEditorPlaylist.id, track) }
            } else null,
            onDirectRemoveTrack = if (activeEditorPlaylist != null && onRemoveTrackFromPlaylist != null) {
                { trackKey -> onRemoveTrackFromPlaylist(activeEditorPlaylist.id, trackKey) }
            } else null,
            onRequestDelete = if (activeEditorPlaylist != null) {
                {
                    pendingDeletePlaylist = activeEditorPlaylist
                }
            } else null,
            pickerState = playlistEditorPickerState,
            onOpenPicker = onOpenPlaylistEditorPicker,
            onSearchQueryChange = onPlaylistEditorSearchQueryChange,
            onLoadMoreCandidates = onLoadMorePlaylistEditorCandidates
        )
    }

    val openedSmartBundle = activeSmartPlaylist
    if (openedSmartBundle != null) {
        val freshVersion = smartPlaylists.firstOrNull { it.id == openedSmartBundle.id } ?: openedSmartBundle
        com.example.ui.components.SmartPlaylistDetailDialog(
            bundle = freshVersion,
            skinMode = com.example.ui.theme.ZuneThemeColorController.activeSkinMode,
            onDismiss = { activeSmartPlaylist = null },
            onPlayTrack = onPlayTrack,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onSaveAsPlaylist = onSaveSmartPlaylist,
            onRefresh = onRefreshSmartPlaylists
        )
    }

    if (showSonicAdventureDialog) {
        com.example.ui.components.SonicAdventureBuilderDialog(
            allTracks = allTracks,
            initialAnchor = currentTrack,
            isBuilding = isBuildingSonicAdventure,
            resultBundle = sonicAdventureResult,
            skinMode = com.example.ui.theme.ZuneThemeColorController.activeSkinMode,
            onBuildAdventure = onBuildSonicAdventure,
            onClearResult = onClearSonicAdventureResult,
            onPlayTrack = onPlayTrack,
            onPlayNext = onPlayNext,
            onAddToQueue = onAddToQueue,
            onSaveAsPlaylist = onSaveSmartPlaylist,
            onDismiss = {
                onClearSonicAdventureResult()
                showSonicAdventureDialog = false
            },
            pickerState = sonicAdventurePickerState,
            onOpenPicker = onOpenSonicAdventurePicker,
            onSearchQueryChange = onSonicAdventureSearchQueryChange,
            onLoadMoreCandidates = onLoadMoreSonicAdventureCandidates,
            sonicCapabilityState = sonicCapabilityState,
            onRecheckSonicAnalysis = onRecheckSonicAnalysis
        )
    }
}

@Composable
internal fun PlaylistEditorDialog(
    initialPlaylist: Playlist?,
    allLibraryTracks: List<Track>,
    onDismiss: () -> Unit,
    onSave: (title: String, description: String, tracks: List<Track>) -> Unit,
    onDirectAddTrack: ((Track) -> Unit)? = null,
    onDirectRemoveTrack: ((String) -> Unit)? = null,
    onRequestDelete: (() -> Unit)? = null,
    pickerState: com.example.model.SonicAdventurePickerState? = null,
    onOpenPicker: (() -> Unit)? = null,
    onSearchQueryChange: ((String) -> Unit)? = null,
    onLoadMoreCandidates: (() -> Unit)? = null
) {
    val isEditing = initialPlaylist != null
    val isAi = initialPlaylist?.let { it.isAiGenerated || it.id.startsWith("ai_") } == true

    var title by remember(initialPlaylist?.id) {
        mutableStateOf(initialPlaylist?.title.orEmpty())
    }
    var description by remember(initialPlaylist?.id) {
        mutableStateOf(initialPlaylist?.description.orEmpty())
    }
    val editableTracks = remember(initialPlaylist?.id) {
        mutableStateListOf<Track>().apply {
            addAll(initialPlaylist?.tracks.orEmpty())
        }
    }
    var showAddTracksPanel by remember(initialPlaylist?.id) { mutableStateOf(true) }
    var trackSearchQuery by remember { mutableStateOf("") }
    val addCandidateListState = rememberLazyListState()

    val isServerBackedPicker = pickerState != null && onSearchQueryChange != null

    LaunchedEffect(initialPlaylist?.id, isServerBackedPicker) {
        if (isServerBackedPicker) {
            onOpenPicker?.invoke()
        }
    }

    val existingKeys = remember(editableTracks.toList()) {
        editableTracks.map { it.ratingKey.ifBlank { it.id } }.toHashSet()
    }

    val availableToAdd = remember(allLibraryTracks, pickerState?.tracks, existingKeys, trackSearchQuery, isServerBackedPicker) {
        if (isServerBackedPicker && pickerState != null) {
            pickerState.tracks.filter { !existingKeys.contains(it.ratingKey.ifBlank { it.id }) }
        } else {
            val q = trackSearchQuery.trim()
            allLibraryTracks.asSequence()
                .filter { !existingKeys.contains(it.ratingKey.ifBlank { it.id }) }
                .filter { trk ->
                    q.isBlank() ||
                        trk.title.contains(q, ignoreCase = true) ||
                        trk.artist.contains(q, ignoreCase = true) ||
                        trk.album.contains(q, ignoreCase = true)
                }
                .toList()
        }
    }

    // Automatic infinite scroll pagination when user nears the bottom of the candidate list
    LaunchedEffect(
        addCandidateListState,
        pickerState?.hasMore,
        pickerState?.isLoading,
        pickerState?.isLoadingMore,
        availableToAdd.size
    ) {
        if (!isServerBackedPicker || pickerState == null) return@LaunchedEffect
        snapshotFlow {
            val layoutInfo = addCandidateListState.layoutInfo
            val totalItems = layoutInfo.totalItemsCount
            val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            totalItems > 0 && lastVisible >= (totalItems - 6)
        }
            .distinctUntilChanged()
            .filter { it }
            .collect {
                if (pickerState.hasMore && !pickerState.isLoading && !pickerState.isLoadingMore) {
                    onLoadMoreCandidates?.invoke()
                }
            }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = ZuneSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 560.dp)
                .heightIn(max = 680.dp)
                .border(1.dp, ZuneSurfaceHighlight, RoundedCornerShape(20.dp))
                .testTag("playlist_editor_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = when {
                            isEditing && isAi -> "Edit AI Playlist"
                            isEditing -> "Edit Playlist"
                            else -> "New Playlist"
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = ZuneWhite,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Playlist Editor",
                            tint = ZuneTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Playlist Name") },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ZuneWhite,
                        unfocusedTextColor = ZuneWhite,
                        focusedBorderColor = ZuneCyan,
                        unfocusedBorderColor = ZuneSurfaceHighlight
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_playlist_title_input")
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    maxLines = 2,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = ZuneWhite,
                        unfocusedTextColor = ZuneWhite,
                        focusedBorderColor = ZuneCyan,
                        unfocusedBorderColor = ZuneSurfaceHighlight
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("edit_playlist_description_input")
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Tracks (${editableTracks.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = PlexGold,
                        fontWeight = FontWeight.SemiBold
                    )
                    TextButton(
                        onClick = { showAddTracksPanel = !showAddTracksPanel },
                        modifier = Modifier.testTag("editor_toggle_add_tracks_button")
                    ) {
                        Icon(
                            imageVector = if (showAddTracksPanel) Icons.Default.Close else Icons.Default.Add,
                            contentDescription = null,
                            tint = ZuneCyan,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (showAddTracksPanel) "Done Adding" else "Add Tracks",
                            color = ZuneCyan,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }

                AnimatedVisibility(visible = showAddTracksPanel && (isServerBackedPicker || allLibraryTracks.isNotEmpty())) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(ZuneSurface)
                            .padding(10.dp)
                    ) {
                        OutlinedTextField(
                            value = trackSearchQuery,
                            onValueChange = { next ->
                                trackSearchQuery = next
                                onSearchQueryChange?.invoke(next)
                            },
                            placeholder = {
                                Text(stringResource(com.example.R.string.playlist_editor_search_placeholder))
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Search,
                                    contentDescription = null,
                                    tint = ZuneTextTertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                            },
                            trailingIcon = if (trackSearchQuery.isNotEmpty()) {
                                {
                                    IconButton(
                                        onClick = {
                                            trackSearchQuery = ""
                                            onSearchQueryChange?.invoke("")
                                        },
                                        modifier = Modifier.testTag("editor_clear_track_search_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = stringResource(com.example.R.string.playlist_editor_clear_search_cd),
                                            tint = ZuneTextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            } else null,
                            singleLine = true,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = ZuneWhite,
                                unfocusedTextColor = ZuneWhite,
                                focusedBorderColor = ZuneCyan,
                                unfocusedBorderColor = ZuneSurfaceHighlight
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("editor_add_track_search_input")
                        )

                        if (isServerBackedPicker && pickerState != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            val statusText = when {
                                pickerState.isLoading -> stringResource(com.example.R.string.playlist_editor_searching)
                                pickerState.totalCount > availableToAdd.size ->
                                    "Showing ${availableToAdd.size} of ${pickerState.totalCount} matching tracks" +
                                        if (pickerState.isServerBacked) " • Plex" else ""
                                else ->
                                    "${availableToAdd.size} tracks available" +
                                        if (pickerState.isServerBacked) " • Plex" else ""
                            }
                            Text(
                                text = statusText,
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary,
                                modifier = Modifier
                                    .padding(horizontal = 4.dp)
                                    .testTag("editor_add_track_status_text")
                            )
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        LazyColumn(
                            state = addCandidateListState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 165.dp)
                                .testTag("editor_add_track_candidates_list")
                        ) {
                            if (isServerBackedPicker && pickerState?.isLoading == true && availableToAdd.isEmpty()) {
                                item(key = "editor_picker_loading") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 14.dp),
                                        horizontalArrangement = Arrangement.Center,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            color = ZuneCyan,
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Text(
                                            text = stringResource(com.example.R.string.playlist_editor_searching),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = ZuneTextSecondary
                                        )
                                    }
                                }
                            } else if (availableToAdd.isEmpty()) {
                                item(key = "editor_picker_empty") {
                                    Text(
                                        text = stringResource(com.example.R.string.playlist_editor_no_matches),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextTertiary,
                                        modifier = Modifier.padding(vertical = 12.dp, horizontal = 4.dp)
                                    )
                                }
                            } else {
                                items(
                                    items = availableToAdd,
                                    key = { "add_candidate_${it.ratingKey.ifBlank { it.id }}" }
                                ) { candidate ->
                                    val key = candidate.ratingKey.ifBlank { candidate.id }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = candidate.title,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = ZuneWhite,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = if (candidate.album.isNotBlank()) {
                                                    "${candidate.artist} • ${candidate.album}"
                                                } else {
                                                    candidate.artist
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextTertiary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                if (editableTracks.none { it.ratingKey.ifBlank { it.id } == key }) {
                                                    editableTracks.add(candidate)
                                                    onDirectAddTrack?.invoke(candidate)
                                                }
                                            },
                                            modifier = Modifier
                                                .minimumInteractiveComponentSize()
                                                .testTag("editor_add_track_$key")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Add,
                                                contentDescription = "Add ${candidate.title}",
                                                tint = ZuneCyan
                                            )
                                        }
                                    }
                                }

                                if (isServerBackedPicker && pickerState != null) {
                                    if (pickerState.isLoadingMore) {
                                        item(key = "editor_picker_loading_more") {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(vertical = 10.dp),
                                                horizontalArrangement = Arrangement.Center,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                CircularProgressIndicator(
                                                    modifier = Modifier.size(14.dp),
                                                    color = ZuneCyan,
                                                    strokeWidth = 2.dp
                                                )
                                                Spacer(modifier = Modifier.width(8.dp))
                                                Text(
                                                    text = stringResource(com.example.R.string.playlist_editor_loading_more),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = ZuneTextSecondary
                                                )
                                            }
                                        }
                                    } else if (pickerState.hasMore && onLoadMoreCandidates != null) {
                                        item(key = "editor_picker_load_more_btn") {
                                            Box(
                                                modifier = Modifier.fillMaxWidth(),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                TextButton(
                                                    onClick = onLoadMoreCandidates,
                                                    modifier = Modifier.testTag("editor_load_more_tracks_button")
                                                ) {
                                                    Text(
                                                        text = stringResource(com.example.R.string.playlist_editor_load_more_action),
                                                        color = ZuneCyan,
                                                        style = MaterialTheme.typography.labelMedium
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

                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 100.dp, max = 230.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ZuneDarkBackground.copy(alpha = 0.65f))
                        .padding(horizontal = 8.dp)
                ) {
                    if (editableTracks.isEmpty()) {
                        item {
                            Text(
                                text = "No tracks yet. Use Add Tracks above to build this playlist.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextTertiary,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            items = editableTracks,
                            key = { index, trk -> "edit_trk_${index}_${trk.ratingKey.ifBlank { trk.id }}" }
                        ) { index, trk ->
                            val trkKey = trk.ratingKey.ifBlank { trk.id }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${index + 1}.",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextTertiary,
                                    modifier = Modifier.width(24.dp)
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = trk.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneWhite,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = trk.artist,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (index > 0) {
                                            val item = editableTracks.removeAt(index)
                                            editableTracks.add(index - 1, item)
                                        }
                                    },
                                    enabled = index > 0,
                                    modifier = Modifier.testTag("move_up_playlist_track_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowUpward,
                                        contentDescription = "Move Track Up",
                                        tint = if (index > 0) ZuneTextSecondary else ZuneSurfaceHighlight,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (index < editableTracks.lastIndex) {
                                            val item = editableTracks.removeAt(index)
                                            editableTracks.add(index + 1, item)
                                        }
                                    },
                                    enabled = index < editableTracks.lastIndex,
                                    modifier = Modifier.testTag("move_down_playlist_track_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ArrowDownward,
                                        contentDescription = "Move Track Down",
                                        tint = if (index < editableTracks.lastIndex) ZuneTextSecondary else ZuneSurfaceHighlight,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (index in editableTracks.indices) {
                                            editableTracks.removeAt(index)
                                            onDirectRemoveTrack?.invoke(trkKey)
                                        }
                                    },
                                    modifier = Modifier.testTag("remove_playlist_track_$index")
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Remove ${trk.title}",
                                        tint = ZunePink,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            if (index < editableTracks.lastIndex) {
                                HorizontalDivider(color = ZuneSurfaceHighlight.copy(alpha = 0.4f), thickness = 0.5.dp)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    if (onRequestDelete != null) {
                        TextButton(
                            onClick = onRequestDelete,
                            modifier = Modifier.testTag("editor_delete_playlist_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = null,
                                tint = ZunePink,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete", color = ZunePink, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("cancel_playlist_edits_button")
                        ) {
                            Text("Cancel", color = ZuneTextSecondary)
                        }
                        Button(
                            onClick = {
                                onSave(
                                    title.trim().ifBlank { "Untitled Playlist" },
                                    description.trim(),
                                    editableTracks.toList()
                                )
                            },
                            enabled = title.trim().isNotBlank() || editableTracks.isNotEmpty(),
                            colors = ButtonDefaults.buttonColors(containerColor = ZuneCyan),
                            modifier = Modifier.testTag("save_playlist_edits_button")
                        ) {
                            Text("Save", color = ZuneDarkBackground, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Reusable dialog allowing the user to add or remove [track] from any existing playlist
 * or create a brand-new playlist containing [track] with one tap.
 */
@Composable
fun ZuneAddTrackToPlaylistDialog(
    track: Track,
    playlists: List<Playlist>,
    onAddTrackToPlaylist: (playlistId: String, track: Track) -> Unit,
    onRemoveTrackFromPlaylist: (playlistId: String, trackKey: String) -> Unit,
    onCreatePlaylistWithTrack: (title: String, track: Track) -> Unit,
    onDismiss: () -> Unit
) {
    var newPlaylistTitle by remember { mutableStateOf("") }
    val trackKey = track.ratingKey.ifBlank { track.id }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = ZuneSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .widthIn(max = 500.dp)
                .border(1.dp, ZuneSurfaceHighlight, RoundedCornerShape(20.dp))
                .testTag("add_track_to_playlist_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Add to Playlist",
                            style = MaterialTheme.typography.titleLarge,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${track.title} • ${track.artist}",
                            style = MaterialTheme.typography.bodySmall,
                            color = PlexGold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("close_add_to_playlist_dialog")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close Add to Playlist",
                            tint = ZuneTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Quick Create New Playlist with this track
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = newPlaylistTitle,
                        onValueChange = { newPlaylistTitle = it },
                        placeholder = { Text("New playlist name...") },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = ZuneWhite,
                            unfocusedTextColor = ZuneWhite,
                            focusedBorderColor = ZuneCyan,
                            unfocusedBorderColor = ZuneSurfaceHighlight
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("quick_new_playlist_title_input")
                    )
                    Button(
                        onClick = {
                            val title = newPlaylistTitle.trim().ifBlank { "${track.title} Mix" }
                            onCreatePlaylistWithTrack(title, track)
                            newPlaylistTitle = ""
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = ZuneCyan),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("quick_create_playlist_with_track_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            tint = ZuneDarkBackground,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Create", color = ZuneDarkBackground, fontWeight = FontWeight.Bold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Text(
                    text = "EXISTING PLAYLISTS (${playlists.size})",
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextSecondary,
                    fontWeight = FontWeight.Bold
                )

                Spacer(modifier = Modifier.height(6.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 300.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(ZuneDarkBackground.copy(alpha = 0.65f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    if (playlists.isEmpty()) {
                        item {
                            Text(
                                text = "No playlists yet. Enter a name above and tap Create.",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextTertiary,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    } else {
                        items(
                            items = playlists,
                            key = { "quick_pl_${it.id}" }
                        ) { playlist ->
                            val containsTrack = playlist.tracks.any {
                                it.ratingKey.ifBlank { it.id } == trackKey
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        if (containsTrack) {
                                            onRemoveTrackFromPlaylist(playlist.id, trackKey)
                                        } else {
                                            onAddTrackToPlaylist(playlist.id, track)
                                        }
                                    }
                                    .padding(vertical = 8.dp)
                                    .testTag("toggle_track_in_playlist_${playlist.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = playlist.title,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${playlist.tracks.size} tracks",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        if (containsTrack) {
                                            onRemoveTrackFromPlaylist(playlist.id, trackKey)
                                        } else {
                                            onAddTrackToPlaylist(playlist.id, track)
                                        }
                                    },
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                    modifier = Modifier.testTag(
                                        if (containsTrack) "remove_from_playlist_btn_${playlist.id}"
                                        else "add_to_playlist_btn_${playlist.id}"
                                    )
                                ) {
                                    Icon(
                                        imageVector = if (containsTrack) Icons.Default.Close else Icons.Default.Add,
                                        contentDescription = null,
                                        tint = if (containsTrack) ZunePink else ZuneCyan,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = if (containsTrack) "Remove" else "Add",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (containsTrack) ZunePink else ZuneCyan,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                            HorizontalDivider(
                                color = ZuneSurfaceHighlight.copy(alpha = 0.35f),
                                thickness = 0.5.dp
                            )
                        }
                    }
                }
            }
        }
    }
}


