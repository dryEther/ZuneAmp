package com.example.data.local.device

import android.content.Context
import android.net.Uri
import com.example.data.local.LocalLibraryDao
import com.example.data.local.PlexDao
import com.example.model.Album
import com.example.model.Artist
import com.example.model.LibrarySourceConstants
import com.example.model.LocalMusicFolder
import com.example.model.LocalSonicIndexStatus
import com.example.model.Track
import com.example.model.TrackSourceType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Unified contract for any music library source (On-Device SAF storage, Plex Media Server,
 * or future Jellyfin server) so UI, playback, and sonic dispatch stay cleanly decoupled.
 */
interface LibrarySourceProvider {
    val sourceType: TrackSourceType
    val sourceId: String
    val tracksFlow: Flow<List<Track>>
    val albumsFlow: Flow<List<Album>>
    val artistsFlow: Flow<List<Artist>>
}

/**
 * Built-in on-device music library provider backed by Android SAF folders and Room SQLite.
 *
 * Enriches local tracks reactively with locally computed ReplayGain & LUFS loudness from
 * `track_sonic_profiles` whenever available, with zero server or network dependencies.
 */
class LocalDeviceLibraryProvider(
    context: Context,
    private val plexDao: PlexDao,
    private val localLibraryDao: LocalLibraryDao
) : LibrarySourceProvider {

    override val sourceType: TrackSourceType = TrackSourceType.LOCAL_DEVICE
    override val sourceId: String = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID

    val scanner = LocalMusicFolderScanner(
        context = context.applicationContext,
        plexDao = plexDao,
        localLibraryDao = localLibraryDao
    )

    val foldersFlow: Flow<List<LocalMusicFolder>> = localLibraryDao
        .getAllFoldersFlow()
        .map { list -> list.map { it.toModel() } }
        .flowOn(Dispatchers.IO)

    override val tracksFlow: Flow<List<Track>> = combine(
        localLibraryDao.observeTrackCountForServerFlow(sourceId),
        localLibraryDao.getSonicProfilesForSourceFlow(sourceId)
    ) { _, sonicProfiles ->
        val indexedTracks = loadPagedSafely(initialPageSize = 400) { limit, offset ->
            plexDao.getTracksDeltaForServer(sourceId, limit = limit, offset = offset)
        }
        val profileByKey = if (sonicProfiles.isEmpty()) {
            emptyMap()
        } else {
            sonicProfiles.associateBy { it.ratingKey }
        }
        indexedTracks.map { entity ->
            val base = entity.toModel()
            val profile = profileByKey[entity.ratingKey]
            if (profile != null) {
                base.copy(
                    gainDb = profile.replayGainDb,
                    loudnessLufs = profile.loudnessLufs,
                    peakAmplitude = profile.truePeakLinear
                )
            } else {
                base
            }
        }
    }.flowOn(Dispatchers.IO)

    override val albumsFlow: Flow<List<Album>> = localLibraryDao
        .observeAlbumCountForServerFlow(sourceId)
        .map {
            loadPagedSafely(initialPageSize = 350) { limit, offset ->
                plexDao.getAlbumsDeltaForServer(sourceId, limit = limit, offset = offset)
            }.map { it.toModel() }
        }
        .flowOn(Dispatchers.IO)

    override val artistsFlow: Flow<List<Artist>> = localLibraryDao
        .observeArtistCountForServerFlow(sourceId)
        .map {
            loadPagedSafely(initialPageSize = 250) { limit, offset ->
                plexDao.getArtistsDeltaForServer(sourceId, limit = limit, offset = offset)
            }.map { it.toModel() }
        }
        .flowOn(Dispatchers.IO)

    private suspend fun <T> loadPagedSafely(
        initialPageSize: Int,
        maxItems: Int = 25_000,
        fetchPage: suspend (limit: Int, offset: Int) -> List<T>
    ): List<T> {
        val out = ArrayList<T>()
        var pageSize = initialPageSize
        var offset = 0
        while (offset < maxItems) {
            val batch = try {
                fetchPage(pageSize, offset)
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (_: Throwable) {
                if (pageSize > 50) {
                    pageSize = 50
                    continue
                } else if (pageSize > 1) {
                    pageSize = 1
                    continue
                } else {
                    offset += 1
                    continue
                }
            }
            if (batch.isEmpty()) break
            out.addAll(batch)
            if (batch.size < pageSize) break
            offset += batch.size
        }
        return out
    }

    private val _indexStatus = MutableStateFlow(LocalSonicIndexStatus())
    val indexStatus: StateFlow<LocalSonicIndexStatus> = _indexStatus.asStateFlow()

    fun updateRuntimeStatus(transform: (LocalSonicIndexStatus) -> LocalSonicIndexStatus) {
        _indexStatus.update(transform)
    }

    suspend fun addAndScanFolder(treeUri: Uri): LocalFolderScanResult {
        _indexStatus.update {
            it.copy(
                isScanningFolders = true,
                scanStatusMessage = "Adding device music folder…"
            )
        }
        return try {
            val registered = scanner.registerFolder(treeUri)
            val result = scanner.scanSingleFolder(registered.treeUri) { count, label ->
                _indexStatus.update {
                    it.copy(
                        isScanningFolders = true,
                        scanStatusMessage = "Indexed $count local tracks ($label)"
                    )
                }
            }
            _indexStatus.update {
                it.copy(
                    isScanningFolders = false,
                    scanStatusMessage = if (result.totalTracks > 0) {
                        "Indexed ${result.totalTracks} tracks in ${registered.displayName}"
                    } else {
                        "No supported audio files found in ${registered.displayName}"
                    },
                    lastScanCompletedAtMs = System.currentTimeMillis()
                )
            }
            result
        } catch (t: Throwable) {
            _indexStatus.update {
                it.copy(
                    isScanningFolders = false,
                    scanStatusMessage = "Folder scan failed: ${t.message ?: "Permission error"}"
                )
            }
            LocalFolderScanResult(0, 0, 0, 0, 0L)
        }
    }

    suspend fun rescanAllFolders(): LocalFolderScanResult {
        _indexStatus.update {
            it.copy(
                isScanningFolders = true,
                scanStatusMessage = "Scanning device music folders…"
            )
        }
        return try {
            val result = scanner.scanAllEnabledFolders { count, label ->
                _indexStatus.update {
                    it.copy(
                        isScanningFolders = true,
                        scanStatusMessage = "Scanned $count tracks ($label)"
                    )
                }
            }
            _indexStatus.update {
                it.copy(
                    isScanningFolders = false,
                    scanStatusMessage = "Device library synced (${result.totalTracks} tracks)",
                    lastScanCompletedAtMs = System.currentTimeMillis()
                )
            }
            result
        } catch (t: Throwable) {
            _indexStatus.update {
                it.copy(
                    isScanningFolders = false,
                    scanStatusMessage = "Device scan interrupted: ${t.message ?: "I/O error"}"
                )
            }
            LocalFolderScanResult(0, 0, 0, 0, 0L)
        }
    }

    suspend fun removeFolder(treeUri: String) {
        _indexStatus.update {
            it.copy(isScanningFolders = true, scanStatusMessage = "Removing device folder…")
        }
        try {
            scanner.removeFolder(treeUri)
        } finally {
            _indexStatus.update {
                it.copy(
                    isScanningFolders = false,
                    scanStatusMessage = "Device folder removed"
                )
            }
        }
    }
}
