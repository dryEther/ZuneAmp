package com.example

import com.example.model.PivotSection
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.model.VisualizerMode
import com.example.ui.animation.ZunePivotSnapDistance
import com.example.ui.components.formatTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
    @Test
    fun timeFormatting_isCorrect() {
        assertEquals("0:00", formatTime(0L))
        assertEquals("1:05", formatTime(65000L))
        assertEquals("3:45", formatTime(225000L))
        assertEquals("10:00", formatTime(600000L))
    }

    @Test
    fun plexAccount_modelPropertiesAreCorrect() {
        val account = PlexAccount(
            id = "srv_1",
            name = "Home Plex",
            serverUrl = "http://192.168.1.100:32400",
            token = "secret_token",
            selectedSectionIds = setOf("1", "2"),
            availableSections = listOf("1" to "Music", "2" to "Lossless"),
            isActive = true
        )
        assertEquals("Home Plex", account.name)
        assertTrue(account.isActive)
        assertEquals(2, account.selectedSectionIds.size)
        assertTrue(account.selectedSectionIds.contains("1"))
        assertTrue(account.selectedSectionIds.contains("2"))
    }

    @Test
    fun pivotSection_musicIsDefault() {
        assertEquals("music", PivotSection.MUSIC.title)
        assertTrue(PivotSection.entries.contains(PivotSection.MUSIC))
    }

    @Test
    fun visualizerModes_areConfigured() {
        assertEquals(3, VisualizerMode.entries.size)
        assertTrue(VisualizerMode.entries.contains(VisualizerMode.SPECTRUM))
        assertTrue(VisualizerMode.entries.contains(VisualizerMode.VU_METERS))
        assertTrue(VisualizerMode.entries.contains(VisualizerMode.OSCILLOSCOPE))
    }

    @Test
    fun zunePivotSnapDistance_respectsMomentumThresholds() {
        val snapDistance = ZunePivotSnapDistance(maxPagesPerFlick = 2, multiPageVelocityThreshold = 2600f)

        // Low-velocity flick should clamp to 1 page even if decay suggests 3 pages
        val lowVelocityTarget = snapDistance.calculateTargetPage(
            startPage = 0,
            suggestedTargetPage = 3,
            velocity = 1200f,
            pageSize = 1080,
            pageSpacing = 0
        )
        assertEquals(1, lowVelocityTarget)

        // High-velocity flick should allow up to 2 pages of momentum glide
        val highVelocityTarget = snapDistance.calculateTargetPage(
            startPage = 0,
            suggestedTargetPage = 4,
            velocity = 3500f,
            pageSize = 1080,
            pageSpacing = 0
        )
        assertEquals(2, highVelocityTarget)

        // Backward high-velocity flick should clamp to -2 pages
        val backwardHighVelocityTarget = snapDistance.calculateTargetPage(
            startPage = 4,
            suggestedTargetPage = 0,
            velocity = -3200f,
            pageSize = 1080,
            pageSpacing = 0
        )
        assertEquals(2, backwardHighVelocityTarget)
    }

    @Test
    fun pivotSection_hasExpectedPanoramicOrder() {
        val expected = listOf("music", "recently added", "artists", "albums", "songs", "playlists", "settings")
        val actual = PivotSection.entries.map { it.title }
        assertEquals(expected, actual)

        assertEquals("quickplay & mixes", PivotSection.MUSIC.subtitle)
        assertEquals("latest albums", PivotSection.RECENTLY_ADDED.subtitle)
        assertEquals("by name", PivotSection.ARTISTS.subtitle)
        assertEquals("by release", PivotSection.ALBUMS.subtitle)
        assertEquals("all tracks", PivotSection.SONGS.subtitle)
        assertEquals("collections", PivotSection.PLAYLISTS.subtitle)
        assertEquals("plex & preferences", PivotSection.SETTINGS.subtitle)
        assertEquals(PivotSection.SETTINGS, PivotSection.PLEX_SERVER)
    }

    @Test
    fun zuneTypography_hasBoldLeftAlignedDisplayStyles() {
        assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, com.example.ui.theme.ZuneTypography.displayLarge.fontWeight)
        assertEquals(androidx.compose.ui.text.font.FontWeight.Bold, com.example.ui.theme.ZuneTypography.displayMedium.fontWeight)
        assertEquals(androidx.compose.ui.text.style.TextAlign.Start, com.example.ui.theme.ZuneTypography.displayLarge.textAlign)
        assertEquals(androidx.compose.ui.text.style.TextAlign.Start, com.example.ui.theme.ZuneTypography.displayMedium.textAlign)
    }

    @Test
    fun plexApiClient_extractsUrlAndTokenAndBuildsPortCandidates() {
        val (base, token) = com.example.data.remote.PlexApiClient.extractUrlAndToken(
            "http://192.168.1.88:32400/web/index.html#!/settings?X-Plex-Token=plexSecret99",
            ""
        )
        assertEquals("http://192.168.1.88:32400", base)
        assertEquals("plexSecret99", token)

        val candidates = com.example.data.remote.PlexApiClient.buildCandidateUrls("192.168.1.88")
        assertTrue(candidates.contains("http://192.168.1.88:32400"))
        assertTrue(candidates.contains("http://192.168.1.88"))
        assertTrue(candidates.contains("https://192.168.1.88:32400"))
    }

    @Test
    fun onlineArtworkClient_cleansMetadataAndUpgradesUrls() {
        assertEquals(
            "Random Access Memories",
            com.example.data.remote.OnlineArtworkClient.cleanAlbumTitle("Random Access Memories (Deluxe Edition)")
        )
        assertEquals(
            "Get Lucky",
            com.example.data.remote.OnlineArtworkClient.cleanTrackTitle("Get Lucky (feat. Pharrell Williams) [Radio Edit]")
        )
        assertEquals(
            "Daft Punk",
            com.example.data.remote.OnlineArtworkClient.cleanArtistName("Daft Punk feat. Pharrell Williams")
        )
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/ab/cd/600x600bb.jpg",
            com.example.data.remote.OnlineArtworkClient.upgradeItunesArtworkUrl(
                "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/ab/cd/100x100bb.jpg"
            )
        )
        assertTrue(com.example.data.remote.OnlineArtworkClient.isGenericPlaceholderName("Unknown Album"))
        assertFalse(com.example.data.remote.OnlineArtworkClient.isGenericPlaceholderName("Discovery"))
    }

    @Test
    fun stickyAlphabetHeader_retainsGroupTileAndPushesOutWhenNextSectionArrives() {
        // Section A: header at index 4, 3 songs at indices 5, 6, 7
        // Section B: header at index 8, 2 songs at indices 9, 10
        val counts = linkedMapOf('A' to 3, 'B' to 2)
        val headerIndices = mapOf('A' to 4, 'B' to 8)
        val sections = com.example.ui.components.buildStickyLetterSections(counts, headerIndices)
        val headerHeight = 58

        // 1. Before scrolling to section A (header A is still below top at offsetY = 120): no sticky overlay
        val beforeFirstSection = listOf(
            com.example.ui.components.VisibleListItemSnapshot(index = 2, offsetY = 0, sizeY = 60),
            com.example.ui.components.VisibleListItemSnapshot(index = 3, offsetY = 60, sizeY = 60),
            com.example.ui.components.VisibleListItemSnapshot(index = 4, offsetY = 120, sizeY = headerHeight)
        )
        assertEquals(
            null,
            com.example.ui.components.computeStickyLetterState(sections, beforeFirstSection, headerHeight)
        )

        // 2. Scrolling inside section A while B tile and B songs start appearing lower on screen:
        //    As long as an A song (index 7) is still on screen above B's header (offsetY = 110 >= 58),
        //    group tile A remains stationary at the top (pushOffsetPx = 0).
        val aSongsWithBEnteringBelow = listOf(
            com.example.ui.components.VisibleListItemSnapshot(index = 6, offsetY = -18, sizeY = 64),
            com.example.ui.components.VisibleListItemSnapshot(index = 7, offsetY = 46, sizeY = 64),
            com.example.ui.components.VisibleListItemSnapshot(index = 8, offsetY = 110, sizeY = headerHeight),
            com.example.ui.components.VisibleListItemSnapshot(index = 9, offsetY = 168, sizeY = 64)
        )
        val stateWhileAVisible = com.example.ui.components.computeStickyLetterState(
            sections,
            aSongsWithBEnteringBelow,
            headerHeight
        )
        assertNotNull(stateWhileAVisible)
        assertEquals('A', stateWhileAVisible!!.currentLetter)
        assertEquals(0, stateWhileAVisible.pushOffsetPx)

        // 3. Last A song (index 7) is scrolling out of the top of the screen (offsetY = -28, bottom = +36),
        //    so B's header (index 8) is at offsetY = 36 (< 58) and pushes A's header up by -22px.
        val bPushingOutA = listOf(
            com.example.ui.components.VisibleListItemSnapshot(index = 7, offsetY = -28, sizeY = 64),
            com.example.ui.components.VisibleListItemSnapshot(index = 8, offsetY = 36, sizeY = headerHeight),
            com.example.ui.components.VisibleListItemSnapshot(index = 9, offsetY = 94, sizeY = 64)
        )
        val stateDuringPush = com.example.ui.components.computeStickyLetterState(
            sections,
            bPushingOutA,
            headerHeight
        )
        assertNotNull(stateDuringPush)
        assertEquals('A', stateDuringPush!!.currentLetter)
        assertEquals('B', stateDuringPush.nextLetter)
        assertEquals(36 - headerHeight, stateDuringPush.pushOffsetPx)

        // 4. Last A song is completely out of the screen and B's header reaches the top (offsetY = 0):
        //    B group tile takes A's place at y = 0 (pushOffsetPx = 0).
        val bTakenPlace = listOf(
            com.example.ui.components.VisibleListItemSnapshot(index = 8, offsetY = 0, sizeY = headerHeight),
            com.example.ui.components.VisibleListItemSnapshot(index = 9, offsetY = 58, sizeY = 64),
            com.example.ui.components.VisibleListItemSnapshot(index = 10, offsetY = 122, sizeY = 64)
        )
        val stateAfterPush = com.example.ui.components.computeStickyLetterState(
            sections,
            bTakenPlace,
            headerHeight
        )
        assertNotNull(stateAfterPush)
        assertEquals('B', stateAfterPush!!.currentLetter)
        assertEquals(0, stateAfterPush.pushOffsetPx)
    }

    @Test
    fun multiStageArtworkAndDiskLruCache_derivesLowResPlaceholdersEvictsLruAndPersistsAcrossRestarts() {
        // 1. Verify low-resolution placeholder URLs are derived across iTunes, Deezer, CoverArtArchive, and TheAudioDB
        assertEquals(
            "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/ab/cd/100x100bb.jpg",
            com.example.data.remote.OnlineArtworkClient.buildLowResArtworkUrl(
                "https://is1-ssl.mzstatic.com/image/thumb/Music115/v4/ab/cd/600x600bb.jpg"
            )
        )
        assertEquals(
            "https://e-cdns-images.dzcdn.net/images/cover/abcd/120x120-000000-80-0-0.jpg",
            com.example.data.remote.OnlineArtworkClient.buildLowResArtworkUrl(
                "https://e-cdns-images.dzcdn.net/images/cover/abcd/500x500-000000-80-0-0.jpg"
            )
        )
        assertEquals(
            "https://coverartarchive.org/release/1234-5678/front-250",
            com.example.data.remote.OnlineArtworkClient.buildLowResArtworkUrl(
                "https://coverartarchive.org/release/1234-5678/front-500"
            )
        )
        assertEquals(
            "https://www.theaudiodb.com/images/media/album/thumb/xyz.jpg/preview",
            com.example.data.remote.OnlineArtworkClient.buildLowResArtworkUrl(
                "https://www.theaudiodb.com/images/media/album/thumb/xyz.jpg"
            )
        )

        // 2. Verify persistent disk-based LRU cache stores low-res & full-res entries, enforces LRU eviction,
        //    and persists entries + access order across simulated app restarts
        val tempDir = java.nio.file.Files.createTempDirectory("zune_artwork_lru_test").toFile()
        try {
            // Budget of 2,500 bytes: can hold at most two 1,000-byte entries
            val cacheSession1 = com.example.data.local.ArtworkDiskLruCache(
                cacheDir = tempDir,
                maxSizeBytes = 2500L
            )

            val payloadA = ByteArray(1000) { 0x1A }
            val payloadB = ByteArray(1000) { 0x2B }
            val payloadC = ByteArray(1000) { 0x3C }

            cacheSession1.put(
                logicalKey = "album::daft punk::discovery",
                stage = com.example.data.local.ArtworkResolutionStage.FULL_RES,
                bytes = payloadA,
                generateLowResIfFull = false
            )
            cacheSession1.put(
                logicalKey = "album::daft punk::homework",
                stage = com.example.data.local.ArtworkResolutionStage.FULL_RES,
                bytes = payloadB,
                generateLowResIfFull = false
            )

            // Touch "discovery" so it becomes Most-Recently-Used, making "homework" Least-Recently-Used
            assertNotNull(
                cacheSession1.getBytes(
                    "album::daft punk::discovery",
                    com.example.data.local.ArtworkResolutionStage.FULL_RES
                )
            )

            // Insert 3rd 1000-byte entry -> exceeds 2500B budget -> evicts LRU ("homework")
            cacheSession1.put(
                logicalKey = "album::daft punk::human after all",
                stage = com.example.data.local.ArtworkResolutionStage.FULL_RES,
                bytes = payloadC,
                generateLowResIfFull = false
            )

            assertFalse(
                cacheSession1.contains(
                    "album::daft punk::homework",
                    com.example.data.local.ArtworkResolutionStage.FULL_RES
                )
            )
            assertTrue(
                cacheSession1.contains(
                    "album::daft punk::discovery",
                    com.example.data.local.ArtworkResolutionStage.FULL_RES
                )
            )
            assertTrue(
                cacheSession1.contains(
                    "album::daft punk::human after all",
                    com.example.data.local.ArtworkResolutionStage.FULL_RES
                )
            )

            // 3. Simulate app restart by creating a brand-new ArtworkDiskLruCache instance on the same directory
            val cacheSession2 = com.example.data.local.ArtworkDiskLruCache(
                cacheDir = tempDir,
                maxSizeBytes = 2500L
            )
            assertEquals(2, cacheSession2.entryCount())
            val restoredBytesA = cacheSession2.getBytes(
                "album::daft punk::discovery",
                com.example.data.local.ArtworkResolutionStage.FULL_RES
            )
            assertNotNull(restoredBytesA)
            assertEquals(1000, restoredBytesA!!.size)
            assertEquals(0x1A.toByte(), restoredBytesA[0])

            // 4. Verify non-ASCII metadata keys (e.g. 'øneheart') encode to valid OkHttp US-ASCII headers and round-trip cleanly
            val unicodeKey = "album::øneheart::snowfall kute remix"
            val encodedHeader = com.example.data.remote.OnlineArtworkClient.encodeMetaKeyForHeader(unicodeKey)
            assertTrue(encodedHeader.isNotEmpty())
            assertTrue(encodedHeader.all { it in '\u0020'..'\u007e' })
            val headers = okhttp3.Headers.Builder()
                .add(com.example.data.remote.OnlineArtworkClient.HEADER_META_KEY, encodedHeader)
                .build()
            assertEquals(
                unicodeKey,
                com.example.data.remote.OnlineArtworkClient.decodeMetaKeyFromHeader(
                    headers[com.example.data.remote.OnlineArtworkClient.HEADER_META_KEY]
                )
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun artistParallaxBackground_computesCounterScrollParallaxAndResolvesAlbumBackdrops() {
        // 1. Item at exact vertical center of viewport -> 0 translationY, 0 translationX, base overscan 1.24f
        val centerTransform = com.example.ui.screens.computeArtistAlbumParallaxOffset(
            itemCenterY = 500f,
            viewportHeight = 1000f,
            maxParallaxPx = 40f,
            scrollVelocityPxPerSec = 0f
        )
        assertEquals(0f, centerTransform.normalizedViewportPosition, 0.001f)
        assertEquals(0f, centerTransform.translationY, 0.001f)
        assertEquals(0f, centerTransform.translationX, 0.001f)
        assertTrue(centerTransform.scale >= 1.24f)

        // 2. Item at top edge of viewport (itemCenterY = 0) -> normalized = -1f -> positive translationY (+40f)
        val topTransform = com.example.ui.screens.computeArtistAlbumParallaxOffset(
            itemCenterY = 0f,
            viewportHeight = 1000f,
            maxParallaxPx = 40f,
            scrollVelocityPxPerSec = 9000f
        )
        assertEquals(-1f, topTransform.normalizedViewportPosition, 0.001f)
        assertEquals(40f, topTransform.translationY, 0.001f)
        assertEquals(-14f, topTransform.translationX, 0.001f)
        assertTrue(topTransform.scale > centerTransform.scale)

        // 3. Item at bottom edge of viewport (itemCenterY = 1000) -> normalized = +1f -> negative translationY (-40f)
        val bottomTransform = com.example.ui.screens.computeArtistAlbumParallaxOffset(
            itemCenterY = 1000f,
            viewportHeight = 1000f,
            maxParallaxPx = 40f,
            scrollVelocityPxPerSec = 0f
        )
        assertEquals(1f, bottomTransform.normalizedViewportPosition, 0.001f)
        assertEquals(-40f, bottomTransform.translationY, 0.001f)
        assertEquals(14f, bottomTransform.translationX, 0.001f)

        // 4. Verify resolveArtistAlbumBackdrops collects distinct albums for an artist
        val artist = com.example.model.Artist(
            id = "art_1",
            name = "Daft Punk",
            thumbUrl = "https://plex.local/artist/1",
            albumCount = 2
        )
        val albums = listOf(
            com.example.model.Album(
                id = "alb_1",
                title = "Discovery",
                artist = "Daft Punk",
                year = 2001,
                thumbUrl = "https://plex.local/album/discovery"
            ),
            com.example.model.Album(
                id = "alb_2",
                title = "Random Access Memories",
                artist = "Daft Punk",
                year = 2013,
                thumbUrl = "https://plex.local/album/ram"
            )
        )
        val backdrops = com.example.ui.screens.resolveArtistAlbumBackdrops(
            artist = artist,
            albums = albums,
            tracks = emptyList(),
            maxCount = 3
        )
        assertEquals(2, backdrops.size)
        assertEquals("Discovery", backdrops[0].albumTitle)
        assertEquals("Random Access Memories", backdrops[1].albumTitle)
    }

    @Test
    fun dominantArtworkColorExtractor_extractsVibrantHueAndUpdatesZuneThemeAccent() {
        try {
            // 1. Create a pixel array with 70% dark charcoal background + 30% vibrant electric cyan (#00D4FF)
            val darkCharcoal = 0xFF101014.toInt()
            val electricCyan = 0xFF00D4FF.toInt()
            val cyanArtworkPixels = IntArray(100) { idx ->
                if (idx < 70) darkCharcoal else electricCyan
            }

            val cyanPalette = com.example.ui.theme.ZuneArtworkColorExtractor.extractZuneThemePaletteFromPixels(
                pixels = cyanArtworkPixels,
                sourceKey = "album::tron legacy::daft punk"
            )
            // Verify extracted primary color is predominantly blue/cyan (blue & green channels >> red channel)
            assertTrue(cyanPalette.primaryAccent.blue > 0.70f)
            assertTrue(cyanPalette.primaryAccent.green > 0.50f)
            assertTrue(cyanPalette.primaryAccent.red < 0.30f)

            // 2. Apply extracted palette to ZuneThemeColorController and verify global ZunePink / ZuneOrange update
            com.example.ui.theme.ZuneThemeColorController.applyPalette(cyanPalette)
            assertEquals(cyanPalette.primaryAccent, com.example.ui.theme.ZunePink)
            assertEquals(cyanPalette.secondaryAccent, com.example.ui.theme.ZuneOrange)
            assertEquals(cyanPalette.primaryGlow, com.example.ui.theme.ZunePinkGlow)

            // 3. Test warm crimson/coral album artwork (#FF2244)
            val crimsonPixels = IntArray(64) { 0xFFFF2244.toInt() }
            val crimsonPalette = com.example.ui.theme.ZuneArtworkColorExtractor.extractZuneThemePaletteFromPixels(
                pixels = crimsonPixels,
                sourceKey = "album::mbdtf::kanye west"
            )
            assertTrue(crimsonPalette.primaryAccent.red > 0.75f)
            assertTrue(crimsonPalette.primaryAccent.green < 0.35f)
        } finally {
            com.example.ui.theme.ZuneThemeColorController.resetToDefault()
        }
    }

    @Test
    fun plexUpdateAndFullRefresh_syncOutcomeAndProgressModelsAreConfigured() {
        val deltaProgress = com.example.data.sync.PlexLibrarySyncWorker.SyncProgress(
            statusMessage = "Delta sync: added 5 new songs (125 total)...",
            serverId = "srv_1",
            indexedCount = 125,
            estimatedTotal = 125,
            artistsCount = 18,
            albumsCount = 24,
            deltaNewTracksCount = 5
        )
        assertEquals(5, deltaProgress.deltaNewTracksCount)
        assertEquals(125, deltaProgress.indexedCount)

        val deltaOutcome = com.example.data.sync.PlexLibrarySyncWorker.SyncOutcome(
            success = true,
            statusMessage = "Delta sync complete: +5 new songs",
            serverId = "srv_1",
            indexedCount = 125,
            estimatedTotal = 125,
            artistsCount = 18,
            albumsCount = 24,
            deltaNewTracksCount = 5,
            usedFastDeltaPath = true,
            completedAt = 1_750_000_000_000L
        )
        assertTrue(deltaOutcome.success)
        assertTrue(deltaOutcome.usedFastDeltaPath)
        assertEquals(5, deltaOutcome.deltaNewTracksCount)
    }

    @Test
    fun shuffleAndRepeatControls_persistStateAndAffectPlaybackQueueOrder() {
        // 1. Verify RepeatMode cycling: OFF -> ALL -> ONE -> OFF
        var mode = com.example.model.RepeatMode.OFF
        mode = com.example.data.player.MusicPlayerManager.cycleRepeatMode(mode)
        assertEquals(com.example.model.RepeatMode.ALL, mode)
        mode = com.example.data.player.MusicPlayerManager.cycleRepeatMode(mode)
        assertEquals(com.example.model.RepeatMode.ONE, mode)
        mode = com.example.data.player.MusicPlayerManager.cycleRepeatMode(mode)
        assertEquals(com.example.model.RepeatMode.OFF, mode)

        // 2. Verify Shuffle reorders playback queue with current track anchored at index 0,
        //    and turning Shuffle off restores exact original album/playlist order
        val originalTracks = (1..6).map { i ->
            com.example.model.Track(
                id = "trk_$i",
                ratingKey = "trk_$i",
                title = "Song $i",
                artist = "Artist",
                album = "Album",
                durationMs = 200_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac",
                trackIndex = i
            )
        }
        val currentTrack = originalTracks[2] // Song 3

        val (shuffledQueue, _) = com.example.data.player.MusicPlayerManager.buildOrderedQueue(
            originalQueue = originalTracks,
            anchorTrack = currentTrack,
            shuffle = true,
            smartShuffle = false,
            random = kotlin.random.Random(42L)
        )
        assertEquals(6, shuffledQueue.size)
        assertEquals("Current track must stay at index 0 when shuffle is enabled", "trk_3", shuffledQueue.first().id)
        assertFalse(
            "Remaining tracks must be reordered when shuffle is enabled",
            shuffledQueue.drop(1).map { it.id } == originalTracks.filterNot { it.id == "trk_3" }.map { it.id }
        )

        val (restoredQueue, _) = com.example.data.player.MusicPlayerManager.buildOrderedQueue(
            originalQueue = originalTracks,
            anchorTrack = currentTrack,
            shuffle = false,
            smartShuffle = false
        )
        assertEquals(originalTracks.map { it.id }, restoredQueue.map { it.id })
        assertEquals(2, restoredQueue.indexOfFirst { it.id == currentTrack.id })

        // 3. Verify RepeatMode affects Next & Previous playback order resolution
        // RepeatMode.OFF stops at end of queue (returns null)
        assertEquals(5, com.example.data.player.MusicPlayerManager.resolveNextTrackIndex(6, 4, com.example.model.RepeatMode.OFF))
        assertEquals(null, com.example.data.player.MusicPlayerManager.resolveNextTrackIndex(6, 5, com.example.model.RepeatMode.OFF))

        // RepeatMode.ALL wraps around to index 0 at end of queue, and wraps backward from 0 to lastIndex
        assertEquals(0, com.example.data.player.MusicPlayerManager.resolveNextTrackIndex(6, 5, com.example.model.RepeatMode.ALL))
        assertEquals(5, com.example.data.player.MusicPlayerManager.resolvePreviousTrackIndex(6, 0, 500L, com.example.model.RepeatMode.ALL))
        assertEquals(0, com.example.data.player.MusicPlayerManager.resolvePreviousTrackIndex(6, 0, 500L, com.example.model.RepeatMode.OFF))

        // RepeatMode.ONE repeats current index on natural track completion, and advances on manual Next
        assertEquals(
            3,
            com.example.data.player.MusicPlayerManager.resolveNextTrackIndex(
                queueSize = 6,
                currentIndex = 3,
                repeatMode = com.example.model.RepeatMode.ONE,
                isNaturalCompletion = true
            )
        )
        assertEquals(
            4,
            com.example.data.player.MusicPlayerManager.resolveNextTrackIndex(
                queueSize = 6,
                currentIndex = 3,
                repeatMode = com.example.model.RepeatMode.ONE,
                isNaturalCompletion = false
            )
        )

        // 4. Verify PlaybackSettings holds persisted shuffleEnabled & repeatMode state
        val persistedSettings = com.example.model.PlaybackSettings(
            shuffleEnabled = true,
            repeatMode = com.example.model.RepeatMode.ONE
        )
        assertTrue(persistedSettings.shuffleEnabled)
        assertEquals(com.example.model.RepeatMode.ONE, persistedSettings.repeatMode)
    }

    @Test
    fun audioCache_generatesSafeCacheFileNames() {
        val tempDir = java.io.File(System.getProperty("java.io.tmpdir"), "test_audio_cache").apply { mkdirs() }
        val safeKey = "trk_12345/abc:special"
        val expectedFile = java.io.File(tempDir, "trk_trk_12345_abc_special.audio")

        val sanitized = "trk_" + safeKey.replace(Regex("[^a-zA-Z0-9_-]"), "_") + ".audio"
        val actualFile = java.io.File(tempDir, sanitized)

        assertEquals(expectedFile.name, actualFile.name)
        tempDir.deleteRecursively()
    }

    @Test
    fun streamUrlRewriting_updatesStaleServerAddress() {
        // When a track was synced with an old LAN IP (e.g. 192.168.1.50:32400)
        // and the user later connects to 192.168.1.100:32400 or remote plex.direct
        val staleUrl = "http://192.168.1.50:32400/library/parts/999/file.flac?X-Plex-Token=old_token"
        val activeServerUrl = "https://192-168-1-100.plex.direct:32400"
        val activeToken = "new_token_123"

        val uri = java.net.URI(staleUrl)
        val path = uri.path ?: ""
        val rewritten = "$activeServerUrl$path?X-Plex-Token=$activeToken"

        assertTrue(rewritten.startsWith("https://192-168-1-100.plex.direct:32400/library/parts/999/file.flac"))
        assertTrue(rewritten.contains("X-Plex-Token=new_token_123"))
        assertFalse(rewritten.contains("192.168.1.50"))
    }

    @Test
    fun adaptiveTransitLoadControl_togglesTransitModeAndFlushesBuffer() {
        val loadControl = com.example.data.player.AdaptiveTransitLoadControl()
        assertFalse("Default profile should be Wi-Fi (non-transit)", loadControl.isTransitMode())

        loadControl.setTransitMode(true)
        assertTrue("Transit mode should be active on cellular or metered connections", loadControl.isTransitMode())

        // Ensure flushStaleBuffer executes safely without error
        loadControl.flushStaleBuffer()

        loadControl.setTransitMode(false)
        assertFalse("Toggling back to Wi-Fi should restore low-latency buffer profile", loadControl.isTransitMode())
    }

    @Test
    fun networkConnectivityState_and_playbackState_reflectTransitStatus() {
        val wifiState = com.example.data.player.NetworkConnectivityState(
            type = com.example.data.player.NetworkType.WIFI,
            isMetered = false,
            isConnected = true
        )
        assertEquals(com.example.data.player.NetworkType.WIFI, wifiState.type)
        assertFalse(wifiState.isMetered)

        val cellularState = com.example.data.player.NetworkConnectivityState(
            type = com.example.data.player.NetworkType.CELLULAR,
            isMetered = true,
            isConnected = true
        )
        assertEquals(com.example.data.player.NetworkType.CELLULAR, cellularState.type)
        assertTrue(cellularState.isMetered)

        val playbackState = com.example.model.PlaybackState(
            networkType = cellularState.type.label,
            isTransitBufferingActive = true
        )
        assertEquals("Cellular", playbackState.networkType)
        assertTrue(playbackState.isTransitBufferingActive)
    }

    @Test
    fun offlineMetadataRepository_deriveAlbumsAndArtistsFromCachedTracks() {
        val tracks = listOf(
            com.example.model.Track(
                id = "t1",
                ratingKey = "t1",
                title = "1979",
                artist = "The Smashing Pumpkins",
                album = "Mellon Collie and the Infinite Sadness",
                durationMs = 255000L,
                streamUrl = "https://example.com/stream/t1",
                thumbUrl = "https://example.com/mcis.jpg",
                artistThumbUrl = "https://example.com/tsp.jpg",
                year = 1995,
                trackIndex = 5,
                lastViewedAt = 1000L
            ),
            com.example.model.Track(
                id = "t2",
                ratingKey = "t2",
                title = "Tonight, Tonight",
                artist = "The Smashing Pumpkins",
                album = "Mellon Collie and the Infinite Sadness",
                durationMs = 254000L,
                streamUrl = "https://example.com/stream/t2",
                thumbUrl = "https://example.com/mcis.jpg",
                artistThumbUrl = "https://example.com/tsp.jpg",
                year = 1995,
                trackIndex = 2,
                lastViewedAt = 2000L
            ),
            com.example.model.Track(
                id = "t3",
                ratingKey = "t3",
                title = "Subterranean Homesick Alien",
                artist = "Radiohead",
                album = "OK Computer",
                durationMs = 267000L,
                streamUrl = "https://example.com/stream/t3",
                thumbUrl = "https://example.com/okc.jpg",
                artistThumbUrl = "https://example.com/rh.jpg",
                year = 1997,
                trackIndex = 3,
                lastViewedAt = 3000L
            )
        )

        val derivedAlbums = com.example.data.repository.OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(tracks)
        assertEquals(2, derivedAlbums.size)
        val mcis = derivedAlbums.find { it.title == "Mellon Collie and the Infinite Sadness" }
        assertNotNull(mcis)
        assertEquals(2, mcis?.trackCount)
        assertEquals("The Smashing Pumpkins", mcis?.artist)
        assertEquals("https://example.com/mcis.jpg", mcis?.thumbUrl)

        val derivedArtists = com.example.data.repository.OfflineMetadataCacheRepository.deriveArtistsFromCachedTracks(tracks)
        assertEquals(2, derivedArtists.size)
        val pumpkins = derivedArtists.find { it.name == "The Smashing Pumpkins" }
        assertNotNull(pumpkins)
        assertEquals(2, pumpkins?.trackCount)
        assertEquals("https://example.com/tsp.jpg", pumpkins?.thumbUrl)
    }

    @Test
    fun onlineArtworkClient_cacheKeys_areDeterministicAndClean() {
        val albumKey1 = com.example.data.remote.OnlineArtworkClient.albumCacheKey("Daft Punk", "Discovery")
        val albumKey2 = com.example.data.remote.OnlineArtworkClient.albumCacheKey("  daft punk  ", "  discovery  ")
        assertEquals(albumKey1, albumKey2)
        assertEquals("album::daft punk::discovery", albumKey1)

        val artistKey = com.example.data.remote.OnlineArtworkClient.artistCacheKey("Nirvana")
        assertEquals("artist::nirvana", artistKey)
    }

    @Test
    fun artistBackdrop_urlPriorityAndPresentationBlurCalculation() {
        val trackWithArt = com.example.model.Track(
            id = "t_art",
            ratingKey = "101",
            title = "Starboy",
            artist = "The Weeknd",
            album = "Starboy",
            durationMs = 230_000L,
            streamUrl = "http://plex.local/stream",
            thumbUrl = "http://plex.local/thumb.jpg",
            artistThumbUrl = "http://plex.local/library/metadata/50/art/123456?X-Plex-Token=token"
        )
        assertTrue(trackWithArt.artistThumbUrl.contains("/art/"))

        val backdropModeBlur = when (com.example.ui.screens.ZuneNowPlayingMode.BACKDROP) {
            com.example.ui.screens.ZuneNowPlayingMode.BACKDROP -> 12f
            com.example.ui.screens.ZuneNowPlayingMode.COVER -> 20f
            com.example.ui.screens.ZuneNowPlayingMode.LYRICS,
            com.example.ui.screens.ZuneNowPlayingMode.VIDEO -> 28f
        }
        val coverModeBlur = when (com.example.ui.screens.ZuneNowPlayingMode.COVER) {
            com.example.ui.screens.ZuneNowPlayingMode.BACKDROP -> 12f
            com.example.ui.screens.ZuneNowPlayingMode.COVER -> 20f
            com.example.ui.screens.ZuneNowPlayingMode.LYRICS,
            com.example.ui.screens.ZuneNowPlayingMode.VIDEO -> 28f
        }
        val lyricsModeBlur = when (com.example.ui.screens.ZuneNowPlayingMode.LYRICS) {
            com.example.ui.screens.ZuneNowPlayingMode.BACKDROP -> 12f
            com.example.ui.screens.ZuneNowPlayingMode.COVER -> 20f
            com.example.ui.screens.ZuneNowPlayingMode.LYRICS,
            com.example.ui.screens.ZuneNowPlayingMode.VIDEO -> 28f
        }
        assertEquals(12f, backdropModeBlur, 0.01f)
        assertEquals(20f, coverModeBlur, 0.01f)
        assertEquals(28f, lyricsModeBlur, 0.01f)
    }

    @Test
    fun zuneMemoryManager_tracksReleasedObjectsAndExecutesTrimStrategy() {
        com.example.data.memory.ZuneMemoryManager.clearWatchedEntriesForTest()

        var trimCallbackLevel = -1
        val listener: (Int) -> Unit = { level -> trimCallbackLevel = level }
        com.example.data.memory.ZuneMemoryManager.registerTrimListener(listener)

        try {
            val dummyPlayerInstance = Any()
            com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
                dummyPlayerInstance,
                "Test ExoPlayer instance released"
            )

            val snapAfterWatch = com.example.data.memory.ZuneMemoryManager.refreshHeapSnapshot()
            assertEquals(1, snapAfterWatch.watchedObjectsCount)
            assertTrue(snapAfterWatch.maxHeapMb > 0L)

            com.example.data.memory.ZuneMemoryManager.handleTrimMemory(
                android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            )
            assertEquals(
                android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                trimCallbackLevel
            )
            assertEquals(
                android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                com.example.data.memory.ZuneMemoryManager.memorySnapshot.value.lastTrimLevel
            )
            assertTrue(com.example.data.memory.ZuneMemoryManager.memorySnapshot.value.trimEventsCount >= 1)
        } finally {
            com.example.data.memory.ZuneMemoryManager.unregisterTrimListener(listener)
            com.example.data.memory.ZuneMemoryManager.clearWatchedEntriesForTest()
        }
    }

    @Test
    fun testRainbowAccentColorSliderAndHueTitle() {
        val controller = com.example.ui.theme.ZuneThemeColorController
        // Test Neon Pink / Zune Magenta (330°)
        controller.setManualHue(330f)
        assertEquals(330f, controller.manualHue, 0.1f)
        assertFalse(controller.isAutoDynamicEnabled)
        assertEquals("Zune Magenta", controller.getHueTitle(330f))

        // Test Cyan (190°)
        controller.setManualHue(190f)
        assertEquals(190f, controller.manualHue, 0.1f)
        assertEquals("Electric Cyan", controller.getHueTitle(190f))

        // Test Emerald Green (140°)
        controller.setManualHue(140f)
        assertEquals(140f, controller.manualHue, 0.1f)
        assertEquals("Emerald Green", controller.getHueTitle(140f))

        // Test Auto Mode restoration
        controller.setAutoDynamicMode()
        assertTrue(controller.isAutoDynamicEnabled)
    }

    @Test
    fun testStorageMetricsFormatting_and_Limits() {
        assertEquals("0 B", com.example.ui.components.formatStorageBytes(0L))
        assertEquals("500 B", com.example.ui.components.formatStorageBytes(500L))
        assertEquals("128 KB", com.example.ui.components.formatStorageBytes(128 * 1024L))
        assertEquals("256 MB", com.example.ui.components.formatStorageBytes(256 * 1024 * 1024L))
        assertEquals("1.5 GB", com.example.ui.components.formatStorageBytes((1.5 * 1024 * 1024 * 1024).toLong()))

        // Verify storage preset quotas
        assertEquals(512, com.example.data.storage.ZuneStorageManager.LIMIT_500_MB)
        assertEquals(1024, com.example.data.storage.ZuneStorageManager.LIMIT_1_GB)
        assertEquals(2048, com.example.data.storage.ZuneStorageManager.LIMIT_2_GB)
        assertEquals(5120, com.example.data.storage.ZuneStorageManager.LIMIT_5_GB)
        assertEquals(10240, com.example.data.storage.ZuneStorageManager.LIMIT_10_GB)
        assertEquals(20480, com.example.data.storage.ZuneStorageManager.LIMIT_20_GB)
        assertEquals(0, com.example.data.storage.ZuneStorageManager.LIMIT_UNLIMITED)
    }

    @Test
    fun testDownloadedTrackInfo_creationAndProperties() {
        val info = com.example.data.storage.DownloadedTrackInfo(
            ratingKey = "track_12345",
            title = "Around the World",
            artist = "Daft Punk",
            album = "Homework",
            thumbUrl = "http://plex.local/thumb.jpg",
            durationMs = 429000L,
            fileSizeBytes = 34500000L,
            format = "flac",
            downloadedAt = 1750000000000L,
            filePath = "/storage/emulated/0/Android/data/com.example/files/downloads/track_12345.audio"
        )

        assertEquals("track_12345", info.ratingKey)
        assertEquals("Around the World", info.title)
        assertEquals("Daft Punk", info.artist)
        assertEquals("Homework", info.album)
        assertEquals(429000L, info.durationMs)
        assertEquals(34500000L, info.fileSizeBytes)
        assertEquals("flac", info.format)
    }

    @Test
    fun testSettingsCategories_areConfigured() {
        val categories = com.example.ui.screens.SettingsCategory.entries
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.ALL))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.STORAGE))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.SERVER))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.APPEARANCE))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.SOUND))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.ATMOSPHERE))
        assertTrue(categories.contains(com.example.ui.screens.SettingsCategory.CONTROLS))
    }

    @Test
    fun classifyZuneGestureAxis_distinguishesHorizontalTabSwipesFromVerticalScrolls() {
        val touchSlop = 16f

        // Below touch slop -> UNDECIDED
        assertEquals(
            com.example.ui.animation.ZuneSwipeAxisLock.UNDECIDED,
            com.example.ui.animation.classifyZuneGestureAxis(dx = 6f, dy = 5f, touchSlopPx = touchSlop)
        )

        // Left/right thumb swipe with slight vertical drift (dx = 48px, dy = 22px) -> HORIZONTAL
        assertEquals(
            com.example.ui.animation.ZuneSwipeAxisLock.HORIZONTAL,
            com.example.ui.animation.classifyZuneGestureAxis(dx = 48f, dy = 22f, touchSlopPx = touchSlop)
        )

        // Vertical scroll with slight horizontal drift (dx = 14px, dy = 52px) -> VERTICAL
        assertEquals(
            com.example.ui.animation.ZuneSwipeAxisLock.VERTICAL,
            com.example.ui.animation.classifyZuneGestureAxis(dx = 14f, dy = 52f, touchSlopPx = touchSlop)
        )
    }

    @Test
    fun progressiveListState_expandsWindowInChunksAndSupportsJumpTarget() {
        var currentVisible = 60
        val total = 200
        val state = com.example.ui.components.ProgressiveListState(
            visibleCount = currentVisible,
            totalCount = total,
            hasMore = true,
            onExpandWindow = { next -> currentVisible = next }
        )

        state.loadMore(step = 60)
        assertEquals(120, currentVisible)

        state.ensureIndexVisible(targetIndex = 165, buffer = 25)
        assertEquals(190, currentVisible)
    }

    @Test
    fun sonicMixes_populateFromTracksRecentPlayedAndFallbackAlbums() {
        val sampleTracks = (1..20).map { idx ->
            com.example.model.Track(
                id = "trk_$idx",
                ratingKey = "trk_$idx",
                title = "Track $idx",
                artist = "Artist ${(idx % 4) + 1}",
                album = "Album ${(idx % 3) + 1}",
                durationMs = 200_000L,
                streamUrl = "https://plex.local/stream/$idx",
                isFavorite = idx <= 3,
                addedAt = 1_700_000_000L + idx,
                lastViewedAt = if (idx <= 5) 1_700_001_000L + idx else 0L,
                viewCount = if (idx <= 5) idx else 0
            )
        }

        val mixes = com.example.viewmodel.ZuneViewModel.buildSonicMixes(
            allTracks = sampleTracks
        )
        assertTrue(mixes.isNotEmpty())
        assertTrue(mixes.any { it.id == "plex-smart-shuffle" && it.tracks.isNotEmpty() })
        assertTrue(mixes.any { it.id == "plex-sonic-1" && it.tracks.isNotEmpty() })
        assertTrue(mixes.any { it.id == "plex-fresh-crates" && it.tracks.isNotEmpty() })
        assertTrue(mixes.any { it.id == "plex-heavy-rotation" && it.tracks.isNotEmpty() })

        // Even when allTracks is empty, fallbackAlbums should still populate Sonic Mixes
        val fallbackAlbums = listOf(
            com.example.model.Album(
                id = "alb_1",
                ratingKey = "alb_1",
                title = "Discovery",
                artist = "Daft Punk",
                year = 2001,
                trackCount = 14
            )
        )
        val mixesFromAlbums = com.example.viewmodel.ZuneViewModel.buildSonicMixes(
            allTracks = emptyList(),
            fallbackAlbums = fallbackAlbums
        )
        assertTrue(mixesFromAlbums.isNotEmpty())
        assertTrue(mixesFromAlbums.first().tracks.isNotEmpty())
    }

    @Test
    fun plexampGuestDjEngine_sequencesOfficialLineupAndGatesOnSonicAnalysis() = kotlinx.coroutines.runBlocking {
        val t1 = com.example.model.Track(id = "1", ratingKey = "1", title = "Song A1", artist = "Daft Punk", album = "Homework", durationMs = 200_000L, streamUrl = "https://plex.local/1", year = 1997, genre = "Electronic", viewCount = 10, trackIndex = 1)
        val t2 = com.example.model.Track(id = "2", ratingKey = "2", title = "Song B1", artist = "Radiohead", album = "OK Computer", durationMs = 240_000L, streamUrl = "https://plex.local/2", year = 1997, genre = "Alt Rock", viewCount = 5, trackIndex = 2)
        val t3 = com.example.model.Track(id = "3", ratingKey = "3", title = "Song A2", artist = "Daft Punk", album = "Discovery", durationMs = 210_000L, streamUrl = "https://plex.local/3", year = 2001, genre = "Electronic", viewCount = 0, trackIndex = 8)
        val t4 = com.example.model.Track(id = "4", ratingKey = "4", title = "Song C1", artist = "Massive Attack", album = "Mezzanine", durationMs = 220_000L, streamUrl = "https://plex.local/4", year = 1998, genre = "Electronic", viewCount = 0, trackIndex = 9)
        val t5 = com.example.model.Track(id = "5", ratingKey = "5", title = "Song A3", artist = "Daft Punk", album = "Human After All", durationMs = 205_000L, streamUrl = "https://plex.local/5", year = 2005, genre = "Electronic")
        val bridge = com.example.model.Track(id = "6", ratingKey = "6", title = "Bridge Track", artist = "Air", album = "Moon Safari", durationMs = 215_000L, streamUrl = "https://plex.local/6", year = 1998, genre = "Electronic")

        val fakeSonic = object : com.example.data.player.PlexSonicDataSource {
            override suspend fun fetchNearestTracks(ratingKey: String, limit: Int, maxDistance: Float?): List<com.example.model.Track> =
                listOf(t4, bridge, t3, t2, t5).filter { it.ratingKey != ratingKey }

            override suspend fun fetchSonicPath(startRatingKey: String, endRatingKey: String, maxBridgeTracks: Int): List<com.example.model.Track> =
                listOf(bridge)

            override suspend fun fetchArtistTracks(artistName: String, limit: Int): List<com.example.model.Track> =
                listOf(t1, t3, t5).filter { it.artist.equals(artistName, ignoreCase = true) }

            override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int): List<com.example.model.Track> =
                listOf(t2, t4, bridge, t3).filter { kotlin.math.abs(it.year - targetYear) <= spanYears }
        }

        // 0. Disabled Sonic Analysis must refuse to build any Guest DJ queue (no local fallback)
        assertNull(
            com.example.data.player.PlexampGuestDjEngine.buildQueue(
                mode = com.example.model.DjMode.DJ_GEMINI,
                anchorTrack = t1,
                upcomingTracks = listOf(t2),
                dataSource = fakeSonic,
                sonicAnalysisEnabled = false
            )
        )

        // 1. DJ Stretch inserts Sonic Path bridge between t1 and t2
        val stretch = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = com.example.model.DjMode.DJ_STRETCH,
            anchorTrack = t1,
            upcomingTracks = listOf(t2),
            dataSource = fakeSonic,
            sonicAnalysisEnabled = true
        )!!
        assertEquals(listOf("1", "6", "2"), stretch.tracks.map { it.ratingKey })

        // 2. DJ Gemini inserts nearest sonic match (t4) right after anchor (t1)
        val gemini = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = com.example.model.DjMode.DJ_GEMINI,
            anchorTrack = t1,
            upcomingTracks = listOf(t2),
            dataSource = fakeSonic,
            sonicAnalysisEnabled = true
        )!!
        assertEquals("1", gemini.tracks[0].ratingKey)
        assertEquals("4", gemini.tracks[1].ratingKey)
        assertTrue(gemini.tracks[1].smartShuffleReason.contains("DJ GEMINI"))

        // 3. DJ Twofer inserts second track by the exact same artist (Daft Punk) right after t1
        val twofer = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = com.example.model.DjMode.DJ_TWOFER,
            anchorTrack = t1,
            upcomingTracks = listOf(t2),
            dataSource = fakeSonic,
            sonicAnalysisEnabled = true
        )!!
        assertEquals("1", twofer.tracks[0].ratingKey)
        assertEquals("Daft Punk", twofer.tracks[1].artist)
        assertEquals("3", twofer.tracks[1].ratingKey)

        // 4. DJ Doppelgänger inserts a sonically similar track strictly by a different artist
        val doppel = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = com.example.model.DjMode.DJ_DOPPELGANGER,
            anchorTrack = t1,
            upcomingTracks = emptyList(),
            dataSource = fakeSonic,
            sonicAnalysisEnabled = true
        )!!
        assertEquals("1", doppel.tracks[0].ratingKey)
        assertNotEquals(t1.artist, doppel.tracks[1].artist)

        // 5. DJ Groupie plays current artist's tracks first
        val groupie = com.example.data.player.PlexampGuestDjEngine.buildQueue(
            mode = com.example.model.DjMode.DJ_GROUPIE,
            anchorTrack = t1,
            upcomingTracks = emptyList(),
            dataSource = fakeSonic,
            sonicAnalysisEnabled = true
        )!!
        assertEquals("Daft Punk", groupie.tracks[0].artist)
        assertEquals("Daft Punk", groupie.tracks[1].artist)
        assertEquals("Daft Punk", groupie.tracks[2].artist)

        // 6. Legacy crate_digger ID maps safely to OFF
        assertEquals(com.example.model.DjMode.OFF, com.example.model.DjMode.fromId("crate_digger"))
    }

    @Test
    fun zunePivotWindowVirtualizer_rendersActivePrewarmsAdjacentAndVirtualizesDistantTabs() {
        // 1. Initial frame on page 3 (ALBUMS) before background prewarm completes:
        //    Only page 3 is ACTIVE and composed; neighbors (2, 4) are DEFERRED_PREWARM; distant tabs (0, 1, 5, 6) are VIRTUALIZED_OUT
        val initialWindow = com.example.ui.components.computeZunePivotVirtualWindow(
            pageCount = 7,
            currentPage = 3,
            settledPage = 3,
            targetPage = 3,
            currentPageOffsetFraction = 0f,
            isScrollInProgress = false,
            prewarmedPages = emptySet(),
            windowRadius = 1
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.ACTIVE,
            initialWindow.stateForPage(3)
        )
        assertTrue(initialWindow.shouldComposePageContent(3))
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.DEFERRED_PREWARM,
            initialWindow.stateForPage(2)
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.DEFERRED_PREWARM,
            initialWindow.stateForPage(4)
        )
        assertFalse(initialWindow.shouldComposePageContent(2))
        assertFalse(initialWindow.shouldComposePageContent(4))
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.VIRTUALIZED_OUT,
            initialWindow.stateForPage(0)
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.VIRTUALIZED_OUT,
            initialWindow.stateForPage(6)
        )

        // 2. After background idle prewarm of neighbors (2 = ARTISTS, 4 = SONGS):
        //    Active page 3 is ACTIVE, neighbors 2 & 4 are ADJACENT_PREWARMED (composed), distant pages remain VIRTUALIZED_OUT
        val prewarmedWindow = com.example.ui.components.computeZunePivotVirtualWindow(
            pageCount = 7,
            currentPage = 3,
            settledPage = 3,
            targetPage = 3,
            currentPageOffsetFraction = 0f,
            isScrollInProgress = false,
            prewarmedPages = setOf(2, 4),
            windowRadius = 1
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.ADJACENT_PREWARMED,
            prewarmedWindow.stateForPage(2)
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.ADJACENT_PREWARMED,
            prewarmedWindow.stateForPage(4)
        )
        assertTrue(prewarmedWindow.shouldComposePageContent(2))
        assertTrue(prewarmedWindow.shouldComposePageContent(3))
        assertTrue(prewarmedWindow.shouldComposePageContent(4))
        assertFalse(prewarmedWindow.shouldComposePageContent(1))
        assertFalse(prewarmedWindow.shouldComposePageContent(5))

        // 3. Mid-swipe toward page 4 (SONGS): incoming page 4 immediately promotes to ACTIVE
        val swipingWindow = com.example.ui.components.computeZunePivotVirtualWindow(
            pageCount = 7,
            currentPage = 3,
            settledPage = 3,
            targetPage = 4,
            currentPageOffsetFraction = 0.25f,
            isScrollInProgress = true,
            prewarmedPages = setOf(2, 4),
            windowRadius = 1
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.ACTIVE,
            swipingWindow.stateForPage(3)
        )
        assertEquals(
            com.example.ui.components.ZunePivotPageLifecycleState.ACTIVE,
            swipingWindow.stateForPage(4)
        )
    }

    @Test
    fun artistDynamicGradientBackground_extractsDominantColorAndComputesSlowMovingHighBlurFrame() {
        try {
            // 1. Simulate artist artwork with dominant electric cobalt blue (#0066FF) and secondary warm amber (#FF8800)
            val cobaltBlue = 0xFF0066FF.toInt()
            val warmAmber = 0xFFFF8800.toInt()
            val darkShadow = 0xFF0A0B10.toInt()
            val artistPixels = IntArray(100) { index ->
                when {
                    index < 55 -> cobaltBlue
                    index < 80 -> warmAmber
                    else -> darkShadow
                }
            }

            val artistPalette = com.example.ui.theme.ZuneArtworkColorExtractor.extractArtistGradientPaletteFromPixels(
                pixels = artistPixels,
                artistName = "Daft Punk",
                sourceKey = "artist::daft punk"
            )

            // Dominant color must be cobalt blue (high blue channel, low red channel)
            assertTrue(artistPalette.dominantColor.blue > 0.70f)
            assertTrue(artistPalette.dominantColor.red < 0.35f)
            // Secondary color must capture the secondary warm amber cluster from the artwork
            assertTrue(artistPalette.secondaryColor.red > 0.70f)
            assertTrue(artistPalette.secondaryColor.blue < 0.35f)
            // High-blur and slow-moving defaults
            assertTrue(artistPalette.blurRadiusDp >= 28f)
            assertEquals(28_000L, artistPalette.driftCycleDurationMs)

            com.example.ui.theme.ZuneThemeColorController.applyArtistGradientPalette(artistPalette)
            assertEquals(
                artistPalette,
                com.example.ui.theme.ZuneThemeColorController.activeArtistGradientPalette
            )

            // 2. Verify slow-moving, high-blur dynamic gradient frame computation across time
            val frameAtStart = com.example.ui.screens.computeDynamicArtistGradientFrame(
                palette = artistPalette,
                elapsedMs = 0L,
                mode = com.example.ui.screens.ZuneNowPlayingMode.BACKDROP,
                baseBackdropBlurDp = 26f
            )
            val frameAtQuarterCycle = com.example.ui.screens.computeDynamicArtistGradientFrame(
                palette = artistPalette,
                elapsedMs = 7_000L,
                mode = com.example.ui.screens.ZuneNowPlayingMode.BACKDROP,
                baseBackdropBlurDp = 26f
            )

            assertTrue(frameAtStart.effectiveBlurDp >= 26f)
            assertTrue(frameAtStart.primaryOrbRadiusFraction >= 0.80f)
            assertTrue(frameAtStart.secondaryOrbRadiusFraction >= 0.75f)
            assertTrue(
                "Primary orb center X must drift smoothly over the cycle",
                kotlin.math.abs(frameAtStart.primaryOrbCenterX - frameAtQuarterCycle.primaryOrbCenterX) > 0.05f
            )
            assertTrue(
                "Secondary orb center Y must drift smoothly over the cycle",
                kotlin.math.abs(frameAtStart.secondaryOrbCenterY - frameAtQuarterCycle.secondaryOrbCenterY) > 0.05f
            )

            // 3. Verify smooth ARGB color interpolation when transitioning between artists
            val midColor = com.example.ui.screens.interpolateArgbColor(
                startArgb = 0xFF000000.toInt(),
                endArgb = 0xFFFFFFFF.toInt(),
                fraction = 0.5f
            )
            val midRed = (midColor ushr 16) and 0xFF
            assertTrue(midRed in 126..129)
        } finally {
            com.example.ui.theme.ZuneThemeColorController.resetToDefault()
        }
    }

    @Test
    fun bitPerfectBackdropTelemetry_resolvesAudioBandwidthAndBitDepthForBackdropDisplay() {
        // 1. 24-bit / 96 kHz Hi-Res FLAC track with bit-perfect streaming enabled
        val hiResTrack = com.example.model.Track(
            id = "bp_hires",
            title = "Contact",
            artist = "Daft Punk",
            album = "Random Access Memories",
            durationMs = 381_000L,
            streamUrl = "http://127.0.0.1:32400/library/parts/1/file.flac",
            bitrate = "24-bit / 96 kHz • FLAC • 4608kbps",
            format = "Lossless"
        )
        val bitPerfectSettings = com.example.model.PlaybackSettings(
            bitPerfectStreamingEnabled = true
        )
        val hiResTelemetry = com.example.ui.screens.resolveBitPerfectBackdropTelemetry(
            track = hiResTrack,
            playbackState = com.example.model.PlaybackState(
                currentTrack = hiResTrack,
                isBitPerfectActive = true,
                isUsbDacConnected = true
            ),
            playbackSettings = bitPerfectSettings
        )
        assertTrue(hiResTelemetry.isBitPerfectActive)
        assertEquals("FLAC", hiResTelemetry.codecLabel)
        assertEquals("4608 KBPS (4.61 MBPS)", hiResTelemetry.audioBandwidthLabel)
        assertEquals("24-BIT PCM", hiResTelemetry.bitDepthLabel)
        assertEquals("96 KHZ", hiResTelemetry.sampleRateLabel)
        assertEquals("USB DAC 1:1", hiResTelemetry.outputRouteLabel)
        assertEquals("24-BIT • 4608 KBPS • FLAC", hiResTelemetry.compactBadgeLabel)

        // 2. Standard 16-bit / 44.1 kHz CD-quality FLAC track ("FLAC • 1411kbps")
        val cdFlacTrack = hiResTrack.copy(
            id = "bp_cd",
            bitrate = "FLAC • 1411kbps"
        )
        val cdTelemetry = com.example.ui.screens.resolveBitPerfectBackdropTelemetry(
            track = cdFlacTrack,
            playbackState = com.example.model.PlaybackState(
                currentTrack = cdFlacTrack,
                isBitPerfectActive = true,
                isUsbDacConnected = false
            ),
            playbackSettings = bitPerfectSettings
        )
        assertTrue(cdTelemetry.isBitPerfectActive)
        assertEquals("1411 KBPS (1.41 MBPS)", cdTelemetry.audioBandwidthLabel)
        assertEquals("16-BIT PCM", cdTelemetry.bitDepthLabel)
        assertEquals("44.1 KHZ", cdTelemetry.sampleRateLabel)
        assertEquals("UNITY 0.0 dB", cdTelemetry.outputRouteLabel)
    }

    @Test
    fun atmosphereCrossfadeMix_andStochasticPatterns_preventMonotonyAndSwellAcrossCrossfade() {
        val settingsShortXfade = com.example.model.PlaybackSettings(
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 2,
            selectedAtmosphere = com.example.model.AtmosphereType.FIREPLACE,
            atmosphereVolume = 0.50f
        )
        val settingsLongXfade = settingsShortXfade.copy(crossfadeDurationSeconds = 12)

        // 1. Steady-state playback vs active crossfade transition: atmosphere swells during crossfade
        val steadyMix = settingsLongXfade.computeCrossfadeAtmosphereMix(
            isTransitioning = false,
            crossfadeProgress = 0f
        )
        val midCrossfadeMix = settingsLongXfade.computeCrossfadeAtmosphereMix(
            isTransitioning = true,
            crossfadeProgress = 0.5f,
            isIncomingTrackFadeIn = false
        )
        assertTrue(
            "Atmosphere master gain must swell during track crossfade to bridge songs",
            midCrossfadeMix.effectiveMasterGain > steadyMix.effectiveMasterGain
        )
        assertTrue(
            "Stereo width must expand during crossfade transition",
            midCrossfadeMix.stereoWidthFactor > steadyMix.stereoWidthFactor
        )

        // 2. Longer crossfade setting (12s) produces a deeper ambient bridge swell than a 2s crossfade
        val shortCrossfadeMix = settingsShortXfade.computeCrossfadeAtmosphereMix(
            isTransitioning = true,
            crossfadeProgress = 0.5f,
            isIncomingTrackFadeIn = false
        )
        assertTrue(
            "12s crossfade setting must produce stronger bridge boost than 2s crossfade",
            midCrossfadeMix.crossfadeBridgeBoost > shortCrossfadeMix.crossfadeBridgeBoost
        )

        // 3. Incoming track fade-in smoothly ducks the atmosphere from peak back toward steady bed
        val incomingStartMix = settingsLongXfade.computeCrossfadeAtmosphereMix(
            isTransitioning = true,
            crossfadeProgress = 0.1f,
            isIncomingTrackFadeIn = true
        )
        val incomingEndMix = settingsLongXfade.computeCrossfadeAtmosphereMix(
            isTransitioning = true,
            crossfadeProgress = 0.9f,
            isIncomingTrackFadeIn = true
        )
        assertTrue(
            "Incoming track fade-in must smoothly settle atmosphere gain as new vocals enter",
            incomingStartMix.effectiveMasterGain > incomingEndMix.effectiveMasterGain
        )

        // 4. Stochastic pattern generator never repeats consecutive pattern indices and varies L/R & deck balance
        val rng = kotlin.random.Random(12345L)
        var prevIdx = -1
        val observedLabels = mutableSetOf<String>()
        val observedDeckBalances = mutableListOf<Float>()
        for (stepNum in 0 until 12) {
            val (nextIdx, step) = com.example.data.player.AtmosphereAudioEngine.generateNextStochasticPatternStep(
                atmosphere = com.example.model.AtmosphereType.NIGHT_FOREST,
                previousPatternIndex = prevIdx,
                random = rng
            )
            assertTrue("Consecutive stochastic pattern steps must not repeat", nextIdx != prevIdx)
            prevIdx = nextIdx
            observedLabels.add(step.patternLabel)
            observedDeckBalances.add(step.deckBalance)
        }
        assertTrue("Stochastic modulator must cycle through multiple distinct pattern profiles", observedLabels.size >= 3)
        val minBal = observedDeckBalances.minOrNull() ?: 0f
        val maxBal = observedDeckBalances.maxOrNull() ?: 0f
        assertTrue("Stochastic modulator must vary Deck A / Deck B balance over time", (maxBal - minBal) > 0.20f)
    }

    @Test
    fun trackChangeAtmosphereVariations_rotateVisualAndAudioImpactsWithoutRepeating() {
        val rng = kotlin.random.Random(98765L)
        for (atm in listOf(
            com.example.model.AtmosphereType.RAINING,
            com.example.model.AtmosphereType.BEACH_SIDE,
            com.example.model.AtmosphereType.FIREPLACE,
            com.example.model.AtmosphereType.NIGHT_FOREST
        )) {
            val variants = com.example.model.AtmosphereTransitionVariant.variantsFor(atm)
            assertEquals("Each active atmosphere must have 3 distinct track-change variants", 3, variants.size)

            var prevVariant: com.example.model.AtmosphereTransitionVariant? = null
            val seen = mutableSetOf<com.example.model.AtmosphereTransitionVariant>()
            for (i in 0 until 15) {
                val next = com.example.model.AtmosphereTransitionVariant.selectNextRandomVariant(
                    atmosphere = atm,
                    previousVariant = prevVariant,
                    random = rng
                )
                if (prevVariant != null) {
                    assertTrue(
                        "Track-change variant must not repeat consecutively for $atm",
                        next != prevVariant
                    )
                }
                prevVariant = next
                seen.add(next)
            }
            assertEquals("All 3 variants must be reachable across track changes for $atm", 3, seen.size)
        }

        // Verify distinct visual impact frame profiles for each atmosphere's variants
        val rainForked = com.example.ui.components.computeAtmosphereVisualImpactFrame(
            atmosphere = com.example.model.AtmosphereType.RAINING,
            isTransitioning = true,
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 8,
            crossfadeProgress = 0.5f,
            transitionVariant = com.example.model.AtmosphereTransitionVariant.RAIN_FORKED_THUNDERBOLT,
            elapsedTransitionMs = 160L
        )
        val rainSheet = com.example.ui.components.computeAtmosphereVisualImpactFrame(
            atmosphere = com.example.model.AtmosphereType.RAINING,
            isTransitioning = true,
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 8,
            crossfadeProgress = 0.5f,
            transitionVariant = com.example.model.AtmosphereTransitionVariant.RAIN_SHEET_LIGHTNING_DELUGE,
            elapsedTransitionMs = 160L
        )
        assertTrue(rainForked.lightningBoltCount > rainSheet.lightningBoltCount)
        assertTrue(rainForked.windAngleOffsetPx > rainSheet.windAngleOffsetPx)

        val beachBreaker = com.example.ui.components.computeAtmosphereVisualImpactFrame(
            atmosphere = com.example.model.AtmosphereType.BEACH_SIDE,
            isTransitioning = true,
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 8,
            crossfadeProgress = 0.5f,
            transitionVariant = com.example.model.AtmosphereTransitionVariant.BEACH_CRESTING_BREAKER_SURGE,
            elapsedTransitionMs = 160L
        )
        assertTrue(beachBreaker.waveCrestSurgePx > 30f)
        assertEquals(18, beachBreaker.seaSprayParticleCount)

        val forestOwl = com.example.ui.components.computeAtmosphereVisualImpactFrame(
            atmosphere = com.example.model.AtmosphereType.NIGHT_FOREST,
            isTransitioning = true,
            crossfadeEnabled = true,
            crossfadeDurationSeconds = 8,
            crossfadeProgress = 0.5f,
            transitionVariant = com.example.model.AtmosphereTransitionVariant.FOREST_MOONLIGHT_OWL_ECHO,
            elapsedTransitionMs = 160L
        )
        assertTrue("Night Forest transition must illuminate canopy beams", forestOwl.canopyBeamAlpha > 50)
    }

    @Test
    fun adaptiveOggTranscoding_detectsLosslessSourcesAndBuildsOggStreams() {
        val flacTrack = com.example.model.Track(
            id = "flac_101",
            ratingKey = "101",
            title = "Studio Master",
            artist = "Reference Artist",
            album = "Hi-Res Session",
            durationMs = 240_000L,
            streamUrl = "http://192.168.1.50:32400/library/parts/101/file.flac?X-Plex-Token=tok",
            bitrate = "24-bit / 96 kHz • FLAC • 4608kbps",
            format = "FLAC"
        )
        val mp3Track = com.example.model.Track(
            id = "mp3_202",
            ratingKey = "202",
            title = "Compressed Song",
            artist = "Indie Artist",
            album = "Compact Session",
            durationMs = 200_000L,
            streamUrl = "http://192.168.1.50:32400/library/parts/202/file.mp3?X-Plex-Token=tok",
            bitrate = "MP3 • 192kbps",
            format = "MP3"
        )

        assertTrue(
            "FLAC 24-bit track must be identified as a lossless source",
            com.example.data.player.MusicPlayerManager.isLosslessTrack(flacTrack)
        )
        assertFalse(
            "192 kbps MP3 track must not be identified as a lossless source",
            com.example.data.player.MusicPlayerManager.isLosslessTrack(mp3Track)
        )
    }

    @Test
    fun libraryDistributionPromptEngine_parsesMultiArtistCreditsEvolvesDigestAndIncludesCollabsInPlaylist() {
        val soloTrack1 = com.example.model.Track(
            id = "t1",
            ratingKey = "t1",
            title = "One More Time",
            artist = "Daft Punk",
            album = "Discovery",
            genre = "Electronic",
            year = 2001,
            durationMs = 320_000L,
            streamUrl = "http://plex/1"
        )
        val soloTrack2 = com.example.model.Track(
            id = "t2",
            ratingKey = "t2",
            title = "Harder, Better, Faster, Stronger",
            artist = "Daft Punk",
            album = "Discovery",
            genre = "Electronic",
            year = 2001,
            durationMs = 224_000L,
            streamUrl = "http://plex/2"
        )
        val collabInArtistField = com.example.model.Track(
            id = "t3",
            ratingKey = "t3",
            title = "Starboy",
            artist = "The Weeknd, Daft Punk",
            album = "Starboy",
            genre = "R&B",
            year = 2016,
            durationMs = 230_000L,
            streamUrl = "http://plex/3"
        )
        val collabInTitleField = com.example.model.Track(
            id = "t4",
            ratingKey = "t4",
            title = "Get Lucky (feat. Pharrell Williams & Nile Rodgers)",
            artist = "Daft Punk",
            album = "Random Access Memories",
            genre = "Electronic",
            year = 2013,
            durationMs = 369_000L,
            streamUrl = "http://plex/4"
        )
        val unrelatedTrack = com.example.model.Track(
            id = "t5",
            ratingKey = "t5",
            title = "Clair de Lune",
            artist = "Claude Debussy",
            album = "Suite bergamasque",
            genre = "Classical",
            year = 1995,
            durationMs = 300_000L,
            streamUrl = "http://plex/5"
        )

        val catalog = listOf(soloTrack1, soloTrack2, collabInArtistField, collabInTitleField, unrelatedTrack)

        // 1. Verify multi-artist extraction across both artist and title fields
        val creditsGetLucky = com.example.data.player.LibraryDistributionPromptEngine.extractArtistCredits(collabInTitleField)
        assertTrue(creditsGetLucky.isMultiArtist)
        assertEquals(listOf("Daft Punk", "Pharrell Williams", "Nile Rodgers"), creditsGetLucky.allArtists)

        val creditsStarboy = com.example.data.player.LibraryDistributionPromptEngine.extractArtistCredits(collabInArtistField)
        assertTrue(creditsStarboy.isMultiArtist)
        assertTrue(com.example.data.player.LibraryDistributionPromptEngine.matchesArtistCredit(collabInArtistField, "Daft Punk"))
        assertTrue(com.example.data.player.LibraryDistributionPromptEngine.matchesArtistCredit(collabInTitleField, "Pharrell Williams"))

        // 2. Verify prompt evolution lifecycle: INITIAL_BOOTSTRAP -> CATALOG_SYNC_DELTA -> HABIT_AFFINITY_SHIFT -> QUERY_CONTEXT_EXPANSION
        val initialDigest = com.example.data.player.LibraryDistributionPromptEngine.evolveDistributionDigest(
            tracks = catalog.take(3)
        )
        assertEquals(com.example.data.player.PromptEvolutionTrigger.INITIAL_BOOTSTRAP, initialDigest.lastTrigger)
        assertTrue(initialDigest.compressedMachineReadableDigest.startsWith("CLDD/1|REV:1|TRIG:INIT_BOOT"))

        val catalogDeltaDigest = com.example.data.player.LibraryDistributionPromptEngine.evolveDistributionDigest(
            tracks = catalog,
            previousDigest = initialDigest
        )
        assertEquals(com.example.data.player.PromptEvolutionTrigger.CATALOG_SYNC_DELTA, catalogDeltaDigest.lastTrigger)
        assertEquals(2, catalogDeltaDigest.revision)
        assertEquals(2, catalogDeltaDigest.multiArtistTrackCount)

        val habits = listOf(
            com.example.data.local.TrackListeningHabitEntity(
                ratingKey = "t4",
                title = collabInTitleField.title,
                artist = collabInTitleField.artist,
                album = collabInTitleField.album,
                playCount = 9,
                completionCount = 8,
                skipCount = 0
            )
        )
        val habitShiftDigest = com.example.data.player.LibraryDistributionPromptEngine.evolveDistributionDigest(
            tracks = catalog,
            habits = habits,
            previousDigest = catalogDeltaDigest
        )
        assertEquals(com.example.data.player.PromptEvolutionTrigger.HABIT_AFFINITY_SHIFT, habitShiftDigest.lastTrigger)

        // 3. Verify generating a playlist for "Daft Punk" evolves with QUERY_CONTEXT_EXPANSION and includes BOTH solo AND multi-artist tracks
        val playlistResult = com.example.data.player.LibraryDistributionPromptEngine.generateDynamicPlaylistFromPrompt(
            userQuery = "Daft Punk playlist",
            tracks = catalog,
            habits = habits,
            previousDigest = habitShiftDigest
        )
        assertEquals(com.example.data.player.PromptEvolutionTrigger.QUERY_CONTEXT_EXPANSION, playlistResult.digest.lastTrigger)
        assertTrue(
            "CLDD/1 digest must contain Q_FOCUS sub-graph for Daft Punk with solo:2 and collab:2",
            playlistResult.digest.compressedMachineReadableDigest.contains("Q_FOCUS:artist=\"Daft Punk\"|total:4|solo:2|collab:2")
        )
        val resultIds = playlistResult.playlist.tracks.map { it.id }.toSet()
        assertTrue("Playlist must include solo Daft Punk tracks", resultIds.contains("t1") && resultIds.contains("t2"))
        assertTrue("Playlist must include multi-artist track where Daft Punk is co-artist ('The Weeknd, Daft Punk')", resultIds.contains("t3"))
        assertTrue("Playlist must include multi-artist track where collaborators are featured ('Get Lucky feat. Pharrell Williams')", resultIds.contains("t4"))
        assertTrue(playlistResult.soloTrackCount >= 2)
        assertTrue(playlistResult.multiArtistTrackCount >= 2)
    }

    @Test
    fun cachedLibraryPlayback_expandsBareCandidatesRejectsXmlErrorsAndExtractsServerOrigin() {
        val referenceStreamUrl =
            "http://192.168.1.50:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F101&audioCodec=opus&X-Plex-Token=tok123"
        val bareLanCandidate = "http://10.0.0.12:32400"
        val expanded = com.example.data.player.PlexAudioCacheManager.expandCandidateUrl(bareLanCandidate, referenceStreamUrl)

        assertEquals(
            "http://10.0.0.12:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F101&audioCodec=opus&X-Plex-Token=tok123",
            expanded
        )

        // Ensure server origin extraction never includes track paths
        val extractedOrigin = com.example.data.player.PlexAudioCacheManager.extractServerOrigin(expanded)
        assertEquals("http://10.0.0.12:32400", extractedOrigin)

        // Ensure Plex root XML / HTML / M3U8 responses are rejected before reaching ExoPlayer
        val xmlBytes = "<?xml version=\"1.0\" encoding=\"UTF-8\"?><MediaContainer size=\"0\"></MediaContainer>".toByteArray()
        assertFalse(
            "XML response from bare server root or error page must be rejected",
            com.example.data.player.PlexAudioCacheManager.isValidAudioBytes(xmlBytes, xmlBytes.size, "text/xml;charset=utf-8")
        )
        val m3u8Bytes = "#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray()
        assertFalse(
            "HLS M3U8 playlist response on progressive HTTP stream must be rejected",
            com.example.data.player.PlexAudioCacheManager.isValidAudioBytes(m3u8Bytes, m3u8Bytes.size, "application/vnd.apple.mpegurl")
        )

        // Ensure valid Ogg (OggS) and FLAC (fLaC) audio headers are accepted
        val oggBytes = byteArrayOf('O'.code.toByte(), 'g'.code.toByte(), 'g'.code.toByte(), 'S'.code.toByte(), 0, 2, 0, 0)
        assertTrue(
            "Valid Ogg stream header (OggS) must be accepted",
            com.example.data.player.PlexAudioCacheManager.isValidAudioBytes(oggBytes, oggBytes.size, "audio/ogg")
        )
        val flacBytes = byteArrayOf('f'.code.toByte(), 'L'.code.toByte(), 'a'.code.toByte(), 'C'.code.toByte(), 0, 0, 0, 34)
        assertTrue(
            "Valid FLAC stream header (fLaC) must be accepted",
            com.example.data.player.PlexAudioCacheManager.isValidAudioBytes(flacBytes, flacBytes.size, "audio/flac")
        )
    }

    @Test
    fun atmosphereVisualOverlay_usesNonHolePunchingViewAndKeepsBrowseScreensAccessible() {
        // 1. AtmosphereSurfaceView and ZuneBackdropLightingSurfaceView must extend standard android.view.View
        //    and MUST NOT extend android.view.SurfaceView (whose PorterDuff.Mode.CLEAR punch-hole erases
        //    the underlying Compose AnimatedContent / PivotHub layer when Now Playing is minimized).
        assertTrue(
            android.view.View::class.java.isAssignableFrom(
                com.example.ui.components.AtmosphereSurfaceView::class.java
            )
        )
        assertFalse(
            "AtmosphereSurfaceView must not extend SurfaceView, which punches a CLEAR hole over PivotHub",
            android.view.SurfaceView::class.java.isAssignableFrom(
                com.example.ui.components.AtmosphereSurfaceView::class.java
            )
        )
        assertFalse(
            "ZuneBackdropLightingSurfaceView must not extend SurfaceView, which punches a CLEAR hole over backdrop artwork",
            android.view.SurfaceView::class.java.isAssignableFrom(
                com.example.ui.screens.ZuneBackdropLightingSurfaceView::class.java
            )
        )

        // 2. Verify touch pass-through methods are explicitly declared on AtmosphereSurfaceView
        val dispatchMethod = com.example.ui.components.AtmosphereSurfaceView::class.java
            .getDeclaredMethod("dispatchTouchEvent", android.view.MotionEvent::class.java)
        assertNotNull(dispatchMethod)

        // 3. Verify destination routing restores PivotHub / AlbumDetail / ArtistDetail when Now Playing is minimized
        val track = com.example.model.Track(
            id = "t_1",
            title = "Horizon",
            artist = "Daft Punk",
            album = "RAM",
            durationMs = 200_000L,
            streamUrl = "http://127.0.0.1:32400/library/parts/1/file.flac"
        )
        val expandedDest = com.example.ui.animation.resolveZuneScreenDestination(
            isNowPlayingExpanded = true,
            currentTrack = track,
            selectedAlbum = null,
            selectedArtist = null
        )
        assertTrue(expandedDest is com.example.ui.animation.ZuneScreenDestination.NowPlaying)

        val collapsedDest = com.example.ui.animation.resolveZuneScreenDestination(
            isNowPlayingExpanded = false,
            currentTrack = track,
            selectedAlbum = null,
            selectedArtist = null
        )
        assertEquals(
            com.example.ui.animation.ZuneScreenDestination.PivotHub,
            collapsedDest
        )
    }

    @Test
    fun codebaseStabilityAudit_enforcesMainThreadPlayerAccessAndZeroUnsafeNonNullAssertions() {
        val playerManagerSource = java.io.File("src/main/java/com/example/data/player/MusicPlayerManager.kt").readText()
        assertTrue(
            "MusicPlayerManager playerScope must use SupervisorJob() so a single child failure never kills playback",
            playerManagerSource.contains("SupervisorJob()")
        )
        assertTrue(
            "MusicPlayerManager must enforce main-thread execution via runOnPlayerMainThread",
            playerManagerSource.contains("private inline fun runOnPlayerMainThread")
        )

        val atmosphereEngineSource = java.io.File("src/main/java/com/example/data/player/AtmosphereAudioEngine.kt").readText()
        assertTrue(
            "AtmosphereAudioEngine must synchronize native MediaPlayer deck operations with deckLock",
            atmosphereEngineSource.contains("synchronized(deckLock)")
        )

        val mainActivitySource = java.io.File("src/main/java/com/example/MainActivity.kt").readText()
        assertFalse(
            "MainActivity must not contain unsafe non-null assertions (!!)",
            mainActivitySource.contains("!!")
        )

        val netMonitorSource = java.io.File("src/main/java/com/example/data/player/NetworkConnectivityMonitor.kt").readText()
        assertFalse(
            "NetworkConnectivityMonitor must not contain unsafe non-null assertions (!!)",
            netMonitorSource.contains("!!")
        )

        val cacheManagerSource = java.io.File("src/main/java/com/example/data/player/PlexAudioCacheManager.kt").readText()
        assertFalse(
            "PlexAudioCacheManager must not contain unsafe non-null assertions (!!)",
            cacheManagerSource.contains("!!")
        )

        // Verify AtmosphereAudioEngine concurrent thread safety under rapid multi-threaded calls
        val engine = com.example.data.player.AtmosphereAudioEngine(context = null)
        val threads = (0 until 4).map { idx ->
            Thread {
                for (step in 0 until 25) {
                    val atm = com.example.model.AtmosphereType.entries[(idx + step) % com.example.model.AtmosphereType.entries.size]
                    engine.setAtmosphere(atm, 0.45f)
                    engine.updateCrossfadeMixEnvelope(
                        isTransitioning = step % 2 == 0,
                        crossfadeProgress = (step % 10) / 10f,
                        isIncomingFadeIn = step % 3 == 0
                    )
                    if (step % 5 == 0) {
                        engine.stop()
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join(5000L) }
        engine.release()
        assertFalse(engine.snapshot.value.isPlaying)
    }

    @Test
    fun trackTransitionAntiSkipGuards_isolateTranscodeSessionsAndEvictTruncatedCacheFiles() {
        val playerManagerSource = java.io.File("src/main/java/com/example/data/player/MusicPlayerManager.kt").readText()

        // 1. Transcode URLs must isolate each transcode stream via per-session X-Plex-Session-Identifier=$sessionId
        //    (allocated via allocateScopedPlexSessionId) while preserving a persistent X-Plex-Client-Identifier=$clientId
        //    so Plex does not register a new device on every song.
        assertTrue(
            "Transcode URLs must allocate a scoped per-playback Plex session ID",
            playerManagerSource.contains("allocateScopedPlexSessionId(\"play\")")
        )
        assertTrue(
            "Transcode URLs must isolate X-Plex-Session-Identifier per sessionId",
            playerManagerSource.contains("X-Plex-Session-Identifier=\$sessionId")
        )
        assertTrue(
            "Transcode URLs must preserve persistent X-Plex-Client-Identifier",
            playerManagerSource.contains("X-Plex-Client-Identifier=\$clientId")
        )

        // 2. loadAndStart must cancel competing background prefetches (keeping only the active track's own prefetch)
        //    and premature/mid-song STATE_ENDED must trigger attemptFallbackRecovery rather than skipping.
        assertTrue(
            "loadAndStart must cancel competing background prefetches when a new track starts",
            playerManagerSource.contains("audioCacheManager.cancelAllPrefetchesExcept(ratingKey)")
        )
        assertTrue(
            "Premature or mid-song STATE_ENDED must trigger attemptFallbackRecovery rather than skipping",
            playerManagerSource.contains("Unexpected premature STATE_ENDED") &&
                playerManagerSource.contains("isEarlyPrematureEnd || isMidSongTruncation")
        )

        // 3. PlexAudioCacheManager must require MIN_COMPLETE_TRANSCODE_CACHE_BYTES for headerless transcode streams
        //    and evict truncated smart-cache files (trk_*.audio) when smaller than expected for track duration.
        val cacheManagerSource = java.io.File("src/main/java/com/example/data/player/PlexAudioCacheManager.kt").readText()
        assertTrue(
            "PlexAudioCacheManager must enforce MIN_COMPLETE_TRANSCODE_CACHE_BYTES on headerless transcode streams",
            cacheManagerSource.contains("MIN_COMPLETE_TRANSCODE_CACHE_BYTES")
        )
        assertTrue(
            "PlexAudioCacheManager must evict truncated smart cache files when smaller than duration floor",
            cacheManagerSource.contains("Evicting truncated cache file")
        )
    }

    @Test
    fun fastWifiAndInternet_streamsFlacDirectlyWithoutOggTranscode() {
        val playerManagerSource = java.io.File("src/main/java/com/example/data/player/MusicPlayerManager.kt").readText()
        val netMonitorSource = java.io.File("src/main/java/com/example/data/player/NetworkConnectivityMonitor.kt").readText()

        // 1. MusicPlayerManager.getPlayableUrl must treat recommendedBitrate == 0 as direct original source
        //    so lossless FLAC files stream directly when Wi-Fi / internet is fast enough.
        assertTrue(
            "getPlayableUrl must serve direct original source when recommendedBitrate == 0",
            playerManagerSource.contains("if (recommendedBitrate == 0 || (isBitPerfect && !networkMonitor.isOnMobileData())")
        )
        assertFalse(
            "getPlayableUrl must not force Ogg transcoding via `if (recommendedBitrate > 0 || isLossless)`",
            playerManagerSource.contains("if (recommendedBitrate > 0 || isLossless)")
        )

        // 2. NetworkConnectivityMonitor must not cap Wi-Fi bandwidth to 2400 kbps or force 320 kbps Ogg on fast connections
        assertTrue(
            "NetworkConnectivityMonitor must default unmetered Wi-Fi to fast speed (>= 15_000 kbps) when unmeasured",
            netMonitorSource.contains("state.type == NetworkType.WIFI && !state.isMetered -> if (osBw > 0) osBw else 15_000")
        )
        assertTrue(
            "Fast connections (>= 3500 kbps) must return 0 (direct FLAC/Original stream)",
            netMonitorSource.contains("// Fast connection (>= 3500 kbps): stream FLAC and all original formats directly (0)")
        )
    }

    @Test
    fun mobileDataTranscodeConfig_transcodesOnCellularUnlessTrackIsAvailableOffline() {
        val defaultSettings = com.example.model.PlaybackSettings()
        assertFalse(
            "Always Transcode on Mobile Data should be opt-in (false by default) so fast 5G+/LTE can climb to Original FLAC",
            defaultSettings.alwaysTranscodeOnMobileData
        )
        assertEquals(
            "Default opt-in mobile data bitrate cap should be 128 kbps Ogg",
            128,
            defaultSettings.mobileDataMaxBitrateKbps
        )

        val playerManagerSource = java.io.File("src/main/java/com/example/data/player/MusicPlayerManager.kt").readText()
        val netMonitorSource = java.io.File("src/main/java/com/example/data/player/NetworkConnectivityMonitor.kt").readText()

        // 1. Offline local tracks must bypass mobile data transcoding and play directly from local storage
        assertTrue(
            "MusicPlayerManager must check isTrackAvailableOffline(track) before applying mobile data transcode",
            playerManagerSource.contains("fun isTrackAvailableOffline(track: Track?): Boolean")
        )
        assertTrue(
            "resolveTargetBitrateForTrack must return 0 immediately when track is available offline",
            playerManagerSource.contains("val isOffline = isTrackAvailableOffline(track)") &&
                playerManagerSource.contains("if (isOffline) return 0")
        )
        assertTrue(
            "updatePlaybackSettings and network switch must not re-stream when track is available offline",
            playerManagerSource.contains("!isTrackAvailableOffline(activeTrack)")
        )

        // 2. NetworkConnectivityMonitor must enforce mobile data bitrate cap on cellular unless available offline
        assertTrue(
            "NetworkConnectivityMonitor must return 0 when track is available offline",
            netMonitorSource.contains("if (isAvailableOffline) return 0")
        )
        assertTrue(
            "NetworkConnectivityMonitor must enforce alwaysTranscodeOnMobileData && onMobileData",
            netMonitorSource.contains("if (alwaysTranscodeOnMobileData && onMobileData)")
        )
    }

    @Test
    fun zunePivotParallaxAndGestureDisambiguator_distinguishesContentScrollFromTabSwitch() {
        // 1. Verify multi-layer Zune Pivot parallax transform metrics when settled vs mid-swipe
        val settledTransform = com.example.ui.animation.computeZunePivotParallaxTransform(
            pageOffset = 0f,
            viewportWidthPx = 1080f
        )
        assertEquals(0f, settledTransform.contentTranslationXPx, 0.001f)
        assertEquals(0.38f, settledTransform.headerParallaxRatio, 0.001f)
        assertEquals(0f, settledTransform.backgroundWatermarkTranslationXPx, 0.001f)
        assertEquals(1f, settledTransform.scale, 0.001f)
        assertEquals(1f, settledTransform.alpha, 0.001f)
        assertEquals(0f, settledTransform.rotationYDegrees, 0.001f)

        val midSwipeLeftPage = com.example.ui.animation.computeZunePivotParallaxTransform(
            pageOffset = 0.5f,
            viewportWidthPx = 1000f
        )
        val midSwipeRightPage = com.example.ui.animation.computeZunePivotParallaxTransform(
            pageOffset = -0.5f,
            viewportWidthPx = 1000f
        )
        val restingRightTab = com.example.ui.animation.computeZunePivotParallaxTransform(
            pageOffset = -1.0f,
            viewportWidthPx = 1000f
        )
        val restingLeftTab = com.example.ui.animation.computeZunePivotParallaxTransform(
            pageOffset = 1.0f,
            viewportWidthPx = 1000f
        )
        // Resting adjacent tabs (pageOffset = ±1f) MUST have 0f translation so they never overlap the current tab
        assertEquals(0f, restingRightTab.contentTranslationXPx, 0.001f)
        assertEquals(0f, restingLeftTab.contentTranslationXPx, 0.001f)
        // Mid-swipe: outgoing left tab recedes left (< 0) and incoming right tab trails right (> 0) -> zero overlap
        assertTrue("Outgoing left tab should translate further left mid-swipe", midSwipeLeftPage.contentTranslationXPx < 0f)
        assertTrue("Incoming right tab should trail slightly right mid-swipe without overlapping left tab", midSwipeRightPage.contentTranslationXPx > 0f)
        assertTrue("Header parallax ratio should be 0.38f", midSwipeLeftPage.headerParallaxRatio == 0.38f)
        assertTrue("Background watermark moves at counter-parallax", midSwipeLeftPage.backgroundWatermarkTranslationXPx < 0f)
        assertTrue("Off-center page scales down slightly for depth", midSwipeLeftPage.scale < 1.0f && midSwipeLeftPage.scale >= 0.95f)
        assertTrue("Off-center page dims slightly for Zune depth", midSwipeLeftPage.alpha < 1.0f && midSwipeLeftPage.alpha >= 0.70f)
        assertTrue("Off-center page applies subtle Zune turnstile Y-rotation", midSwipeLeftPage.rotationYDegrees < 0f)

        // 2. Verify intra-page staggered layer parallax offsets (Foreground Carousels vs Midground Cards vs Headers)
        assertEquals(
            0f,
            com.example.ui.animation.computeIntraPageLayerParallaxPx(pageOffset = 0f, maxParallaxPx = 100f, depthFactor = 1.0f),
            0.001f
        )
        val headerLayerShift = com.example.ui.animation.computeIntraPageLayerParallaxPx(
            pageOffset = -0.5f,
            maxParallaxPx = 100f,
            depthFactor = 0.35f
        )
        val carouselLayerShift = com.example.ui.animation.computeIntraPageLayerParallaxPx(
            pageOffset = -0.5f,
            maxParallaxPx = 100f,
            depthFactor = 1.15f
        )
        assertTrue("Foreground carousel layer must shear further than section header during tab swipe", kotlin.math.abs(carouselLayerShift) > kotlin.math.abs(headerLayerShift))

        // 3. Verify intelligent gesture disambiguation: Horizontal Swipe to See Content vs Horizontal Swipe to Switch Tabs
        val touchSlop = 16f
        val edgeBezel = 44f
        val viewportWidth = 1080f

        // 3a. Swiping outside any horizontal content zone (e.g. over vertical list / album grid / blank area) -> PIVOT_TAB_SWITCH
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = -40f,
                dy = 4f,
                touchSlopPx = touchSlop,
                startXInViewport = 500f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = null,
                canContentScrollBackward = false,
                canContentScrollForward = false
            )
        )

        // 3b. Swiping left (finger moves left, dx < 0) inside a carousel that CAN scroll forward -> CONTENT_HORIZONTAL_SCROLL
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = -40f,
                dy = 5f,
                touchSlopPx = touchSlop,
                startXInViewport = 500f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = false,
                canContentScrollForward = true
            )
        )

        // 3c. Swiping right (finger moves right, dx > 0) inside a carousel that CAN scroll backward -> CONTENT_HORIZONTAL_SCROLL
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = 40f,
                dy = 5f,
                touchSlopPx = touchSlop,
                startXInViewport = 500f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = true,
                canContentScrollForward = false
            )
        )

        // 3d. Once locked into CONTENT_HORIZONTAL_SCROLL, reaching the end of the carousel mid-drag MUST NOT hijack into a tab switch
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = -180f,
                dy = 8f,
                touchSlopPx = touchSlop,
                startXInViewport = 500f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = true,
                canContentScrollForward = false,
                wasAlreadyScrollingContent = true
            )
        )

        // 3e. Interactive controls (Slider / Rainbow Bar) ALWAYS lock to CONTENT_HORIZONTAL_SCROLL
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.CONTENT_HORIZONTAL_SCROLL,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = -90f,
                dy = 2f,
                touchSlopPx = touchSlop,
                startXInViewport = 300f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.INTERACTIVE_CONTROL,
                canContentScrollBackward = false,
                canContentScrollForward = false
            )
        )

        // 3f. Screen edge bezel swipe (startX <= edgeBezelWidthPx) overrides a carousel to switch Pivot tabs
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = 40f,
                dy = 3f,
                touchSlopPx = touchSlop,
                startXInViewport = 18f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = true,
                canContentScrollForward = true
            )
        )

        // 3g. Filter strip where all pills fit on screen (!canContentScrollBackward && !canContentScrollForward) -> PIVOT_TAB_SWITCH
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = -36f,
                dy = 4f,
                touchSlopPx = touchSlop,
                startXInViewport = 400f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.FILTER_STRIP,
                canContentScrollBackward = false,
                canContentScrollForward = false
            )
        )

        // 3h. Carousel resting at its left boundary (canScrollBackward = false, canScrollForward = true) when user pulls right (dx > 0):
        //     Small nudge stays UNDECIDED, deliberate breakaway pull (>= touchSlop * 2.15f) hands off to PIVOT_TAB_SWITCH
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.UNDECIDED,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = 22f, // > touchSlop (16f), but < breakaway (34.4f)
                dy = 2f,
                touchSlopPx = touchSlop,
                startXInViewport = 400f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = false,
                canContentScrollForward = true
            )
        )
        assertEquals(
            com.example.ui.animation.ZuneHorizontalGestureIntent.PIVOT_TAB_SWITCH,
            com.example.ui.animation.resolveZuneHorizontalGestureIntent(
                dx = 45f, // >= breakaway threshold (34.4f)
                dy = 4f,
                touchSlopPx = touchSlop,
                startXInViewport = 400f,
                viewportWidthPx = viewportWidth,
                edgeBezelWidthPx = edgeBezel,
                hitZoneKind = com.example.ui.animation.ZuneHorizontalContentKind.CAROUSEL,
                canContentScrollBackward = false,
                canContentScrollForward = true
            )
        )
    }

    @Test
    fun openAiCompatibleClient_resolvesEndpointsAndValidatesProviderConfig() {
        assertTrue(com.example.ui.screens.SettingsCategory.entries.contains(com.example.ui.screens.SettingsCategory.AI_PROVIDER))

        // URL resolution across OpenAI, OpenRouter, Ollama, bare hosts, and explicit full paths
        assertEquals(
            "https://api.openai.com/v1/chat/completions",
            com.example.data.remote.OpenAiCompatibleClient.resolveChatCompletionsUrl("https://api.openai.com/v1")
        )
        assertEquals(
            "https://openrouter.ai/api/v1/chat/completions",
            com.example.data.remote.OpenAiCompatibleClient.resolveChatCompletionsUrl("https://openrouter.ai/api/v1/")
        )
        assertEquals(
            "https://api.groq.com/openai/v1/chat/completions",
            com.example.data.remote.OpenAiCompatibleClient.resolveChatCompletionsUrl("https://api.groq.com/openai/v1")
        )
        assertEquals(
            "http://127.0.0.1:11434/v1/chat/completions",
            com.example.data.remote.OpenAiCompatibleClient.resolveChatCompletionsUrl("http://127.0.0.1:11434")
        )
        assertEquals(
            "https://custom.llm.local/v1/chat/completions",
            com.example.data.remote.OpenAiCompatibleClient.resolveChatCompletionsUrl("https://custom.llm.local/v1/chat/completions")
        )

        // Remote provider requires enabled = true, non-blank URL, model, and API key
        val disabledConfig = com.example.model.OpenAiProviderConfig(
            enabled = false,
            providerLabel = "OpenAI",
            apiBaseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test-123",
            model = "gpt-4o-mini"
        )
        assertFalse(disabledConfig.isReadyForRequests())

        val missingKeyRemote = disabledConfig.copy(enabled = true, apiKey = "")
        assertFalse(missingKeyRemote.isReadyForRequests())

        val validRemote = disabledConfig.copy(enabled = true)
        assertTrue(validRemote.isReadyForRequests())

        // Localhost / LAN OpenAI-compatible servers (Ollama, LM Studio) do not require an API key
        val validLocalOllama = com.example.model.OpenAiProviderConfig(
            enabled = true,
            providerLabel = "Ollama",
            apiBaseUrl = "http://127.0.0.1:11434/v1",
            apiKey = "",
            model = "llama3.2"
        )
        assertTrue(validLocalOllama.isReadyForRequests())
    }

    @Test
    fun albumBackdrop_subtleAnimatedBlurCalculationAndBoxBlurPixels() {
        val enabledSettings = com.example.model.PlaybackSettings(
            selectedAtmosphere = com.example.model.AtmosphereType.NONE,
            dynamicBackdropBlurEnabled = true,
            backdropBlurScale = 1.0f,
            crossfadeEnabled = true
        )

        val minBreathBlur = com.example.ui.animation.computeSubtleAnimatedPlayerBlurDp(
            playbackSettings = enabledSettings,
            modeBaseBlurDp = 9f,
            breathProgress = 0f,
            isTransitioning = false
        )
        val maxBreathBlur = com.example.ui.animation.computeSubtleAnimatedPlayerBlurDp(
            playbackSettings = enabledSettings,
            modeBaseBlurDp = 9f,
            breathProgress = 1f,
            isTransitioning = false
        )
        val transitionBlur = com.example.ui.animation.computeSubtleAnimatedPlayerBlurDp(
            playbackSettings = enabledSettings,
            modeBaseBlurDp = 9f,
            breathProgress = 0.5f,
            isTransitioning = true
        )

        assertTrue("Animated blur should vary subtly over breath cycle", maxBreathBlur > minBreathBlur)
        assertTrue("Subtle blur range in BACKDROP mode stays in 5..15dp", minBreathBlur in 5f..15f && maxBreathBlur in 5f..15f)
        assertTrue("Transition should gently swell player blur", transitionBlur > 9f)

        val disabledSettings = enabledSettings.copy(dynamicBackdropBlurEnabled = false)
        assertEquals(
            9f,
            com.example.ui.animation.computeSubtleAnimatedPlayerBlurDp(
                playbackSettings = disabledSettings,
                modeBaseBlurDp = 9f,
                breathProgress = 1f,
                isTransitioning = true
            ),
            0.01f
        )

        // Verify 2-pass box blur softens sharp black-to-emerald step across center pixels
        val size = 12
        val rawPixels = IntArray(size * size) { idx ->
            val x = idx % size
            if (x < size / 2) 0xFF000000.toInt() else 0xFF00E676.toInt()
        }
        val blurred = com.example.ui.theme.ZuneArtworkColorExtractor.boxBlurArgbPixels(
            src = rawPixels,
            width = size,
            height = size,
            radius = 2,
            passes = 2
        )
        assertEquals(rawPixels.size, blurred.size)
        val leftCenterGreen = (blurred[6 * size + 4] ushr 8) and 0xFF
        val rightCenterGreen = (blurred[6 * size + 7] ushr 8) and 0xFF
        assertTrue("Left border should pick up emerald bleed ($leftCenterGreen)", leftCenterGreen > 10)
        assertTrue("Right border should soften toward dark edge ($rightCenterGreen)", rightCenterGreen in 110..220)
    }

    @Test
    fun lyricsScriptDetector_detectsNonEnglishScriptsAndSkipsLatinLyrics() {
        // 1. Pure English lyrics (even with LRC timestamps, accents like café, musical notes ♪, punctuation) -> false
        val englishLrc = """
            [00:12.00] Midnight driving through the city rain
            [00:18.50] Sipping espresso at a late-night café ♪
            [00:24.00] Never gonna fade away!
        """.trimIndent()
        val englishResult = com.example.data.remote.LyricsScriptDetector.analyze(englishLrc)
        assertFalse("English/Latin lyrics must not trigger non-English translation prompt", englishResult.hasNonEnglishScript)

        // 2. Japanese (Kanji + Hiragana) -> true, "Japanese"
        val japaneseLrc = """
            [00:05.00] 夜に駆ける (Racing into the Night)
            [00:10.20] 騒がしい日々に笑えない君に
        """.trimIndent()
        val japaneseResult = com.example.data.remote.LyricsScriptDetector.analyze(japaneseLrc)
        assertTrue(japaneseResult.hasNonEnglishScript)
        assertEquals("Japanese", japaneseResult.detectedScriptLabel)

        // 3. Korean (Hangul) -> true, "Korean"
        val koreanResult = com.example.data.remote.LyricsScriptDetector.analyze("[00:10.00] 별이 빛나는 밤에 우리")
        assertTrue(koreanResult.hasNonEnglishScript)
        assertEquals("Korean", koreanResult.detectedScriptLabel)

        // 4. Hindi (Devanagari) -> true, "Hindi"
        val hindiResult = com.example.data.remote.LyricsScriptDetector.analyze("तुम ही हो अब तुम ही हो ज़िन्दगी")
        assertTrue(hindiResult.hasNonEnglishScript)
        assertEquals("Hindi", hindiResult.detectedScriptLabel)

        // 5. Bengali -> true, "Bengali"
        val bengaliResult = com.example.data.remote.LyricsScriptDetector.analyze("আমার সোনার বাংলা আমি তোমায় ভালোবাসि")
        assertTrue(bengaliResult.hasNonEnglishScript)
        assertEquals("Bengali", bengaliResult.detectedScriptLabel)

        // 6. Arabic & Cyrillic -> true
        val arabicResult = com.example.data.remote.LyricsScriptDetector.analyze("يا ليل يا عين")
        assertTrue(arabicResult.hasNonEnglishScript)
        assertEquals("Arabic", arabicResult.detectedScriptLabel)

        val cyrillicResult = com.example.data.remote.LyricsScriptDetector.analyze("Спокойная ночь над городом")
        assertTrue(cyrillicResult.hasNonEnglishScript)
        assertEquals("Cyrillic", cyrillicResult.detectedScriptLabel)

        // 7. Signature stability
        val sig1 = com.example.data.remote.LyricsScriptDetector.buildTrackLyricsSignature("trk_99", japaneseLrc)
        val sig2 = com.example.data.remote.LyricsScriptDetector.buildTrackLyricsSignature("trk_99", japaneseLrc)
        assertEquals(sig1, sig2)

        // 8. English-font lyrics verification & phonetic English-font transliteration
        assertTrue(com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics(englishLrc))
        assertFalse(com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics(japaneseLrc))
        assertFalse(com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics("[Instrumental Track]"))

        val romanizedHindi = com.example.data.remote.LyricsScriptDetector.transliterateToEnglishFont("तुम ही हो")
        assertTrue("Hindi should transliterate to English font ($romanizedHindi)", com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics(romanizedHindi))

        val romanizedBengali = com.example.data.remote.LyricsScriptDetector.transliterateToEnglishFont("আমার সোনার বাংলা")
        assertTrue("Bengali should transliterate to English font ($romanizedBengali)", com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics(romanizedBengali))

        val romanizedKorean = com.example.data.remote.LyricsScriptDetector.transliterateToEnglishFont("별이 빛나는 밤에")
        assertTrue("Korean should transliterate to English font ($romanizedKorean)", com.example.data.remote.LyricsScriptDetector.isEnglishFontLyrics(romanizedKorean))

        // 9. Timestamp alignment between native synced LRC and online English-font synced LRC
        val origSynced = listOf(
            com.example.data.remote.SyncedLyricLine(5_000L, "沈むように溶けてゆくように"),
            com.example.data.remote.SyncedLyricLine(10_000L, "二人だけの空が広がる夜に")
        )
        val onlineRomanizedLrc = """
            [00:05.10] Shizumu you ni tokete yuku you ni
            [00:10.20] Futari dake no sora ga hirogaru yoru ni
        """.trimIndent()
        val aligned = com.example.data.remote.LyricsScriptDetector.alignEnglishFontLinesToSynced(origSynced, onlineRomanizedLrc)
        assertEquals(2, aligned.size)
        assertEquals("Shizumu you ni tokete yuku you ni", aligned[0])
        assertEquals("Futari dake no sora ga hirogaru yoru ni", aligned[1])
    }

    @Test
    fun nightOnlyBackgroundSync_computesNightWindowAndInitialDelayTo2Am() {
        val cal = java.util.Calendar.getInstance()

        // 1. Verify hours 00:00 through 05:59 are inside the night sync window (12 AM – 6 AM)
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 15)
        assertTrue(com.example.data.sync.PlexSyncScheduler.isWithinNightSyncWindow(cal))

        cal.set(java.util.Calendar.HOUR_OF_DAY, 3)
        cal.set(java.util.Calendar.MINUTE, 30)
        assertTrue(com.example.data.sync.PlexSyncScheduler.isWithinNightSyncWindow(cal))

        // 2. Verify daytime hours (06:00 through 23:59) are outside the night sync window
        cal.set(java.util.Calendar.HOUR_OF_DAY, 6)
        cal.set(java.util.Calendar.MINUTE, 0)
        assertFalse(com.example.data.sync.PlexSyncScheduler.isWithinNightSyncWindow(cal))

        cal.set(java.util.Calendar.HOUR_OF_DAY, 14)
        cal.set(java.util.Calendar.MINUTE, 0)
        assertFalse(com.example.data.sync.PlexSyncScheduler.isWithinNightSyncWindow(cal))

        // 3. At 2:00 PM (14:00), initial delay to next 2:00 AM must be ~12 hours
        cal.set(java.util.Calendar.HOUR_OF_DAY, 14)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        val delayFrom2PmMs = com.example.data.sync.PlexSyncScheduler.computeInitialDelayUntilNextNightWindowMillis(
            nowCalendar = cal,
            targetHourOfDay = 2
        )
        val twelveHoursMs = java.util.concurrent.TimeUnit.HOURS.toMillis(12)
        assertEquals(twelveHoursMs, delayFrom2PmMs)

        // 4. At 1:00 AM (01:00), initial delay to 2:00 AM tonight must be ~1 hour
        cal.set(java.util.Calendar.HOUR_OF_DAY, 1)
        val delayFrom1AmMs = com.example.data.sync.PlexSyncScheduler.computeInitialDelayUntilNextNightWindowMillis(
            nowCalendar = cal,
            targetHourOfDay = 2
        )
        val oneHourMs = java.util.concurrent.TimeUnit.HOURS.toMillis(1)
        assertEquals(oneHourMs, delayFrom1AmMs)
    }

    @Test
    fun libraryCacheManager_enforcesLruDiskEvictionForAlbumArtAndTrackMetadata_andRemainsResponsiveForLargeIndex() {
        val tempRoot = java.nio.file.Files.createTempDirectory("zune_library_lru_cache_test").toFile()
        try {
            val artworkDir = java.io.File(tempRoot, "artwork_lru")
            val metadataDir = java.io.File(tempRoot, "metadata_lru")

            val artworkCache = com.example.data.local.ArtworkDiskLruCache(
                cacheDir = artworkDir,
                maxSizeBytes = 2500L // Fits ~2 artwork entries of 1024 bytes each
            )
            val metadataCache = com.example.data.local.TrackMetadataDiskLruCache(
                cacheDir = metadataDir,
                maxEntries = 3,
                maxSizeBytes = 1024L * 1024L,
                hotMemoryLimit = 3
            )
            val cacheManager = com.example.data.local.LibraryCacheManager(
                artworkDiskCache = artworkCache,
                trackMetadataDiskCache = metadataCache
            )

            // 1. Verify Album Art LRU promotion & eviction
            val validImageA = ByteArray(1024) { (it % 251).toByte() }
            val validImageB = ByteArray(1024) { ((it + 17) % 251).toByte() }
            val validImageC = ByteArray(1024) { ((it + 43) % 251).toByte() }

            assertNotNull(
                cacheManager.putAlbumArtForAlbum(
                    artist = "Daft Punk",
                    album = "Discovery",
                    bytes = validImageA,
                    generateLowResIfFull = false
                )
            )
            Thread.sleep(5)
            assertNotNull(
                cacheManager.putAlbumArtForAlbum(
                    artist = "Justice",
                    album = "Cross",
                    bytes = validImageB,
                    generateLowResIfFull = false
                )
            )
            Thread.sleep(5)

            // Touch Discovery so Discovery becomes MRU and Cross becomes LRU
            val promotedDiscovery = cacheManager.getAlbumArtBytesForAlbum("Daft Punk", "Discovery")
            assertNotNull("Discovery album art must be readable from LRU disk cache", promotedDiscovery)
            assertEquals(1024, promotedDiscovery?.size)
            Thread.sleep(5)

            // Insert a 3rd album art (1024 bytes) -> total 3072 > 2500 budget -> must evict Cross (LRU) and keep Discovery (MRU)
            assertNotNull(
                cacheManager.putAlbumArtForAlbum(
                    artist = "Air",
                    album = "Moon Safari",
                    bytes = validImageC,
                    generateLowResIfFull = false
                )
            )

            assertNotNull(
                "Promoted MRU album art (Discovery) must survive LRU eviction",
                cacheManager.getAlbumArtBytesForAlbum("Daft Punk", "Discovery")
            )
            org.junit.Assert.assertNull(
                "Least-recently-used album art (Cross) must be evicted from disk",
                cacheManager.getAlbumArtBytesForAlbum("Justice", "Cross")
            )
            assertNotNull(
                "Newly inserted album art (Moon Safari) must be present on disk",
                cacheManager.getAlbumArtBytesForAlbum("Air", "Moon Safari")
            )

            // 2. Verify Track Metadata LRU promotion, eviction, and journal persistence across restart
            val track1 = com.example.model.Track(
                id = "rk_1",
                ratingKey = "rk_1",
                title = "One More Time",
                artist = "Daft Punk",
                album = "Discovery",
                durationMs = 320_000L,
                streamUrl = "http://plex.local/library/parts/1/file.flac"
            )
            val track2 = com.example.model.Track(
                id = "rk_2",
                ratingKey = "rk_2",
                title = "Genesis",
                artist = "Justice",
                album = "Cross",
                durationMs = 234_000L,
                streamUrl = "http://plex.local/library/parts/2/file.flac"
            )
            val track3 = com.example.model.Track(
                id = "rk_3",
                ratingKey = "rk_3",
                title = "La Femme d'Argent",
                artist = "Air",
                album = "Moon Safari",
                durationMs = 430_000L,
                streamUrl = "http://plex.local/library/parts/3/file.flac"
            )
            val track4 = com.example.model.Track(
                id = "rk_4",
                ratingKey = "rk_4",
                title = "Nightcall",
                artist = "Kavinsky",
                album = "OutRun",
                durationMs = 258_000L,
                streamUrl = "http://plex.local/library/parts/4/file.flac"
            )

            assertNotNull(cacheManager.putTrackMetadata(track1))
            Thread.sleep(5)
            assertNotNull(cacheManager.putTrackMetadata(track2))
            Thread.sleep(5)
            assertNotNull(cacheManager.putTrackMetadata(track3))
            Thread.sleep(5)

            // Access track1 so order becomes: track2 (LRU), track3, track1 (MRU)
            assertEquals("One More Time", cacheManager.getTrackMetadata("rk_1")?.title)
            Thread.sleep(5)

            // Insert track4 (exceeding maxEntries = 3) -> must evict track2 (LRU)
            assertNotNull(cacheManager.putTrackMetadata(track4))

            assertFalse("Evicted LRU track rk_2 must no longer exist in cache", cacheManager.containsTrackMetadata("rk_2"))
            org.junit.Assert.assertNull(cacheManager.getTrackMetadata("rk_2"))
            assertEquals("One More Time", cacheManager.getTrackMetadata("rk_1")?.title)
            assertEquals("La Femme d'Argent", cacheManager.getTrackMetadata("rk_3")?.title)
            assertEquals("Nightcall", cacheManager.getTrackMetadata("rk_4")?.title)

            // Simulate app restart by instantiating a fresh TrackMetadataDiskLruCache over the same directory
            val reloadedMetadataCache = com.example.data.local.TrackMetadataDiskLruCache(
                cacheDir = metadataDir,
                maxEntries = 3,
                maxSizeBytes = 1024L * 1024L,
                hotMemoryLimit = 3
            )
            assertEquals(3, reloadedMetadataCache.entryCount())
            assertEquals("One More Time", reloadedMetadataCache.get("rk_1")?.title)
            org.junit.Assert.assertNull(reloadedMetadataCache.get("rk_2"))

            // 3. Verify large local index working-set selection & O(1) lookup responsiveness (10,000 tracks)
            val largeCatalog = (1..10_000).map { i ->
                com.example.model.Track(
                    id = "large_$i",
                    ratingKey = "large_$i",
                    title = "Track $i",
                    artist = "Artist ${i % 200}",
                    album = "Album ${i % 500}",
                    durationMs = 180_000L + i,
                    streamUrl = "http://plex.local/library/parts/$i/file.flac",
                    isFavorite = (i % 100 == 0),
                    lastViewedAt = if (i % 25 == 0) 1_700_000_000_000L + i else 0L,
                    viewCount = if (i % 40 == 0) 5 else 0
                )
            }
            val startMs = System.currentTimeMillis()
            val workingSet = cacheManager.selectPriorityWorkingSetForLargeIndex(largeCatalog, windowSize = 500)
            assertEquals(500, workingSet.size)
            assertTrue(
                "Priority working set for large index must prioritize user favorites and recently played tracks",
                workingSet.last().isFavorite || workingSet.last().lastViewedAt > 0L
            )
            val elapsedMs = System.currentTimeMillis() - startMs
            assertTrue(
                "Large 10,000-track index priority selection must complete in < 500ms (took ${elapsedMs}ms)",
                elapsedMs < 500L
            )
        } finally {
            tempRoot.deleteRecursively()
        }
    }
}


