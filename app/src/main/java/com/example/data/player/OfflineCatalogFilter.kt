package com.example.data.player

import com.example.model.Album
import com.example.model.Artist
import com.example.model.LibrarySourceFilter
import com.example.model.Playlist
import com.example.model.QuickMix
import com.example.model.SmartPlaylistBundle
import com.example.model.Track
import com.example.model.TrackSourceType

/**
 * Pure filtering helpers used when the user enables **Offline Mode** via the header toggle icon.
 * Restricts songs, albums, artists, playlists, mixes, and playback queues strictly to tracks
 * that are actually playable offline (permanently downloaded, completely smart-cached on disk,
 * or stored locally on the device).
 */
object OfflineCatalogFilter {

    fun trackKey(track: Track): String = track.ratingKey.ifBlank { track.id }.trim()

    fun isTrackOfflineReady(track: Track, offlinePlayableKeys: Set<String>): Boolean {
        if (track.isLocalDevice) return true
        val rawUrl = track.streamUrl.trim()
        if (rawUrl.startsWith("content://", ignoreCase = true) ||
            rawUrl.startsWith("file://", ignoreCase = true)
        ) {
            return true
        }
        val key = trackKey(track)
        return key.isNotEmpty() && key in offlinePlayableKeys
    }

    fun filterTracks(
        offlineReadyTracks: List<Track>,
        sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
        query: String = ""
    ): List<Track> {
        val bySource = when (sourceFilter) {
            LibrarySourceFilter.DEVICE -> offlineReadyTracks.filter { it.isLocalDevice }
            LibrarySourceFilter.SERVER -> offlineReadyTracks.filterNot { it.isLocalDevice }
            LibrarySourceFilter.ALL -> offlineReadyTracks
        }
        val q = query.trim()
        if (q.isEmpty()) return bySource
        return bySource.filter { trk ->
            trk.title.contains(q, ignoreCase = true) ||
                trk.artist.contains(q, ignoreCase = true) ||
                trk.album.contains(q, ignoreCase = true) ||
                trk.genre.contains(q, ignoreCase = true)
        }
    }

    fun filterAlbums(
        fullAlbums: List<Album>,
        offlineReadyTracks: List<Track>,
        sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
        query: String = ""
    ): List<Album> {
        val scopedTracks = filterTracks(offlineReadyTracks, sourceFilter, query = "")
        if (scopedTracks.isEmpty()) return emptyList()

        val tracksByParentKey = HashMap<String, MutableList<Track>>()
        val tracksByAlbumArtist = HashMap<String, MutableList<Track>>()
        val tracksByAlbumTitle = HashMap<String, MutableList<Track>>()

        scopedTracks.forEach { trk ->
            val pKey = trk.parentRatingKey.trim()
            if (pKey.isNotEmpty()) {
                tracksByParentKey.getOrPut(pKey) { mutableListOf() }.add(trk)
            }
            val normAlbum = trk.album.trim().lowercase()
            val normArtist = trk.artist.trim().lowercase()
            if (normAlbum.isNotEmpty()) {
                tracksByAlbumArtist.getOrPut("$normAlbum||$normArtist") { mutableListOf() }.add(trk)
                tracksByAlbumTitle.getOrPut(normAlbum) { mutableListOf() }.add(trk)
            }
        }

        val matchedAlbums = LinkedHashMap<String, Album>()
        val coveredTrackKeys = HashSet<String>()

        fullAlbums.forEach { alb ->
            val aKey = alb.ratingKey.ifBlank { alb.id }.trim()
            val normTitle = alb.title.trim().lowercase()
            val normArtist = alb.artist.trim().lowercase()
            val matchingTracks = tracksByParentKey[aKey]
                ?: tracksByAlbumArtist["$normTitle||$normArtist"]
                ?: tracksByAlbumTitle[normTitle]?.filter {
                    normArtist.isEmpty() || it.artist.trim().lowercase() == normArtist || it.artist.contains(alb.artist, ignoreCase = true)
                }
            if (!matchingTracks.isNullOrEmpty()) {
                val dedupKey = aKey.ifEmpty { "$normTitle||$normArtist" }
                if (!matchedAlbums.containsKey(dedupKey)) {
                    matchedAlbums[dedupKey] = alb.copy(trackCount = matchingTracks.size)
                    matchingTracks.forEach { coveredTrackKeys.add(trackKey(it)) }
                }
            }
        }

        // Synthesize album cards for any offline-ready tracks whose parent album isn't in fullAlbums
        val orphanTracks = scopedTracks.filter { trackKey(it) !in coveredTrackKeys }
        if (orphanTracks.isNotEmpty()) {
            orphanTracks
                .groupBy { trk ->
                    trk.parentRatingKey.trim().ifBlank {
                        "${trk.album.trim().lowercase()}||${trk.artist.trim().lowercase()}"
                    }
                }
                .forEach { (groupKey, grpTracks) ->
                    val first = grpTracks.first()
                    val title = first.album.ifBlank { "Saved Tracks" }
                    val albumKey = first.parentRatingKey.trim().ifBlank { "offline_album_${groupKey.hashCode()}" }
                    if (!matchedAlbums.containsKey(albumKey)) {
                        matchedAlbums[albumKey] = Album(
                            id = albumKey,
                            ratingKey = albumKey,
                            title = title,
                            artist = first.artist.ifBlank { "Unknown Artist" },
                            year = first.year,
                            thumbUrl = first.thumbUrl,
                            trackCount = grpTracks.size,
                            addedAt = grpTracks.maxOfOrNull { it.addedAt } ?: 0L,
                            sourceType = if (grpTracks.all { it.isLocalDevice }) TrackSourceType.LOCAL_DEVICE else first.sourceType,
                            sourceId = first.sourceId
                        )
                    }
                }
        }

        val q = query.trim()
        val list = matchedAlbums.values.sortedBy { it.title.lowercase() }
        return if (q.isEmpty()) {
            list
        } else {
            list.filter {
                it.title.contains(q, ignoreCase = true) || it.artist.contains(q, ignoreCase = true)
            }
        }
    }

    fun filterArtists(
        fullArtists: List<Artist>,
        offlineReadyTracks: List<Track>,
        sourceFilter: LibrarySourceFilter = LibrarySourceFilter.ALL,
        query: String = ""
    ): List<Artist> {
        val scopedTracks = filterTracks(offlineReadyTracks, sourceFilter, query = "")
        if (scopedTracks.isEmpty()) return emptyList()

        val tracksByArtistNorm = HashMap<String, MutableList<Track>>()
        scopedTracks.forEach { trk ->
            val norm = trk.artist.trim().lowercase()
            if (norm.isNotEmpty()) {
                tracksByArtistNorm.getOrPut(norm) { mutableListOf() }.add(trk)
            }
        }

        val matchedArtists = LinkedHashMap<String, Artist>()
        val coveredNormNames = HashSet<String>()

        fullArtists.forEach { art ->
            val normName = art.name.trim().lowercase()
            val directTracks = tracksByArtistNorm[normName]
            val collabTracks = if (directTracks.isNullOrEmpty()) {
                scopedTracks.filter { LibraryDistributionPromptEngine.matchesArtistCredit(it, art.name) }
            } else {
                directTracks
            }
            if (collabTracks.isNotEmpty()) {
                val distinctAlbumCount = collabTracks.map {
                    it.parentRatingKey.ifBlank { it.album.trim().lowercase() }
                }.distinct().size.coerceAtLeast(1)
                if (!matchedArtists.containsKey(normName)) {
                    matchedArtists[normName] = art.copy(albumCount = distinctAlbumCount)
                    coveredNormNames.add(normName)
                }
            }
        }

        // Synthesize artist entries for any offline-ready tracks whose artist isn't in fullArtists
        tracksByArtistNorm.forEach { (normName, artTracks) ->
            if (normName !in coveredNormNames && artTracks.isNotEmpty()) {
                val first = artTracks.first()
                val displayName = first.artist.ifBlank { "Unknown Artist" }
                val distinctAlbumCount = artTracks.map {
                    it.parentRatingKey.ifBlank { it.album.trim().lowercase() }
                }.distinct().size.coerceAtLeast(1)
                val key = "offline_artist_${normName.hashCode()}"
                matchedArtists[normName] = Artist(
                    id = key,
                    ratingKey = key,
                    name = displayName,
                    thumbUrl = first.artistThumbUrl.ifBlank { first.thumbUrl },
                    albumCount = distinctAlbumCount,
                    sourceType = if (artTracks.all { it.isLocalDevice }) TrackSourceType.LOCAL_DEVICE else first.sourceType,
                    sourceId = first.sourceId
                )
            }
        }

        val q = query.trim()
        val list = matchedArtists.values.sortedBy { it.name.lowercase() }
        return if (q.isEmpty()) {
            list
        } else {
            list.filter { it.name.contains(q, ignoreCase = true) }
        }
    }

    fun filterPlaylists(
        playlists: List<Playlist>,
        offlinePlayableKeys: Set<String>
    ): List<Playlist> {
        return playlists.mapNotNull { pl ->
            val offlineOnlyTracks = pl.tracks.filter { isTrackOfflineReady(it, offlinePlayableKeys) }
            if (offlineOnlyTracks.isEmpty()) {
                null
            } else {
                pl.copy(
                    tracks = offlineOnlyTracks,
                    trackCount = offlineOnlyTracks.size,
                    durationTotalMs = offlineOnlyTracks.sumOf { it.durationMs }
                )
            }
        }
    }

    fun filterQuickMixes(
        mixes: List<QuickMix>,
        offlinePlayableKeys: Set<String>
    ): List<QuickMix> {
        return mixes.mapNotNull { mix ->
            val offlineOnlyTracks = mix.tracks.filter { isTrackOfflineReady(it, offlinePlayableKeys) }
            if (offlineOnlyTracks.isEmpty()) null else mix.copy(tracks = offlineOnlyTracks)
        }
    }

    fun filterSmartPlaylists(
        bundles: List<SmartPlaylistBundle>,
        offlinePlayableKeys: Set<String>
    ): List<SmartPlaylistBundle> {
        return bundles.mapNotNull { bundle ->
            val offlineOnlyTracks = bundle.tracks.filter { isTrackOfflineReady(it, offlinePlayableKeys) }
            if (offlineOnlyTracks.isEmpty()) null else bundle.copy(tracks = offlineOnlyTracks)
        }
    }
}
