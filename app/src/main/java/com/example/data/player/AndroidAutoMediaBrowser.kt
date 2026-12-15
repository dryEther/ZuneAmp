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
    val currentTrack: Track? = null,
    val queue: List<Track> = emptyList()
)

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
    val isBrowsable: Boolean,
    val isPlayable: Boolean,
    val durationMs: Long = 0L,
    val preferGridStyle: Boolean = false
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
 * Exposes 4 top-level driving tabs matching Android Auto's optimal tab budget:
 * 1. **Recently Added** (albums & freshly indexed tracks)
 * 2. **Quick Mixes** (instant 1-tap curated mixes)
 * 3. **Playlists** (user & AI playlists -> tracks)
 * 4. **Artists** (artists -> artist tracks)
 */
object AndroidAutoBrowseTree {
    const val TAB_RECENTLY_ADDED = "auto_tab:recently_added"
    const val TAB_QUICK_MIXES = "auto_tab:quick_mixes"
    const val TAB_PLAYLISTS = "auto_tab:playlists"
    const val TAB_ARTISTS = "auto_tab:artists"

    const val PREFIX_ALBUM = "auto_album:"
    const val PREFIX_PLAYLIST = "auto_playlist:"
    const val PREFIX_ARTIST = "auto_artist:"
    const val PREFIX_MIX = "auto_mix:"
    const val PREFIX_RECENT_TRACK = "auto_recent_track:"
    const val PREFIX_ALBUM_TRACK = "auto_album_track:"
    const val PREFIX_PLAYLIST_TRACK = "auto_playlist_track:"
    const val PREFIX_ARTIST_TRACK = "auto_artist_track:"

    private const val MAX_ITEMS_PER_CATEGORY = 60

    fun buildChildren(
        parentId: String,
        snapshot: AutoBrowseSnapshot
    ): List<AutoBrowseNode> {
        return when {
            parentId == ZuneMediaSessionService.MEDIA_RECENT_ROOT_ID -> {
                val recent = snapshot.currentTrack
                    ?: snapshot.queue.firstOrNull()
                    ?: snapshot.recentlyAddedTracks.firstOrNull()
                    ?: snapshot.allTracks.firstOrNull()
                if (recent != null) {
                    listOf(
                        AutoBrowseNode(
                            mediaId = "${PREFIX_RECENT_TRACK}${trackKey(recent)}",
                            title = recent.title.ifBlank { "Resume ZuneAmp" },
                            subtitle = recent.artist.ifBlank { "ZuneAmp" },
                            description = recent.album,
                            iconUri = recent.thumbUrl,
                            isBrowsable = false,
                            isPlayable = true,
                            durationMs = recent.durationMs
                        )
                    )
                } else {
                    emptyList()
                }
            }

            parentId == ZuneMediaSessionService.MEDIA_ROOT_ID -> {
                listOf(
                    AutoBrowseNode(
                        mediaId = TAB_RECENTLY_ADDED,
                        title = "Recently Added",
                        subtitle = "${snapshot.recentlyAddedAlbums.size.coerceAtLeast(snapshot.recentlyAddedTracks.size)} recent items",
                        description = "Freshly added albums and tracks",
                        iconUri = snapshot.recentlyAddedAlbums.firstOrNull()?.thumbUrl.orEmpty(),
                        isBrowsable = true,
                        isPlayable = false,
                        preferGridStyle = true
                    ),
                    AutoBrowseNode(
                        mediaId = TAB_QUICK_MIXES,
                        title = "Quick Mixes",
                        subtitle = "${snapshot.quickMixes.size} instant driving mixes",
                        description = "One-tap smart mixes for the road",
                        iconUri = snapshot.quickMixes.firstOrNull()?.tracks?.firstOrNull()?.thumbUrl.orEmpty(),
                        isBrowsable = true,
                        isPlayable = false,
                        preferGridStyle = true
                    ),
                    AutoBrowseNode(
                        mediaId = TAB_PLAYLISTS,
                        title = "Playlists",
                        subtitle = "${snapshot.playlists.size} playlists",
                        description = "Saved and AI-curated playlists",
                        iconUri = snapshot.playlists.firstOrNull()?.thumbUrl.orEmpty(),
                        isBrowsable = true,
                        isPlayable = false
                    ),
                    AutoBrowseNode(
                        mediaId = TAB_ARTISTS,
                        title = "Artists",
                        subtitle = "${snapshot.artists.size} artists",
                        description = "Browse library by artist",
                        iconUri = snapshot.artists.firstOrNull()?.thumbUrl.orEmpty(),
                        isBrowsable = true,
                        isPlayable = false
                    )
                )
            }

            parentId == ZuneMediaSessionService.MEDIA_QUEUE_ROOT_ID -> {
                val tracks = snapshot.queue.ifEmpty { listOfNotNull(snapshot.currentTrack) }
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    AutoBrowseNode(
                        mediaId = trackKey(trk),
                        title = trk.title,
                        subtitle = trk.artist,
                        description = trk.album,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs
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
                        preferGridStyle = true
                    )
                }
                if (albumNodes.isNotEmpty()) {
                    albumNodes
                } else {
                    snapshot.recentlyAddedTracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                        AutoBrowseNode(
                            mediaId = "${PREFIX_RECENT_TRACK}${trackKey(trk)}",
                            title = trk.title,
                            subtitle = "${trk.artist} • ${trk.album}",
                            description = trk.album,
                            iconUri = trk.thumbUrl,
                            isBrowsable = false,
                            isPlayable = true,
                            durationMs = trk.durationMs
                        )
                    }
                }
            }

            parentId == TAB_QUICK_MIXES -> {
                snapshot.quickMixes.take(20).map { mix ->
                    AutoBrowseNode(
                        mediaId = "$PREFIX_MIX${mix.id}",
                        title = mix.title,
                        subtitle = mix.subtitle.ifBlank { "${mix.tracks.size} tracks" },
                        description = "${mix.tracks.size} tracks",
                        iconUri = mix.tracks.firstOrNull()?.thumbUrl.orEmpty(),
                        isBrowsable = false,
                        isPlayable = true,
                        preferGridStyle = true
                    )
                }
            }

            parentId == TAB_PLAYLISTS -> {
                snapshot.playlists.take(MAX_ITEMS_PER_CATEGORY).map { playlist ->
                    val count = playlist.tracks.size.takeIf { it > 0 } ?: playlist.trackCount
                    AutoBrowseNode(
                        mediaId = "$PREFIX_PLAYLIST${playlist.id}",
                        title = playlist.title,
                        subtitle = "$count tracks",
                        description = playlist.description.ifBlank { "Playlist" },
                        iconUri = playlist.thumbUrl.ifBlank { playlist.tracks.firstOrNull()?.thumbUrl.orEmpty() },
                        isBrowsable = true,
                        isPlayable = true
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
                        isBrowsable = true,
                        isPlayable = true
                    )
                }
            }

            parentId.startsWith(PREFIX_ALBUM) -> {
                val albumId = parentId.removePrefix(PREFIX_ALBUM)
                val album = snapshot.recentlyAddedAlbums.firstOrNull { it.id == albumId || it.ratingKey == albumId }
                val tracks = resolveAlbumTracks(albumId, album, snapshot)
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    AutoBrowseNode(
                        mediaId = "${PREFIX_ALBUM_TRACK}${albumId}|${trackKey(trk)}",
                        title = trk.title,
                        subtitle = trk.artist,
                        description = trk.album,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs
                    )
                }
            }

            parentId.startsWith(PREFIX_PLAYLIST) -> {
                val playlistId = parentId.removePrefix(PREFIX_PLAYLIST)
                val playlist = snapshot.playlists.firstOrNull { it.id == playlistId }
                playlist?.tracks.orEmpty().take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    AutoBrowseNode(
                        mediaId = "${PREFIX_PLAYLIST_TRACK}${playlistId}|${trackKey(trk)}",
                        title = trk.title,
                        subtitle = "${trk.artist} • ${trk.album}",
                        description = playlist?.title.orEmpty(),
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs
                    )
                }
            }

            parentId.startsWith(PREFIX_ARTIST) -> {
                val artistId = parentId.removePrefix(PREFIX_ARTIST)
                val artist = snapshot.artists.firstOrNull { it.id == artistId || it.ratingKey == artistId }
                val tracks = resolveArtistTracks(artist, snapshot)
                tracks.take(MAX_ITEMS_PER_CATEGORY).map { trk ->
                    AutoBrowseNode(
                        mediaId = "${PREFIX_ARTIST_TRACK}${artistId}|${trackKey(trk)}",
                        title = trk.title,
                        subtitle = trk.album,
                        description = trk.artist,
                        iconUri = trk.thumbUrl,
                        isBrowsable = false,
                        isPlayable = true,
                        durationMs = trk.durationMs
                    )
                }
            }

            else -> emptyList()
        }
    }

    /**
     * Resolves an Android Auto `onPlayFromMediaId` request into a concrete `(startTrack, queue)` pair.
     */
    fun resolvePlayRequest(
        mediaId: String,
        snapshot: AutoBrowseSnapshot
    ): AutoPlayResolution? {
        return when {
            mediaId.startsWith(PREFIX_MIX) -> {
                val mixId = mediaId.removePrefix(PREFIX_MIX)
                val mix = snapshot.quickMixes.firstOrNull { it.id == mixId } ?: return null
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
                val playlist = snapshot.playlists.firstOrNull { it.id == playlistId } ?: return null
                val tracks = playlist.tracks.ifEmpty { return null }
                AutoPlayResolution(tracks.first(), tracks, "Auto Playlist: ${playlist.title}")
            }

            mediaId.startsWith(PREFIX_PLAYLIST_TRACK) -> {
                val payload = mediaId.removePrefix(PREFIX_PLAYLIST_TRACK)
                val parts = payload.split("|", limit = 2)
                if (parts.size != 2) return null
                val playlist = snapshot.playlists.firstOrNull { it.id == parts[0] } ?: return null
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
                val pool = snapshot.recentlyAddedTracks.ifEmpty { snapshot.allTracks }
                val start = pool.firstOrNull { trackKey(it) == wantedKey }
                    ?: snapshot.allTracks.firstOrNull { trackKey(it) == wantedKey }
                    ?: snapshot.currentTrack
                    ?: return null
                val queue = if (pool.any { trackKey(it) == trackKey(start) }) pool else listOf(start)
                AutoPlayResolution(start, queue, "Auto Recent: ${start.title}")
            }

            else -> {
                val direct = snapshot.allTracks.firstOrNull { trackKey(it) == mediaId || it.id == mediaId }
                    ?: return null
                AutoPlayResolution(direct, snapshot.allTracks.take(100), "Auto Track: ${direct.title}")
            }
        }
    }

    private fun resolveAlbumTracks(albumId: String, album: Album?, snapshot: AutoBrowseSnapshot): List<Track> {
        val pool = snapshot.allTracks.ifEmpty { snapshot.recentlyAddedTracks }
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
        val pool = snapshot.allTracks.ifEmpty { snapshot.recentlyAddedTracks }
        return pool.filter { it.artist.contains(artist.name, ignoreCase = true) }
    }

    private fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }
}
