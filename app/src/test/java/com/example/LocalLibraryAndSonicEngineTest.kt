package com.example

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.local.TrackSonicProfileEntity
import com.example.data.local.device.LocalMusicFolderScanner
import com.example.data.player.PlexSonicDataSource
import com.example.data.player.sonic.HybridSonicDataSource
import com.example.data.player.sonic.OnDeviceAcousticAnalyzer
import com.example.data.player.sonic.OnDeviceSonicDataSource
import com.example.model.LibrarySourceConstants
import com.example.model.PlexSonicAnalysisStatus
import com.example.model.PlexSonicCapabilityState
import com.example.model.SonicEngineMode
import com.example.model.Track
import com.example.model.TrackSonicFeatures
import com.example.model.TrackSourceType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LocalLibraryAndSonicEngineTest {

    @Test
    fun `acoustic analyzer detects accurate LUFS ReplayGain ordering and spectral centroid separation`() {
        val sampleRate = 22_050
        val count = sampleRate * 4

        val quietBass = FloatArray(count) { i ->
            (0.12 * sin(2.0 * PI * 150.0 * i / sampleRate)).toFloat()
        }
        val loudTreble = FloatArray(count) { i ->
            (0.75 * sin(2.0 * PI * 4000.0 * i / sampleRate)).toFloat()
        }

        val bassFeatures = OnDeviceAcousticAnalyzer.analyzeMonoPcm(
            samples = quietBass,
            sampleRateHz = sampleRate,
            sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            ratingKey = "local_trk_bass"
        )
        val trebleFeatures = OnDeviceAcousticAnalyzer.analyzeMonoPcm(
            samples = loudTreble,
            sampleRateHz = sampleRate,
            sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            ratingKey = "local_trk_treble"
        )

        assertTrue(
            "Expected loud treble LUFS (${trebleFeatures.loudnessLufs}) > quiet bass LUFS (${bassFeatures.loudnessLufs})",
            trebleFeatures.loudnessLufs > bassFeatures.loudnessLufs + 10f
        )
        assertTrue(
            "Expected quiet bass ReplayGain (${bassFeatures.replayGainDb}) > loud treble ReplayGain (${trebleFeatures.replayGainDb})",
            bassFeatures.replayGainDb > trebleFeatures.replayGainDb + 10f
        )
        assertTrue(
            "Expected bright treble centroid (${trebleFeatures.spectralCentroidNorm}) > bass centroid (${bassFeatures.spectralCentroidNorm})",
            trebleFeatures.spectralCentroidNorm > bassFeatures.spectralCentroidNorm + 0.25f
        )
        assertTrue(
            "Expected loud treble true peak > quiet bass true peak",
            trebleFeatures.truePeakLinear > bassFeatures.truePeakLinear
        )
    }

    @Test
    fun `acoustic analyzer detects 440Hz A4 chroma peak and 120 BPM rhythmic pulse`() {
        val sampleRate = 22_050
        val count = sampleRate * 8

        val a4Pulse = FloatArray(count) { i ->
            val t = i.toDouble() / sampleRate
            val beatPhase = (t * 2.0) % 1.0 // 2 beats per second = 120 BPM
            val env = if (beatPhase < 0.12) {
                kotlin.math.exp(-beatPhase * 24.0)
            } else {
                0.08
            }
            (0.7 * env * sin(2.0 * PI * 440.0 * t)).toFloat()
        }

        val features = OnDeviceAcousticAnalyzer.analyzeMonoPcm(
            samples = a4Pulse,
            sampleRateHz = sampleRate,
            sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            ratingKey = "local_trk_a4"
        )

        assertEquals(12, features.chroma12.size)
        val dominantPitchClass = features.chroma12.indices.maxByOrNull { features.chroma12[it] } ?: -1
        assertEquals("440Hz tone should peak at pitch class A (index 9)", 9, dominantPitchClass)

        assertTrue(
            "Expected BPM near 120 (±12), got ${features.bpm}",
            abs(features.bpm - 120f) <= 12f
        )
    }

    @Test
    fun `on-device sonic data source ranks acoustic neighbors and computes smooth Dijkstra bridge path`() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val localDao = db.localLibraryDao()
            val tStart = makeLocalTrack("local_trk_1", "Ambient Intro", "Artist A", "Album 1")
            val tBridge = makeLocalTrack("local_trk_2", "Warm Groove", "Artist B", "Album 2")
            val tEnd = makeLocalTrack("local_trk_3", "Driving Club", "Artist C", "Album 3")
            val tOutlier = makeLocalTrack("local_trk_4", "Harsh Noise", "Artist D", "Album 4")
            val catalog = listOf(tStart, tBridge, tEnd, tOutlier)

            localDao.upsertSonicProfilesBatch(
                listOf(
                    makeProfile(tStart.ratingKey, bpm = 80f, energy = 0.2f, centroid = 0.2f, flatness = 0.05f, chroma = listOf(1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
                    makeProfile(tBridge.ratingKey, bpm = 104f, energy = 0.5f, centroid = 0.45f, flatness = 0.1f, chroma = listOf(0.7f, 0f, 0f, 0f, 0.7f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
                    makeProfile(tEnd.ratingKey, bpm = 128f, energy = 0.85f, centroid = 0.72f, flatness = 0.15f, chroma = listOf(0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f, 0f, 0f)),
                    makeProfile(tOutlier.ratingKey, bpm = 185f, energy = 0.99f, centroid = 0.98f, flatness = 0.95f, chroma = listOf(0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 0f))
                )
            )

            val dataSource = OnDeviceSonicDataSource(
                localLibraryDao = localDao,
                catalogProvider = { catalog },
                restrictToLocalTracksOnly = true
            )

            val nearestToStart = dataSource.fetchNearestTracks(tStart.ratingKey, limit = 3)
            assertEquals("Closest neighbor to Ambient Intro should be Warm Groove", tBridge.ratingKey, nearestToStart.first().ratingKey)

            val bridgePath = dataSource.fetchSonicPath(
                startRatingKey = tStart.ratingKey,
                endRatingKey = tEnd.ratingKey,
                maxBridgeTracks = 4
            )
            assertTrue("Smooth Dijkstra bridge should pass through Warm Groove", bridgePath.any { it.ratingKey == tBridge.ratingKey })
            assertFalse("Bridge should avoid extreme outlier Harsh Noise", bridgePath.any { it.ratingKey == tOutlier.ratingKey })
        } finally {
            db.close()
        }
        }
    }

    @Test
    fun `hybrid sonic data source enforces strict source isolation between local Plex and fallback providers`() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val localDao = db.localLibraryDao()
            val localSeed = makeLocalTrack("local_trk_seed", "Local Seed", "Indie", "Local LP")
            val localNeighbor = makeLocalTrack("local_trk_match", "Local Neighbor", "Indie", "Local LP")
            val plexSeed = Track(
                id = "42001",
                ratingKey = "42001",
                title = "Plex Seed",
                artist = "Server Artist",
                album = "Server Album",
                durationMs = 200_000L,
                streamUrl = "https://plex.example/library/parts/42001",
                sourceType = TrackSourceType.PLEX,
                sourceId = "srv_1",
                genre = "Electronic",
                year = 2015
            )
            val plexApiHit = plexSeed.copy(id = "9001", ratingKey = "9001", title = "Plex API Hit")
            val plexFallbackNeighbor = plexSeed.copy(id = "9002", ratingKey = "9002", title = "Local Fallback Hit")
            val catalog = listOf(localSeed, localNeighbor, plexSeed, plexFallbackNeighbor)

            localDao.upsertSonicProfilesBatch(
                listOf(
                    makeProfile(localSeed.ratingKey, bpm = 110f, energy = 0.5f, centroid = 0.5f, flatness = 0.1f, chroma = List(12) { if (it == 0) 1f else 0f }),
                    makeProfile(localNeighbor.ratingKey, bpm = 112f, energy = 0.52f, centroid = 0.51f, flatness = 0.1f, chroma = List(12) { if (it == 0) 1f else 0f })
                )
            )

            var plexCalls = 0
            val fakePlex = object : PlexSonicDataSource {
                override suspend fun fetchNearestTracks(ratingKey: String, limit: Int, maxDistance: Float?): List<Track> {
                    plexCalls++
                    return listOf(plexApiHit)
                }
                override suspend fun fetchSonicPath(startRatingKey: String, endRatingKey: String, maxBridgeTracks: Int) = listOf(plexApiHit)
                override suspend fun fetchArtistTracks(artistName: String, limit: Int) = listOf(plexApiHit)
                override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int) = listOf(plexApiHit)
            }

            val localSource = OnDeviceSonicDataSource(
                localLibraryDao = localDao,
                catalogProvider = { catalog },
                restrictToLocalTracksOnly = true
            )
            val fallbackSource = OnDeviceSonicDataSource(
                localLibraryDao = localDao,
                catalogProvider = { catalog },
                restrictToLocalTracksOnly = false
            )

            // 1. When Plex Sonic IS available: local key -> local engine only (0 Plex calls), Plex key -> Plex API
            val hybridOnline = HybridSonicDataSource(
                localSonicDataSource = localSource,
                fallbackSonicDataSource = fallbackSource,
                plexSonicDataSourceProvider = { fakePlex },
                isNativePlexSonicAvailable = { true },
                trackLookup = { k -> catalog.firstOrNull { it.ratingKey == k } }
            )
            val localResult = hybridOnline.fetchNearestTracks(localSeed.ratingKey, limit = 5)
            assertEquals(localNeighbor.ratingKey, localResult.first().ratingKey)
            assertEquals("Local tracks must never call Plex Sonic API", 0, plexCalls)

            val plexResult = hybridOnline.fetchNearestTracks(plexSeed.ratingKey, limit = 5)
            assertEquals(plexApiHit.ratingKey, plexResult.first().ratingKey)
            assertEquals(1, plexCalls)

            // 2. When Plex Sonic is UNAVAILABLE (or future Jellyfin): server key -> local fallback (still 1 Plex call total)
            val hybridNoServerSonic = HybridSonicDataSource(
                localSonicDataSource = localSource,
                fallbackSonicDataSource = fallbackSource,
                plexSonicDataSourceProvider = { fakePlex },
                isNativePlexSonicAvailable = { false },
                trackLookup = { k -> catalog.firstOrNull { it.ratingKey == k } }
            )
            val fallbackResult = hybridNoServerSonic.fetchNearestTracks(plexSeed.ratingKey, limit = 5)
            assertTrue("Fallback should return local/metadata matches without calling Plex", fallbackResult.isNotEmpty())
            assertEquals("Plex Sonic must not be called when unavailable", 1, plexCalls)
        } finally {
            db.close()
        }
        }
    }

    @Test
    fun `room v12 to v13 migration preserves existing Plex indexed rows and enables local folders and sonic profiles`() {
        runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_v12_to_v13_${System.nanoTime()}.db"
        context.deleteDatabase(dbName)

        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            androidx.sqlite.db.SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : androidx.sqlite.db.SupportSQLiteOpenHelper.Callback(12) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS indexed_tracks (
                                serverId TEXT NOT NULL,
                                ratingKey TEXT NOT NULL,
                                sectionId TEXT NOT NULL,
                                title TEXT NOT NULL,
                                artist TEXT NOT NULL,
                                album TEXT NOT NULL,
                                parentRatingKey TEXT NOT NULL,
                                durationMs INTEGER NOT NULL,
                                trackIndex INTEGER NOT NULL,
                                streamUrl TEXT NOT NULL,
                                thumbUrl TEXT NOT NULL,
                                artistThumbUrl TEXT NOT NULL,
                                format TEXT NOT NULL,
                                bitrate TEXT NOT NULL,
                                year INTEGER NOT NULL,
                                genre TEXT NOT NULL,
                                addedAt INTEGER NOT NULL,
                                isFavorite INTEGER NOT NULL,
                                userRating REAL NOT NULL DEFAULT 0.0,
                                fileSizeBytes INTEGER NOT NULL DEFAULT 0,
                                PRIMARY KEY(serverId, ratingKey)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO indexed_tracks (
                                serverId, ratingKey, sectionId, title, artist, album, parentRatingKey,
                                durationMs, trackIndex, streamUrl, thumbUrl, artistThumbUrl,
                                format, bitrate, year, genre, addedAt, isFavorite, userRating, fileSizeBytes
                            ) VALUES (
                                'plex_srv_1', '777', '1', 'Preserved Plex Track', 'Daft Punk', 'Discovery', 'alb_77',
                                240000, 1, 'https://plex/part/777', '', '', 'FLAC', '980 kbps', 2001, 'Electronic', 1000, 1, 10.0, 32000000
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        val rawDb = openHelper.writableDatabase
        AppDatabase.MIGRATION_12_13.migrate(rawDb)

        val cursor = rawDb.query("SELECT title FROM indexed_tracks WHERE serverId = 'plex_srv_1' AND ratingKey = '777'")
        assertTrue(cursor.moveToFirst())
        assertEquals("Preserved Plex Track", cursor.getString(0))
        cursor.close()

        rawDb.execSQL(
            """
            INSERT INTO local_music_folders (treeUri, displayName, trackCount, lastScannedAtMs, isEnabled, addedAtMs)
            VALUES ('content://tree/music', 'Music', 42, 2000, 1, 1000)
            """.trimIndent()
        )
        val folderCursor = rawDb.query("SELECT displayName, trackCount FROM local_music_folders WHERE treeUri = 'content://tree/music'")
        assertTrue(folderCursor.moveToFirst())
        assertEquals("Music", folderCursor.getString(0))
        assertEquals(42, folderCursor.getInt(1))
        folderCursor.close()

        rawDb.close()
        openHelper.close()
        context.deleteDatabase(dbName)
        }
    }

    @Test
    fun `scanner helpers and sonic capability modes behave deterministically`() {
        assertTrue(LocalMusicFolderScanner.isSupportedAudioFile("01 - Midnight City.flac", "audio/flac"))
        assertTrue(LocalMusicFolderScanner.isSupportedAudioFile("demo.opus", ""))
        assertFalse(LocalMusicFolderScanner.isSupportedAudioFile("cover.jpg", "image/jpeg"))
        assertFalse(LocalMusicFolderScanner.isSupportedAudioFile("notes.txt", "text/plain"))

        val parsed = LocalMusicFolderScanner.parseFilenameFallback("03 - Digital Love.flac")
        assertEquals(3, parsed.trackIndex)
        assertEquals("Digital Love", parsed.title)

        val onDeviceCap = PlexSonicCapabilityState(
            status = PlexSonicAnalysisStatus.ENABLED,
            engineMode = SonicEngineMode.ON_DEVICE,
            localAnalyzedTrackCount = 12
        )
        assertTrue(onDeviceCap.isGuestDjEnabled)

        val fallbackCap = PlexSonicCapabilityState(
            status = PlexSonicAnalysisStatus.DISABLED,
            engineMode = SonicEngineMode.LOCAL_FALLBACK
        )
        assertTrue("Local fallback mode should keep Guest DJ enabled", fallbackCap.isGuestDjEnabled)

        val unavailableCap = PlexSonicCapabilityState(
            status = PlexSonicAnalysisStatus.DISABLED,
            engineMode = SonicEngineMode.UNAVAILABLE
        )
        assertFalse(unavailableCap.isGuestDjEnabled)
    }

    private fun makeLocalTrack(key: String, title: String, artist: String, album: String): Track = Track(
        id = key,
        ratingKey = key,
        title = title,
        artist = artist,
        album = album,
        durationMs = 210_000L,
        streamUrl = "content://com.android.externalstorage.documents/document/$key",
        sourceType = TrackSourceType.LOCAL_DEVICE,
        sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID
    )

    private fun makeProfile(
        key: String,
        bpm: Float,
        energy: Float,
        centroid: Float,
        flatness: Float,
        chroma: List<Float>
    ): TrackSonicProfileEntity {
        val features = TrackSonicFeatures(
            sourceId = LibrarySourceConstants.LOCAL_DEVICE_SOURCE_ID,
            ratingKey = key,
            bpm = bpm,
            bpmConfidence = 0.85f,
            loudnessLufs = -14f,
            replayGainDb = 0f,
            truePeakLinear = 0.9f,
            dynamicRangeDb = 9f,
            energy = energy,
            spectralCentroidNorm = centroid,
            spectralRolloffNorm = centroid,
            spectralFlatness = flatness,
            zeroCrossingRate = 0.2f,
            chroma12 = chroma,
            melTimbre8 = List(8) { centroid }
        )
        return TrackSonicProfileEntity.fromModel(features)
    }
}
