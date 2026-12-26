package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.IndexedAlbumEntity
import com.example.data.local.IndexedArtistEntity
import com.example.data.local.IndexedTrackEntity
import com.example.data.local.PlexServerEntity
import com.example.data.local.device.LocalDeviceLibraryProvider
import com.example.data.remote.JellyfinLibraryProvider
import com.example.model.LibrarySourceConstants
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryLoadingIntegrityTest {

    private fun buildInMemoryDb(): AppDatabase {
        val context = ApplicationProvider.getApplicationContext<Context>()
        return Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    private fun sampleTrack(
        serverId: String,
        ratingKey: String,
        title: String,
        artist: String = "Artist",
        album: String = "Album",
        lyrics: String = ""
    ) = IndexedTrackEntity(
        serverId = serverId,
        ratingKey = ratingKey,
        sectionId = "1",
        parentRatingKey = "alb_$ratingKey",
        title = title,
        artist = artist,
        album = album,
        durationMs = 210_000L,
        streamUrl = "https://example.local/stream/$ratingKey",
        thumbUrl = "https://example.local/thumb/$ratingKey",
        artistThumbUrl = "",
        year = 2024,
        genre = "Electronic",
        bitrate = "320 kbps",
        format = "FLAC",
        trackIndex = 1,
        lyrics = lyrics
    )

    private fun sampleAlbum(
        serverId: String,
        ratingKey: String,
        title: String,
        artist: String = "Artist"
    ) = IndexedAlbumEntity(
        serverId = serverId,
        ratingKey = ratingKey,
        sectionId = "1",
        title = title,
        artist = artist,
        year = 2024,
        thumbUrl = "https://example.local/album/$ratingKey",
        trackCount = 10,
        genre = "Electronic"
    )

    private fun sampleArtist(
        serverId: String,
        ratingKey: String,
        name: String,
        bio: String = ""
    ) = IndexedArtistEntity(
        serverId = serverId,
        ratingKey = ratingKey,
        sectionId = "1",
        name = name,
        thumbUrl = "https://example.local/artist/$ratingKey",
        bio = bio,
        albumCount = 3,
        trackCount = 30
    )

    @Test
    fun consolidateAndAdopt_preserveLocalAndJellyfinIsolation(): Unit = runBlocking {
        val db = buildInMemoryDb()
        try {
            val dao = db.plexDao()
            val plexServerId = "plex_srv_main"
            val orphanPlexId = "plex_srv_old"
            val jfSourceId = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}home"
            val localSourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID

            dao.upsertServer(
                PlexServerEntity(
                    id = plexServerId,
                    name = "Home Plex",
                    serverUrl = "http://192.168.1.10:32400",
                    token = "tok-123",
                    selectedSectionIds = "1",
                    availableSectionsJson = "1|Music",
                    isActive = true
                )
            )

            // Seed orphaned Plex rows + local device rows + Jellyfin rows
            dao.upsertIndexedTracks(
                listOf(
                    sampleTrack(orphanPlexId, "1001", "Plex Orphan Song"),
                    sampleTrack(localSourceId, "local_trk_1", "Device Song"),
                    sampleTrack(jfSourceId, "jf_trk_1", "Jellyfin Song")
                )
            )
            dao.upsertIndexedAlbums(
                listOf(
                    sampleAlbum(orphanPlexId, "2001", "Plex Orphan Album"),
                    sampleAlbum(localSourceId, "local_alb_1", "Device Album"),
                    sampleAlbum(jfSourceId, "jf_alb_1", "Jellyfin Album")
                )
            )
            dao.upsertIndexedArtists(
                listOf(
                    sampleArtist(orphanPlexId, "3001", "Plex Orphan Artist"),
                    sampleArtist(localSourceId, "local_art_1", "Device Artist"),
                    sampleArtist(jfSourceId, "jf_art_1", "Jellyfin Artist")
                )
            )

            // Run both orphan consolidation and full adoption
            dao.consolidateOrphanedLibraryToServer(plexServerId)
            dao.adoptAllIndexedLibraryToServer(plexServerId)

            // Plex should adopt ONLY the orphaned Plex rows
            assertEquals(1, dao.getTrackCountForServer(plexServerId))
            assertEquals(1, dao.getTotalIndexedTracksCount())
            assertEquals(listOf("1001"), dao.getAllIndexedTracksDelta(100, 0).map { it.ratingKey })
            assertEquals(listOf("2001"), dao.getAllIndexedAlbumsDelta(100, 0).map { it.ratingKey })
            assertEquals(listOf("3001"), dao.getAllIndexedArtistsDelta(100, 0).map { it.ratingKey })

            // Local device rows MUST stay under local_device
            assertEquals(1, dao.getTrackCountForServer(localSourceId))
            assertEquals(listOf("local_alb_1"), dao.getAlbumsDeltaForServer(localSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("local_art_1"), dao.getArtistsDeltaForServer(localSourceId, 100, 0).map { it.ratingKey })

            // Jellyfin rows MUST stay under jellyfin_home
            assertEquals(1, dao.getTrackCountForServer(jfSourceId))
            assertEquals(listOf("jf_alb_1"), dao.getAlbumsDeltaForServer(jfSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("jf_art_1"), dao.getArtistsDeltaForServer(jfSourceId, 100, 0).map { it.ratingKey })
        } finally {
            db.close()
        }
    }

    @Test
    fun selfHealRepair_restoresMisboundLocalAndJellyfinRows(): Unit = runBlocking {
        val db = buildInMemoryDb()
        try {
            val dao = db.plexDao()
            val plexServerId = "plex_srv_main"
            val jfSourceId = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}studio"
            val localSourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID

            // Simulate rows previously hijacked to plex_srv_main by older consolidateOrphanedLibraryToServer
            dao.upsertIndexedTracks(
                listOf(
                    sampleTrack(plexServerId, "plex_1", "Real Plex Song"),
                    sampleTrack(plexServerId, "local_trk_99", "Hijacked Local Song"),
                    sampleTrack(plexServerId, "jf_trk_99", "Hijacked Jellyfin Song")
                )
            )
            dao.upsertIndexedAlbums(
                listOf(
                    sampleAlbum(plexServerId, "plex_alb_1", "Real Plex Album"),
                    sampleAlbum(plexServerId, "local_alb_99", "Hijacked Local Album"),
                    sampleAlbum(plexServerId, "jf_alb_99", "Hijacked Jellyfin Album")
                )
            )
            dao.upsertIndexedArtists(
                listOf(
                    sampleArtist(plexServerId, "plex_art_1", "Real Plex Artist"),
                    sampleArtist(plexServerId, "local_art_99", "Hijacked Local Artist"),
                    sampleArtist(plexServerId, "jf_art_99", "Hijacked Jellyfin Artist")
                )
            )

            dao.repairMisboundLocalLibrary()
            dao.repairMisboundJellyfinLibrary(jfSourceId)

            assertEquals(listOf("plex_1"), dao.getTracksDeltaForServer(plexServerId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("plex_alb_1"), dao.getAlbumsDeltaForServer(plexServerId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("plex_art_1"), dao.getArtistsDeltaForServer(plexServerId, 100, 0).map { it.ratingKey })

            assertEquals(listOf("local_trk_99"), dao.getTracksDeltaForServer(localSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("local_alb_99"), dao.getAlbumsDeltaForServer(localSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("local_art_99"), dao.getArtistsDeltaForServer(localSourceId, 100, 0).map { it.ratingKey })

            assertEquals(listOf("jf_trk_99"), dao.getTracksDeltaForServer(jfSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("jf_alb_99"), dao.getAlbumsDeltaForServer(jfSourceId, 100, 0).map { it.ratingKey })
            assertEquals(listOf("jf_art_99"), dao.getArtistsDeltaForServer(jfSourceId, 100, 0).map { it.ratingKey })
        } finally {
            db.close()
        }
    }

    @Test
    fun pagedCatalogLoading_retrievesCompleteLargeCatalogAcrossAllSources(): Unit = runBlocking {
        val db = buildInMemoryDb()
        val context = ApplicationProvider.getApplicationContext<Context>()
        try {
            val plexDao = db.plexDao()
            val localDao = db.localLibraryDao()
            val plexServerId = "plex_large"
            val jfSourceId = "${LibrarySourceConstants.JELLYFIN_SOURCE_PREFIX}large"
            val localSourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID

            val longBio = "Artist biography text. ".repeat(120)
            val longLyrics = "[00:10.00] Sample synced lyrics line\n".repeat(40)

            // Seed > 1 page of tracks (900), albums (420), and artists (320) for Plex
            val plexTracks = (1..900).map { i ->
                sampleTrack(
                    serverId = plexServerId,
                    ratingKey = "p_trk_$i",
                    title = "Plex Track %04d".format(i),
                    lyrics = longLyrics
                )
            }
            val plexAlbums = (1..420).map { i ->
                sampleAlbum(
                    serverId = plexServerId,
                    ratingKey = "p_alb_$i",
                    title = "Plex Album %04d".format(i)
                )
            }
            val plexArtists = (1..320).map { i ->
                sampleArtist(
                    serverId = plexServerId,
                    ratingKey = "p_art_$i",
                    name = "Plex Artist %04d".format(i),
                    bio = longBio
                )
            }
            plexTracks.chunked(200).forEach { plexDao.upsertIndexedTracks(it) }
            plexAlbums.chunked(200).forEach { plexDao.upsertIndexedAlbums(it) }
            plexArtists.chunked(200).forEach { plexDao.upsertIndexedArtists(it) }

            // Verify multi-page reads load 100% of Plex tracks, albums, and artists
            val loadedPlexTracks = buildList {
                var offset = 0
                while (true) {
                    val page = plexDao.getTracksDeltaForServer(plexServerId, limit = 400, offset = offset)
                    if (page.isEmpty()) break
                    addAll(page)
                    if (page.size < 400) break
                    offset += page.size
                }
            }
            val loadedPlexAlbums = buildList {
                var offset = 0
                while (true) {
                    val page = plexDao.getAlbumsDeltaForServer(plexServerId, limit = 350, offset = offset)
                    if (page.isEmpty()) break
                    addAll(page)
                    if (page.size < 350) break
                    offset += page.size
                }
            }
            val loadedPlexArtists = buildList {
                var offset = 0
                while (true) {
                    val page = plexDao.getArtistsDeltaForServer(plexServerId, limit = 250, offset = offset)
                    if (page.isEmpty()) break
                    addAll(page)
                    if (page.size < 250) break
                    offset += page.size
                }
            }
            assertEquals(900, loadedPlexTracks.size)
            assertEquals(420, loadedPlexAlbums.size)
            assertEquals(320, loadedPlexArtists.size)

            // Seed > 1 page for Jellyfin and verify JellyfinLibraryProvider flows emit 100%
            val jfTracks = (1..450).map { i ->
                sampleTrack(jfSourceId, "jf_trk_$i", "JF Track %04d".format(i))
            }
            val jfAlbums = (1..370).map { i ->
                sampleAlbum(jfSourceId, "jf_alb_$i", "JF Album %04d".format(i))
            }
            val jfArtists = (1..270).map { i ->
                sampleArtist(jfSourceId, "jf_art_$i", "JF Artist %04d".format(i), bio = longBio)
            }
            jfTracks.chunked(200).forEach { plexDao.upsertIndexedTracks(it) }
            jfAlbums.chunked(200).forEach { plexDao.upsertIndexedAlbums(it) }
            jfArtists.chunked(200).forEach { plexDao.upsertIndexedArtists(it) }

            val jfProvider = JellyfinLibraryProvider(context, plexDao, localDao)
            assertEquals(450, jfProvider.tracksFlow.first().size)
            assertEquals(370, jfProvider.albumsFlow.first().size)
            assertEquals(270, jfProvider.artistsFlow.first().size)

            // Seed > 1 page for Local Device and verify LocalDeviceLibraryProvider flows emit 100%
            val localTracks = (1..430).map { i ->
                sampleTrack(localSourceId, "local_trk_$i", "Local Track %04d".format(i))
            }
            val localAlbums = (1..360).map { i ->
                sampleAlbum(localSourceId, "local_alb_$i", "Local Album %04d".format(i))
            }
            val localArtists = (1..260).map { i ->
                sampleArtist(localSourceId, "local_art_$i", "Local Artist %04d".format(i))
            }
            localTracks.chunked(200).forEach { plexDao.upsertIndexedTracks(it) }
            localAlbums.chunked(200).forEach { plexDao.upsertIndexedAlbums(it) }
            localArtists.chunked(200).forEach { plexDao.upsertIndexedArtists(it) }

            val localProvider = LocalDeviceLibraryProvider(context, plexDao, localDao)
            assertEquals(430, localProvider.tracksFlow.first().size)
            assertEquals(360, localProvider.albumsFlow.first().size)
            assertEquals(260, localProvider.artistsFlow.first().size)
            assertTrue(plexDao.getTotalIndexedTracksCount() == 900)
        } finally {
            db.close()
        }
    }
}
