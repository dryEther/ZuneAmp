package com.example

import com.example.data.player.AndroidAutoBrowseTree
import com.example.data.player.AutoBrowseSnapshot
import com.example.data.player.QueueMutationHelper
import com.example.data.player.ReplayGainMode
import com.example.data.player.ReplayGainNormalizer
import com.example.data.player.ZuneMediaSessionService
import com.example.model.Album
import com.example.model.Artist
import com.example.model.Playlist
import com.example.model.QuickMix
import com.example.model.Track
import com.example.ui.components.ZuneAdaptiveLayoutInfo
import com.example.ui.components.ZuneWindowWidthClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EverydayListeningPolishTest {

    private fun sampleTrack(
        id: String,
        title: String = "Track $id",
        artist: String = "Artist A",
        album: String = "Album 1",
        parentRatingKey: String = "alb1",
        trackIndex: Int = 1,
        gainDb: Float? = null,
        albumGainDb: Float? = null,
        loudnessLufs: Float? = null,
        peakAmplitude: Float? = null
    ): Track = Track(
        id = id,
        ratingKey = id,
        parentRatingKey = parentRatingKey,
        title = title,
        artist = artist,
        album = album,
        durationMs = 210_000L,
        streamUrl = "https://plex.local/library/parts/$id/file.flac",
        trackIndex = trackIndex,
        gainDb = gainDb,
        albumGainDb = albumGainDb,
        loudnessLufs = loudnessLufs,
        peakAmplitude = peakAmplitude
    )

    // -------------------------------------------------------------------------
    // 1. Android Auto & MediaBrowser Hierarchy Tests
    // -------------------------------------------------------------------------

    @Test
    fun androidAutoRootExposesFourDrivingTabsAndResolvesNestedPlayback() {
        val t1 = sampleTrack("t1", title = "Night Drive", artist = "Kavinsky", album = "OutRun", parentRatingKey = "alb1", trackIndex = 1)
        val t2 = sampleTrack("t2", title = "Roadgame", artist = "Kavinsky", album = "OutRun", parentRatingKey = "alb1", trackIndex = 2)
        val t3 = sampleTrack("t3", title = "Resonance", artist = "HOME", album = "Odyssey", parentRatingKey = "alb2", trackIndex = 1)

        val album1 = Album(id = "alb1", ratingKey = "alb1", title = "OutRun", artist = "Kavinsky", year = 2013, trackCount = 2)
        val artist1 = Artist(id = "art1", ratingKey = "art1", name = "Kavinsky", albumCount = 1, trackCount = 2)
        val mix1 = QuickMix(
            id = "mix_highway",
            title = "Highway Synth",
            subtitle = "Late night cruise",
            colorPrimary = 0xFFEC008C,
            colorSecondary = 0xFFFF6600,
            tracks = listOf(t1, t3)
        )
        val playlist1 = Playlist(
            id = "pl_fav",
            title = "Roadtrip",
            description = "Best road songs",
            trackCount = 2,
            tracks = listOf(t3, t2)
        )

        val snapshot = AutoBrowseSnapshot(
            recentlyAddedAlbums = listOf(album1),
            recentlyAddedTracks = listOf(t1, t2, t3),
            quickMixes = listOf(mix1),
            playlists = listOf(playlist1),
            artists = listOf(artist1),
            allTracks = listOf(t1, t2, t3),
            currentTrack = t2,
            queue = listOf(t1, t2, t3)
        )

        val rootTabs = AndroidAutoBrowseTree.buildChildren(ZuneMediaSessionService.MEDIA_ROOT_ID, snapshot)
        assertEquals(4, rootTabs.size)
        assertEquals(
            listOf(
                AndroidAutoBrowseTree.TAB_RECENTLY_ADDED,
                AndroidAutoBrowseTree.TAB_QUICK_MIXES,
                AndroidAutoBrowseTree.TAB_PLAYLISTS,
                AndroidAutoBrowseTree.TAB_ARTISTS
            ),
            rootTabs.map { it.mediaId }
        )
        assertTrue(rootTabs.all { it.isBrowsable && !it.isPlayable })

        // Recent root resumes active track
        val recentResume = AndroidAutoBrowseTree.buildChildren(ZuneMediaSessionService.MEDIA_RECENT_ROOT_ID, snapshot)
        assertEquals(1, recentResume.size)
        assertEquals("Roadgame", recentResume.first().title)
        assertTrue(recentResume.first().isPlayable)

        // Recently Added -> Album -> Track resolution
        val recentAlbums = AndroidAutoBrowseTree.buildChildren(AndroidAutoBrowseTree.TAB_RECENTLY_ADDED, snapshot)
        assertEquals(1, recentAlbums.size)
        assertEquals("${AndroidAutoBrowseTree.PREFIX_ALBUM}alb1", recentAlbums.first().mediaId)

        val albumChildren = AndroidAutoBrowseTree.buildChildren("${AndroidAutoBrowseTree.PREFIX_ALBUM}alb1", snapshot)
        assertEquals(listOf("Night Drive", "Roadgame"), albumChildren.map { it.title })

        val albumTrackResolution = AndroidAutoBrowseTree.resolvePlayRequest(albumChildren[1].mediaId, snapshot)
        assertNotNull(albumTrackResolution)
        assertEquals("t2", albumTrackResolution!!.startTrack.id)
        assertEquals(listOf("t1", "t2"), albumTrackResolution.queue.map { it.id })

        // Quick Mixes resolution
        val mixNodes = AndroidAutoBrowseTree.buildChildren(AndroidAutoBrowseTree.TAB_QUICK_MIXES, snapshot)
        assertEquals(1, mixNodes.size)
        val mixResolution = AndroidAutoBrowseTree.resolvePlayRequest(mixNodes.first().mediaId, snapshot)
        assertNotNull(mixResolution)
        assertEquals("t1", mixResolution!!.startTrack.id)
        assertEquals(listOf("t1", "t3"), mixResolution.queue.map { it.id })

        // Playlists -> Track resolution
        val playlistTracks = AndroidAutoBrowseTree.buildChildren("${AndroidAutoBrowseTree.PREFIX_PLAYLIST}pl_fav", snapshot)
        assertEquals(2, playlistTracks.size)
        val playlistTrackRes = AndroidAutoBrowseTree.resolvePlayRequest(playlistTracks[1].mediaId, snapshot)
        assertNotNull(playlistTrackRes)
        assertEquals("t2", playlistTrackRes!!.startTrack.id)
        assertEquals(listOf("t3", "t2"), playlistTrackRes.queue.map { it.id })

        // Artists -> Artist tracks resolution
        val artistTracks = AndroidAutoBrowseTree.buildChildren("${AndroidAutoBrowseTree.PREFIX_ARTIST}art1", snapshot)
        assertEquals(2, artistTracks.size)
        val artistRes = AndroidAutoBrowseTree.resolvePlayRequest("${AndroidAutoBrowseTree.PREFIX_ARTIST}art1", snapshot)
        assertNotNull(artistRes)
        assertEquals("t1", artistRes!!.startTrack.id)
        assertEquals(2, artistRes.queue.size)
    }

    // -------------------------------------------------------------------------
    // 2. ReplayGain & Automatic Bit-Perfect Bypass Tests
    // -------------------------------------------------------------------------

    @Test
    fun replayGainStrictlyBypassedInBitPerfectMode() {
        val loudTrack = sampleTrack("t_loud", gainDb = -6.5f, albumGainDb = -5.2f, peakAmplitude = 0.99f)

        val eval = ReplayGainNormalizer.evaluate(
            track = loudTrack,
            mode = ReplayGainMode.TRACK,
            isBitPerfectActive = true
        )

        assertEquals(0f, eval.gainDb, 0.0001f)
        assertEquals(1.0, eval.gainLinear, 0.000001)
        assertFalse(eval.isActive)
        assertTrue(eval.bypassedByBitPerfect)
        assertTrue(eval.summaryLabel.contains("Bit-Perfect"))
    }

    @Test
    fun replayGainAppliesTrackAlbumLufsFallbackClampingAndTruePeakProtection() {
        val multiTagged = sampleTrack("t_tags", gainDb = -4.0f, albumGainDb = -2.0f, peakAmplitude = 0.85f)

        val offEval = ReplayGainNormalizer.evaluate(multiTagged, ReplayGainMode.OFF, isBitPerfectActive = false)
        assertFalse(offEval.isActive)
        assertEquals(1.0, offEval.gainLinear, 0.0001)

        val trackEval = ReplayGainNormalizer.evaluate(multiTagged, ReplayGainMode.TRACK, isBitPerfectActive = false)
        assertTrue(trackEval.isActive)
        assertEquals(-4.0f, trackEval.gainDb, 0.01f)
        assertEquals(ReplayGainNormalizer.dbToLinear(-4.0f), trackEval.gainLinear, 0.001)

        val albumEval = ReplayGainNormalizer.evaluate(multiTagged, ReplayGainMode.ALBUM, isBitPerfectActive = false)
        assertTrue(albumEval.isActive)
        assertEquals(-2.0f, albumEval.gainDb, 0.01f)

        // LUFS fallback when gain tags are absent (-18.0 - (-12.0) = -6.0 dB)
        val lufsOnlyTrack = sampleTrack("t_lufs", loudnessLufs = -12.0f)
        val lufsEval = ReplayGainNormalizer.evaluate(lufsOnlyTrack, ReplayGainMode.TRACK, isBitPerfectActive = false)
        assertTrue(lufsEval.isActive)
        assertEquals(-6.0f, lufsEval.gainDb, 0.01f)

        // Clamping extreme negative gain to -12.0 dB
        val extremeLoudTrack = sampleTrack("t_extreme", gainDb = -22.0f)
        val clampedEval = ReplayGainNormalizer.evaluate(extremeLoudTrack, ReplayGainMode.TRACK, isBitPerfectActive = false)
        assertEquals(ReplayGainNormalizer.MIN_GAIN_DB, clampedEval.gainDb, 0.01f)

        // True-peak anti-clipping guard when boosting a quiet track that has a high peak
        val highPeakQuietTrack = sampleTrack("t_peak", gainDb = 5.5f, peakAmplitude = 0.90f)
        val protectedEval = ReplayGainNormalizer.evaluate(highPeakQuietTrack, ReplayGainMode.TRACK, isBitPerfectActive = false)
        assertTrue(protectedEval.isActive)
        assertTrue(protectedEval.gainLinear * 0.90 <= ReplayGainNormalizer.TRUE_PEAK_CEILING + 0.001)
    }

    // -------------------------------------------------------------------------
    // 3. Queue Mutation & Drag-to-Reorder Tests
    // -------------------------------------------------------------------------

    @Test
    fun queueMutationHandlesPlayNextAppendReorderAndSafeRemoval() {
        val t1 = sampleTrack("1")
        val t2 = sampleTrack("2")
        val t3 = sampleTrack("3")
        val t4 = sampleTrack("4")
        val t5 = sampleTrack("5")

        // Play Next inserts right after active index (1 -> inserted at 2)
        val afterPlayNext = QueueMutationHelper.insertPlayNext(listOf(t1, t2, t3), currentIndex = 1, track = t4)
        assertTrue(afterPlayNext.didChange)
        assertEquals(1, afterPlayNext.queueIndex)
        assertEquals(listOf("1", "2", "4", "3"), afterPlayNext.queue.map { it.id })

        // Append adds to end without changing active index
        val afterAppend = QueueMutationHelper.appendToQueue(afterPlayNext.queue, afterPlayNext.queueIndex, listOf(t5))
        assertTrue(afterAppend.didChange)
        assertEquals(1, afterAppend.queueIndex)
        assertEquals(listOf("1", "2", "4", "3", "5"), afterAppend.queue.map { it.id })

        // Move active item (index 1 -> index 3) keeps active pointer tracking track "2"
        val movedActive = QueueMutationHelper.moveItem(afterAppend.queue, currentIndex = 1, fromIndex = 1, toIndex = 3)
        assertTrue(movedActive.didChange)
        assertEquals(3, movedActive.queueIndex)
        assertEquals("2", movedActive.queue[movedActive.queueIndex].id)

        // Move an item from after active (index 4) to before active (index 0) shifts active index +1
        val movedAfterToBefore = QueueMutationHelper.moveItem(movedActive.queue, currentIndex = 3, fromIndex = 4, toIndex = 0)
        assertTrue(movedAfterToBefore.didChange)
        assertEquals(4, movedAfterToBefore.queueIndex)
        assertEquals("2", movedAfterToBefore.queue[movedAfterToBefore.queueIndex].id)

        // Move an item from before active (index 0) to index 4 shifts active index -1
        val movedBeforeToAfter = QueueMutationHelper.moveItem(movedAfterToBefore.queue, currentIndex = 4, fromIndex = 0, toIndex = 4)
        assertTrue(movedBeforeToAfter.didChange)
        assertEquals(3, movedBeforeToAfter.queueIndex)
        assertEquals("2", movedBeforeToAfter.queue[movedBeforeToAfter.queueIndex].id)

        // Removing the currently playing track is refused so playback is never disrupted
        val refusedRemove = QueueMutationHelper.removeItem(movedBeforeToAfter.queue, currentIndex = 3, indexToRemove = 3)
        assertFalse(refusedRemove.didChange)
        assertEquals(movedBeforeToAfter.queue.size, refusedRemove.queue.size)

        // Removing a track before the active track shifts currentIndex down by 1
        val removedBefore = QueueMutationHelper.removeItem(movedBeforeToAfter.queue, currentIndex = 3, indexToRemove = 1)
        assertTrue(removedBefore.didChange)
        assertEquals(2, removedBefore.queueIndex)
        assertEquals("2", removedBefore.queue[removedBefore.queueIndex].id)
    }

    // -------------------------------------------------------------------------
    // 4. Adaptive Tablet, Foldable & DAP Layout Breakpoint Tests
    // -------------------------------------------------------------------------

    @Test
    fun adaptiveLayoutBreakpointsMatchPhoneFoldableDapAndTabletProfiles() {
        val phonePortrait = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 390f, heightDp = 844f)
        assertEquals(ZuneWindowWidthClass.COMPACT, phonePortrait.widthClass)
        assertFalse(phonePortrait.useNavigationRail)
        assertFalse(phonePortrait.useTwoPaneListDetail)
        assertFalse(phonePortrait.useWidescreenNowPlaying)
        assertEquals(2, phonePortrait.recommendedGridColumns)

        val landscapeDap = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 680f, heightDp = 400f)
        assertEquals(ZuneWindowWidthClass.MEDIUM, landscapeDap.widthClass)
        assertFalse(landscapeDap.useNavigationRail)
        assertTrue(landscapeDap.useTwoPaneListDetail)
        assertTrue(landscapeDap.useWidescreenNowPlaying)

        val unfoldedFoldable = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 760f, heightDp = 820f)
        assertEquals(ZuneWindowWidthClass.MEDIUM, unfoldedFoldable.widthClass)
        assertFalse(unfoldedFoldable.useNavigationRail)
        assertTrue(unfoldedFoldable.useTwoPaneListDetail)
        assertTrue(unfoldedFoldable.useWidescreenNowPlaying)
        assertEquals(3, unfoldedFoldable.recommendedGridColumns)

        val tabletLandscape = ZuneAdaptiveLayoutInfo.fromDimensionsDp(widthDp = 1120f, heightDp = 760f)
        assertEquals(ZuneWindowWidthClass.EXPANDED, tabletLandscape.widthClass)
        assertTrue(tabletLandscape.useNavigationRail)
        assertTrue(tabletLandscape.useTwoPaneListDetail)
        assertTrue(tabletLandscape.useWidescreenNowPlaying)
        assertEquals(4, tabletLandscape.recommendedGridColumns)
        assertEquals(1.0f, tabletLandscape.listPaneWeight + tabletLandscape.detailPaneWeight, 0.0001f)
    }

    @Test
    fun androidAutoResolveReturnsNullForUnknownId() {
        val emptySnapshot = AutoBrowseSnapshot()
        assertNull(AndroidAutoBrowseTree.resolvePlayRequest("auto_mix:nonexistent", emptySnapshot))
    }
}
