package com.example.data.player

import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.QuickMix
import com.example.model.Track

/**
 * Immutable library snapshot exposed to Android Auto and system MediaBrowser clients.
 */
data class AutoBrowseSnapshot(
    val recentlyAddedAlbums: List<Album> = emptyList(),
    val recentlyAddedTracks: List<Track> = emptyList(),
    val quickMixes: List<QuickMix> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val artists: List<Artist> = emptyList(),
    val allTracks: List<Track> = emptyList(),
    val offlineReadyTracks: List<Track> = emptyList(),
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList()
)

/**
 * Automotive App UI constraints parsed from Android Auto / AAOS `onGetRoot(rootHints)`.
 * Defaults match Android Auto's strict root navigation tab constraints (max 4 browsable-only tabs).
 */
data class AutoRootConstraints(
    val maxRootChildren: Int = DEFAULT_MAX_ROOT_CHILDREN,
    val supportedRootFlags: Int = FLAG_BROWSABLE_BIT,
    val mediaArtSizePx: Int = DEFAULT_MEDIA_ART_SIZE_PX,
    val offlineOnly: Boolean = false
) {
    companion object {
        const val DEFAULT_MAX_ROOT_CHILDREN = 4
        const val FLAG_BROWSABLE_BIT = 1
        const val FLAG_PLAYABLE_BIT = 2
        const val DEFAULT_MEDIA_ART_SIZE_PX = 512
    }
}

/**
 * Pure-Kotlin representation of an Android Auto / MediaBrowser tree node, decoupled from
 * Android `MediaBrowser.MediaItem` so the entire hierarchy and route resolution is JVM-testable.
 */
data class AutoBrowseNode(
    val mediaId: String,
    val title: String,
    val subtitle: String,
    val description: String = "",
    val iconUri: String = "",
    val iconResName: String = "",
    val isBrowsable: Boolean,
    val isPlayable: Boolean,
    val durationMs: Long = 0L,
    val preferGridStyle: Boolean = false,
    val groupTitle: String = "",
    val isDownloadedOffline: Boolean = false,
    val singleItemStyleHint: Int = 0
)

/**
 * Resolved playback action when a driver taps a playable item in Android Auto.
 */
data class AutoPlayResolution(
    val startTrack: Track,
    val queue: List<Track>,
    val label: String
)

/**
 * Native Android Auto content hierarchy & media-ID router for ZuneAmp.
 *
 * Enforces Android Auto & Automotive App UI browsing constraints:
 * - At most 4 browsable-only top-level navigation tabs (`Recent`, `Mixes`, `Playlists`, `Artists`)
 *   with short labels and monochrome white vector icons (`ic_auto_tab_*`), honoring caller
 *   `BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT` and `SUPPORTED_FLAGS`.
 * - Dedicated `EXTRA_SUGGESTED` playable items for the Android Auto Dashboard / Home Media Card.
 * - Dedicated `EXTRA_RECENT` media resumption node and `EXTRA_OFFLINE` offline-ready tree.
 * - Group title headers (`CONTENT_STYLE_GROUP_TITLE`) and native downloaded badges (`EXTRA_DOWNLOAD_STATUS`).
 */
object AndroidAutoBrowseTree {
    const val TAB_RECENTLY_ADDED = "auto_tab:recently_added"
    const val TAB_QUICK_MIXES = "auto_tab:quick_mixes"
    const val TAB_PLAYLISTS = "auto_tab:playlists"
    const val TAB_ARTISTS = "auto_tab:artists"

    const val OFFLINE_MIX_ID = "offline_ready_instant"
    const val OFFLINE_PLAYLIST_ID = "pl-offline-ready-audio"

    const val PREFIX_ALBUM = "auto_album:"
    const val PREFIX_PLAYLIST = "auto_playlist:"
    const val PREFIX_ARTIST = "auto_artist:"
    const val PREFIX_MIX = "auto_mix:"
    const val PREFIX_RECENT_TRACK = "auto_recent_track:"
    const val PREFIX_ALBUM_TRACK = "auto_album_track:"
    const val PREFIX_PLAYLIST_TRACK = "auto_playlist_track:"
    const val PREFIX_ARTIST_TRACK = "auto_artist_track:"

    private const val MAX_ITEMS_PER_CATEGORY = 60
    private const val MAX_SUGGESTED_ITEMS = 6

    fun buildChildren(
        parentId: String,
        snapshot: AutoBrowseSnapshot,
        constraints: AutoRootConstraints = AutoRootConstraints()
    ): List<AutoBrowseNode> {
        val effectiveQuickMixes = buildEffectiveQuickMixes(snapshot)
        val effectivePlaylists = buildEffectivePlaylists(snapshot)
        val offlineKeySet = snapshot.offlineReadyTracks.map { trackKey(it) }.toHashSet()

        return when {
            parentId == ZuneMediaSessionService.MEDIA_RECENT_ROOT_ID -> {
                val recent = snapshot.currentTrack
                    ?: snapshot.queue.firstOrNull()
                    ?: snapshot.offlineReadyTracks.firstOrNull()
                    ?: snapshot.recentlyAddedTracks.firstOrNull()
                    ?: snapshot.allTracks.firstOrNull()
                if (recent != null) {
                    val key = trackKey(recent)
                    listOf(
                        AutoBrowseNode(
                            mediaId = "${PREFIX_RECENT_TRACK}$key",
                            title = recent.title.ifBlank { "Resume ZuneAmp" },
                            subtitle = recent.artist.ifBlank { "ZuneAmp" },
                            description = recent.album,
                            iconUri = recent.thumbUrl,
                            iconResName = if (key in offlineKeySet) "ic_auto_offline" else "ic_auto_tab_recent",
                            isBrowsable = false,
                            isPlayable = true,
                            durationMs = recent.durationMs,
                            isDownloadedOffline = key in offlineKeySet
                        )
                    )
                } else {
                    emptyList()
                }
            }

            parentId == ZuneMediaSessionService.MEDIA_SUGGESTED_ROOT_ID -> {
                buildSuggestedDashboardNodes(snapshot, effectiveQuickMixes, offlineKeySet)
            }

            parentId == ZuneMediaSessionService.MEDIA_OFFLINE_ROOT_ID -> {
                buildOfflineRootNodes(snapshot, effectiveQuickMixes, effectivePlaylists, constraints)
            }

            parentId == ZuneMediaSessionService.MEDIA_ROOT_ID -> {
                val allowBrowsable = (constraints.supportedRootFlags and AutoRootConstraints.FLAG_BROWSABLE_BIT) != 0
                val rootLimit = constraints.maxRootChildren.coerceIn(1, AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN)
                if (!allowBrowsable) {
                    // Fallback when a client only supports playable items at root
                    buildSuggestedDashboardNodes(snapshot, effectiveQuickMixes, offlineKeySet).take(rootLimit)
                } else {
                    val allTabs = listOf(
                        AutoBrowseNode(
                            mediaId = TAB_RECENTLY_ADDED,
                            title = "Recent",
                            subtitle = "${snapshot.recentlyAddedAlbums.size.coerceAtLeast(snapshot.recentlyAddedTracks.size)} items",
                            description = "Freshly added albums and songs",
                            iconResName = "ic_auto_tab_recent",
                            isBrowsable = true,
                            isPlayable = false,
                            preferGridStyle = true
                        ),
                        AutoBrowseNode(
                            mediaId = TAB_QUICK_MIXES,
                            title = "Mixes",
                            subtitle = if (snapshot.offlineReadyTracks.isNotEmpty()) {
                                "${snapshot.offlineReadyTracks.size} offline • ${effectiveQuickMixes.size} mixes"
                            } else {
                                "${effectiveQuickMixes.size} instant mixes"
                            },
                            description = "One-tap smart and offline mixes for the road",
                            iconResName = "ic_auto_tab_mixes",
                            isBrowsable = true,
                            isPlayable = false,
                            preferGridStyle = true
                        ),
                        AutoBrowseNode(
                            mediaId = TAB_PLAYLISTS,
                            title = "Playlists",
                            subtitle = "${effectivePlaylists.size} playlists",
                            description = "Offline Ready, saved, and curated playlists",
                            iconResName = "ic_auto_tab_playlists",
                            isBrowsable = true,
                            isPlayable = false
                        ),
                        AutoBrowseNode(
                            mediaId = TAB_ARTISTS,
                            title = "Artists",
                            subtitle = "${snapshot.artists.size} artists",
                            description = "Browse library by artist",
                            iconResName = "ic_auto_tab_artists",
                            isBrowsable = true,
                            isPlayable = false
                        )
                    )
                    allTabs.take(rootLimit)
                }
            }

            parentId == ZuneMediaSessionService.MEDIA_QUEUE_ROOT_ID -> {
                val tracks = snapshot.queue.ifEmpty {
                    listOfNotNull(snapshot.currentTrack).ifEmpty { snapshot.offlineReadyTracks }
                }
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    val key = trackKey(trk)
                    AutoBrowseNode(
                        mediaId = key,
                        title = trk.title,
                        subtitle = trk.artist,
                        description = trk.album,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs,
                        groupTitle = "Up Next",
                        isDownloadedOffline = key in offlineKeySet
                    )
                }
            }

            parentId == TAB_RECENTLY_ADDED -> {
                val albumNodes = snapshot.recentlyAddedAlbums.take(24).map { album ->
                    AutoBrowseNode(
                        mediaId = "$PREFIX_ALBUM${album.id}",
                        title = album.title.ifBlank { "Unknown Album" },
                        subtitle = album.artist.ifBlank { "Unknown Artist" },
                        description = if (album.year > 0) "${album.year} • ${album.trackCount} tracks" else "${album.trackCount} tracks",
                        iconUri = album.thumbUrl,
                        isBrowsable = true,
                        isPlayable = true,
                        preferGridStyle = true,
                        groupTitle = "Recently Added Albums"
                    )
                }
                if (albumNodes.isNotEmpty()) {
                    albumNodes
                } else {
                    snapshot.recentlyAddedTracks
                        .ifEmpty { snapshot.offlineReadyTracks }
                        .ifEmpty { snapshot.allTracks }
                        .take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                            val key = trackKey(trk)
                            AutoBrowseNode(
                                mediaId = "${PREFIX_RECENT_TRACK}$key",
                                title = trk.title,
                                subtitle = "${trk.artist} • ${trk.album}",
                                description = trk.album,
                                iconUri = trk.thumbUrl,
                                isBrowsable = false,
                                isPlayable = true,
                                durationMs = trk.durationMs,
                                groupTitle = "Recently Added Songs",
                                isDownloadedOffline = key in offlineKeySet
                            )
                        }
                }
            }

            parentId == TAB_QUICK_MIXES -> {
                effectiveQuickMixes.take(20).map { mix ->
                    val isOfflineMix = mix.id == OFFLINE_MIX_ID
                    AutoBrowseNode(
                        mediaId = "$PREFIX_MIX${mix.id}",
                        title = mix.title,
                        subtitle = mix.subtitle.ifBlank { "${mix.tracks.size} tracks" },
                        description = "${mix.tracks.size} tracks",
                        iconUri = mix.tracks.firstOrNull()?.thumbUrl.orEmpty(),
                        iconResName = if (isOfflineMix) "ic_auto_offline" else "ic_auto_tab_mixes",
                        isBrowsable = false,
                        isPlayable = true,
                        preferGridStyle = true,
                        groupTitle = if (isOfflineMix) "Offline Ready" else "Instant Driving Mixes",
                        isDownloadedOffline = isOfflineMix
                    )
                }
            }

            parentId == TAB_PLAYLISTS -> {
                effectivePlaylists.take(MAX_ITEMS_PER_CATEGORY).map { playlist ->
                    val count = playlist.tracks.size.takeIf { it > 0 } ?: playlist.trackCount
                    val isOfflinePl = playlist.id == OFFLINE_PLAYLIST_ID
                    AutoBrowseNode(
                        mediaId = "$PREFIX_PLAYLIST${playlist.id}",
                        title = playlist.title,
                        subtitle = "$count tracks",
                        description = playlist.description.ifBlank { "Playlist" },
                        iconUri = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
                        iconResName = if (isOfflinePl) "ic_auto_offline" else "ic_auto_tab_playlists",
                        isBrowsable = true,
                        isPlayable = true,
                        groupTitle = if (isOfflinePl) "Offline Ready" else "Playlists",
                        isDownloadedOffline = isOfflinePl
                    )
                }
            }

            parentId == TAB_ARTISTS -> {
                snapshot.artists.take(MAX_ITEMS_PER_CATEGORY).map { artist ->
                    val meta = buildList {
                        if (artist.albumCount > 0) add("${artist.albumCount} albums")
                        if (artist.trackCount > 0) add("${artist.trackCount} tracks")
                    }.joinToString(" • ").ifBlank { "Artist" }
                    AutoBrowseNode(
                        mediaId = "$PREFIX_ARTIST${artist.id}",
                        title = artist.name,
                        subtitle = meta,
                        description = "Play tracks by ${artist.name}",
                        iconUri = artist.thumbUrl,
                        iconResName = "ic_auto_tab_artists",
                        isBrowsable = true,
                        isPlayable = true,
                        groupTitle = "Artists"
                    )
                }
            }

            parentId.startsWith(PREFIX_ALBUM) -> {
                val albumId = parentId.removePrefix(PREFIX_ALBUM)
                val album = snapshot.recentlyAddedAlbums.firstOrNull { it.id == albumId || it.ratingKey == albumId }
                val tracks = resolveAlbumTracks(albumId, album, snapshot)
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    val key = trackKey(trk)
                    AutoBrowseNode(
                        mediaId = "${PREFIX_ALBUM_TRACK}${albumId}|$key",
                        title = trk.title,
                        subtitle = trk.artist,
                        description = trk.album,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs,
                        isDownloadedOffline = key in offlineKeySet
                    )
                }
            }

            parentId.startsWith(PREFIX_PLAYLIST) -> {
                val playlistId = parentId.removePrefix(PREFIX_PLAYLIST)
                val playlist = effectivePlaylists.firstOrNull { it.id == playlistId }
                val isOfflinePl = playlistId == OFFLINE_PLAYLIST_ID
                playlist?.tracks.orEmpty().take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    val key = trackKey(trk)
                    AutoBrowseNode(
                        mediaId = "${PREFIX_PLAYLIST_TRACK}${playlistId}|$key",
                        title = trk.title,
                        subtitle = "${trk.artist} • ${trk.album}",
                        description = playlist?.title.orEmpty(),
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs,
                        isDownloadedOffline = isOfflinePl || (key in offlineKeySet)
                    )
                }
            }

            parentId.startsWith(PREFIX_ARTIST) -> {
                val artistId = parentId.removePrefix(PREFIX_ARTIST)
                val artist = snapshot.artists.firstOrNull { it.id == artistId || it.ratingKey == artistId }
                val tracks = resolveArtistTracks(artist, snapshot)
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    val key = trackKey(trk)
                    AutoBrowseNode(
                        mediaId = "${PREFIX_ARTIST_TRACK}${artistId}|$key",
                        title = trk.title,
                        subtitle = trk.album,
                        description = trk.artist,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs,
                        isDownloadedOffline = key in offlineKeySet
                    )
                }
            }

            else -> emptyList()
        }
    }

    /**
     * Builds directly playable items for Android Auto's Dashboard / Home Media Card suggestions
     * (`BrowserRoot.EXTRA_SUGGESTED`).
     */
    private fun buildSuggestedDashboardNodes(
        snapshot: AutoBrowseSnapshot,
        effectiveQuickMixes: List<QuickMix>,
        offlineKeySet: Set<String>
    ): List<AutoBrowseNode> {
        val out = mutableListOf<AutoBrowseNode>()

        for (mix in effectiveQuickMixes) {
            if (out.size >= MAX_SUGGESTED_ITEMS) break
            val isOfflineMix = mix.id == OFFLINE_MIX_ID
            out.add(
                AutoBrowseNode(
                    mediaId = "$PREFIX_MIX${mix.id}",
                    title = mix.title,
                    subtitle = mix.subtitle.ifBlank { "${mix.tracks.size} tracks" },
                    description = "${mix.tracks.size} tracks",
                    iconUri = mix.tracks.firstOrNull()?.thumbUrl.orEmpty(),
                    iconResName = if (isOfflineMix) "ic_auto_offline" else "ic_auto_tab_mixes",
                    isBrowsable = false,
                    isPlayable = true,
                    preferGridStyle = true,
                    groupTitle = if (isOfflineMix) "Offline Ready" else "Quick Mixes",
                    isDownloadedOffline = isOfflineMix
                )
            )
        }

        for (album in snapshot.recentlyAddedAlbums) {
            if (out.size >= MAX_SUGGESTED_ITEMS) break
            out.add(
                AutoBrowseNode(
                    mediaId = "$PREFIX_ALBUM${album.id}",
                    title = album.title.ifBlank { "Unknown Album" },
                    subtitle = album.artist.ifBlank { "Unknown Artist" },
                    description = "${album.trackCount} tracks",
                    iconUri = album.thumbUrl,
                    isBrowsable = false,
                    isPlayable = true,
                    preferGridStyle = true,
                    groupTitle = "Recently Added"
                )
            )
        }

        if (out.isEmpty()) {
            val fallbackTracks = snapshot.offlineReadyTracks
                .ifEmpty { snapshot.recentlyAddedTracks }
                .ifEmpty { snapshot.allTracks }
            for (trk in fallbackTracks.take(MAX_SUGGESTED_ITEMS)) {
                val key = trackKey(trk)
                out.add(
                    AutoBrowseNode(
                        mediaId = "${PREFIX_RECENT_TRACK}$key",
                        title = trk.title,
                        subtitle = trk.artist,
                        description = trk.album,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs,
                        groupTitle = "Quick Play",
                        isDownloadedOffline = key in offlineKeySet
                    )
                )
            }
        }
        return out
    }

    /**
     * Builds the offline-only hierarchy returned when Android Auto connects with `EXTRA_OFFLINE`.
     */
    private fun buildOfflineRootNodes(
        snapshot: AutoBrowseSnapshot,
        effectiveQuickMixes: List<QuickMix>,
        effectivePlaylists: List<Playlist>,
        constraints: AutoRootConstraints
    ): List<AutoBrowseNode> {
        val offlineTracks = snapshot.offlineReadyTracks
        if (offlineTracks.isEmpty()) return emptyList()
        val allowBrowsable = (constraints.supportedRootFlags and AutoRootConstraints.FLAG_BROWSABLE_BIT) != 0
        val limit = constraints.maxRootChildren.coerceIn(1, AutoRootConstraints.DEFAULT_MAX_ROOT_CHILDREN)
        val offlinePlaylist = effectivePlaylists.firstOrNull { it.id == OFFLINE_PLAYLIST_ID }
        val offlineMix = effectiveQuickMixes.firstOrNull { it.id == OFFLINE_MIX_ID }

        if (allowBrowsable && offlinePlaylist != null) {
            return listOf(
                AutoBrowseNode(
                    mediaId = "$PREFIX_PLAYLIST${offlinePlaylist.id}",
                    title = "Offline Ready",
                    subtitle = "${offlineTracks.size} saved songs",
                    description = "Downloaded and smart-cached songs ready without signal",
                    iconResName = "ic_auto_offline",
                    isBrowsable = true,
                    isPlayable = false,
                    isDownloadedOffline = true
                )
            ).take(limit)
        }

        if (offlineMix != null) {
            return listOf(
                AutoBrowseNode(
                    mediaId = "$PREFIX_MIX${offlineMix.id}",
                    title = offlineMix.title,
                    subtitle = offlineMix.subtitle,
                    description = "${offlineTracks.size} tracks",
                    iconUri = offlineTracks.firstOrNull()?.thumbUrl.orEmpty(),
                    iconResName = "ic_auto_offline",
                    isBrowsable = false,
                    isPlayable = true,
                    isDownloadedOffline = true
                )
            )
        }
        return offlineTracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
            AutoBrowseNode(
                mediaId = "${PREFIX_RECENT_TRACK}${trackKey(trk)}",
                title = trk.title,
                subtitle = trk.artist,
                description = trk.album,
                iconUri = trk.thumbUrl,
                isBrowsable = false,
                isPlayable = true,
                durationMs = trk.durationMs,
                isDownloadedOffline = true
            )
        }
    }

    /**
     * Resolves a single `AutoBrowseNode` by [mediaId] for `MediaBrowserService.onLoadItem`.
     */
    fun findNodeById(mediaId: String, snapshot: AutoBrowseSnapshot): AutoBrowseNode? {
        val id = mediaId.trim()
        if (id.isEmpty()) return null
        val rootMatches = buildChildren(ZuneMediaSessionService.MEDIA_ROOT_ID, snapshot)
        rootMatches.firstOrNull { it.mediaId == id }?.let { return it }

        val offlineKeySet = snapshot.offlineReadyTracks.map { trackKey(it) }.toHashSet()
        val resolved = resolvePlayRequest(id, snapshot) ?: return null
        val trk = resolved.startTrack
        val key = trackKey(trk)
        return AutoBrowseNode(
            mediaId = id,
            title = trk.title.ifBlank { "ZuneAmp" },
            subtitle = trk.artist.ifBlank { "Unknown Artist" },
            description = trk.album,
            iconUri = trk.thumbUrl,
            isBrowsable = false,
            isPlayable = true,
            durationMs = trk.durationMs,
            isDownloadedOffline = key in offlineKeySet
        )
    }

    /**
     * Searches tracks, albums, playlists, and mixes for Android Auto dashboard/voice search.
     */
    fun searchNodes(
        query: String,
        snapshot: AutoBrowseSnapshot,
        maxResults: Int = 24
    ): List<AutoBrowseNode> {
        val offlineKeySet = snapshot.offlineReadyTracks.map { trackKey(it) }.toHashSet()
        val q = query.trim()
        if (q.isBlank()) {
            return snapshot.offlineReadyTracks.ifEmpty { snapshot.recentlyAddedTracks }.take(maxResults).map { trk ->
                val key = trackKey(trk)
                AutoBrowseNode(
                    mediaId = key,
                    title = trk.title,
                    subtitle = "${trk.artist} • ${trk.album}",
                    description = trk.album,
                    iconUri = trk.thumbUrl,
                    isBrowsable = false,
                    isPlayable = true,
                    durationMs = trk.durationMs,
                    isDownloadedOffline = key in offlineKeySet
                )
            }
        }
        val pool = (snapshot.offlineReadyTracks + snapshot.recentlyAddedTracks + snapshot.allTracks)
            .distinctBy { trackKey(it) }
        val trackMatches = pool.asSequence()
            .filter {
                it.title.contains(q, ignoreCase = true) ||
                    it.artist.contains(q, ignoreCase = true) ||
                    it.album.contains(q, ignoreCase = true)
            }
            .take(maxResults)
            .map { trk ->
                val key = trackKey(trk)
                AutoBrowseNode(
                    mediaId = key,
                    title = trk.title,
                    subtitle = "${trk.artist} • ${trk.album}",
                    description = trk.album,
                    iconUri = trk.thumbUrl,
                    isBrowsable = false,
                    isPlayable = true,
                    durationMs = trk.durationMs,
                    isDownloadedOffline = key in offlineKeySet
                )
            }
            .toList()
        if (trackMatches.isNotEmpty()) return trackMatches

        val effectivePlaylists = buildEffectivePlaylists(snapshot)
        return effectivePlaylists.asSequence()
            .filter { it.title.contains(q, ignoreCase = true) }
            .take(10)
            .map { pl ->
                AutoBrowseNode(
                    mediaId = "$PREFIX_PLAYLIST${pl.id}",
                    title = pl.title,
                    subtitle = "${pl.tracks.size.coerceAtLeast(pl.trackCount)} tracks",
                    description = pl.description.ifBlank { "Playlist" },
                    iconUri = pl.thumbUrl.ifBlank { pl.tracks.firstOrNull()?.thumbUrl.orEmpty() },
                    iconResName = if (pl.id == OFFLINE_PLAYLIST_ID) "ic_auto_offline" else "ic_auto_tab_playlists",
                    isBrowsable = true,
                    isPlayable = true,
                    isDownloadedOffline = pl.id == OFFLINE_PLAYLIST_ID
                )
            }
            .toList()
    }

    /**
     * Resolves an Android Auto `onPlayFromMediaId` request into a concrete `(startTrack, queue)` pair.
     */
    fun resolvePlayRequest(
        mediaId: String,
        snapshot: AutoBrowseSnapshot
    ): AutoPlayResolution? {
        val effectiveQuickMixes = buildEffectiveQuickMixes(snapshot)
        val effectivePlaylists = buildEffectivePlaylists(snapshot)
        return when {
            mediaId.startsWith(PREFIX_MIX) -> {
                val mixId = mediaId.removePrefix(PREFIX_MIX)
                val mix = effectiveQuickMixes.firstOrNull { it.id == mixId } ?: return null
                val tracks = mix.tracks.ifEmpty { return null }
                AutoPlayResolution(tracks.first(), tracks, "Auto Quick Mix: ${mix.title}")
            }

            mediaId.startsWith(PREFIX_ALBUM) -> {
                val albumId = mediaId.removePrefix(PREFIX_ALBUM)
                val album = snapshot.recentlyAddedAlbums.firstOrNull { it.id == albumId || it.ratingKey == albumId }
                val tracks = resolveAlbumTracks(albumId, album, snapshot)
                if (tracks.isEmpty()) null
                else AutoPlayResolution(tracks.first(), tracks, "Auto Album: ${album?.title ?: tracks.first().album}")
            }

            mediaId.startsWith(PREFIX_ALBUM_TRACK) -> {
                val payload = mediaId.removePrefix(PREFIX_ALBUM_TRACK)
                val parts = payload.split("|", limit = 2)
                if (parts.size != 2) return null
                val albumId = parts[0]
                val wantedKey = parts[1]
                val album = snapshot.recentlyAddedAlbums.firstOrNull { it.id == albumId || it.ratingKey == albumId }
                val tracks = resolveAlbumTracks(albumId, album, snapshot)
                val start = tracks.firstOrNull { trackKey(it) == wantedKey } ?: tracks.firstOrNull() ?: return null
                AutoPlayResolution(start, tracks, "Auto Album Track: ${start.title}")
            }

            mediaId.startsWith(PREFIX_PLAYLIST) -> {
                val playlistId = mediaId.removePrefix(PREFIX_PLAYLIST)
                val playlist = effectivePlaylists.firstOrNull { it.id == playlistId } ?: return null
                val tracks = playlist.tracks.ifEmpty { return null }
                AutoPlayResolution(tracks.first(), tracks, "Auto Playlist: ${playlist.title}")
            }

            mediaId.startsWith(PREFIX_PLAYLIST_TRACK) -> {
                val payload = mediaId.removePrefix(PREFIX_PLAYLIST_TRACK)
                val parts = payload.split("|", limit = 2)
                if (parts.size != 2) return null
                val playlist = effectivePlaylists.firstOrNull { it.id == parts[0] } ?: return null
                val tracks = playlist.tracks.ifEmpty { return null }
                val start = tracks.firstOrNull { trackKey(it) == parts[1] } ?: tracks.first()
                AutoPlayResolution(start, tracks, "Auto Playlist Track: ${start.title}")
            }

            mediaId.startsWith(PREFIX_ARTIST) -> {
                val artistId = mediaId.removePrefix(PREFIX_ARTIST)
                val artist = snapshot.artists.firstOrNull { it.id == artistId || it.ratingKey == artistId } ?: return null
                val tracks = resolveArtistTracks(artist, snapshot)
                if (tracks.isEmpty()) null
                else AutoPlayResolution(tracks.first(), tracks, "Auto Artist: ${artist.name}")
            }

            mediaId.startsWith(PREFIX_ARTIST_TRACK) -> {
                val payload = mediaId.removePrefix(PREFIX_ARTIST_TRACK)
                val parts = payload.split("|", limit = 2)
                if (parts.size != 2) return null
                val artist = snapshot.artists.firstOrNull { it.id == parts[0] || it.ratingKey == parts[0] }
                val tracks = resolveArtistTracks(artist, snapshot)
                val start = tracks.firstOrNull { trackKey(it) == parts[1] } ?: tracks.firstOrNull() ?: return null
                AutoPlayResolution(start, tracks, "Auto Artist Track: ${start.title}")
            }

            mediaId.startsWith(PREFIX_RECENT_TRACK) -> {
                val wantedKey = mediaId.removePrefix(PREFIX_RECENT_TRACK)
                val pool = (snapshot.offlineReadyTracks + snapshot.recentlyAddedTracks + snapshot.allTracks)
                    .distinctBy { trackKey(it) }
                val start = pool.firstOrNull { trackKey(it) == wantedKey }
                    ?: snapshot.currentTrack
                    ?: return null
                val queue = if (pool.any { trackKey(it) == trackKey(start) }) pool else listOf(start)
                AutoPlayResolution(start, queue, "Auto Recent: ${start.title}")
            }

            else -> {
                val pool = (snapshot.offlineReadyTracks + snapshot.allTracks + snapshot.recentlyAddedTracks)
                    .distinctBy { trackKey(it) }
                val direct = pool.firstOrNull { trackKey(it) == mediaId || it.id == mediaId }
                    ?: return null
                AutoPlayResolution(direct, pool.take(100), "Auto Track: ${direct.title}")
            }
        }
    }

    private fun buildEffectiveQuickMixes(snapshot: AutoBrowseSnapshot): List<QuickMix> {
        val offlineTracks = snapshot.offlineReadyTracks
        if (offlineTracks.isEmpty()) return snapshot.quickMixes
        val alreadyPresent = snapshot.quickMixes.any { it.id == OFFLINE_MIX_ID }
        if (alreadyPresent) return snapshot.quickMixes
        val offlineMix = QuickMix(
            id = OFFLINE_MIX_ID,
            title = "Offline Ready",
            subtitle = "${offlineTracks.size} saved songs • instant no-signal playback",
            colorPrimary = 0xFF1DB954L,
            colorSecondary = 0xFF0E4D26L,
            tracks = offlineTracks
        )
        return listOf(offlineMix) + snapshot.quickMixes
    }

    private fun buildEffectivePlaylists(snapshot: AutoBrowseSnapshot): List<Playlist> {
        val offlineTracks = snapshot.offlineReadyTracks
        if (offlineTracks.isEmpty()) return snapshot.playlists
        val alreadyPresent = snapshot.playlists.any { it.id == OFFLINE_PLAYLIST_ID }
        if (alreadyPresent) return snapshot.playlists
        val offlinePlaylist = Playlist(
            id = OFFLINE_PLAYLIST_ID,
            title = "Offline Ready",
            description = "${offlineTracks.size} downloaded & smart-cached songs ready offline",
            trackCount = offlineTracks.size,
            durationTotalMs = offlineTracks.sumOf { it.durationMs },
            thumbUrl = offlineTracks.firstOrNull()?.thumbUrl.orEmpty(),
            tracks = offlineTracks,
            isSystemPlaylist = true
        )
        return listOf(offlinePlaylist) + snapshot.playlists
    }

    private fun resolveAlbumTracks(albumId: String, album: Album?, snapshot: AutoBrowseSnapshot): List<Track> {
        val pool = (snapshot.allTracks + snapshot.recentlyAddedTracks + snapshot.offlineReadyTracks)
            .distinctBy { trackKey(it) }
        val byKey = pool.filter { it.parentRatingKey == albumId }
        if (byKey.isNotEmpty()) return byKey.sortedBy { it.trackIndex }
        if (album != null) {
            return pool.filter {
                it.album.equals(album.title, ignoreCase = true) &&
                    (album.artist.isBlank() || it.artist.contains(album.artist, ignoreCase = true))
            }.sortedBy { it.trackIndex }
        }
        return emptyList()
    }

    private fun resolveArtistTracks(artist: Artist?, snapshot: AutoBrowseSnapshot): List<Track> {
        if (artist == null) return emptyList()
        val pool = (snapshot.allTracks + snapshot.recentlyAddedTracks + snapshot.offlineReadyTracks)
            .distinctBy { trackKey(it) }
        return pool.filter {
            it.artist.equals(artist.name, ignoreCase = true) ||
                it.artist.contains(artist.name, ignoreCase = true)
        }
    }

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }
}
