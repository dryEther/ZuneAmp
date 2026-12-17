package com.example

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.example.data.sync.PlexLibrarySyncWorker
import com.example.data.sync.PlexSyncScheduler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    kotlinx.coroutines.runBlocking {
      dao.clearAllIndexedTracks()
      dao.clearAllIndexedAlbums()
      dao.clearAllIndexedArtists()
      dao.clearCachedRecentlyPlayed()
      dao.deactivateAllServers()
    }
    val config = Configuration.Builder()
      .setMinimumLoggingLevel(android.util.Log.DEBUG)
      .setExecutor(SynchronousExecutor())
      .build()
    WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
  }

  @Test
  fun `read string from context`() {
    val appName = context.getString(R.string.app_name)
    assertEquals("ZuneAmp", appName)
  }

  @Test
  fun `schedule periodic and immediate WorkManager sync jobs`() {
    PlexSyncScheduler.schedulePeriodicBackgroundSync(context)
    PlexSyncScheduler.enqueueImmediateSync(
      context = context,
      serverId = "srv_test_immediate",
      serverUrl = "http://192.168.1.50:32400",
      token = "token_xyz",
      sections = "1",
      clearPreviousIndex = false
    )
    val workManager = WorkManager.getInstance(context)
    val periodicInfos = workManager
      .getWorkInfosForUniqueWork(PlexSyncScheduler.UNIQUE_PERIODIC_SYNC_WORK)
      .get()
    assertTrue(periodicInfos.isNotEmpty())
    assertTrue(
      periodicInfos.first().state == WorkInfo.State.ENQUEUED ||
        periodicInfos.first().state == WorkInfo.State.RUNNING
    )

    val immediateInfos = workManager
      .getWorkInfosForUniqueWork(PlexSyncScheduler.UNIQUE_IMMEDIATE_SYNC_WORK)
      .get()
    assertTrue("Immediate sync work should be enqueued without IllegalArgumentException", immediateInfos.isNotEmpty())
  }

  @Test
  fun presyncedData_loadsAcrossSectionMismatchesAndSurvivesFailedResync() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val storage = com.example.data.local.PlexServerStorage(context)
    storage.clearAll()

    val serverId = "srv_presynced_home"
    dao.clearTracksForServer(serverId)
    dao.clearAlbumsForServer(serverId)
    dao.clearArtistsForServer(serverId)

    // Configure server with default section "1", while presynced tracks live in section "3"
    val serverEntity = com.example.data.local.PlexServerEntity(
      id = serverId,
      name = "Presynced Home Server",
      serverUrl = "http://127.0.0.1:1", // unreachable port to simulate offline/unreachable resync
      token = "tok_presync",
      selectedSectionIds = "1",
      availableSectionsJson = "[{\"id\":\"3\",\"title\":\"Music\"}]",
      isActive = true,
      backgroundSyncEnabled = true,
      lastSyncedAt = 1_700_000_000_000L
    )
    storage.saveServer(serverEntity)
    storage.setActiveServerId(serverId)
    dao.deactivateAllServers()
    dao.upsertServer(serverEntity)

    val presyncedTracks = listOf(
      com.example.data.local.IndexedTrackEntity(
        serverId = serverId,
        ratingKey = "pre_trk_101",
        sectionId = "3",
        parentRatingKey = "pre_alb_10",
        title = "Midnight City",
        artist = "M83",
        album = "Hurry Up, We're Dreaming",
        durationMs = 243_000L,
        streamUrl = "http://192.168.1.50:32400/library/parts/101/file.flac?X-Plex-Token=tok_presync",
        thumbUrl = "http://192.168.1.50:32400/library/metadata/10/thumb",
        artistThumbUrl = "http://192.168.1.50:32400/library/metadata/1/thumb",
        year = 2011,
        genre = "Synthpop",
        bitrate = "FLAC • 1050kbps",
        format = "Lossless",
        trackIndex = 1,
        addedAt = 5000L,
        lastViewedAt = 8000L,
        viewCount = 4
      ),
      com.example.data.local.IndexedTrackEntity(
        serverId = serverId,
        ratingKey = "pre_trk_102",
        sectionId = "3",
        parentRatingKey = "pre_alb_10",
        title = "Wait",
        artist = "M83",
        album = "Hurry Up, We're Dreaming",
        durationMs = 343_000L,
        streamUrl = "http://192.168.1.50:32400/library/parts/102/file.flac?X-Plex-Token=tok_presync",
        thumbUrl = "http://192.168.1.50:32400/library/metadata/10/thumb",
        artistThumbUrl = "http://192.168.1.50:32400/library/metadata/1/thumb",
        year = 2011,
        genre = "Synthpop",
        bitrate = "FLAC • 990kbps",
        format = "Lossless",
        trackIndex = 2,
        addedAt = 5100L,
        lastViewedAt = 0L,
        viewCount = 0
      )
    )
    dao.upsertIndexedTracks(presyncedTracks)
    dao.backfillAlbumsFromTracks(serverId)
    dao.backfillArtistsFromTracks(serverId)

    // 1. Verify distinct section discovery heals section mismatch ("1" -> "3")
    val distinctSections = dao.getDistinctTrackSectionIdsForServer(serverId)
    assertEquals(listOf("3"), distinctSections)

    // 2. Verify performServerSync with clearPreviousIndex = true does NOT wipe presynced tracks when server is unreachable
    val syncOutcome = PlexLibrarySyncWorker.performServerSync(
      dao = dao,
      serverStorage = storage,
      plexClient = com.example.data.remote.PlexApiClient(),
      serverIdInput = serverId,
      serverUrlInput = "http://127.0.0.1:1",
      tokenInput = "tok_presync",
      sectionsInput = "3",
      clearPreviousIndex = true
    )
    assertFalse(syncOutcome.success)
    assertEquals("Presynced tracks must be preserved when resync fails", 2, dao.getTrackCountForServer(serverId))
    assertEquals(1, dao.getAlbumsCountForServer(serverId))
    assertEquals(1, dao.getArtistsCountForServer(serverId))

    // 3. Verify all-indexed fallback queries return presynced catalog even if queried with a different server/section
    val fallbackTracks = dao.getAllIndexedTracksDelta(limit = 50, offset = 0)
    val fallbackAlbums = dao.getAllIndexedAlbumsDelta(limit = 50, offset = 0)
    val fallbackArtists = dao.getAllIndexedArtistsDelta(limit = 50, offset = 0)
    assertTrue(fallbackTracks.any { it.ratingKey == "pre_trk_101" })
    assertTrue(fallbackAlbums.any { it.title == "Hurry Up, We're Dreaming" })
    assertTrue(fallbackArtists.any { it.name == "M83" })
  }

  @Test
  fun `PlexLibrarySyncWorker skips cleanly when unconfigured`() = runBlocking {
    val worker = TestListenableWorkerBuilder<PlexLibrarySyncWorker>(context)
      .build()

    val result = worker.doWork()
    assertTrue(result is ListenableWorker.Result.Success)
  }

  @Test
  fun `MusicPlayerManager flac streams directly without forcing universal transcode`() {
    val flacTrack = com.example.model.Track(
      id = "12345",
      ratingKey = "12345",
      title = "Test Lossless Song",
      artist = "Audiophile Artist",
      album = "Hi-Res Album",
      durationMs = 240000L,
      streamUrl = "http://192.168.1.100:32400/library/parts/999/file.flac?X-Plex-Token=token123",
      bitrate = "FLAC • 1411kbps"
    )
    val player = com.example.data.player.MusicPlayerManager(context)
    player.updatePlaybackSettings(com.example.model.PlaybackSettings(bitPerfectStreamingEnabled = true))
    val resolvedUrl = player.getPlayableUrl(flacTrack)

    assertFalse("FLAC track should stream directly, not forced into transcode", resolvedUrl.contains("/music/:/transcode/"))
    assertTrue("Resolved URL should preserve direct library parts stream", resolvedUrl.contains("/library/parts/999/file.flac"))
    assertTrue("Resolved URL should include token", resolvedUrl.contains("X-Plex-Token=token123"))

    // Emergency transcode fallback should still be constructible if needed
    val fallbackTranscode = player.buildUniversalTranscodeUrl(flacTrack)
    assertNotNull(fallbackTranscode)
    assertTrue("Fallback transcode should point to universal transcode endpoint", fallbackTranscode!!.contains("/music/:/transcode/universal/start.mp3"))
    assertTrue("Fallback transcode should preserve path with ratingKey", fallbackTranscode.contains("path=%2Flibrary%2Fmetadata%2F12345"))
  }

  @Test
  fun `MusicPlayerManager sanitizes stream URLs without double-encoding and encodes parentheses`() {
    val player = com.example.data.player.MusicPlayerManager(context)
    val rawWithSpaces = "http://192.168.1.100:32400/library/parts/999/1234/01 - Na Bola Kotha (Reprise).mp3?X-Plex-Token=token123"
    val sanitized = player.sanitizeStreamUrl(rawWithSpaces)
    assertTrue("Should encode spaces as %20", sanitized.contains("%20"))
    assertTrue("Should contain Reprise", sanitized.contains("(Reprise)") || sanitized.contains("%28Reprise%29"))
    assertFalse("Should not double-encode %20 to %2520", sanitized.contains("%2520"))
    assertTrue("Should preserve token", sanitized.contains("X-Plex-Token=token123"))

    val alreadyEncoded = "http://192.168.1.100:32400/library/parts/999/1234/01%20-%20Na%20Bola%20Kotha.mp3?X-Plex-Token=token123"
    val sanitizedAlreadyEncoded = player.sanitizeStreamUrl(alreadyEncoded)
    assertFalse("Should not double-encode already-encoded URL", sanitizedAlreadyEncoded.contains("%2520"))
  }

  @Test
  fun `MusicPlayerManager togglePlayPause does not throw in idle or preparing states`() {
    val player = com.example.data.player.MusicPlayerManager(context)
    // Toggling play/pause with no track loaded is a safe no-op and does not crash
    player.togglePlayPause()
    assertFalse(player.playbackState.value.isPlaying)
  }

  @Test
  fun `MusicPlayerManager direct mp3 does not force transcode`() {
    val mp3Track = com.example.model.Track(
      id = "55555",
      ratingKey = "55555",
      title = "Standard MP3 Song",
      artist = "Pop Artist",
      album = "Pop Album",
      durationMs = 180000L,
      streamUrl = "http://192.168.1.100:32400/library/parts/888/file.mp3?X-Plex-Token=token123",
      bitrate = "MP3 • 320kbps",
      format = "MP3"
    )
    val player = com.example.data.player.MusicPlayerManager(context)
    player.updatePlaybackSettings(com.example.model.PlaybackSettings(bitPerfectStreamingEnabled = true))
    val resolvedUrl = player.getPlayableUrl(mp3Track)

    assertFalse("MP3 should not be forced into universal transcode", resolvedUrl.contains("/music/:/transcode/"))
    assertTrue("MP3 should stream directly from library parts", resolvedUrl.contains("/library/parts/888/file.mp3"))
  }

  @Test
  fun `PlexDao clearTranscodeStreamUrls cleanses legacy transcode URLs`() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()

    val legacyTranscodeTrack = com.example.data.local.IndexedTrackEntity(
      serverId = "srv_test",
      ratingKey = "9991",
      sectionId = "1",
      parentRatingKey = "alb_1",
      title = "Na Bola Kotha (Reprise)",
      artist = "Test Artist",
      album = "Test Album",
      durationMs = 180000L,
      streamUrl = "http://192.168.1.50:32400/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2F9991",
      thumbUrl = "",
      artistThumbUrl = "",
      year = 2024,
      genre = "Music",
      bitrate = "FLAC • 320kbps",
      format = "Lossless",
      trackIndex = 1
    )

    dao.upsertIndexedTracks(listOf(legacyTranscodeTrack))

    // Clear legacy transcode URLs
    dao.clearTranscodeStreamUrls()

    val tracks = dao.getTracksDelta("srv_test", listOf("1"), 10, 0)
    val cleansed = tracks.find { it.ratingKey == "9991" }
    assertNotNull(cleansed)
    assertEquals("", cleansed?.streamUrl)

    // Update with resolved direct stream URL
    val directUrl = "http://192.168.1.50:32400/library/parts/555/01%20Na%20Bola%20Kotha.mp3?X-Plex-Token=token"
    dao.updateTrackStreamUrl("9991", directUrl)

    val updatedTracks = dao.getTracksDelta("srv_test", listOf("1"), 10, 0)
    val updated = updatedTracks.find { it.ratingKey == "9991" }
    assertEquals(directUrl, updated?.streamUrl)
  }

  @Test
  fun `PlexServerStorage persists connected servers across app sessions`() {
    val storage = com.example.data.local.PlexServerStorage(context)
    storage.clearAll()

    val testServer = com.example.data.local.PlexServerEntity(
      id = "srv_home_plex",
      name = "Home Plex Server",
      serverUrl = "http://192.168.1.50:32400",
      token = "token_abc123",
      selectedSectionIds = "1,2",
      availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"},{\"id\":\"2\",\"title\":\"FLAC\"}]",
      isActive = true,
      backgroundSyncEnabled = true
    )

    // Save connection in App Data
    storage.saveServer(testServer)

    // Simulate new app session with a new storage instance reading persistent App Data
    val newSessionStorage = com.example.data.local.PlexServerStorage(context)
    val restoredServers = newSessionStorage.getAllServers()
    val restoredActive = newSessionStorage.getActiveServer()

    assertEquals(1, restoredServers.size)
    assertNotNull(restoredActive)
    assertEquals("srv_home_plex", restoredActive?.id)
    assertEquals("Home Plex Server", restoredActive?.name)
    assertEquals("http://192.168.1.50:32400", restoredActive?.serverUrl)
    assertEquals("token_abc123", restoredActive?.token)
    assertTrue(restoredActive?.isActive == true)

    // Verify server is retained until explicitly removed
    newSessionStorage.removeServer("srv_home_plex")
    assertTrue(newSessionStorage.getAllServers().isEmpty())
    assertEquals(null, newSessionStorage.getActiveServer())
  }

  @Test
  fun `ZunePivotHapticController dispatches subtle haptic triggers on pivot transitions`() {
    val recordedEvents = mutableListOf<Pair<com.example.ui.animation.ZunePivotHapticEvent, Int>>()
    val controller = com.example.ui.animation.ZunePivotHapticController(
      view = android.view.View(context),
      composeHaptics = null,
      onHapticTriggered = { event, pageIndex ->
        recordedEvents.add(event to pageIndex)
      }
    )

    controller.performSwipeThresholdTick(1)
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.SWIPE_THRESHOLD_TICK, controller.lastEvent)

    controller.performPivotSettledConfirm(1)
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.PIVOT_SETTLED_CONFIRM, controller.lastEvent)

    controller.performHeaderTap(3)
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.HEADER_TAP, controller.lastEvent)

    assertEquals(3, controller.totalTriggerCount)
    assertEquals(3, recordedEvents.size)
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.SWIPE_THRESHOLD_TICK to 1, recordedEvents[0])
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.PIVOT_SETTLED_CONFIRM to 1, recordedEvents[1])
    assertEquals(com.example.ui.animation.ZunePivotHapticEvent.HEADER_TAP to 3, recordedEvents[2])
  }

  @Test
  fun `PlaybackSettingsStorage persists crossfade and atmosphere settings`() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)
    val customSettings = com.example.model.PlaybackSettings(
      crossfadeEnabled = true,
      crossfadeDurationSeconds = 8,
      selectedAtmosphere = com.example.model.AtmosphereType.RAINING,
      atmosphereVolume = 0.55f,
      dynamicEffectsEnabled = true
    )

    storage.saveSettings(customSettings)

    val restored = com.example.data.local.PlaybackSettingsStorage(context).getSettings()
    assertTrue(restored.crossfadeEnabled)
    assertEquals(8, restored.crossfadeDurationSeconds)
    assertEquals(com.example.model.AtmosphereType.RAINING, restored.selectedAtmosphere)
    assertEquals(0.55f, restored.atmosphereVolume, 0.01f)
    assertTrue(restored.dynamicEffectsEnabled)
  }

  @Test
  fun `Room SQLite backfills albums and artists from indexed tracks when only songs are present`() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()

    dao.clearTracksForServer("srv_backfill")
    dao.clearAlbumsForServer("srv_backfill")
    dao.clearArtistsForServer("srv_backfill")

    val sampleTracks = listOf(
      com.example.data.local.IndexedTrackEntity(
        serverId = "srv_backfill",
        ratingKey = "trk_1",
        sectionId = "2",
        parentRatingKey = "alb_100",
        title = "Na Bola Kotha (Reprise)",
        artist = "Anupam Roy",
        album = "Baishe Srabon",
        durationMs = 240000L,
        streamUrl = "http://plex:32400/library/parts/1/file.mp3?X-Plex-Token=abc",
        thumbUrl = "http://plex:32400/library/metadata/100/thumb?X-Plex-Token=abc",
        artistThumbUrl = "http://plex:32400/library/metadata/10/thumb?X-Plex-Token=abc",
        year = 2011,
        genre = "Soundtrack",
        bitrate = "320kbps",
        format = "MP3",
        trackIndex = 1
      ),
      com.example.data.local.IndexedTrackEntity(
        serverId = "srv_backfill",
        ratingKey = "trk_2",
        sectionId = "2",
        parentRatingKey = "alb_100",
        title = "Gobhire Jao",
        artist = "Anupam Roy",
        album = "Baishe Srabon",
        durationMs = 260000L,
        streamUrl = "http://plex:32400/library/parts/2/file.mp3?X-Plex-Token=abc",
        thumbUrl = "http://plex:32400/library/metadata/100/thumb?X-Plex-Token=abc",
        artistThumbUrl = "http://plex:32400/library/metadata/10/thumb?X-Plex-Token=abc",
        year = 2011,
        genre = "Soundtrack",
        bitrate = "320kbps",
        format = "MP3",
        trackIndex = 2
      ),
      com.example.data.local.IndexedTrackEntity(
        serverId = "srv_backfill",
        ratingKey = "trk_3",
        sectionId = "2",
        parentRatingKey = "alb_200",
        title = "Bojhena Shey Bojhena",
        artist = "Arijit Singh",
        album = "Bojhena Shey Bojhena",
        durationMs = 285000L,
        streamUrl = "http://plex:32400/library/parts/3/file.mp3?X-Plex-Token=abc",
        thumbUrl = "http://plex:32400/library/metadata/200/thumb?X-Plex-Token=abc",
        artistThumbUrl = "http://plex:32400/library/metadata/20/thumb?X-Plex-Token=abc",
        year = 2012,
        genre = "Soundtrack",
        bitrate = "320kbps",
        format = "MP3",
        trackIndex = 1
      )
    )

    dao.upsertIndexedTracks(sampleTracks)

    // Backfill albums and artists directly from indexed_tracks
    dao.backfillAlbumsFromTracks("srv_backfill")
    dao.backfillArtistsFromTracks("srv_backfill")

    val albums = dao.getAlbumsDeltaForServer("srv_backfill", limit = 100, offset = 0)
    val artists = dao.getArtistsDeltaForServer("srv_backfill", limit = 100, offset = 0)

    assertEquals(2, albums.size)
    assertEquals("Baishe Srabon", albums[0].title)
    assertEquals(2, albums[0].trackCount)
    assertEquals(2, artists.size)
    assertEquals("Anupam Roy", artists[0].name)
    assertEquals("Arijit Singh", artists[1].name)
  }

  @Test
  fun playbackSettings_dynamicAtmosphereBackdropBlurAdaptsToAtmosphereAndPersists() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)

    // 1. Default NONE atmosphere has 0dp base blur in BACKDROP mode
    val noneSettings = com.example.model.PlaybackSettings(
      selectedAtmosphere = com.example.model.AtmosphereType.NONE,
      dynamicBackdropBlurEnabled = true,
      backdropBlurScale = 1.0f
    )
    assertEquals(0f, noneSettings.computeTargetBackdropBlurDp(isTransitioning = false, modeBlurBonusDp = 0f), 0.01f)
    assertEquals(10f, noneSettings.computeTargetBackdropBlurDp(isTransitioning = false, modeBlurBonusDp = 10f), 0.01f)

    // 2. RAINING atmosphere applies dynamic Rain Mist Gaussian blur that increases with volume and transitions
    val rainLowVol = com.example.model.PlaybackSettings(
      selectedAtmosphere = com.example.model.AtmosphereType.RAINING,
      atmosphereVolume = 0.2f,
      dynamicBackdropBlurEnabled = true,
      backdropBlurScale = 1.0f
    )
    val rainHighVol = rainLowVol.copy(atmosphereVolume = 0.9f)
    val lowBlur = rainLowVol.computeTargetBackdropBlurDp(isTransitioning = false, modeBlurBonusDp = 0f, wavePhase = 0f)
    val highBlur = rainHighVol.computeTargetBackdropBlurDp(isTransitioning = false, modeBlurBonusDp = 0f, wavePhase = 0f)
    val transitionBlur = rainHighVol.computeTargetBackdropBlurDp(isTransitioning = true, modeBlurBonusDp = 0f, wavePhase = 0f)

    assertTrue("Rain atmosphere should produce positive Gaussian blur", lowBlur > 5f)
    assertTrue("Higher atmosphere volume should deepen backdrop Gaussian blur", highBlur > lowBlur)
    assertTrue("Track transition should swell backdrop Gaussian blur", transitionBlur > highBlur)

    // 3. Disabling dynamic backdrop blur returns 0dp in BACKDROP mode even when atmosphere is active
    val disabledBlur = rainHighVol.copy(dynamicBackdropBlurEnabled = false)
    assertEquals(0f, disabledBlur.computeTargetBackdropBlurDp(isTransitioning = true, modeBlurBonusDp = 0f), 0.01f)

    // 4. Persistence round-trip via PlaybackSettingsStorage
    val customSettings = com.example.model.PlaybackSettings(
      crossfadeEnabled = true,
      crossfadeDurationSeconds = 8,
      selectedAtmosphere = com.example.model.AtmosphereType.NIGHT_FOREST,
      atmosphereVolume = 0.65f,
      dynamicEffectsEnabled = true,
      dynamicBackdropBlurEnabled = true,
      backdropBlurScale = 1.45f
    )
    storage.saveSettings(customSettings)
    val loaded = storage.getSettings()
    assertEquals(com.example.model.AtmosphereType.NIGHT_FOREST, loaded.selectedAtmosphere)
    assertEquals(true, loaded.dynamicBackdropBlurEnabled)
    assertEquals(1.45f, loaded.backdropBlurScale, 0.01f)
  }

  @Test
  fun offlineMetadataCacheRepository_cachesAndDerivesOfflineRecentlyPlayedCatalog() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val repo = com.example.data.repository.OfflineMetadataCacheRepository(dao)

    dao.clearCachedRecentlyPlayed()
    dao.clearHistory()
    dao.clearListeningHabits()
    repo.clearOfflineCache()

    val track1 = com.example.model.Track(
      id = "offline_trk_1",
      ratingKey = "offline_trk_1",
      parentRatingKey = "offline_alb_1",
      title = "Amake Amar Moto Thakte Dao",
      artist = "Anupam Roy",
      album = "Autograph",
      durationMs = 310000L,
      streamUrl = "http://plex:32400/library/parts/10/file.flac",
      thumbUrl = "http://plex:32400/library/metadata/10/thumb",
      artistThumbUrl = "http://plex:32400/library/metadata/1/thumb",
      year = 2010,
      genre = "Indie Rock",
      bitrate = "FLAC • 980kbps",
      format = "FLAC"
    )
    val track2 = com.example.model.Track(
      id = "offline_trk_2",
      ratingKey = "offline_trk_2",
      parentRatingKey = "offline_alb_2",
      title = "Beche Thakar Gaan",
      artist = "Anupam Roy",
      album = "Autograph",
      durationMs = 275000L,
      streamUrl = "http://plex:32400/library/parts/11/file.flac",
      thumbUrl = "http://plex:32400/library/metadata/10/thumb",
      artistThumbUrl = "http://plex:32400/library/metadata/1/thumb",
      year = 2010,
      genre = "Indie Rock",
      bitrate = "FLAC • 950kbps",
      format = "FLAC"
    )

    // Play track1 twice and track2 once
    repo.cacheTrackPlayed(track1, serverId = "srv_offline_test", playedAt = 1000L)
    repo.cacheTrackPlayed(track2, serverId = "srv_offline_test", playedAt = 2000L)
    repo.cacheTrackPlayed(track1, serverId = "srv_offline_test", playedAt = 3000L)

    val cachedTracks = repo.getCachedRecentlyPlayedTracks()
    assertEquals(2, cachedTracks.size)
    // Most recently played track should be first (track1 played at 3000L with playCount = 2)
    assertEquals("offline_trk_1", cachedTracks[0].ratingKey)
    assertEquals(2, cachedTracks[0].viewCount)
    assertEquals("offline_trk_2", cachedTracks[1].ratingKey)

    val derivedAlbums = com.example.data.repository.OfflineMetadataCacheRepository.deriveAlbumsFromCachedTracks(cachedTracks)
    val derivedArtists = com.example.data.repository.OfflineMetadataCacheRepository.deriveArtistsFromCachedTracks(cachedTracks)

    assertTrue(derivedAlbums.isNotEmpty())
    assertEquals("Autograph", derivedAlbums.first().title)
    assertEquals(1, derivedArtists.size)
    assertEquals("Anupam Roy", derivedArtists.first().name)
    assertEquals(2, derivedArtists.first().trackCount)
  }

  @Test
  fun onlineLyricsAndRoomCache_parsesLrcNormalizesQueriesAndPersistsLyricsAcrossTables() = runBlocking {
    // 1. Verify title and artist normalization for online lyrics lookups
    assertEquals(
      "Na Bola Kotha",
      com.example.data.remote.OnlineLyricsClient.cleanTrackTitle("Na Bola Kotha (Remastered 2020) [feat. Arijit Singh]")
    )
    assertEquals(
      "Anupam Roy",
      com.example.data.remote.OnlineLyricsClient.cleanArtistName("Anupam Roy feat. Shreya Ghoshal")
    )

    // 2. Verify LrcParser parses synced LRC lines and strips timestamps cleanly
    val sampleLrc = """
      [00:12.50] Walking down the neon street
      [00:18.25] Static in the midnight air
      [01:02.00] Zune magenta glow tonight
    """.trimIndent()

    assertTrue(com.example.data.remote.LrcParser.containsLrcTimestamps(sampleLrc))
    val syncedLines = com.example.data.remote.LrcParser.parseSyncedLines(sampleLrc)
    assertEquals(3, syncedLines.size)
    assertEquals(12500L, syncedLines[0].timestampMs)
    assertEquals("Walking down the neon street", syncedLines[0].text)
    assertEquals(62000L, syncedLines[2].timestampMs)
    assertEquals("Zune magenta glow tonight", syncedLines[2].text)

    val stripped = com.example.data.remote.LrcParser.stripTimestamps(sampleLrc)
    assertFalse(com.example.data.remote.LrcParser.containsLrcTimestamps(stripped))
    assertTrue(stripped.contains("Walking down the neon street"))

    // 3. Verify Room SQLite persists and retrieves resolved online lyrics across tables
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val repo = com.example.data.repository.OfflineMetadataCacheRepository(dao)
    dao.clearCachedRecentlyPlayed()
    repo.clearOfflineCache()

    val track = com.example.model.Track(
      id = "lyrics_trk_99",
      ratingKey = "lyrics_trk_99",
      parentRatingKey = "lyrics_alb_99",
      title = "Neon Horizon",
      artist = "The Midnight",
      album = "Endless Summer",
      durationMs = 245000L,
      streamUrl = "http://plex:32400/library/parts/99/file.mp3"
    )
    val now = System.currentTimeMillis()
    repo.cacheTrackPlayed(track, serverId = "srv_lyrics_test", playedAt = now)
    assertEquals(null, repo.getCachedLyrics("lyrics_trk_99"))

    repo.saveTrackLyrics("lyrics_trk_99", sampleLrc)
    val cachedLyrics = repo.getCachedLyrics("lyrics_trk_99")
    assertEquals(sampleLrc, cachedLyrics)

    val updatedCachedTracks = repo.getCachedRecentlyPlayedTracks()
    val updatedTrack = updatedCachedTracks.first { it.ratingKey == "lyrics_trk_99" }
    assertEquals(sampleLrc, updatedTrack.lyrics)
  }

  @Test
  fun recentlyAddedPivotSection_pullsLatestAlbumsFromCachedRoomDatabase() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val repo = com.example.data.repository.OfflineMetadataCacheRepository(dao)

    dao.clearAlbumsForServer("srv_recent_added")
    repo.clearOfflineCache()

    val olderAlbum = com.example.data.local.IndexedAlbumEntity(
      serverId = "srv_recent_added",
      ratingKey = "alb_old_1",
      sectionId = "1",
      title = "Hemlock",
      artist = "Anupam Roy",
      year = 2012,
      thumbUrl = "http://plex:32400/library/metadata/1/thumb",
      trackCount = 8,
      genre = "Indie",
      addedAt = 1000L,
      lastViewedAt = 0L
    )
    val newerAlbum = com.example.data.local.IndexedAlbumEntity(
      serverId = "srv_recent_added",
      ratingKey = "alb_new_2",
      sectionId = "1",
      title = "Zune Neon Sessions",
      artist = "The Midnight",
      year = 2024,
      thumbUrl = "http://plex:32400/library/metadata/2/thumb",
      trackCount = 10,
      genre = "Synthwave",
      addedAt = 9000L,
      lastViewedAt = 0L
    )
    dao.upsertIndexedAlbums(listOf(olderAlbum, newerAlbum))

    val recentAlbums = repo.getCachedRecentlyAddedAlbums(
      serverId = "srv_recent_added",
      sectionIds = listOf("1"),
      limit = 20
    )

    assertTrue(recentAlbums.size >= 2)
    // Newest album by addedAt should appear first
    assertEquals("alb_new_2", recentAlbums[0].ratingKey)
    assertEquals("Zune Neon Sessions", recentAlbums[0].title)
    assertEquals("alb_old_1", recentAlbums[1].ratingKey)
  }

  @Test
  fun smartShuffle_learnsListeningHabitsFromRoomAndPrioritizesSkippedAndRarelyPlayedTracks() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val repo = com.example.data.repository.OfflineMetadataCacheRepository(dao)

    repo.clearOfflineCache()
    val nowMs = 1_700_000_000_000L

    val overplayedTrack = com.example.model.Track(
      id = "smart_overplayed",
      ratingKey = "smart_overplayed",
      title = "Overplayed Hit",
      artist = "Artist Alpha",
      album = "Hits Album",
      durationMs = 200_000L,
      streamUrl = "http://plex:32400/library/parts/1/file.mp3"
    )
    val rarelyPlayedTrack = com.example.model.Track(
      id = "smart_rare",
      ratingKey = "smart_rare",
      title = "Rare B-Side Gem",
      artist = "Artist Beta",
      album = "Deep Cuts",
      durationMs = 210_000L,
      streamUrl = "http://plex:32400/library/parts/2/file.mp3"
    )
    val frequentlySkippedTrack = com.example.model.Track(
      id = "smart_skipped",
      ratingKey = "smart_skipped",
      title = "Skipped Second Chance",
      artist = "Artist Gamma",
      album = "Unfinished Stories",
      durationMs = 220_000L,
      streamUrl = "http://plex:32400/library/parts/3/file.mp3"
    )
    val unplayedTrack = com.example.model.Track(
      id = "smart_unplayed",
      ratingKey = "smart_unplayed",
      title = "Brand New Unplayed Song",
      artist = "Artist Delta",
      album = "Fresh Horizons",
      durationMs = 195_000L,
      streamUrl = "http://plex:32400/library/parts/4/file.mp3"
    )

    // 1. Record heavy play history for overplayedTrack (played 12 times, completed, played very recently)
    repeat(12) { idx ->
      repo.cacheTrackPlayed(overplayedTrack, serverId = "srv_smart", playedAt = nowMs - (12 - idx) * 60_000L)
      repo.recordTrackCompleted(overplayedTrack, listenedMs = 200_000L, completedAt = nowMs - (12 - idx) * 60_000L)
    }

    // 2. Record 1 play a week ago for rarelyPlayedTrack
    val eightDaysAgoMs = nowMs - 8L * 24L * 3600L * 1000L
    repo.cacheTrackPlayed(rarelyPlayedTrack, serverId = "srv_smart", playedAt = eightDaysAgoMs)

    // 3. Record 3 early skips for frequentlySkippedTrack
    repo.cacheTrackPlayed(frequentlySkippedTrack, serverId = "srv_smart", playedAt = eightDaysAgoMs)
    repo.recordTrackSkipped(frequentlySkippedTrack, listenedMs = 18_000L, skippedAt = nowMs - 7_200_000L)
    repo.recordTrackSkipped(frequentlySkippedTrack, listenedMs = 25_000L, skippedAt = nowMs - 5_400_000L)
    repo.recordTrackSkipped(frequentlySkippedTrack, listenedMs = 15_000L, skippedAt = nowMs - 3_600_000L)

    // Verify Room persisted listening habits accurately
    val habitsMap = repo.getListeningHabitsMap()
    val skippedHabit = habitsMap["smart_skipped"]
    val overplayedHabit = habitsMap["smart_overplayed"]
    val rareHabit = habitsMap["smart_rare"]

    assertNotNull(skippedHabit)
    assertEquals(3, skippedHabit?.skipCount)
    assertNotNull(overplayedHabit)
    assertEquals(12, overplayedHabit?.playCount)
    assertEquals(12, overplayedHabit?.completionCount)
    assertNotNull(rareHabit)
    assertEquals(1, rareHabit?.playCount)

    // 4. Build deterministic Smart Shuffle queue (jitterMax = 0.0) and verify prioritization
    val allTracks = listOf(overplayedTrack, rarelyPlayedTrack, frequentlySkippedTrack, unplayedTrack)
    val result = com.example.data.player.SmartShuffleEngine.buildSmartShuffleQueue(
      tracks = allTracks,
      habitsByRatingKey = habitsMap,
      anchorTrack = null,
      nowMs = nowMs,
      jitterMax = 0.0
    )

    assertEquals(4, result.orderedQueue.size)
    // Frequently skipped and unplayed/rarely played tracks must all rank ahead of the overplayed track
    assertEquals("Overplayed track should be deprioritized to the end of Smart Shuffle", "smart_overplayed", result.orderedQueue.last().ratingKey)

    val topThreeKeys = result.orderedQueue.take(3).map { it.ratingKey }.toSet()
    assertTrue(topThreeKeys.contains("smart_skipped"))
    assertTrue(topThreeKeys.contains("smart_unplayed"))
    assertTrue(topThreeKeys.contains("smart_rare"))

    // Verify reason tags assigned to prioritized tracks
    val enrichedSkipped = result.orderedQueue.first { it.ratingKey == "smart_skipped" }
    val enrichedUnplayed = result.orderedQueue.first { it.ratingKey == "smart_unplayed" }
    val enrichedRare = result.orderedQueue.first { it.ratingKey == "smart_rare" }

    assertTrue(enrichedSkipped.smartShuffleReason.contains("SKIPPED"))
    assertEquals("UNPLAYED GEM", enrichedUnplayed.smartShuffleReason)
    assertTrue(enrichedRare.smartShuffleReason.contains("RARELY PLAYED"))
    assertTrue(result.skippedPriorityCount >= 1)
    assertTrue(result.rarelyPlayedCount >= 2)
  }

  @Test
  fun workManagerSyncConfig_enforcesConnectedNetworkAndExponentialBackoff() {
    val constraints = com.example.data.sync.PlexSyncScheduler.buildSyncWorkConstraints(
      requiresBatteryNotLow = false
    )
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      constraints.requiredNetworkType
    )

    val periodicConstraints = com.example.data.sync.PlexSyncScheduler.buildSyncWorkConstraints(
      requiresBatteryNotLow = true
    )
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      periodicConstraints.requiredNetworkType
    )
    assertTrue(periodicConstraints.requiresBatteryNotLow())

    val immediateWorkRequest = com.example.data.sync.PlexSyncScheduler.createImmediateSyncWorkRequest(
      serverId = "srv_test",
      serverUrl = "http://192.168.1.50:32400",
      token = "token_123",
      sections = "1",
      clearPreviousIndex = false,
      deltaOnly = true
    )
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      immediateWorkRequest.workSpec.constraints.requiredNetworkType
    )
    assertEquals(
      androidx.work.BackoffPolicy.EXPONENTIAL,
      immediateWorkRequest.workSpec.backoffPolicy
    )
    assertTrue(
      immediateWorkRequest.workSpec.input.getBoolean(
        com.example.data.sync.PlexLibrarySyncWorker.KEY_DELTA_ONLY,
        false
      )
    )

    val periodicWorkRequest = com.example.data.sync.PlexSyncScheduler.createPeriodicSyncWorkRequest()
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      periodicWorkRequest.workSpec.constraints.requiredNetworkType
    )
    assertEquals(
      androidx.work.BackoffPolicy.EXPONENTIAL,
      periodicWorkRequest.workSpec.backoffPolicy
    )
  }

  @Test
  fun deltaSync_picksUpNewlyAddedServerMusicQuicklyWithoutFullCatalogRescan() = kotlinx.coroutines.runBlocking {
    val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(
      context,
      com.example.data.local.AppDatabase::class.java
    ).allowMainThreadQueries().build()
    val dao = db.plexDao()
    val serverStorage = com.example.data.local.PlexServerStorage(context)

    val serverId = "srv_delta_fast"
    val serverEntity = com.example.data.local.PlexServerEntity(
      id = serverId,
      name = "Studio Plex Server",
      serverUrl = "http://192.168.1.99:32400",
      token = "tok_delta",
      selectedSectionIds = "1",
      availableSectionsJson = "1::Music",
      isActive = true,
      backgroundSyncEnabled = true,
      lastSyncedAt = 1_700_000_000_000L
    )
    dao.upsertServer(serverEntity)
    serverStorage.saveServer(serverEntity)
    serverStorage.setActiveServerId(serverId)

    // Seed 2 existing presynced tracks in Room with addedAt = 1000L and 2000L
    val existingTracks = listOf(
      com.example.data.local.IndexedTrackEntity(
        ratingKey = "trk_old_1",
        serverId = serverId,
        sectionId = "1",
        parentRatingKey = "alb_old_1",
        title = "Existing Track One",
        artist = "Existing Artist",
        album = "Existing Album",
        durationMs = 200_000L,
        trackIndex = 1,
        year = 2023,
        genre = "Electronic",
        bitrate = "1411 kbps",
        format = "FLAC",
        streamUrl = "http://192.168.1.99:32400/library/parts/1/file.flac",
        thumbUrl = "",
        artistThumbUrl = "",
        addedAt = 1000L
      ),
      com.example.data.local.IndexedTrackEntity(
        ratingKey = "trk_old_2",
        serverId = serverId,
        sectionId = "1",
        parentRatingKey = "alb_old_1",
        title = "Existing Track Two",
        artist = "Existing Artist",
        album = "Existing Album",
        durationMs = 210_000L,
        trackIndex = 2,
        year = 2023,
        genre = "Electronic",
        bitrate = "1411 kbps",
        format = "FLAC",
        streamUrl = "http://192.168.1.99:32400/library/parts/2/file.flac",
        thumbUrl = "",
        artistThumbUrl = "",
        addedAt = 2000L
      )
    )
    dao.upsertIndexedTracks(existingTracks)
    dao.backfillAlbumsFromTracks(serverId)
    dao.backfillArtistsFromTracks(serverId)

    assertEquals(2, dao.getTrackCountForSection(serverId, "1"))
    assertEquals(2000L, dao.getMaxTrackAddedAtForSection(serverId, "1"))

    var fullCatalogScanCalled = false

    // Simulate Plex server where 2 brand new tracks (addedAt = 5000L and 5100L) were just added
    val fakePlexClient = object : com.example.data.remote.PlexApiClient() {
      override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
        return ConnectionResult(
          success = true,
          serverName = "Studio Plex Server",
          musicSections = listOf("1" to "Music")
        )
      }

      override suspend fun getRecentlyAddedAlbums(
        serverUrl: String,
        token: String,
        sectionId: String,
        limit: Int
      ): List<com.example.model.Album> {
        return listOf(
          com.example.model.Album(
            id = "alb_brand_new",
            ratingKey = "alb_brand_new",
            title = "Midnight Signals EP",
            artist = "Nova Pulse",
            year = 2025,
            thumbUrl = "http://192.168.1.99:32400/thumb/new",
            trackCount = 2,
            genre = "Synthwave",
            addedAt = 5100L
          )
        )
      }

      override suspend fun getDeltaTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        sinceAddedAt: Long,
        existingRatingKeys: Set<String>,
        pageSize: Int,
        onDeltaBatch: (suspend (List<com.example.model.Track>, Int, Int) -> Unit)?
      ): DeltaTrackSyncResult {
        val newlyAddedTracks = listOf(
          com.example.model.Track(
            id = "trk_new_1",
            ratingKey = "trk_new_1",
            title = "Neon Horizon",
            artist = "Nova Pulse",
            album = "Midnight Signals EP",
            durationMs = 235_000L,
            trackIndex = 1,
            year = 2025,
            genre = "Synthwave",
            streamUrl = "http://192.168.1.99:32400/library/parts/10/file.flac",
            addedAt = 5100L
          ),
          com.example.model.Track(
            id = "trk_new_2",
            ratingKey = "trk_new_2",
            title = "Starlight Echo",
            artist = "Nova Pulse",
            album = "Midnight Signals EP",
            durationMs = 198_000L,
            trackIndex = 2,
            year = 2025,
            genre = "Synthwave",
            streamUrl = "http://192.168.1.99:32400/library/parts/11/file.flac",
            addedAt = 5000L
          )
        ).filter { it.addedAt > sinceAddedAt || !existingRatingKeys.contains(it.ratingKey) }

        onDeltaBatch?.invoke(newlyAddedTracks, newlyAddedTracks.size, 4)
        return DeltaTrackSyncResult(
          newOrUpdatedTracks = newlyAddedTracks,
          serverTotalTracks = 4,
          reachedWatermark = true
        )
      }

      override suspend fun getTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        albumRatingKey: String?,
        artistRatingKey: String?,
        pageSize: Int,
        onBatchLoaded: (suspend (List<com.example.model.Track>, Int) -> Unit)?,
        onBatchStep: (suspend (List<com.example.model.Track>, Int, Int) -> Unit)?
      ): List<com.example.model.Track> {
        fullCatalogScanCalled = true
        return emptyList()
      }
    }

    val outcome = com.example.data.sync.PlexLibrarySyncWorker.performServerSync(
      dao = dao,
      serverStorage = serverStorage,
      plexClient = fakePlexClient,
      serverIdInput = serverId,
      serverUrlInput = serverEntity.serverUrl,
      tokenInput = serverEntity.token,
      sectionsInput = "1",
      clearPreviousIndex = false,
      deltaOnly = false
    )

    assertTrue(outcome.success)
    assertEquals("Fast delta sync should pick up the 2 new tracks bringing total to 4", 4, outcome.indexedCount)
    assertEquals("Full A-Z catalog scan should be skipped when delta watermark is satisfied", false, fullCatalogScanCalled)

    // Verify Room now contains both the existing tracks and the newly added tracks, albums, and artists
    val recentTracks = dao.getRecentlyAddedTracks(serverId, listOf("1"), 10)
    assertEquals(4, recentTracks.size)
    assertEquals("trk_new_1", recentTracks.first().ratingKey)
    assertEquals(5100L, dao.getMaxTrackAddedAtForSection(serverId, "1"))

    val albumsInRoom = dao.getAlbumsDeltaForServer(serverId, 20, 0)
    assertTrue(albumsInRoom.any { it.title == "Midnight Signals EP" })

    val artistsInRoom = dao.getArtistsDeltaForServer(serverId, 20, 0)
    assertTrue(artistsInRoom.any { it.name == "Nova Pulse" && it.trackCount >= 2 })

    db.close()
  }

  @Test
  fun zuneScreenNavigationTransitions_computesDirectionalSlideInAndSlideOutOffsets() {
    val sampleArtist = com.example.model.Artist(
      id = "art_1",
      ratingKey = "art_1",
      name = "The Midnight"
    )
    val sampleAlbum1 = com.example.model.Album(
      id = "alb_1",
      ratingKey = "alb_1",
      title = "Endless Summer",
      artist = "The Midnight",
      year = 2016
    )
    val sampleAlbum2 = com.example.model.Album(
      id = "alb_2",
      ratingKey = "alb_2",
      title = "Nocturnal",
      artist = "The Midnight",
      year = 2017
    )
    val sampleTrack = com.example.model.Track(
      id = "trk_1",
      ratingKey = "trk_1",
      title = "Sunset",
      artist = "The Midnight",
      album = "Endless Summer",
      durationMs = 320_000L,
      streamUrl = "http://plex:32400/library/parts/1/file.flac"
    )

    val pivotDest = com.example.ui.animation.resolveZuneScreenDestination(
      isNowPlayingExpanded = false,
      currentTrack = sampleTrack,
      selectedAlbum = null,
      selectedArtist = null
    )
    val artistDest = com.example.ui.animation.resolveZuneScreenDestination(
      isNowPlayingExpanded = false,
      currentTrack = sampleTrack,
      selectedAlbum = null,
      selectedArtist = sampleArtist
    )
    val albumDest1 = com.example.ui.animation.resolveZuneScreenDestination(
      isNowPlayingExpanded = false,
      currentTrack = sampleTrack,
      selectedAlbum = sampleAlbum1,
      selectedArtist = sampleArtist
    )
    val albumDest2 = com.example.ui.animation.resolveZuneScreenDestination(
      isNowPlayingExpanded = false,
      currentTrack = sampleTrack,
      selectedAlbum = sampleAlbum2,
      selectedArtist = sampleArtist
    )
    val nowPlayingDest = com.example.ui.animation.resolveZuneScreenDestination(
      isNowPlayingExpanded = true,
      currentTrack = sampleTrack,
      selectedAlbum = sampleAlbum1,
      selectedArtist = sampleArtist
    )

    assertEquals("pivot_hub", pivotDest.screenKey)
    assertEquals("artist:art_1", artistDest.screenKey)
    assertEquals("album:alb_1", albumDest1.screenKey)
    assertEquals("now_playing", nowPlayingDest.screenKey)

    // 1. Forward drill-down: Pivot -> Artist -> Album slides in from right (+X) and slides out to left (-X)
    val forwardPivotToArtist = com.example.ui.animation.computeZuneSlideOffsets(
      initial = pivotDest,
      target = artistDest,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.FORWARD, forwardPivotToArtist.direction)
    assertTrue("Forward enter should slide in from right (+X)", forwardPivotToArtist.enterOffsetX > 0)
    assertTrue("Forward exit should slide out to left (-X)", forwardPivotToArtist.exitOffsetX < 0)

    val forwardArtistToAlbum = com.example.ui.animation.computeZuneSlideOffsets(
      initial = artistDest,
      target = albumDest1,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.FORWARD, forwardArtistToAlbum.direction)
    assertTrue(forwardArtistToAlbum.enterOffsetX > 0)
    assertTrue(forwardArtistToAlbum.exitOffsetX < 0)

    // 2. Backward pop: Album -> Artist -> Pivot slides in from left (-X) and slides out to right (+X)
    val backwardAlbumToArtist = com.example.ui.animation.computeZuneSlideOffsets(
      initial = albumDest1,
      target = artistDest,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.BACKWARD, backwardAlbumToArtist.direction)
    assertTrue("Backward enter should slide in from left (-X)", backwardAlbumToArtist.enterOffsetX < 0)
    assertTrue("Backward exit should slide out to right (+X)", backwardAlbumToArtist.exitOffsetX > 0)

    // 3. Expand & Collapse Now Playing: combines vertical and subtle horizontal slide-in/out
    val expandNowPlaying = com.example.ui.animation.computeZuneSlideOffsets(
      initial = albumDest1,
      target = nowPlayingDest,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.EXPAND_NOW_PLAYING, expandNowPlaying.direction)
    assertTrue("Expand Now Playing should slide up from bottom (+Y)", expandNowPlaying.enterOffsetY > 0)
    assertTrue("Expand Now Playing should slide in with subtle horizontal motion (+X)", expandNowPlaying.enterOffsetX > 0)
    assertTrue("Underlying screen should recede upward (-Y) and leftward (-X)", expandNowPlaying.exitOffsetY < 0 && expandNowPlaying.exitOffsetX < 0)

    val collapseNowPlaying = com.example.ui.animation.computeZuneSlideOffsets(
      initial = nowPlayingDest,
      target = albumDest1,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.COLLAPSE_NOW_PLAYING, collapseNowPlaying.direction)
    assertTrue("Collapse Now Playing should slide out downward (+Y)", collapseNowPlaying.exitOffsetY > 0)
    assertTrue("Underlying screen should slide back in from recessed position (-Y)", collapseNowPlaying.enterOffsetY < 0)

    // 4. Lateral sibling transition: Album 1 -> Album 2
    val lateralAlbumSwitch = com.example.ui.animation.computeZuneSlideOffsets(
      initial = albumDest1,
      target = albumDest2,
      fullWidth = 1000,
      fullHeight = 2000
    )
    assertEquals(com.example.ui.animation.ZuneNavigationDirection.CROSS_LATERAL, lateralAlbumSwitch.direction)
    assertTrue(lateralAlbumSwitch.enterOffsetX > 0)
    assertTrue(lateralAlbumSwitch.exitOffsetX < 0)
  }

  @Test
  fun systemMediaNotificationLockScreenAndWatchControl_togglesAndDispatchesRemoteActions() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)
    val customSettings = com.example.model.PlaybackSettings(
      notificationPlayerEnabled = false,
      lockScreenInfoEnabled = true,
      watchControlEnabled = true
    )
    storage.saveSettings(customSettings)
    val loaded = storage.getSettings()
    assertEquals(false, loaded.notificationPlayerEnabled)
    assertEquals(true, loaded.lockScreenInfoEnabled)
    assertEquals(true, loaded.watchControlEnabled)

    var playPauseCalls = 0
    var nextCalls = 0
    var prevCalls = 0
    var lastSeekPos = -1L
    var shuffleCalls = 0
    var repeatCalls = 0
    var favoriteCalls = 0
    var stopCalls = 0

    val controller = com.example.data.player.SystemMediaSessionController(
      context = context,
      onPlayPauseToggle = { playPauseCalls++ },
      onPlay = { playPauseCalls++ },
      onPause = { playPauseCalls++ },
      onSkipNext = { nextCalls++ },
      onSkipPrevious = { prevCalls++ },
      onSeekTo = { lastSeekPos = it },
      onToggleShuffle = { shuffleCalls++ },
      onToggleRepeat = { repeatCalls++ },
      onToggleFavorite = { favoriteCalls++ },
      onStopPlayback = { stopCalls++ }
    )

    val track = com.example.model.Track(
      id = "trk_watch_1",
      ratingKey = "trk_watch_1",
      title = "Days of Thunder",
      artist = "The Midnight",
      album = "Days of Thunder EP",
      durationMs = 310_000L,
      streamUrl = "http://plex:32400/library/parts/99/file.mp3",
      isFavorite = true
    )
    val activePlaybackState = com.example.model.PlaybackState(
      currentTrack = track,
      isPlaying = true,
      positionMs = 45_000L,
      durationMs = 310_000L,
      shuffle = true,
      smartShuffle = true,
      repeatMode = com.example.model.RepeatMode.ALL
    )

    // 1. All 3 enabled: Notification posted, Lock Screen info public, Watch custom actions active
    val allEnabledSettings = com.example.model.PlaybackSettings(
      notificationPlayerEnabled = true,
      lockScreenInfoEnabled = true,
      watchControlEnabled = true
    )
    controller.syncState(activePlaybackState, allEnabledSettings)

    val snapshot1 = controller.sessionSnapshot.value
    assertTrue(snapshot1.isSessionActive)
    assertTrue(snapshot1.isNotificationPosted)
    assertTrue(snapshot1.isLockScreenInfoVisible)
    assertTrue(snapshot1.isWatchControlActive)
    assertEquals("Days of Thunder", snapshot1.publishedTitle)
    assertEquals("The Midnight", snapshot1.publishedArtist)
    assertEquals("Days of Thunder EP", snapshot1.publishedAlbum)
    assertEquals(3, snapshot1.watchCustomActions.size)

    val notificationManager =
      context.getSystemService(android.content.Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
    val activeNotifs = org.robolectric.Shadows.shadowOf(notificationManager).allNotifications
    assertTrue("Notification window player should be posted when enabled", activeNotifs.isNotEmpty())
    assertEquals(
      android.app.Notification.VISIBILITY_PUBLIC,
      activeNotifs.first().visibility
    )

    // 2. Disable Lock Screen Playback Info -> redacts lock screen title & switches visibility to SECRET
    val lockHiddenSettings = allEnabledSettings.copy(lockScreenInfoEnabled = false)
    controller.syncState(activePlaybackState, lockHiddenSettings)
    val snapshot2 = controller.sessionSnapshot.value
    assertEquals(false, snapshot2.isLockScreenInfoVisible)
    assertEquals("ZuneAmp Playback", snapshot2.publishedTitle)
    val secretNotifs = org.robolectric.Shadows.shadowOf(notificationManager).allNotifications
    assertEquals(
      android.app.Notification.VISIBILITY_SECRET,
      secretNotifs.first().visibility
    )

    // 3. Disable Notification Window Player -> cancels notification while keeping Watch & Lock Session active
    val notifDisabledSettings = allEnabledSettings.copy(notificationPlayerEnabled = false)
    controller.syncState(activePlaybackState, notifDisabledSettings)
    val snapshot3 = controller.sessionSnapshot.value
    assertEquals(false, snapshot3.isNotificationPosted)
    assertTrue(snapshot3.isSessionActive)
    assertTrue(
      "Notification should be removed when notificationPlayerEnabled is false",
      org.robolectric.Shadows.shadowOf(notificationManager).allNotifications.isEmpty()
    )

    // 4. Verify Watch & Lock Screen MediaSession callbacks & BroadcastReceiver actions
    controller.sessionCallback.onSkipToNext()
    assertEquals(1, nextCalls)

    controller.sessionCallback.onSkipToPrevious()
    assertEquals(1, prevCalls)

    controller.sessionCallback.onSeekTo(120_000L)
    assertEquals(120_000L, lastSeekPos)

    controller.sessionCallback.onCustomAction(
      com.example.data.player.SystemMediaSessionController.ACTION_WATCH_SHUFFLE,
      null
    )
    assertEquals(1, shuffleCalls)

    controller.sessionCallback.onCustomAction(
      com.example.data.player.SystemMediaSessionController.ACTION_WATCH_REPEAT,
      null
    )
    assertEquals(1, repeatCalls)

    controller.sessionCallback.onCustomAction(
      com.example.data.player.SystemMediaSessionController.ACTION_WATCH_FAVORITE,
      null
    )
    assertEquals(1, favoriteCalls)

    val receiver = com.example.data.player.MediaNotificationActionReceiver()
    receiver.onReceive(
      context,
      android.content.Intent(com.example.data.player.MediaNotificationActionReceiver.ACTION_PLAY_PAUSE)
    )
    assertEquals(1, playPauseCalls)

    controller.release()
  }

  @Test
  fun zuneMediaSessionService_broadcastsMetadataLockScreenControlsAndExposesWearOsPlaybackState() {
    var skippedToQueueIdx = -1
    var ratingToggledCount = 0

    val controller = com.example.data.player.SystemMediaSessionController(
      context = context,
      onPlayPauseToggle = {},
      onPlay = {},
      onPause = {},
      onSkipNext = {},
      onSkipPrevious = {},
      onSeekTo = {},
      onToggleShuffle = {},
      onToggleRepeat = {},
      onToggleFavorite = { ratingToggledCount++ },
      onStopPlayback = {},
      onSkipToQueueIndex = { idx -> skippedToQueueIdx = idx }
    )

    // Launch ZuneMediaSessionService via Robolectric and verify session token binding
    val serviceController = org.robolectric.Robolectric.buildService(
      com.example.data.player.ZuneMediaSessionService::class.java
    ).create().startCommand(0, 1)
    val service = serviceController.get()

    assertTrue(com.example.data.player.ZuneMediaSessionService.isServiceInstanceRunning)
    assertEquals(controller.mediaSession.sessionToken, service.sessionToken)

    // Verify Wear OS & System MediaBrowser onGetRoot capabilities
    val browserRoot = checkNotNull(service.onGetRoot("com.google.android.wearable.app", 1000, null))
    assertEquals(com.example.data.player.ZuneMediaSessionService.MEDIA_ROOT_ID, browserRoot.rootId)
    assertTrue(
      browserRoot.extras.getBoolean(
        com.example.data.player.ZuneMediaSessionService.EXTRA_WEAR_OS_MEDIA_SESSION_SUPPORTED,
        false
      )
    )
    assertTrue(
      browserRoot.extras.getBoolean(
        com.example.data.player.ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_PREVIOUS,
        false
      )
    )
    assertTrue(
      browserRoot.extras.getBoolean(
        com.example.data.player.ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_NEXT,
        false
      )
    )

    val track1 = com.example.model.Track(
      id = "trk_wear_1",
      ratingKey = "trk_wear_1",
      title = "Sunset",
      artist = "The Midnight",
      album = "Endless Summer",
      genre = "Synthwave",
      year = 2016,
      trackIndex = 1,
      durationMs = 328_000L,
      streamUrl = "http://plex:32400/library/parts/1/file.flac",
      thumbUrl = "http://plex:32400/library/metadata/1/thumb",
      isFavorite = true
    )
    val track2 = com.example.model.Track(
      id = "trk_wear_2",
      ratingKey = "trk_wear_2",
      title = "Vampires",
      artist = "The Midnight",
      album = "Endless Summer",
      genre = "Synthwave",
      year = 2016,
      trackIndex = 2,
      durationMs = 317_000L,
      streamUrl = "http://plex:32400/library/parts/2/file.flac"
    )
    val playbackState = com.example.model.PlaybackState(
      currentTrack = track1,
      queue = listOf(track1, track2),
      queueIndex = 0,
      isPlaying = true,
      positionMs = 64_000L,
      durationMs = 328_000L,
      shuffle = true,
      smartShuffle = true,
      repeatMode = com.example.model.RepeatMode.ALL
    )
    val settings = com.example.model.PlaybackSettings(
      notificationPlayerEnabled = true,
      lockScreenInfoEnabled = true,
      watchControlEnabled = true
    )

    controller.syncState(playbackState, settings)

    val snapshot = controller.sessionSnapshot.value
    assertTrue(snapshot.isSessionActive)
    assertTrue(snapshot.isServiceBound)
    assertEquals("Sunset", snapshot.publishedTitle)
    assertEquals("The Midnight", snapshot.publishedArtist)
    assertEquals("Endless Summer", snapshot.publishedAlbum)
    assertEquals("Synthwave", snapshot.publishedGenre)
    assertEquals(2, snapshot.wearOsQueueCount)
    assertEquals(0L, snapshot.activeQueueItemId)

    // Verify MediaBrowser items exposed for Wear OS devices
    val browserItems = controller.buildBrowserMediaItems(
      com.example.data.player.ZuneMediaSessionService.MEDIA_ROOT_ID
    )
    assertEquals(2, browserItems.size)
    assertEquals("trk_wear_1", browserItems[0].mediaId)
    assertEquals("Sunset", browserItems[0].description.title.toString())
    assertEquals("The Midnight", browserItems[0].description.subtitle.toString())
    assertEquals("trk_wear_2", browserItems[1].mediaId)

    // Verify Wear OS queue item skip and mediaId playback callbacks
    controller.sessionCallback.onSkipToQueueItem(1L)
    assertEquals(1, skippedToQueueIdx)

    controller.sessionCallback.onPlayFromMediaId("trk_wear_1", null)
    assertEquals(0, skippedToQueueIdx)

    controller.sessionCallback.onSetRating(android.media.Rating.newHeartRating(true))
    assertEquals(1, ratingToggledCount)

    serviceController.destroy()
    controller.release()
  }

  @Test
  fun bitPerfectStreamingAndUsbDacSupport_persistsSettingsResolvesLosslessStreamAndRoutesDac() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)
    val customSettings = com.example.model.PlaybackSettings(
      bitPerfectStreamingEnabled = true,
      usbDacSupportEnabled = true,
      usbDacAutoBitPerfect = true,
      usbDacUnplugAutoPause = true,
      crossfadeEnabled = true,
      selectedAtmosphere = com.example.model.AtmosphereType.RAINING
    )
    storage.saveSettings(customSettings)

    val loaded = storage.getSettings()
    assertTrue(loaded.bitPerfectStreamingEnabled)
    assertTrue(loaded.usbDacSupportEnabled)
    assertTrue(loaded.usbDacAutoBitPerfect)
    assertTrue(loaded.usbDacUnplugAutoPause)
    assertTrue(loaded.isEffectiveBitPerfect(isUsbDacConnected = false))

    // Verify auto-bit-perfect engages when USB DAC is connected even if manual bit-perfect toggle is off
    val autoDacSettings = customSettings.copy(bitPerfectStreamingEnabled = false)
    assertEquals(false, autoDacSettings.isEffectiveBitPerfect(isUsbDacConnected = false))
    assertTrue(autoDacSettings.isEffectiveBitPerfect(isUsbDacConnected = true))

    // Verify MusicPlayerManager.buildBitPerfectDirectUrl preserves 1:1 raw /library/parts/... URLs
    // and enforces directPlay=1&directStream=1&audioCodec=flac&maxAudioBitrate=99999 on universal transcode URLs
    val playerManager = com.example.data.player.MusicPlayerManager(context)
    playerManager.updatePlaybackSettings(customSettings)

    val rawPartUrl = "http://192.168.1.50:32400/library/parts/404/1700000/file.flac?X-Plex-Token=abc"
    val rawTrack = com.example.model.Track(
      id = "trk_bp_1",
      ratingKey = "404",
      title = "Lossless Master",
      artist = "Studio Artist",
      album = "Reference Album",
      durationMs = 240_000L,
      bitrate = "24-bit / 96 kHz • FLAC",
      format = "FLAC",
      streamUrl = rawPartUrl
    )
    assertEquals(
      rawPartUrl,
      playerManager.buildBitPerfectDirectUrl(rawTrack)
    )

    val transcodeUrl =
      "http://192.168.1.50:32400/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2F10&maxAudioBitrate=320&directPlay=0&audioCodec=mp3&X-Plex-Token=abc"
    val transcodeTrack = rawTrack.copy(id = "10", ratingKey = "10", streamUrl = transcodeUrl)
    val upgradedBitPerfectUrl = playerManager.buildBitPerfectDirectUrl(transcodeTrack).orEmpty()
    assertTrue(upgradedBitPerfectUrl.contains("directPlay=1"))
    assertTrue(upgradedBitPerfectUrl.contains("directStream=1"))
    assertTrue(upgradedBitPerfectUrl.contains("audioCodec=flac"))
    assertTrue(upgradedBitPerfectUrl.contains("maxAudioBitrate=99999"))

    // Verify UsbDacAudioRouter enumerates audio outputs and computes bit-perfect signal chain telemetry
    val router = com.example.data.player.UsbDacAudioRouter(context)
    val snapshot = router.applyRoutingToPlayer(
      mediaPlayer = null,
      settings = customSettings,
      track = rawTrack,
      resolvedStreamUrl = rawPartUrl
    )
    assertTrue(snapshot.isEffectiveBitPerfect)
    assertEquals("0.0 dB UNITY GAIN (FIXED 100%)", snapshot.digitalGainLabel)
    assertTrue(snapshot.dspBypassStatusLabel.contains("BIT-PERFECT BYPASS"))
    assertTrue(snapshot.signalPathSummary.contains("1:1 Direct Source → 0.0 dB Unity Bypass"))

    router.release()
    playerManager.release()
  }

  @Test
  fun soundAssetsManager_downloadsAndCaches320kbpsOggSoundscapesFromCdnAndReplacesLowQualitySamples() = kotlinx.coroutines.runBlocking {
    // Seed a legacy lower-quality sample directory to verify it gets purged and replaced
    val legacyDir = java.io.File(context.filesDir, "atmosphere_low_quality").apply { mkdirs() }
    val legacySample = java.io.File(legacyDir, "old_rain_22khz_mono.raw").apply {
      writeBytes(ByteArray(512) { 0x11 })
    }
    assertTrue(legacySample.exists())

    // Build a simulated dedicated CDN OkHttpClient returning valid 320kbps OGG Vorbis ("OggS") streams
    val requestedCdnUrls = mutableListOf<String>()
    val cdnHttpClient = okhttp3.OkHttpClient.Builder()
      .addInterceptor { chain ->
        val req = chain.request()
        requestedCdnUrls.add(req.url.toString())
        val oggPayload = ByteArray(16_384)
        "OggS".toByteArray(Charsets.US_ASCII).copyInto(oggPayload, 0)
        "vorbis-320kbps-loop".toByteArray(Charsets.US_ASCII).copyInto(oggPayload, 28)
        okhttp3.Response.Builder()
          .request(req)
          .protocol(okhttp3.Protocol.HTTP_1_1)
          .code(200)
          .message("OK")
          .header("Content-Type", "audio/ogg")
          .body(okhttp3.ResponseBody.create(null, oggPayload))
          .build()
      }
      .build()

    val customCdnUrl = "https://cdn.zuneamp-audio.org/soundscapes/v2/ogg-320k"
    val manager = com.example.data.player.SoundAssetsManager(
      context = context,
      httpClient = cdnHttpClient,
      cdnBaseUrl = customCdnUrl
    )

    // Verify legacy low-quality samples were purged on initialization
    assertEquals(false, legacySample.exists())
    assertTrue(manager.snapshot.value.legacyLowQualityPurgedCount >= 1)

    // Download & cache high-fidelity 320kbps OGG ambient soundscapes (rain, beach, fireplace)
    val statuses = manager.downloadAllCoreSoundscapes(forceRefresh = true)

    val rainStatus = statuses[com.example.model.AtmosphereType.RAINING]
    val beachStatus = statuses[com.example.model.AtmosphereType.BEACH_SIDE]
    val fireplaceStatus = statuses[com.example.model.AtmosphereType.FIREPLACE]

    assertNotNull(rainStatus)
    assertNotNull(beachStatus)
    assertNotNull(fireplaceStatus)

    assertEquals(
      com.example.data.player.SoundAssetCacheState.CACHED_CDN_320K_OGG,
      rainStatus!!.cacheState
    )
    assertEquals(320, rainStatus.bitrateKbps)
    assertTrue(rainStatus.codecLabel.contains("320kbps OGG Vorbis"))

    assertEquals(
      com.example.data.player.SoundAssetCacheState.CACHED_CDN_320K_OGG,
      beachStatus!!.cacheState
    )
    assertEquals(320, beachStatus.bitrateKbps)

    assertEquals(
      com.example.data.player.SoundAssetCacheState.CACHED_CDN_320K_OGG,
      fireplaceStatus!!.cacheState
    )
    assertEquals(320, fireplaceStatus.bitrateKbps)

    // Verify cached files on disk have valid OggS headers and were fetched from the dedicated CDN
    val rainFile = manager.getCachedLoopFile(com.example.model.AtmosphereType.RAINING)
    val beachFile = manager.getCachedLoopFile(com.example.model.AtmosphereType.BEACH_SIDE)
    val fireplaceFile = manager.getCachedLoopFile(com.example.model.AtmosphereType.FIREPLACE)

    assertNotNull(rainFile)
    assertNotNull(beachFile)
    assertNotNull(fireplaceFile)
    assertTrue(com.example.data.player.SoundAssetsManager.hasOggCapturePattern(rainFile!!))
    assertTrue(com.example.data.player.SoundAssetsManager.hasOggCapturePattern(beachFile!!))
    assertTrue(com.example.data.player.SoundAssetsManager.hasOggCapturePattern(fireplaceFile!!))

    assertTrue(requestedCdnUrls.any { it.contains("rain_ambient_320k_loop.ogg") })
    assertTrue(requestedCdnUrls.any { it.contains("beach_ambient_320k_loop.ogg") })
    assertTrue(requestedCdnUrls.any { it.contains("fireplace_ambient_320k_loop.ogg") })

    // Verify AtmosphereSoundPackRepository resolves the cached 320kbps OGG CDN files as primary loops
    val repository = com.example.data.player.AtmosphereSoundPackRepository(context, manager)
    val resolvedRain = repository.ensureResolvedAudioFiles(com.example.model.AtmosphereType.RAINING)
    assertNotNull(resolvedRain)
    assertTrue(resolvedRain!!.isStudioFieldPackCached)
    assertEquals(rainFile.absolutePath, resolvedRain.primaryLoopFile.absolutePath)
    assertTrue(resolvedRain.sourceQualityLabel.contains("320kbps OGG Vorbis CDN Loop"))
  }

  @Test
  fun zuneKineticScrollPhysics_appliesFlywheelMomentumDecayAndBoundaryRubberBand() {
    val precisionTier = com.example.ui.animation.ZuneKineticPhysics.resolveVelocityTier(900f)
    val cruisingTier = com.example.ui.animation.ZuneKineticPhysics.resolveVelocityTier(2800f)
    val flywheelTier = com.example.ui.animation.ZuneKineticPhysics.resolveVelocityTier(6400f)

    assertEquals(com.example.ui.animation.ZuneKineticVelocityTier.PRECISION_GLIDE, precisionTier)
    assertEquals(com.example.ui.animation.ZuneKineticVelocityTier.CRUISING_MOMENTUM, cruisingTier)
    assertEquals(com.example.ui.animation.ZuneKineticVelocityTier.FLYWHEEL_FREE_SPIN, flywheelTier)

    // Higher velocity flicks should experience progressively lower friction for sustained momentum coasting
    val precisionFriction = com.example.ui.animation.ZuneKineticPhysics.computeFrictionMultiplier(900f)
    val cruisingFriction = com.example.ui.animation.ZuneKineticPhysics.computeFrictionMultiplier(2800f)
    val flywheelFriction = com.example.ui.animation.ZuneKineticPhysics.computeFrictionMultiplier(6400f)
    assertTrue(flywheelFriction < cruisingFriction)
    assertTrue(cruisingFriction < precisionFriction)

    // Flywheel velocity boost should amplify release velocity while respecting the safety ceiling
    val boostedVelocity = com.example.ui.animation.ZuneKineticPhysics.computeEffectiveInitialVelocity(5000f)
    assertTrue(boostedVelocity > 5000f)
    val clampedVelocity = com.example.ui.animation.ZuneKineticPhysics.computeEffectiveInitialVelocity(50000f)
    assertEquals(com.example.ui.animation.ZuneKineticPhysics.MAX_CLAMPED_FLING_VELOCITY, clampedVelocity, 0.1f)

    // Rubber-band overscroll should damp raw pull logarithmically and preserve sign
    val positivePull = com.example.ui.animation.ZuneKineticPhysics.computeRubberBandOverscrollPx(100f)
    val negativePull = com.example.ui.animation.ZuneKineticPhysics.computeRubberBandOverscrollPx(-100f)
    assertTrue(positivePull > 0f && positivePull <= com.example.ui.animation.ZuneKineticPhysics.MAX_OVERSCROLL_PX)
    assertEquals(-positivePull, negativePull, 0.01f)
  }

  @Test
  fun bluetoothRouting_partialLibrarySyncRecovery_andAlphabetGridFullTrackAccounting() = kotlinx.coroutines.runBlocking {
    // 1. Verify Bluetooth Earphone routing does not override system audio policy with built-in earpiece/speaker
    assertTrue(
      com.example.data.player.UsbDacAudioRouter.isBluetoothAudioDeviceType(
        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
      )
    )
    assertTrue(
      com.example.data.player.UsbDacAudioRouter.isVoiceCallOnlySink(
        android.media.AudioDeviceInfo.TYPE_BUILTIN_EARPIECE
      )
    )
    assertTrue(
      com.example.data.player.UsbDacAudioRouter.isVoiceCallOnlySink(
        android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO
      )
    )

    val router = com.example.data.player.UsbDacAudioRouter(context)
    val defaultSettings = com.example.model.PlaybackSettings(usbDacSupportEnabled = true)
    // When no USB DAC is attached and no manual device ID is pinned, selectTargetAudioDevice must return null
    // so MediaPlayer.setPreferredDevice(null) lets Android route audio to connected Bluetooth earphones.
    assertEquals(null, router.selectTargetAudioDevice(emptyList(), defaultSettings))
    router.release()

    // 2. Verify Songs tab Alphabet Jump Grid accounts for 100% of tracks across # and A-Z (even >100 tracks)
    val sampleCatalog = (1..260).map { idx ->
      val title = when {
        idx % 29 == 0 -> "1999 Digital Remaster $idx"
        idx % 17 == 0 -> "\"Heroes\" Session $idx"
        idx % 13 == 0 -> "Été Indien $idx"
        idx % 7 == 0 -> "The ${('A' + (idx % 26))}urora Borealis $idx"
        else -> "${('A' + (idx % 26))}lpha Wave $idx"
      }
      com.example.model.Track(
        id = "trk_$idx",
        ratingKey = "trk_$idx",
        title = title,
        artist = "Artist $idx",
        album = "Album $idx",
        durationMs = 200_000L,
        streamUrl = "http://192.168.1.77:32400/library/parts/$idx/file.flac"
      )
    }

    val sortedCatalog = sampleCatalog.sortedBy { com.example.ui.components.normalizeZuneSortKey(it.title) }
    val groupedByLetter = sortedCatalog.groupBy { com.example.ui.components.normalizeZuneGroupChar(it.title) }
    val filteredGridGroups = buildMap {
      com.example.ui.components.ALL_ZUNE_LETTERS.forEach { letter ->
        val list = groupedByLetter[letter]
        if (!list.isNullOrEmpty()) {
          put(letter, list)
        }
      }
    }
    val letterCounts = filteredGridGroups.mapValues { it.value.size }
    assertEquals(
      "Sum of letter counts in Alphabet Jump Grid must match total track count 100%",
      sampleCatalog.size,
      letterCounts.values.sum()
    )
    assertEquals('H', com.example.ui.components.normalizeZuneGroupChar("\"Heroes\" Session 17"))
    assertEquals('E', com.example.ui.components.normalizeZuneGroupChar("Été Indien 13"))
    assertEquals('#', com.example.ui.components.normalizeZuneGroupChar("1999 Digital Remaster"))

    // 3. Verify deltaOnly sync automatically falls through to full catalog scan when local DB is behind server total
    val db = androidx.room.Room.inMemoryDatabaseBuilder(
      context,
      com.example.data.local.AppDatabase::class.java
    ).allowMainThreadQueries().build()
    val dao = db.plexDao()
    val serverStorage = com.example.data.local.PlexServerStorage(context)

    val serverId = "srv_partial_recovery"
    val serverEntity = com.example.data.local.PlexServerEntity(
      id = serverId,
      name = "Recovery Plex Server",
      serverUrl = "http://192.168.1.77:32400",
      token = "tok_recovery",
      selectedSectionIds = "1",
      availableSectionsJson = "1::Music",
      isActive = true,
      backgroundSyncEnabled = true,
      lastSyncedAt = 1_700_000_000_000L
    )
    dao.upsertServer(serverEntity)
    serverStorage.saveServer(serverEntity)
    serverStorage.setActiveServerId(serverId)

    // Seed only 2 tracks in Room (simulating an interrupted initial sync), while server actually has 150 tracks
    val initialPartialTracks = (1..2).map { i ->
      com.example.data.local.IndexedTrackEntity(
        ratingKey = "trk_sync_$i",
        serverId = serverId,
        sectionId = "1",
        parentRatingKey = "alb_1",
        title = "Track $i",
        artist = "Artist",
        album = "Album",
        durationMs = 180_000L,
        trackIndex = i,
        year = 2024,
        genre = "Rock",
        bitrate = "320 kbps",
        format = "MP3",
        streamUrl = "http://192.168.1.77:32400/library/parts/$i/file.mp3",
        thumbUrl = "",
        artistThumbUrl = "",
        addedAt = 5000L
      )
    }
    dao.upsertIndexedTracks(initialPartialTracks)
    dao.backfillAlbumsFromTracks(serverId)
    dao.backfillArtistsFromTracks(serverId)

    val fullServerTracks = (1..150).map { i ->
      com.example.model.Track(
        id = "trk_sync_$i",
        ratingKey = "trk_sync_$i",
        title = "${('A' + (i % 26))} Song $i",
        artist = "Artist ${(i % 10) + 1}",
        album = "Album ${(i % 15) + 1}",
        durationMs = 180_000L,
        trackIndex = i,
        year = 2024,
        genre = "Rock",
        streamUrl = "http://192.168.1.77:32400/library/parts/$i/file.mp3",
        addedAt = (5000L - i)
      )
    }

    val fakeRecoveryClient = object : com.example.data.remote.PlexApiClient() {
      override suspend fun testConnection(serverUrl: String, token: String): ConnectionResult {
        return ConnectionResult(
          success = true,
          serverName = "Recovery Plex Server",
          musicSections = listOf("1" to "Music")
        )
      }

      override suspend fun getDeltaTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        sinceAddedAt: Long,
        existingRatingKeys: Set<String>,
        pageSize: Int,
        onDeltaBatch: (suspend (List<com.example.model.Track>, Int, Int) -> Unit)?
      ): DeltaTrackSyncResult {
        // Server reports 150 total tracks, but local Room only had 2 tracks -> watermark not satisfied
        return DeltaTrackSyncResult(
          newOrUpdatedTracks = emptyList(),
          serverTotalTracks = 150,
          reachedWatermark = false
        )
      }

      override suspend fun getTracks(
        serverUrl: String,
        token: String,
        sectionId: String,
        albumRatingKey: String?,
        artistRatingKey: String?,
        pageSize: Int,
        onBatchLoaded: (suspend (List<com.example.model.Track>, Int) -> Unit)?,
        onBatchStep: (suspend (List<com.example.model.Track>, Int, Int) -> Unit)?
      ): List<com.example.model.Track> {
        onBatchStep?.invoke(fullServerTracks, fullServerTracks.size, fullServerTracks.size)
        return fullServerTracks
      }
    }

    // Even when triggered with deltaOnly = true (e.g. startup or Update button), sync must recover all 150 tracks
    val syncOutcome = com.example.data.sync.PlexLibrarySyncWorker.performServerSync(
      dao = dao,
      serverStorage = serverStorage,
      plexClient = fakeRecoveryClient,
      serverIdInput = serverId,
      serverUrlInput = serverEntity.serverUrl,
      tokenInput = serverEntity.token,
      sectionsInput = "1",
      clearPreviousIndex = false,
      deltaOnly = true
    )

    assertTrue(syncOutcome.success)
    assertEquals(150, syncOutcome.indexedCount)
    assertEquals(150, dao.getTrackCountForServer(serverId))

    db.close()
  }

  @Test
  fun mediaSessionService_handlesAudioFocusTransitionsBecomingNoisyAndBluetoothPlaybackCommands() {
    var isPlayingState = false
    var playCalls = 0
    var pauseCalls = 0
    var toggleCalls = 0
    var nextCalls = 0
    var prevCalls = 0
    var stopCalls = 0
    var lastSeekPos = -1L
    var skippedToQueueIdx = -1
    var isDuckedVolume = false

    val track1 = com.example.model.Track(
      id = "bt_1",
      ratingKey = "bt_1",
      title = "Nightcall",
      artist = "Kavinsky",
      album = "OutRun",
      genre = "Synthwave",
      durationMs = 258_000L,
      streamUrl = "http://plex:32400/library/parts/10/file.flac"
    )
    val track2 = com.example.model.Track(
      id = "bt_2",
      ratingKey = "bt_2",
      title = "Pacific Coast Highway",
      artist = "Kavinsky",
      album = "OutRun",
      genre = "Synthwave",
      durationMs = 378_000L,
      streamUrl = "http://plex:32400/library/parts/11/file.flac"
    )

    lateinit var controller: com.example.data.player.SystemMediaSessionController
    val settings = com.example.model.PlaybackSettings(
      notificationPlayerEnabled = true,
      lockScreenInfoEnabled = true,
      watchControlEnabled = true
    )

    fun syncControllerState(positionMs: Long = 45_000L) {
      controller.syncState(
        com.example.model.PlaybackState(
          currentTrack = track1,
          queue = listOf(track1, track2),
          queueIndex = 0,
          isPlaying = isPlayingState,
          positionMs = positionMs,
          durationMs = track1.durationMs
        ),
        settings
      )
    }

    controller = com.example.data.player.SystemMediaSessionController(
      context = context,
      onPlayPauseToggle = {
        toggleCalls++
        isPlayingState = !isPlayingState
        syncControllerState()
      },
      onPlay = {
        playCalls++
        isPlayingState = true
        syncControllerState()
      },
      onPause = {
        pauseCalls++
        isPlayingState = false
        syncControllerState()
      },
      onSkipNext = { nextCalls++ },
      onSkipPrevious = { prevCalls++ },
      onSeekTo = { pos -> lastSeekPos = pos },
      onToggleShuffle = {},
      onToggleRepeat = {},
      onToggleFavorite = {},
      onStopPlayback = {
        stopCalls++
        isPlayingState = false
        syncControllerState()
      },
      onSkipToQueueIndex = { idx -> skippedToQueueIdx = idx },
      onDuckVolume = { ducked -> isDuckedVolume = ducked }
    )

    val serviceController = org.robolectric.Robolectric.buildService(
      com.example.data.player.ZuneMediaSessionService::class.java
    ).create().startCommand(0, 1)
    val service = serviceController.get()

    // 1. Start playback via Bluetooth AVRCP Play command and verify AudioFocus is acquired
    controller.sessionCallback.onPlay()
    assertEquals(1, playCalls)
    assertTrue(isPlayingState)
    assertTrue(com.example.data.player.ZuneMediaSessionService.hasAudioFocus)
    assertTrue(controller.sessionSnapshot.value.hasAudioFocus)
    assertEquals("AUDIOFOCUS_GAIN", controller.sessionSnapshot.value.lastAudioFocusState)

    // 2. Simulate transient audio focus loss (e.g. incoming phone call / assistant prompt) -> pauses & flags auto-resume
    service.handleAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
    assertEquals(1, pauseCalls)
    assertEquals(false, isPlayingState)
    assertTrue(com.example.data.player.ZuneMediaSessionService.resumeOnFocusGain)
    assertEquals("AUDIOFOCUS_LOSS_TRANSIENT", controller.sessionSnapshot.value.lastAudioFocusState)

    // 3. Simulate audio focus return (AUDIOFOCUS_GAIN) -> automatically resumes playback
    service.handleAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_GAIN)
    assertEquals(2, playCalls)
    assertTrue(isPlayingState)
    assertEquals(false, com.example.data.player.ZuneMediaSessionService.resumeOnFocusGain)
    assertEquals("AUDIOFOCUS_GAIN", controller.sessionSnapshot.value.lastAudioFocusState)

    // 4. Simulate ducking audio focus (AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK) -> ducks volume without pausing
    service.handleAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
    assertTrue(isPlayingState)
    assertTrue(isDuckedVolume)
    assertTrue(controller.sessionSnapshot.value.isAudioFocusDucked)

    // Restore from ducking on AUDIOFOCUS_GAIN
    service.handleAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_GAIN)
    assertEquals(false, isDuckedVolume)
    assertEquals(false, controller.sessionSnapshot.value.isAudioFocusDucked)

    // 5. Simulate Bluetooth earphones unplugging / disconnecting (ACTION_AUDIO_BECOMING_NOISY) -> pauses immediately
    val receiver = com.example.data.player.MediaNotificationActionReceiver()
    receiver.onReceive(
      context,
      android.content.Intent(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY)
    )
    assertEquals(2, pauseCalls)
    assertEquals(false, isPlayingState)

    // 6. Verify Bluetooth headset button (KEYCODE_HEADSETHOOK) via ACTION_MEDIA_BUTTON toggles playback back on
    val headsetHookIntent = android.content.Intent(android.content.Intent.ACTION_MEDIA_BUTTON).apply {
      putExtra(
        android.content.Intent.EXTRA_KEY_EVENT,
        android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_HEADSETHOOK)
      )
    }
    receiver.onReceive(context, headsetHookIntent)
    assertEquals(1, toggleCalls)
    assertTrue(isPlayingState)

    // 7. Verify Bluetooth AVRCP Fast-Forward (+10s), Rewind (-10s), and Voice Search (onPlayFromSearch)
    syncControllerState(positionMs = 50_000L)
    controller.sessionCallback.onFastForward()
    assertEquals(60_000L, lastSeekPos)

    controller.sessionCallback.onRewind()
    assertEquals(40_000L, lastSeekPos)

    controller.sessionCallback.onPlayFromSearch("Pacific Coast", null)
    assertEquals(1, skippedToQueueIdx)

    // 8. Simulate permanent AUDIOFOCUS_LOSS (another media app starts playing) -> pauses and does not auto-resume
    service.handleAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS)
    assertEquals(3, pauseCalls)
    assertEquals(false, isPlayingState)
    assertEquals(false, com.example.data.player.ZuneMediaSessionService.resumeOnFocusGain)

    // 9. Verify ZuneViewModel instantiates cleanly via ViewModelProvider.AndroidViewModelFactory
    val app = context.applicationContext as android.app.Application
    val viewModel = androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory
      .getInstance(app)
      .create(com.example.viewmodel.ZuneViewModel::class.java)
    assertNotNull(viewModel)
    assertNotNull(viewModel.playerManager)

    serviceController.destroy()
    controller.release()
  }

  @Test
  fun plexConnect_parallelDiscovery_andOfflineCacheBackupPersistsAcrossVersionUpdates() = kotlinx.coroutines.runBlocking {
    // 1. Verify smart URL & token extraction when user pastes a full Plex Web URL or omits port 32400
    val (extractedBase, extractedToken) = com.example.data.remote.PlexApiClient.extractUrlAndToken(
      "http://192.168.1.88:32400/web/index.html#!/settings?X-Plex-Token=plexSecret99",
      ""
    )
    assertEquals("http://192.168.1.88:32400", extractedBase)
    assertEquals("plexSecret99", extractedToken)

    val candidatesWithoutPort = com.example.data.remote.PlexApiClient.buildCandidateUrls("192.168.1.88")
    assertTrue(candidatesWithoutPort.contains("http://192.168.1.88:32400"))
    assertTrue(candidatesWithoutPort.contains("http://192.168.1.88"))

    // 2. Seed Room with an active server, indexed tracks/albums/artists, offline metadata cache, favorites, and habits
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val backupManager = com.example.data.local.OfflineCacheBackupManager(context)

    val oldServerId = "srv_http___192_168_1_88_32400"
    val newServerId = "plex_client_id_hash_v17"
    val serverEntity = com.example.data.local.PlexServerEntity(
      id = oldServerId,
      name = "Studio NAS",
      serverUrl = "http://192.168.1.88:32400",
      token = "plexSecret99",
      selectedSectionIds = "1",
      availableSectionsJson = """[{"id":"1","title":"Music"}]""",
      isActive = true,
      backgroundSyncEnabled = true,
      lastSyncedAt = 1700000000000L
    )
    dao.deactivateAllServers()
    dao.upsertServer(serverEntity)

    dao.upsertIndexedTracks(
      listOf(
        com.example.data.local.IndexedTrackEntity(
          serverId = oldServerId,
          ratingKey = "rk_persist_1",
          sectionId = "1",
          parentRatingKey = "alb_persist_1",
          title = "Evergreen Track",
          artist = "Zune Ensemble",
          album = "Immortal Cache",
          durationMs = 240_000L,
          streamUrl = "http://192.168.1.88:32400/library/parts/55/file.flac?X-Plex-Token=plexSecret99",
          thumbUrl = "",
          artistThumbUrl = "",
          year = 2025,
          genre = "Electronic",
          bitrate = "1411 kbps",
          format = "FLAC",
          trackIndex = 1,
          isFavorite = true,
          lyrics = "[00:01.00] Persistent across updates",
          addedAt = 1700000000L,
          lastViewedAt = 0L,
          viewCount = 3
        )
      )
    )
    dao.backfillAlbumsFromTracks(oldServerId)
    dao.backfillArtistsFromTracks(oldServerId)
    dao.syncTopIndexedTracksIntoMetadataCache(oldServerId)
    dao.addFavorite(
      com.example.data.local.FavoriteTrackEntity(
        ratingKey = "rk_persist_1",
        title = "Evergreen Track",
        artist = "Zune Ensemble",
        album = "Immortal Cache",
        durationMs = 240_000L,
        streamUrl = "http://192.168.1.88:32400/library/parts/55/file.flac?X-Plex-Token=plexSecret99",
        thumbUrl = "",
        artistThumbUrl = ""
      )
    )

    // Verify syncTopIndexedTracksIntoMetadataCache populated the offline cache even when lastViewedAt == 0
    assertTrue(dao.getCachedRecentlyPlayedCount() >= 1)

    // Save snapshot to filesDir
    backupManager.saveSnapshot(dao)

    // 3. Simulate a destructive version update / table wipe and server ID change
    dao.clearCachedRecentlyPlayed()
    dao.clearAllIndexedTracks()
    dao.clearAllIndexedAlbums()
    dao.clearAllIndexedArtists()
    dao.removeFavorite("rk_persist_1")
    dao.deleteServer(oldServerId)

    val newServerEntity = serverEntity.copy(id = newServerId)
    dao.upsertServer(newServerEntity)

    assertEquals(0, dao.getCachedRecentlyPlayedCount())
    assertEquals(0, dao.getTotalIndexedTracksCount())

    // 4. Restore from OfflineCacheBackupManager and verify 100% of offline cache & catalog are restored and bound to newServerId
    val restored = backupManager.restoreIfNeeded(dao, newServerId)
    assertTrue(restored)
    assertTrue(dao.getCachedRecentlyPlayedCount() >= 1)
    assertTrue(dao.getTrackCountForServer(newServerId) >= 1)
    assertTrue(dao.getAlbumsCountForServer(newServerId) >= 1)
    assertTrue(dao.getArtistsCountForServer(newServerId) >= 1)
    assertTrue(dao.isFavorite("rk_persist_1"))

    val restoredTrack = dao.getCachedRecentlyPlayedByKey("rk_persist_1")
    assertNotNull(restoredTrack)
    assertEquals("Evergreen Track", restoredTrack!!.title)
    assertEquals(newServerId, restoredTrack.serverId)
    assertTrue(restoredTrack.streamUrl.contains("/library/parts/55/file.flac"))
  }

  @Test
  fun `roomDatabase_musicLibraryRepository_preservesMultiServerCachesAcrossServerSwitches`() = runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()
    val repository = com.example.data.repository.MusicLibraryRepository(dao)

    val serverA = "srv_alpha"
    val serverB = "srv_beta"

    // 1. Clean up any previous test remnants for these two servers
    repository.deleteServer(serverA)
    repository.deleteServer(serverB)

    // 2. Setup server entities in Room
    val serverEntityA = com.example.data.local.PlexServerEntity(
      id = serverA,
      name = "Home Plex Server",
      serverUrl = "http://192.168.1.10:32400",
      token = "token_a",
      selectedSectionIds = "1",
      availableSectionsJson = "",
      isActive = true
    )
    val serverEntityB = com.example.data.local.PlexServerEntity(
      id = serverB,
      name = "Remote Seedbox Plex",
      serverUrl = "https://plex.example.com",
      token = "token_b",
      selectedSectionIds = "2",
      availableSectionsJson = "",
      isActive = false
    )
    repository.saveServer(serverEntityA)
    repository.saveServer(serverEntityB)

    // 3. Cache tracks, albums, artists for Server A
    val trackA1 = com.example.model.Track(
      id = "rk_common_1",
      ratingKey = "rk_common_1",
      title = "Alpha Anthem",
      artist = "Alpha Artist",
      album = "Alpha Album",
      durationMs = 210000L,
      streamUrl = "http://192.168.1.10:32400/library/parts/1/file.mp3"
    )
    val albumA1 = com.example.model.Album(
      id = "alb_common_1",
      ratingKey = "alb_common_1",
      title = "Alpha Album",
      artist = "Alpha Artist",
      year = 2021,
      trackCount = 1
    )
    val artistA1 = com.example.model.Artist(
      id = "art_common_1",
      ratingKey = "art_common_1",
      name = "Alpha Artist",
      albumCount = 1,
      trackCount = 1
    )
    repository.cacheTracks(serverA, listOf(trackA1), sectionId = "1")
    repository.cacheAlbums(serverA, listOf(albumA1), sectionId = "1")
    repository.cacheArtists(serverA, listOf(artistA1), sectionId = "1")

    // 4. Cache tracks, albums, artists for Server B with overlapping ratingKeys to verify composite key isolation
    val trackB1 = com.example.model.Track(
      id = "rk_common_1", // intentionally same ratingKey
      ratingKey = "rk_common_1",
      title = "Beta Ballad",
      artist = "Beta Artist",
      album = "Beta Album",
      durationMs = 290000L,
      streamUrl = "https://plex.example.com/library/parts/99/file.flac"
    )
    val albumB1 = com.example.model.Album(
      id = "alb_common_1",
      ratingKey = "alb_common_1",
      title = "Beta Album",
      artist = "Beta Artist",
      year = 2024,
      trackCount = 1
    )
    val artistB1 = com.example.model.Artist(
      id = "art_common_1",
      ratingKey = "art_common_1",
      name = "Beta Artist",
      albumCount = 1,
      trackCount = 1
    )
    repository.cacheTracks(serverB, listOf(trackB1), sectionId = "2")
    repository.cacheAlbums(serverB, listOf(albumB1), sectionId = "2")
    repository.cacheArtists(serverB, listOf(artistB1), sectionId = "2")

    // 5. Verify both servers coexist in Room SQLite with exact counts
    assertEquals(1, repository.getTrackCountForServer(serverA))
    assertEquals(1, repository.getAlbumCountForServer(serverA))
    assertEquals(1, repository.getArtistCountForServer(serverA))

    assertEquals(1, repository.getTrackCountForServer(serverB))
    assertEquals(1, repository.getAlbumCountForServer(serverB))
    assertEquals(1, repository.getArtistCountForServer(serverB))

    // 6. Test reactive Flow queries for Server A
    val tracksA = repository.getTracksForServer(serverA).first()
    assertEquals(1, tracksA.size)
    assertEquals("Alpha Anthem", tracksA[0].title)

    val albumsA = repository.getAlbumsForServer(serverA).first()
    assertEquals(1, albumsA.size)
    assertEquals("Alpha Album", albumsA[0].title)

    val artistsA = repository.getArtistsForServer(serverA).first()
    assertEquals(1, artistsA.size)
    assertEquals("Alpha Artist", artistsA[0].name)

    // 7. Test reactive Flow queries for Server B
    val tracksB = repository.getTracksForServer(serverB).first()
    assertEquals(1, tracksB.size)
    assertEquals("Beta Ballad", tracksB[0].title)

    val albumsB = repository.getAlbumsForServer(serverB).first()
    assertEquals(1, albumsB.size)
    assertEquals("Beta Album", albumsB[0].title)

    val artistsB = repository.getArtistsForServer(serverB).first()
    assertEquals(1, artistsB.size)
    assertEquals("Beta Artist", artistsB[0].name)

    // 8. Simulate switching active server to Server B
    repository.switchActiveServer(serverB)
    val activeAcc = repository.getActiveServer().first()
    assertNotNull(activeAcc)
    assertEquals(serverB, activeAcc!!.id)

    // Verify Server A's cached library is 100% PRESERVED after switching to Server B!
    assertEquals(1, repository.getTrackCountForServer(serverA))
    val preservedTracksA = repository.getTracksForServer(serverA).first()
    assertEquals("Alpha Anthem", preservedTracksA.first().title)

    // 9. When user explicitly removes Server B, Server B cache is cleaned, but Server A remains intact
    repository.deleteServer(serverB)
    assertEquals(0, repository.getTrackCountForServer(serverB))
    assertEquals(1, repository.getTrackCountForServer(serverA))
    val remainingTracksA = repository.getTracksForServer(serverA).first()
    assertEquals("Alpha Anthem", remainingTracksA.first().title)

    // Clean up
    repository.deleteServer(serverA)
  }

  @Test
  fun progressBarStyles_persistsSelectionGeneratesPitchFrequencyDiagramAndSeeksSmoothly() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)

    // 1. Verify all 3 progress bar styles (SIMPLE, WAVY, FREQUENCY_DIAGRAM) persist & restore cleanly
    for (style in com.example.model.ProgressBarStyle.entries) {
      val saved = com.example.model.PlaybackSettings(progressBarStyle = style)
      storage.saveSettings(saved)
      val restored = storage.getSettings()
      assertEquals(style, restored.progressBarStyle)
      assertEquals(
        style,
        com.example.model.ProgressBarStyle.entries.first { it.id == style.id }
      )
    }

    // 2. Verify Plexamp-style acoustic pitch/frequency diagram generator is deterministic and bounded
    val diagramA1 = com.example.ui.components.generateTrackFrequencyDiagram(
      trackKey = "trk_plexamp_wave_1",
      durationMs = 245_000L,
      barCount = 68
    )
    val diagramA2 = com.example.ui.components.generateTrackFrequencyDiagram(
      trackKey = "trk_plexamp_wave_1",
      durationMs = 245_000L,
      barCount = 68
    )
    val diagramB = com.example.ui.components.generateTrackFrequencyDiagram(
      trackKey = "trk_plexamp_wave_2",
      durationMs = 198_000L,
      barCount = 68
    )

    assertEquals(68, diagramA1.size)
    assertEquals(diagramA1, diagramA2)
    assertTrue("Different tracks should produce distinct acoustic profiles", diagramA1 != diagramB)
    assertTrue(diagramA1.all { it.amplitude in 0.14f..1.0f })
    assertTrue(diagramA1.all { it.pitchRatio in 0f..1f })

    // 3. Verify MusicPlayerManager.seekTo immediately updates playbackState.positionMs without snap-back
    val playerManager = com.example.data.player.MusicPlayerManager(context)
    val sampleTrack = com.example.model.Track(
      id = "seek_test_1",
      ratingKey = "seek_test_1",
      title = "Smooth Glide",
      artist = "Zune Ensemble",
      album = "Horizons",
      durationMs = 300_000L,
      streamUrl = ""
    )
    playerManager.playTrack(sampleTrack)
    playerManager.seekTo(142_500L)
    assertEquals(142_500L, playerManager.playbackState.value.positionMs)
    playerManager.release()
  }

  @Test
  fun externalStorageOption_shownOnlyWhenExternalOrSecondaryStorageAvailable() {
    val storageManager = com.example.data.storage.ZuneStorageManager(context)

    // 1. Device with only primary emulated storage (index 0, non-removable) -> no external/secondary storage option
    val primaryEmulatedOnly = java.io.File(context.cacheDir, "emulated_primary_0").apply { mkdirs() }
    val volumesSingle = storageManager.refreshStorageVolumes(arrayOf(primaryEmulatedOnly))
    assertEquals(1, volumesSingle.size)
    assertEquals("internal", volumesSingle.first().id)
    assertEquals(false, storageManager.storageMetrics.value.hasExternalOrSecondaryStorage)

    // 2. Device with a secondary/external storage volume attached (index 1) -> external/secondary option is exposed
    val secondarySdDir = java.io.File(context.cacheDir, "storage/ABCD-1234/Android/data/com.example/files").apply { mkdirs() }
    val volumesWithSecondary = storageManager.refreshStorageVolumes(arrayOf(primaryEmulatedOnly, secondarySdDir))
    assertEquals(2, volumesWithSecondary.size)
    assertTrue(storageManager.storageMetrics.value.hasExternalOrSecondaryStorage)
    val externalVolume = volumesWithSecondary.first { it.id != "internal" }
    assertTrue(externalVolume.isSecondaryOrExternal)

    // 3. Selecting the secondary storage volume updates active storage root & selectedVolumeId
    storageManager.selectStorageVolume(externalVolume.id)
    assertEquals(externalVolume.id, storageManager.storageMetrics.value.selectedVolumeId)

    // 4. If the secondary storage is later removed/unavailable, refreshing automatically falls back to internal
    val volumesAfterRemoval = storageManager.refreshStorageVolumes(arrayOf(primaryEmulatedOnly))
    assertEquals(1, volumesAfterRemoval.size)
    assertEquals("internal", storageManager.storageMetrics.value.selectedVolumeId)
    assertEquals(false, storageManager.storageMetrics.value.hasExternalOrSecondaryStorage)
  }

  @Test
  fun syncedLyricsViewer_andFastLyricsResolution_tracksPlaybackInRealTime() {
    // 1. Verify multi-timestamp LRC parsing, [offset] support, binary search active line lookup, and line progress
    val rawLrc = """
      [offset:+500]
      [00:05.00]First verse begins
      [00:10.00][00:30.00]Repeating chorus hook
      [00:20.00]Second verse line
    """.trimIndent()

    val parsed = com.example.data.remote.LrcParser.parseSyncedLines(rawLrc)
    assertEquals(4, parsed.size)
    // With +500ms offset: 4500ms, 9500ms, 19500ms, 29500ms
    assertEquals(4500L, parsed[0].timestampMs)
    assertEquals("First verse begins", parsed[0].text)
    assertEquals(9500L, parsed[1].timestampMs)
    assertEquals("Repeating chorus hook", parsed[1].text)
    assertEquals(19500L, parsed[2].timestampMs)
    assertEquals("Second verse line", parsed[2].text)
    assertEquals(29500L, parsed[3].timestampMs)
    assertEquals("Repeating chorus hook", parsed[3].text)

    // Verify O(log N) binary search active line resolution
    assertEquals(-1, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 1000L))
    assertEquals(0, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 4500L))
    assertEquals(0, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 7000L))
    assertEquals(1, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 12000L))
    assertEquals(2, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 22000L))
    assertEquals(3, com.example.data.remote.LrcParser.findActiveLineIndex(parsed, 35000L))

    // Verify real-time line progress calculation (halfway between 4500ms and 9500ms = 7000ms -> 0.5f)
    val midProgress = com.example.data.remote.LrcParser.computeLineProgress(
      lines = parsed,
      activeIndex = 0,
      positionMs = 7000L,
      trackDurationMs = 40000L
    )
    assertEquals(0.5f, midProgress, 0.02f)

    // 2. Verify 0ms in-memory cache lookup in OnlineLyricsClient
    val lyricsClient = com.example.data.remote.OnlineLyricsClient()
    val expectedResolved = com.example.data.remote.ResolvedLyrics(
      text = rawLrc,
      syncedLrc = rawLrc,
      source = "LRCLIB (Synced)"
    )
    lyricsClient.putInMemoryCache("Daft Punk (feat. Pharrell)", "Get Lucky - Radio Edit", expectedResolved)
    val cachedHit = lyricsClient.getCachedInMemory("Daft Punk", "Get Lucky")
    assertNotNull(cachedHit)
    assertEquals(true, cachedHit?.hasSyncedLines)
    assertEquals("LRCLIB (Synced)", cachedHit?.source)
  }

  @Test
  fun favoriteAlbumsLyricsPrefetchWorker_cachesSyncedLyricsForFavoriteAlbums() = kotlinx.coroutines.test.runTest {
    com.example.data.remote.OnlineLyricsClient.clearSharedMemoryCache()
    val db = androidx.room.Room.inMemoryDatabaseBuilder(
      context,
      com.example.data.local.AppDatabase::class.java
    ).allowMainThreadQueries().build()
    val dao = db.plexDao()

    // 1. Verify WorkManager request builders configure network constraints & input data properly
    val immediateReq = com.example.data.sync.LyricsPrefetchScheduler.createImmediatePrefetchWorkRequest(
      albumRatingKey = "alb_fav_100",
      albumTitle = "Discovery",
      artistName = "Daft Punk",
      upgradePlainToSynced = true
    )
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      immediateReq.workSpec.constraints.requiredNetworkType
    )
    assertEquals(
      androidx.work.BackoffPolicy.EXPONENTIAL,
      immediateReq.workSpec.backoffPolicy
    )
    assertEquals(
      "alb_fav_100",
      immediateReq.workSpec.input.getString(com.example.data.sync.FavoriteAlbumsLyricsPrefetchWorker.KEY_ALBUM_RATING_KEY)
    )

    val periodicReq = com.example.data.sync.LyricsPrefetchScheduler.createPeriodicPrefetchWorkRequest()
    assertEquals(
      androidx.work.NetworkType.CONNECTED,
      periodicReq.workSpec.constraints.requiredNetworkType
    )
    assertTrue(periodicReq.workSpec.constraints.requiresBatteryNotLow())

    // 2. Seed an active server, a favorite album in pinned_items, and 2 tracks on that album (missing synced lyrics)
    val serverId = "srv_lyrics_prefetch"
    dao.upsertServer(
      com.example.data.local.PlexServerEntity(
        id = serverId,
        name = "Studio Plex",
        serverUrl = "http://192.168.1.50:32400",
        token = "token_abc",
        selectedSectionIds = "1",
        availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"}]",
        isActive = true
      )
    )
    dao.addPin(
      com.example.data.local.PinnedItemEntity(
        itemId = "fav_album:alb_fav_100",
        itemType = "FAVORITE_ALBUM",
        title = "Discovery",
        subtitle = "Daft Punk",
        thumbUrl = ""
      )
    )
    dao.upsertIndexedTracks(
      listOf(
        com.example.data.local.IndexedTrackEntity(
          serverId = serverId,
          ratingKey = "trk_disc_1",
          sectionId = "1",
          parentRatingKey = "alb_fav_100",
          title = "One More Time",
          artist = "Daft Punk",
          album = "Discovery",
          durationMs = 320_000L,
          streamUrl = "",
          thumbUrl = "",
          artistThumbUrl = "",
          year = 2001,
          genre = "Electronic",
          bitrate = "FLAC",
          format = "FLAC",
          trackIndex = 1,
          lyrics = "" // Missing lyrics
        ),
        com.example.data.local.IndexedTrackEntity(
          serverId = serverId,
          ratingKey = "trk_disc_2",
          sectionId = "1",
          parentRatingKey = "alb_fav_100",
          title = "Aerodynamic",
          artist = "Daft Punk",
          album = "Discovery",
          durationMs = 212_000L,
          streamUrl = "",
          thumbUrl = "",
          artistThumbUrl = "",
          year = 2001,
          genre = "Electronic",
          bitrate = "FLAC",
          format = "FLAC",
          trackIndex = 2,
          lyrics = "Plain unsynced placeholder lyrics" // Plain lyrics to be upgraded to synced LRC
        )
      )
    )

    // Stub Plex server lyrics stream returning synced LRC for the album's tracks
    val fakePlexClient = object : com.example.data.remote.PlexApiClient() {
      override suspend fun fetchServerLyrics(
        serverUrl: String,
        token: String,
        trackRatingKey: String
      ): com.example.data.remote.ResolvedLyrics? {
        return when (trackRatingKey) {
          "trk_disc_1" -> com.example.data.remote.ResolvedLyrics(
            text = "[00:15.00]One more time, we're gonna celebrate\n[00:22.50]Oh yeah, all right, don't stop the dancing",
            syncedLrc = "[00:15.00]One more time, we're gonna celebrate\n[00:22.50]Oh yeah, all right, don't stop the dancing",
            source = "Plex Server (Synced)"
          )
          "trk_disc_2" -> com.example.data.remote.ResolvedLyrics(
            text = "[00:08.00] Aerodynamic synth arpeggio\n[00:16.00]High voltage guitar solo",
            syncedLrc = "[00:08.00] Aerodynamic synth arpeggio\n[00:16.00]High voltage guitar solo",
            source = "Plex Server (Synced)"
          )
          else -> null
        }
      }
    }

    // 3. Execute background favorite-album lyrics pre-fetch
    val outcome = com.example.data.sync.FavoriteAlbumsLyricsPrefetchWorker.performFavoriteAlbumsLyricsPrefetch(
      dao = dao,
      plexClient = fakePlexClient,
      upgradePlainToSynced = true
    )

    assertTrue(outcome.success)
    assertEquals(2, outcome.newlyPrefetchedCount)
    assertEquals(2, outcome.totalSyncedCount)
    assertEquals(1, outcome.favoriteAlbumsCount)

    // 4. Verify synced LRC is persisted in Room SQLite AND warmed in the shared 0ms in-memory cache
    val cachedLyrics1 = dao.getCachedLyricsForTrack("trk_disc_1").orEmpty()
    val cachedLyrics2 = dao.getCachedLyricsForTrack("trk_disc_2").orEmpty()
    assertTrue(com.example.data.remote.LrcParser.containsLrcTimestamps(cachedLyrics1))
    assertTrue(com.example.data.remote.LrcParser.containsLrcTimestamps(cachedLyrics2))

    val memHit1 = com.example.data.remote.OnlineLyricsClient.getSharedCachedInMemory("Daft Punk", "One More Time")
    val memHit2 = com.example.data.remote.OnlineLyricsClient.getSharedCachedInMemory("Daft Punk", "Aerodynamic")
    assertNotNull(memHit1)
    assertNotNull(memHit2)
    assertEquals(true, memHit1?.hasSyncedLines)
    assertEquals(true, memHit2?.hasSyncedLines)

    db.close()
  }

  @Test
  fun pullToRefresh_progressiveLoading_andHorizontalSwipeOverMediaListChangesTabs() {
    val largeTrackList = (1..140).map { idx ->
      com.example.model.Track(
        id = "prog_trk_$idx",
        ratingKey = "prog_trk_$idx",
        title = "Track ${String.format("%03d", idx)}",
        artist = "Artist $idx",
        album = "Album $idx",
        durationMs = 195_000L,
        streamUrl = "http://192.168.1.90:32400/library/parts/$idx/file.flac"
      )
    }

    var currentPivotSection = com.example.model.PivotSection.SONGS
    var refreshCount = 0

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        val pagerState = androidx.compose.foundation.pager.rememberPagerState(
          initialPage = com.example.model.PivotSection.entries.indexOf(com.example.model.PivotSection.SONGS),
          pageCount = { com.example.model.PivotSection.entries.size }
        )
        com.example.ui.components.ZuneSwipeablePivot(
          pagerState = pagerState,
          onSectionSelected = { currentPivotSection = it }
        ) { section ->
          when (section) {
            com.example.model.PivotSection.SONGS -> {
              com.example.ui.screens.SongsScreen(
                tracks = largeTrackList,
                searchQuery = "",
                currentTrackId = null,
                isPlaying = false,
                onSearchQueryChange = {},
                onPlayTrack = { _, _ -> },
                onToggleFavorite = {},
                isRefreshing = false,
                onRefresh = { refreshCount++ }
              )
            }
            com.example.model.PivotSection.ALBUMS -> {
              com.example.ui.screens.AlbumsScreen(
                albums = emptyList(),
                onAlbumSelected = {},
                isRefreshing = false,
                onRefresh = { refreshCount++ }
              )
            }
            com.example.model.PivotSection.PLAYLISTS -> {
              com.example.ui.screens.PlaylistsScreen(
                playlists = emptyList(),
                favoriteTracks = emptyList(),
                allTracks = largeTrackList,
                onPlayTrack = { _, _ -> },
                isRefreshing = false,
                onRefresh = { refreshCount++ }
              )
            }
            else -> {
              androidx.compose.material3.Text(text = section.title)
            }
          }
        }
      }
    }

    composeTestRule.waitForIdle()

    // 1. Verify Pull-to-Refresh wrapper is mounted on SongsScreen
    composeTestRule.onNodeWithTag("songs_pull_to_refresh").assertExists()

    // 2. Verify progressive loading on large track list (140 tracks):
    //    Scrolling down past the initial 60-item window progressively loads later items (e.g. Track 095 and Track 140)
    composeTestRule.onNodeWithTag("songs_kinetic_list").performTouchInput {
      swipe(
        start = androidx.compose.ui.geometry.Offset(centerX, bottom * 0.85f),
        end = androidx.compose.ui.geometry.Offset(centerX, top + height * 0.15f),
        durationMillis = 200
      )
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("songs_kinetic_list")
      .performScrollToNode(androidx.compose.ui.test.hasTestTag("song_item_prog_trk_95"))
    composeTestRule.onNodeWithTag("song_item_prog_trk_95").assertExists()

    composeTestRule.onNodeWithTag("songs_kinetic_list")
      .performScrollToNode(androidx.compose.ui.test.hasTestTag("song_item_prog_trk_140"))
    composeTestRule.onNodeWithTag("song_item_prog_trk_140").assertExists()

    // 3. Verify angled horizontal swipe left directly over the populated Songs list switches to the next tab (PLAYLISTS)
    //    instead of getting trapped by vertical list scrolling
    composeTestRule.onNodeWithTag("songs_kinetic_list").performTouchInput {
      swipe(
        start = androidx.compose.ui.geometry.Offset(right * 0.85f, centerY),
        end = androidx.compose.ui.geometry.Offset(left + width * 0.10f, centerY - 28f),
        durationMillis = 180
      )
    }
    composeTestRule.waitForIdle()
    assertEquals(com.example.model.PivotSection.PLAYLISTS, currentPivotSection)
    composeTestRule.onNodeWithTag("playlists_pull_to_refresh").assertExists()
  }

  @Test
  fun playlistStorageAndOpenAiProvider_supportEditingDeletingAiListsAndPersistingApiConfig() {
    // 1. Verify OpenAI-compatible provider config persists cleanly in PlaybackSettingsStorage (without Google APIs)
    val settingsStorage = com.example.data.local.PlaybackSettingsStorage(context)
    val customAiSettings = com.example.model.PlaybackSettings(
      openAiProvider = com.example.model.OpenAiProviderConfig(
        enabled = true,
        providerLabel = "OpenRouter",
        apiBaseUrl = "https://openrouter.ai/api/v1",
        apiKey = "sk-or-v1-test-key",
        model = "openai/gpt-4o-mini"
      )
    )
    settingsStorage.saveSettings(customAiSettings)
    val restoredSettings = com.example.data.local.PlaybackSettingsStorage(context).getSettings()
    assertTrue(restoredSettings.openAiProvider.enabled)
    assertEquals("OpenRouter", restoredSettings.openAiProvider.providerLabel)
    assertEquals("https://openrouter.ai/api/v1", restoredSettings.openAiProvider.apiBaseUrl)
    assertEquals("sk-or-v1-test-key", restoredSettings.openAiProvider.apiKey)
    assertEquals("openai/gpt-4o-mini", restoredSettings.openAiProvider.model)

    // 2. Verify OpenAiCompatibleClient parses fenced markdown JSON completion responses and builds CLDD/1 plans
    val fakeCompletionResponse = """
      {
        "id": "chatcmpl-123",
        "choices": [{
          "message": {
            "role": "assistant",
            "content": "```json\n{\"title\":\"Daft Punk Collabs\",\"description\":\"Solo and featured hits\",\"artists\":[\"Daft Punk\"],\"include_multi_artist_credits\":true,\"genres\":[\"Electronic\"],\"decades\":[2010],\"mood_keywords\":[\"groove\"],\"prefer_favorites\":true,\"max_tracks\":20}\n```"
          }
        }]
      }
    """.trimIndent()
    val parsedPlan = com.example.data.remote.OpenAiCompatibleClient.parseAiFilterPlan(fakeCompletionResponse)
    assertNotNull(parsedPlan)
    assertEquals("Daft Punk Collabs", parsedPlan!!.title)
    assertEquals(listOf("Daft Punk"), parsedPlan.artists)
    assertTrue(parsedPlan.includeMultiArtistCredits)
    assertEquals(listOf(2010), parsedPlan.decades)

    val catalog = listOf(
      com.example.model.Track(
        id = "dp1",
        ratingKey = "dp1",
        title = "Digital Love",
        artist = "Daft Punk",
        album = "Discovery",
        durationMs = 298_000L,
        genre = "Electronic",
        year = 2001,
        streamUrl = "http://plex/1"
      ),
      com.example.model.Track(
        id = "dp2",
        ratingKey = "dp2",
        title = "Get Lucky (feat. Pharrell Williams)",
        artist = "Daft Punk & Nile Rodgers",
        album = "Random Access Memories",
        durationMs = 248_000L,
        genre = "Electronic",
        year = 2013,
        isFavorite = true,
        streamUrl = "http://plex/2"
      )
    )
    val aiMix = com.example.data.player.LibraryDistributionPromptEngine.generateDynamicPlaylistFromAiPlan(
      userQuery = "Daft Punk with collaborations",
      aiPlan = parsedPlan,
      providerLabel = "OpenRouter (openai/gpt-4o-mini)",
      tracks = catalog
    )
    assertTrue(aiMix.playlist.isAiGenerated)
    assertEquals("Daft Punk Collabs", aiMix.playlist.title)
    assertTrue(aiMix.playlist.tracks.any { it.id == "dp1" })
    assertTrue(aiMix.playlist.tracks.any { it.id == "dp2" })

    // 3. Verify PlaylistStorage saves, edits, and deletes both AI-generated and system playlists across restarts
    val playlistStorage = com.example.data.local.PlaylistStorage(context)
    playlistStorage.clearAll()
    playlistStorage.saveOrUpdatePlaylist(aiMix.playlist)

    val systemRecent = com.example.model.Playlist(
      id = "pl-recent",
      title = "Recently Added",
      description = "System recent playlist",
      trackCount = 1,
      durationTotalMs = 298_000L,
      tracks = listOf(catalog.first()),
      isSystemPlaylist = true
    )

    val mergedAfterCreate = com.example.data.local.PlaylistStorage(context)
      .mergeWithSystemPlaylists(listOf(systemRecent))
    assertTrue(mergedAfterCreate.any { it.id == aiMix.playlist.id && it.isAiGenerated })
    assertTrue(mergedAfterCreate.any { it.id == "pl-recent" })

    // Edit AI playlist title & tracklist
    val editedAi = aiMix.playlist.copy(
      title = "Edited Daft Punk Mix",
      tracks = listOf(catalog[1]),
      trackCount = 1,
      durationTotalMs = catalog[1].durationMs
    )
    playlistStorage.saveOrUpdatePlaylist(editedAi)

    val mergedAfterEdit = com.example.data.local.PlaylistStorage(context)
      .mergeWithSystemPlaylists(listOf(systemRecent))
    val restoredEdited = mergedAfterEdit.firstOrNull { it.id == aiMix.playlist.id }
    assertNotNull(restoredEdited)
    assertEquals("Edited Daft Punk Mix", restoredEdited?.title)
    assertEquals(1, restoredEdited?.tracks?.size)

    // Delete both AI-generated playlist and system playlist -> both stay deleted after refresh!
    playlistStorage.deletePlaylist(aiMix.playlist.id)
    playlistStorage.deletePlaylist("pl-recent")

    val mergedAfterDelete = com.example.data.local.PlaylistStorage(context)
      .mergeWithSystemPlaylists(listOf(systemRecent))
    assertFalse(mergedAfterDelete.any { it.id == aiMix.playlist.id })
    assertFalse(mergedAfterDelete.any { it.id == "pl-recent" })
  }

  @Test
  fun playlistsScreen_showsEditAndDeleteControlsOnAiPlaylists() {
    val track1 = com.example.model.Track(
      id = "t1",
      ratingKey = "t1",
      title = "Starlight",
      artist = "Muse",
      album = "Black Holes",
      durationMs = 240_000L,
      streamUrl = "http://plex/t1"
    )
    val aiPlaylist = com.example.model.Playlist(
      id = "ai_on_demand_test_1",
      title = "Muse • AI Spotlight Mix",
      description = "1 track • Local CLDD/1 Engine",
      trackCount = 1,
      durationTotalMs = 240_000L,
      tracks = listOf(track1),
      isAiGenerated = true,
      aiProviderLabel = "OpenAI (gpt-4o-mini)"
    )
    var editedTitle: String? = null
    var deletedId: String? = null

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.screens.PlaylistsScreen(
          playlists = listOf(aiPlaylist),
          favoriteTracks = emptyList(),
          allTracks = listOf(track1),
          onPlayTrack = { _, _ -> },
          openAiProviderConfig = com.example.model.OpenAiProviderConfig(
            enabled = true,
            providerLabel = "OpenAI",
            apiBaseUrl = "https://api.openai.com/v1",
            apiKey = "sk-test",
            model = "gpt-4o-mini"
          ),
          onEditPlaylist = { _, title, _, _ -> editedTitle = title },
          onDeletePlaylist = { id -> deletedId = id }
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ai_provider_status_chip").assertExists()
    composeTestRule.onNodeWithTag("create_playlist_button").assertExists()
    composeTestRule.onNodeWithTag("playlists_kinetic_list")
      .performScrollToNode(androidx.compose.ui.test.hasTestTag("playlist_card_ai_on_demand_test_1"))
    composeTestRule.onNodeWithTag("playlist_card_ai_on_demand_test_1").assertExists()
    composeTestRule.onNodeWithTag("edit_playlist_ai_on_demand_test_1").assertExists()
    composeTestRule.onNodeWithTag("delete_playlist_ai_on_demand_test_1").assertExists()
  }

  @Test
  fun settingsTab_hidesDetailedOptionsWhenFeatureTurnedOff_andRevealsWhenEnabled() {
    com.example.ui.theme.ZuneThemeColorController.setAutoDynamicMode()

    var currentSettings by androidx.compose.runtime.mutableStateOf(
      com.example.model.PlaybackSettings(
        crossfadeEnabled = false,
        selectedAtmosphere = com.example.model.AtmosphereType.NONE,
        bitPerfectStreamingEnabled = true,
        alwaysTranscodeOnMobileData = false,
        usbDacSupportEnabled = false,
        openAiProvider = com.example.model.OpenAiProviderConfig(enabled = false)
      )
    )
    var currentMetrics by androidx.compose.runtime.mutableStateOf(
      com.example.data.storage.StorageMetricsSnapshot(
        aggressiveSmartCacheEnabled = false,
        smartCacheBytes = 0L,
        offlineDownloadsBytes = 0L,
        downloadedTrackCount = 0
      )
    )

    try {
      composeTestRule.setContent {
        com.example.ui.theme.MyApplicationTheme {
          com.example.ui.screens.PlexServerScreen(
            accounts = emptyList(),
            activeAccount = null,
            serverConfig = com.example.model.PlexServerConfig(),
            isConnecting = false,
            statusMessage = null,
            plexPinCode = null,
            onSwitchAccount = {},
            onRemoveAccount = {},
            onToggleLibrarySection = { _, _ -> },
            onConnectNewServer = { _, _, _ -> },
            playbackSettings = currentSettings,
            onUpdatePlaybackSettings = { currentSettings = it },
            storageMetrics = currentMetrics,
            onToggleAggressiveSmartCache = { enabled ->
              currentMetrics = currentMetrics.copy(aggressiveSmartCacheEnabled = enabled)
            },
            onStartPinFlow = {},
            onCancelPinFlow = {}
          )
        }
      }

      composeTestRule.waitForIdle()

      // 1. Appearance: Custom Rainbow Color Bar & Snap Swatches hidden while Artwork Auto is ON
      composeTestRule.onNodeWithTag("accent_mode_auto_chip").assertExists()
      composeTestRule.onNodeWithTag("settings_accent_rainbow_bar").assertDoesNotExist()
      composeTestRule.onNodeWithTag("accent_mode_auto_chip").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_accent_rainbow_bar").assertExists()
      composeTestRule.onNodeWithTag("accent_snap_pink").assertExists()

      // 2. Storage: Smart Cache Quota chips & empty cleanup buttons hidden when disabled / empty
      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("toggle_aggressive_cache_switch"))
      composeTestRule.onNodeWithTag("cache_limit_chips").assertDoesNotExist()
      composeTestRule.onNodeWithTag("btn_clear_smart_cache").assertDoesNotExist()
      composeTestRule.onNodeWithTag("toggle_aggressive_cache_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("cache_limit_chips").assertExists()

      // 3. AI Provider: URL, Key, Model fields hidden when external AI is OFF
      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_openai_enabled_switch"))
      composeTestRule.onNodeWithTag("settings_openai_details_panel").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_openai_base_url_input").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_openai_api_key_input").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_openai_enabled_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_openai_base_url_input"))
      composeTestRule.onNodeWithTag("settings_openai_details_panel").assertExists()
      composeTestRule.onNodeWithTag("settings_openai_base_url_input").assertExists()
      composeTestRule.onNodeWithTag("settings_openai_api_key_input").assertExists()

      // 4. Sound & Playback: Crossfade duration pills, Adaptive quality, Mobile bitrate cap, USB DAC options hidden when OFF/overridden
      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_crossfade_switch"))
      composeTestRule.onNodeWithTag("settings_crossfade_duration_row").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_crossfade_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_crossfade_duration_row").assertExists()

      composeTestRule.onNodeWithTag("settings_adaptive_audio_switch").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_bit_perfect_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_adaptive_audio_switch").assertExists()

      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_mobile_data_transcode_switch"))
      composeTestRule.onNodeWithTag("settings_mobile_data_bitrate_panel").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_mobile_data_transcode_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_mobile_data_bitrate_panel").assertExists()

      composeTestRule.onNodeWithTag("settings_screen_list")
        .performScrollToNode(androidx.compose.ui.test.hasTestTag("settings_usb_dac_support_switch"))
      composeTestRule.onNodeWithTag("settings_usb_dac_details_panel").assertDoesNotExist()
      composeTestRule.onNodeWithTag("settings_usb_dac_support_switch").performClick()
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("settings_usb_dac_details_panel").assertExists()
    } finally {
      com.example.ui.theme.ZuneThemeColorController.resetToDefault()
    }
  }

  @Test
  fun nowPlayingScreen_extractsAlbumArtDominantColorAndRendersAnimatedBlurBackdrop(): Unit = runBlocking {
    com.example.ui.theme.ZuneThemeColorController.resetToDefault()
    try {
      // 1. Create a vibrant emerald-green album cover bitmap and neutral purple artist bitmap
      val albumBitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
      albumBitmap.eraseColor(android.graphics.Color.rgb(16, 224, 118))
      val albumDrawable = android.graphics.drawable.BitmapDrawable(context.resources, albumBitmap)

      val artistBitmap = android.graphics.Bitmap.createBitmap(32, 32, android.graphics.Bitmap.Config.ARGB_8888)
      artistBitmap.eraseColor(android.graphics.Color.rgb(210, 40, 220))
      val artistDrawable = android.graphics.drawable.BitmapDrawable(context.resources, artistBitmap)

      val track = com.example.model.Track(
        id = "trk_album_blur",
        ratingKey = "trk_album_blur",
        title = "Midnight City",
        artist = "M83",
        album = "Hurry Up, We're Dreaming",
        durationMs = 243_000L,
        streamUrl = "http://plex.local/stream/1",
        thumbUrl = "http://plex.local/album/m83.jpg",
        artistThumbUrl = "http://plex.local/artist/m83.jpg"
      )

      val albumKey = com.example.data.remote.OnlineArtworkClient.albumCacheKey(track.artist, track.album)
      com.example.ui.theme.ZuneThemeColorController.resolveAlbumBackdropGradientPalette(
        context = context,
        artistName = track.artist,
        albumTitle = track.album,
        albumArtworkUrl = "",
        fallbackArtistArtworkUrl = ""
      )
      assertTrue(
        com.example.ui.theme.ZuneThemeColorController.matchesActiveAlbumBackdrop(
          artistName = track.artist,
          albumTitle = track.album,
          sourceKey = albumKey
        )
      )

      // 2. Load album artwork drawable -> extracts emerald dominant color & blurred backdrop bitmap
      com.example.ui.theme.ZuneThemeColorController.onAlbumArtworkDrawableLoaded(
        artistName = track.artist,
        albumTitle = track.album,
        sourceKey = albumKey,
        drawable = albumDrawable
      )

      val albumPalette = com.example.ui.theme.ZuneThemeColorController.activeAlbumBackdropPalette
      assertTrue(
        "Album art dominant color should be emerald green, got R=${albumPalette.dominantColor.red} G=${albumPalette.dominantColor.green} B=${albumPalette.dominantColor.blue}",
        albumPalette.dominantColor.green > albumPalette.dominantColor.red &&
          albumPalette.dominantColor.green > albumPalette.dominantColor.blue
      )
      assertNotNull(
        "Blurred album art backdrop bitmap should be generated",
        com.example.ui.theme.ZuneThemeColorController.activeBlurredAlbumBackdrop
      )

      // 3. Loading an artist photo must NOT clobber the active album-art dominant backdrop palette
      com.example.ui.theme.ZuneThemeColorController.onArtistArtworkDrawableLoaded(
        artistName = track.artist,
        sourceKey = com.example.data.remote.OnlineArtworkClient.artistCacheKey(track.artist),
        drawable = artistDrawable
      )
      val afterArtistLoad = com.example.ui.theme.ZuneThemeColorController.activeAlbumBackdropPalette
      assertTrue(
        "Album art dominant green must remain preserved after artist photo loads",
        afterArtistLoad.dominantColor.green > afterArtistLoad.dominantColor.red
      )

      // 4. Render NowPlayingScreen and confirm album-art backdrop + subtle animated blur layers exist
      composeTestRule.setContent {
        com.example.ui.theme.MyApplicationTheme {
          com.example.ui.screens.NowPlayingScreen(
            playbackState = com.example.model.PlaybackState(
              currentTrack = track,
              isPlaying = true,
              positionMs = 42_000L,
              durationMs = track.durationMs
            ),
            onCollapse = {},
            onTogglePlayPause = {},
            onNext = {},
            onPrevious = {},
            onSeekTo = {},
            onToggleShuffle = {},
            onToggleRepeat = {},
            onToggleFavorite = {},
            onSelectQueueIndex = {},
            playbackSettings = com.example.model.PlaybackSettings(
              dynamicBackdropBlurEnabled = true,
              backdropBlurScale = 1.0f
            )
          )
        }
      }

      composeTestRule.mainClock.advanceTimeBy(150L)
      composeTestRule.waitForIdle()

      composeTestRule.onNodeWithTag("now_playing_dynamic_gradient_background").assertExists()
      composeTestRule.onNodeWithTag("now_playing_album_blur_backdrop").assertExists()
      composeTestRule.onNodeWithTag("now_playing_artist_backdrop").assertExists()
      composeTestRule.onNodeWithTag("now_playing_animated_blur_aura").assertExists()
      composeTestRule.onNodeWithTag("now_playing_hardware_backdrop_surface").assertExists()
    } finally {
      com.example.ui.theme.ZuneThemeColorController.resetToDefault()
    }
  }

  @Test
  fun lyricsViewer_showsTranslateOptionOnlyForNonEnglishFontAndRendersModes() {
    val englishTrack = com.example.model.Track(
      id = "trk_en",
      ratingKey = "trk_en",
      title = "Digital Love",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 298_000L,
      streamUrl = "http://plex.local/en.flac"
    )
    val englishSynced = listOf(
      com.example.data.remote.SyncedLyricLine(5_000L, "Last night I had a dream about you"),
      com.example.data.remote.SyncedLyricLine(10_000L, "In this dream I'm dancing right beside you")
    )

    val japaneseTrack = com.example.model.Track(
      id = "trk_jp",
      ratingKey = "trk_jp",
      title = "Yoru ni Kakeru",
      artist = "YOASOBI",
      album = "THE BOOK",
      durationMs = 261_000L,
      streamUrl = "http://plex.local/jp.flac"
    )
    val japaneseSynced = listOf(
      com.example.data.remote.SyncedLyricLine(5_000L, "沈むように溶けてゆくように"),
      com.example.data.remote.SyncedLyricLine(10_000L, "二人だけの空が広がる夜に")
    )

    var activeTrack by mutableStateOf(englishTrack)
    var activeSynced by mutableStateOf(englishSynced)
    var activeTranslation by mutableStateOf(com.example.data.remote.LyricsTranslationState(trackKey = "trk_en"))
    var translateClickedCount = 0
    var openAiSettingsClickedCount = 0

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.components.ZuneSyncedLyricsViewer(
          track = activeTrack,
          syncedLines = activeSynced,
          plainLyrics = "",
          positionMs = 6_000L,
          durationMs = activeTrack.durationMs,
          isPlaying = true,
          isBuffering = false,
          isLoadingLyrics = false,
          lyricsSource = "LRCLIB",
          audioSignalPathLabel = "Direct FLAC 24-bit",
          isBitPerfectActive = true,
          onSeekTo = {},
          onRefreshLyrics = {},
          translationState = activeTranslation,
          onTranslateLyrics = { translateClickedCount++ },
          onSelectTranslationMode = { mode ->
            activeTranslation = activeTranslation.copy(displayMode = mode)
          },
          onOpenAiSettings = { openAiSettingsClickedCount++ },
          onDismissTranslationNotice = {
            activeTranslation = activeTranslation.copy(errorMessage = null, needsAiProviderConfig = false)
          }
        )
      }
    }

    composeTestRule.waitForIdle()
    // 1. English lyrics -> Translate button must NOT appear
    composeTestRule.onNodeWithTag("translate_lyrics_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("lyrics_translation_mode_bar").assertDoesNotExist()

    // 2. Switch to Japanese synced lyrics -> Translate EN button appears
    activeTrack = japaneseTrack
    activeSynced = japaneseSynced
    activeTranslation = com.example.data.remote.LyricsTranslationState(trackKey = "trk_jp")
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("translate_lyrics_button").assertExists()
    composeTestRule.onNodeWithTag("translate_lyrics_button").performClick()
    assertEquals(1, translateClickedCount)

    // 3. If AI provider is not configured -> shows inline notice + AI SETTINGS redirect action
    activeTranslation = com.example.data.remote.LyricsTranslationState(
      trackKey = "trk_jp",
      detectedScript = "Japanese",
      needsAiProviderConfig = true,
      errorMessage = "Configure an OpenAI-compatible AI provider in Settings → AI Provider to translate Japanese lyrics."
    )
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("lyrics_translation_notice").assertExists()
    composeTestRule.onNodeWithTag("lyrics_open_ai_settings_button").performClick()
    assertEquals(1, openAiSettingsClickedCount)

    // 4. Populate completed translation -> mode bar appears & renders bilingual + English-only lyrics
    activeTranslation = com.example.data.remote.LyricsTranslationState(
      trackKey = "trk_jp",
      detectedScript = "Japanese",
      translatedLines = listOf(
        "As though sinking, as though melting away",
        "Into a night sky made only for the two of us"
      ),
      displayMode = com.example.data.remote.LyricsDisplayMode.BILINGUAL,
      providerLabel = "OpenAI • gpt-4o-mini"
    )
    composeTestRule.waitForIdle()

    composeTestRule.onNodeWithTag("lyrics_translation_mode_bar").assertExists()
    composeTestRule.onNodeWithTag("lyrics_mode_original").assertExists()
    composeTestRule.onNodeWithTag("lyrics_mode_bilingual").assertExists()
    composeTestRule.onNodeWithTag("lyrics_mode_english").assertExists()
    composeTestRule.onNodeWithText("沈むように溶けてゆくように").assertExists()
    composeTestRule.onNodeWithText("As though sinking, as though melting away").assertExists()

    // Switch to English-only mode -> original Japanese line hidden, realistic English line visible
    composeTestRule.onNodeWithTag("lyrics_mode_english").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("As though sinking, as though melting away").assertExists()
    composeTestRule.onNodeWithText("沈むように溶けてゆくように").assertDoesNotExist()
  }

  @Test
  fun openAiLyricsTranslation_buildsAlignedPayloadAndParsesMarkdownOrNumberedFallback() {
    val sourceLines = listOf(
      "騒がしい日々に笑えない君に",
      "思い付く限り眩しい明日を",
      ""
    )
    val payload = com.example.data.remote.OpenAiCompatibleClient.buildLyricsTranslationPayload(
      model = "gpt-4o-mini",
      trackTitle = "Yoru ni Kakeru",
      artistName = "YOASOBI",
      detectedScript = "Japanese",
      lines = sourceLines
    )
    assertEquals("gpt-4o-mini", payload.getString("model"))
    val messages = payload.getJSONArray("messages")
    assertEquals(2, messages.length())
    assertTrue(messages.getJSONObject(0).getString("content").contains("EXACTLY 3 items"))

    // 1. Standard JSON wrapped in markdown code fence
    val fencedResponse = """
      {
        "choices": [
          {
            "message": {
              "content": "```json\n{\"detected_language\":\"Japanese\",\"translations\":[\"To you who can't smile through noisy days\",\"Here's the brightest tomorrow I can dream of\",\"\"]}\n```"
            }
          }
        ]
      }
    """.trimIndent()
    val parsedJson = com.example.data.remote.OpenAiCompatibleClient.parseLyricsTranslationResponse(
      responseBody = fencedResponse,
      expectedLineCount = 3
    )
    assertNotNull(parsedJson)
    assertEquals("Japanese", parsedJson!!.detectedLanguage)
    assertEquals(3, parsedJson.translatedLines.size)
    assertEquals("To you who can't smile through noisy days", parsedJson.translatedLines[0])
    assertEquals("Here's the brightest tomorrow I can dream of", parsedJson.translatedLines[1])
    assertEquals("", parsedJson.translatedLines[2])

    // 2. Numbered plain-text fallback from local open-weight model + padding to expectedLineCount
    val fallbackResponse = """
      {
        "choices": [
          {
            "message": {
              "content": "1. To you who can't smile through noisy days\n2. Here's the brightest tomorrow I can dream of"
            }
          }
        ]
      }
    """.trimIndent()
    val parsedFallback = com.example.data.remote.OpenAiCompatibleClient.parseLyricsTranslationResponse(
      responseBody = fallbackResponse,
      expectedLineCount = 3
    )
    assertNotNull(parsedFallback)
    assertEquals(3, parsedFallback!!.translatedLines.size)
    assertEquals("To you who can't smile through noisy days", parsedFallback.translatedLines[0])
    assertEquals("", parsedFallback.translatedLines[2])

    // 3. Verify OnlineLyricsClient selects English-font (Romanized) lyrics when searching LRCLIB candidates
    val lrcLibCandidates = org.json.JSONArray(
      """
      [
        {
          "id": 101,
          "trackName": "Tum Hi Ho",
          "artistName": "Arijit Singh",
          "duration": 262.0,
          "instrumental": false,
          "syncedLyrics": "[00:12.00] हम तेरे बिन अब रह नहीं सकते\n[00:18.00] तेरे बिना क्या वजूद मेरा",
          "plainLyrics": "हम तेरे बिन अब रह नहीं सकते\nतेरे बिना क्या वजूद मेरा"
        },
        {
          "id": 102,
          "trackName": "Tum Hi Ho (Romanized)",
          "artistName": "Arijit Singh",
          "duration": 262.0,
          "instrumental": false,
          "syncedLyrics": "[00:12.00] Hum tere bin ab reh nahi sakte\n[00:18.00] Tere bina kya wajood mera",
          "plainLyrics": "Hum tere bin ab reh nahi sakte\nTere bina kya wajood mera"
        }
      ]
      """.trimIndent()
    )
    val lyricsClient = com.example.data.remote.OnlineLyricsClient()
    val englishFontMatch = lyricsClient.selectBestLrcLibMatch(
      array = lrcLibCandidates,
      targetDurationSec = 262,
      requireEnglishFont = true
    )
    assertNotNull(englishFontMatch)
    assertTrue(englishFontMatch!!.text.contains("Hum tere bin ab reh nahi sakte"))
    assertTrue(englishFontMatch.source.contains("EN Font"))
  }

  @Test
  fun persistentPlexClientIdentity_nowPlayingFavorite_wholeLibraryIndex_guestDjAndSeeking() {
    // 1. Verify PlexServerStorage generates a single persistent X-Plex-Client-Identifier per installation
    //    and preserves it across calls and across MusicPlayerManager + PlexApiClient
    val storage = com.example.data.local.PlexServerStorage(context)
    val persistentClientId = storage.getOrCreateClientIdentifier()
    assertTrue("Client identifier must be non-blank and prefixed", persistentClientId.startsWith("zune-plexamp-"))
    assertEquals(
      "Subsequent calls must return the exact same device client identifier",
      persistentClientId,
      com.example.data.local.PlexServerStorage.getOrCreatePersistentClientIdentifier(context)
    )
    assertEquals(
      "PlexApiClient must use the shared persistent client identifier",
      persistentClientId,
      com.example.data.remote.PlexApiClient().clientIdentifier
    )

    val playerManager = com.example.data.player.MusicPlayerManager(context)
    playerManager.updateActiveServer(
      serverUrl = "http://192.168.1.50:32400",
      token = "plex_tok_persistent"
    )

    // 2. Verify multiple song playbacks and transcode/direct URL builders NEVER generate a new X-Plex-Client-Identifier
    val track1 = com.example.model.Track(
      id = "901",
      ratingKey = "901",
      title = "Digital Love",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 301_000L,
      year = 2001,
      genre = "Electronic",
      format = "FLAC",
      streamUrl = "http://192.168.1.50:32400/library/parts/9011/file.flac?X-Plex-Token=plex_tok_persistent"
    )
    val track2 = com.example.model.Track(
      id = "902",
      ratingKey = "902",
      title = "Something About Us",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 232_000L,
      year = 2001,
      genre = "Electronic",
      format = "FLAC",
      streamUrl = "http://192.168.1.50:32400/library/parts/9022/file.flac?X-Plex-Token=plex_tok_persistent"
    )
    val track3 = com.example.model.Track(
      id = "903",
      ratingKey = "903",
      title = "Veridis Quo",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 345_000L,
      year = 2001,
      genre = "Electronic",
      format = "FLAC",
      streamUrl = "http://192.168.1.50:32400/library/parts/9033/file.flac?X-Plex-Token=plex_tok_persistent"
    )

    val oggUrl1 = playerManager.buildPlexOggTranscodeUrl(track1).orEmpty()
    val oggUrl2 = playerManager.buildPlexOggTranscodeUrl(track2).orEmpty()
    val universalUrl1 = playerManager.buildUniversalTranscodeUrl(track1, maxBitrate = 320, offsetSeconds = 45L).orEmpty()
    val universalUrl2 = playerManager.buildUniversalTranscodeUrl(track2, maxBitrate = 320, offsetSeconds = 0L).orEmpty()
    val bitPerfectUrl1 = playerManager.buildBitPerfectDirectUrl(track1.copy(streamUrl = "")).orEmpty()
    val bitPerfectUrl2 = playerManager.buildBitPerfectDirectUrl(track2.copy(streamUrl = "")).orEmpty()

    assertTrue(oggUrl1.contains("X-Plex-Client-Identifier=$persistentClientId"))
    assertTrue(oggUrl2.contains("X-Plex-Client-Identifier=$persistentClientId"))
    assertTrue(universalUrl1.contains("X-Plex-Client-Identifier=$persistentClientId"))
    assertTrue(universalUrl2.contains("X-Plex-Client-Identifier=$persistentClientId"))
    assertTrue("Seek offset must be encoded in universal transcode URL", universalUrl1.contains("&offset=45"))
    assertTrue(bitPerfectUrl1.contains("X-Plex-Client-Identifier=$persistentClientId"))
    assertTrue(bitPerfectUrl2.contains("X-Plex-Client-Identifier=$persistentClientId"))

    // 3. Verify whole-library index enrichment in MusicPlayerManager resolves missing streamUrl & durationMs in 0ms
    playerManager.updateLibraryCatalog(listOf(track1, track2, track3))
    val sparsePlaylistTrack = com.example.model.Track(
      id = "902",
      ratingKey = "902",
      title = "Something About Us",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 0L,
      streamUrl = "" // Missing direct part URL as often returned in partial/playlist items
    )
    val enrichedTrack = playerManager.enrichTrackFromLibraryIndex(sparsePlaylistTrack)
    assertEquals(track2.streamUrl, enrichedTrack.streamUrl)
    assertEquals(track2.durationMs, enrichedTrack.durationMs)
    assertEquals(track2.genre, enrichedTrack.genre)

    // 4. Verify Now Playing Favorite / Love icon toggles immediately in 0ms across currentTrack, queue, and catalog
    playerManager.updateTrackFavoriteState(ratingKey = "901", isFavorite = true)
    val enrichedAfterFav = playerManager.enrichTrackFromLibraryIndex(track1.copy(isFavorite = false))
    assertTrue("Whole library index in playerManager must reflect favorite state immediately", enrichedAfterFav.isFavorite)

    // 5. Verify NowPlayingScreen favorite button and Guest DJ selection responsiveness in Compose
    var currentPlaybackState by androidx.compose.runtime.mutableStateOf(
      com.example.model.PlaybackState(
        currentTrack = track1.copy(isFavorite = false),
        isPlaying = true,
        positionMs = 30_000L,
        durationMs = 0L, // Simulate 0L durationMs from live transcode stream -> must fall back to track.durationMs
        queue = listOf(track1, track2, track3),
        queueIndex = 0,
        djMode = com.example.model.DjMode.OFF,
        sonicAnalysisStatus = com.example.model.PlexSonicAnalysisStatus.ENABLED
      )
    )
    var currentSettings by androidx.compose.runtime.mutableStateOf(
      com.example.model.PlaybackSettings(djMode = com.example.model.DjMode.OFF)
    )
    var lastSeekTargetMs = -1L

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.screens.NowPlayingScreen(
          playbackState = currentPlaybackState,
          onCollapse = {},
          onTogglePlayPause = {},
          onNext = {},
          onPrevious = {},
          onSeekTo = { targetMs ->
            lastSeekTargetMs = targetMs
            currentPlaybackState = currentPlaybackState.copy(positionMs = targetMs)
          },
          onToggleShuffle = {},
          onToggleRepeat = {},
          onToggleFavorite = { toggledTrack ->
            val updatedFav = !toggledTrack.isFavorite
            currentPlaybackState = currentPlaybackState.copy(
              currentTrack = toggledTrack.copy(isFavorite = updatedFav)
            )
          },
          onCycleVisualizerMode = {},
          onSelectQueueIndex = {},
          playbackSettings = currentSettings,
          onUpdatePlaybackSettings = { updated ->
            currentSettings = updated
            currentPlaybackState = currentPlaybackState.copy(djMode = updated.djMode)
          }
        )
      }
    }

    composeTestRule.waitForIdle()

    // Click Favorite/Love button on Now Playing -> immediately toggles currentTrack.isFavorite to true
    composeTestRule.onNodeWithTag("favorite_button").assertExists()
    composeTestRule.onNodeWithTag("favorite_button").performClick()
    composeTestRule.waitForIdle()
    assertTrue("Clicking favorite button on Now Playing must toggle currentTrack.isFavorite", currentPlaybackState.currentTrack!!.isFavorite)

    // Tap center of scrub bar to seek to ~50% of track even when playbackState.durationMs == 0L (falls back to track1.durationMs = 301_000L)
    composeTestRule.onNodeWithTag("track_scrub_bar").performClick()
    composeTestRule.waitForIdle()
    assertTrue("Scrub bar click must seek into mid-track ($lastSeekTargetMs)", lastSeekTargetMs in 130_000L..170_000L)

    // Click Guest DJ pill on Now Playing -> select DJ Stretch -> immediately updates djMode and dismisses sheet
    composeTestRule.onNodeWithTag("now_playing_guest_dj_button").performClick()
    composeTestRule.waitForIdle()
    val stretchTag = "guest_dj_sheet_option_${com.example.model.DjMode.DJ_STRETCH.id}"
    composeTestRule.onNodeWithTag(stretchTag).performClick()
    composeTestRule.waitForIdle()
    assertEquals(com.example.model.DjMode.DJ_STRETCH, currentSettings.djMode)
    assertEquals(com.example.model.DjMode.DJ_STRETCH, currentPlaybackState.djMode)

    playerManager.release()
  }

  @Test
  fun playlistAddRemove_guestDjSingleTrackExpansion_cachedLibraryAdoption_andSmoothPlayback() = kotlinx.coroutines.runBlocking {
    val db = com.example.data.local.AppDatabase.getDatabase(context)
    val dao = db.plexDao()

    // 1. Verify Cached Library Adoption: tracks indexed under an older/different serverId are rebound to activeServerId
    val oldServerId = "srv_old_session_1"
    val newActiveServerId = "srv_active_session_2"
    dao.clearTracksForServer(oldServerId)
    dao.clearTracksForServer(newActiveServerId)

    val cachedEntities = (1..15).map { idx ->
      com.example.data.local.IndexedTrackEntity(
        ratingKey = "cached_rk_$idx",
        serverId = oldServerId,
        sectionId = "1",
        parentRatingKey = "alb_${(idx % 3) + 1}",
        title = "Cached Synth Track $idx",
        artist = if (idx % 2 == 0) "The Midnight" else "FM-84",
        album = "Album ${(idx % 3) + 1}",
        durationMs = 210_000L + idx * 1000L,
        trackIndex = idx,
        year = 2016 + (idx % 6),
        genre = if (idx % 3 == 0) "Outrun" else "Synthwave",
        bitrate = "1411 kbps",
        format = "FLAC",
        streamUrl = "http://192.168.1.50:32400/library/parts/$idx/file.flac",
        thumbUrl = "",
        artistThumbUrl = "",
        addedAt = 1_700_000_000L + idx
      )
    }
    dao.upsertIndexedTracks(cachedEntities)
    dao.backfillAlbumsFromTracks(oldServerId)
    dao.backfillArtistsFromTracks(oldServerId)

    assertEquals(0, dao.getTrackCountForServer(newActiveServerId))
    assertTrue(dao.getTotalIndexedTracksCount() >= 15)

    // Adopt cached library into newActiveServerId
    dao.adoptAllIndexedLibraryToServer(newActiveServerId)
    assertTrue("Cached library tracks must be adopted into active server", dao.getTrackCountForServer(newActiveServerId) >= 15)
    assertTrue("Cached library albums must be adopted into active server", dao.getAlbumsDeltaForServer(newActiveServerId, 50, 0).size >= 3)
    assertTrue("Cached library artists must be adopted into active server", dao.getArtistsDeltaForServer(newActiveServerId, 50, 0).size >= 2)

    // 2. Verify Plexamp Guest DJ generates a multi-track session via Plex Sonic APIs when Sonic Analysis is enabled
    val catalogModels = cachedEntities.map { it.toModel() }
    val fakeSonicSource = object : com.example.data.player.PlexSonicDataSource {
      override suspend fun fetchNearestTracks(ratingKey: String, limit: Int, maxDistance: Float?) =
        catalogModels.filter { it.ratingKey != ratingKey }.take(limit)

      override suspend fun fetchSonicPath(startRatingKey: String, endRatingKey: String, maxBridgeTracks: Int) =
        catalogModels.filter { it.ratingKey != startRatingKey && it.ratingKey != endRatingKey }.take(maxBridgeTracks)

      override suspend fun fetchArtistTracks(artistName: String, limit: Int) =
        catalogModels.filter { it.artist.equals(artistName, ignoreCase = true) }.take(limit)

      override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int) =
        catalogModels.take(limit)
    }

    for (djMode in com.example.model.DjMode.entries.filter { it != com.example.model.DjMode.OFF }) {
      val djResult = com.example.data.player.PlexampGuestDjEngine.buildQueue(
        mode = djMode,
        anchorTrack = catalogModels.first(),
        upcomingTracks = emptyList(),
        dataSource = fakeSonicSource,
        sonicAnalysisEnabled = true
      )
      assertNotNull("Guest DJ ${djMode.title} must succeed when Sonic Analysis is enabled", djResult)
      assertTrue(
        "Guest DJ ${djMode.title} must expand a 1-track queue via Plex Sonic APIs (got ${djResult!!.tracks.size})",
        djResult.tracks.size >= 4
      )
      assertEquals(catalogModels.first().ratingKey, djResult.tracks.first().ratingKey)
    }

    // 3. Verify Direct Playlist Add & Remove persistence in PlaylistStorage
    val playlistStorage = com.example.data.local.PlaylistStorage(context)
    val sampleTrackA = catalogModels[0]
    val sampleTrackB = catalogModels[1]
    val sampleTrackC = catalogModels[2]

    val initialPlaylist = com.example.model.Playlist(
      id = "pl-custom-test-sync",
      title = "Roadtrip Mix",
      description = "Custom test mix",
      trackCount = 1,
      durationTotalMs = sampleTrackA.durationMs,
      tracks = listOf(sampleTrackA)
    )
    playlistStorage.saveOrUpdatePlaylist(initialPlaylist)

    // Add sampleTrackB and sampleTrackC
    val afterAdd = initialPlaylist.copy(
      tracks = initialPlaylist.tracks + listOf(sampleTrackB, sampleTrackC),
      trackCount = 3
    )
    playlistStorage.saveOrUpdatePlaylist(afterAdd)
    val loadedAfterAdd = playlistStorage.getSavedPlaylists().first { it.id == "pl-custom-test-sync" }
    assertEquals(3, loadedAfterAdd.tracks.size)
    assertTrue(loadedAfterAdd.tracks.any { it.ratingKey == sampleTrackB.ratingKey })

    // Remove sampleTrackB
    val remainingTracks = loadedAfterAdd.tracks.filterNot { it.ratingKey == sampleTrackB.ratingKey }
    playlistStorage.saveOrUpdatePlaylist(loadedAfterAdd.copy(tracks = remainingTracks, trackCount = remainingTracks.size))
    val loadedAfterRemove = playlistStorage.getSavedPlaylists().first { it.id == "pl-custom-test-sync" }
    assertEquals(2, loadedAfterRemove.tracks.size)
    assertEquals(false, loadedAfterRemove.tracks.any { it.ratingKey == sampleTrackB.ratingKey })
  }

  @Test
  fun automaticMobileDataTranscodingToggle_transcodesNonOfflineTracksAndPersistsSetting() {
    val settingsStorage = com.example.data.local.PlaybackSettingsStorage(context)
    var currentSettings by androidx.compose.runtime.mutableStateOf(
      settingsStorage.getSettings().copy(
        alwaysTranscodeOnMobileData = true,
        mobileDataMaxBitrateKbps = 128,
        bitPerfectStreamingEnabled = true
      )
    )

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        androidx.compose.foundation.layout.Column(
          modifier = androidx.compose.ui.Modifier
            .fillMaxSize()
            .verticalScroll(androidx.compose.foundation.rememberScrollState())
        ) {
          com.example.ui.components.ZuneStorageSection(
            metrics = com.example.data.storage.StorageMetricsSnapshot(),
            onSelectVolume = {},
            onSetSmartCacheLimitMb = {},
            onSetOfflineDownloadLimitMb = {},
            onToggleAggressiveSmartCache = {},
            onToggleDownloadOverWifiOnly = {},
            onClearSmartCache = {},
            onClearAllDownloads = {},
            alwaysTranscodeOnMobileData = currentSettings.alwaysTranscodeOnMobileData,
            mobileDataMaxBitrateKbps = currentSettings.mobileDataMaxBitrateKbps,
            onToggleAlwaysTranscodeOnMobileData = { enabled ->
              currentSettings = currentSettings.copy(alwaysTranscodeOnMobileData = enabled)
              settingsStorage.saveSettings(currentSettings)
            },
            onSelectMobileDataMaxBitrateKbps = { kbps ->
              currentSettings = currentSettings.copy(mobileDataMaxBitrateKbps = kbps)
              settingsStorage.saveSettings(currentSettings)
            }
          )
        }
      }
    }

    composeTestRule.waitForIdle()

    // 1. Verify the Automatic Server-Side Transcoding on Mobile Data toggle and bitrate chips are rendered
    composeTestRule.onNodeWithTag("storage_mobile_data_transcode_switch").performScrollTo().assertExists()
    composeTestRule.onNodeWithTag("storage_mobile_data_bitrate_panel").performScrollTo().assertExists()

    // 2. Select 192 kbps bitrate cap chip -> updates state and persists to PlaybackSettingsStorage
    composeTestRule.onNodeWithTag("storage_mobile_data_bitrate_192").performScrollTo().performClick()
    composeTestRule.waitForIdle()
    assertEquals(192, currentSettings.mobileDataMaxBitrateKbps)
    assertEquals(192, settingsStorage.getSettings().mobileDataMaxBitrateKbps)

    // 3. Toggle off and back on -> updates state and persists to PlaybackSettingsStorage
    composeTestRule.onNodeWithTag("storage_mobile_data_transcode_switch").performClick()
    composeTestRule.waitForIdle()
    assertEquals(false, currentSettings.alwaysTranscodeOnMobileData)
    assertEquals(false, settingsStorage.getSettings().alwaysTranscodeOnMobileData)

    composeTestRule.onNodeWithTag("storage_mobile_data_transcode_switch").performClick()
    composeTestRule.waitForIdle()
    assertEquals(true, currentSettings.alwaysTranscodeOnMobileData)
    assertEquals(true, settingsStorage.getSettings().alwaysTranscodeOnMobileData)

    // 4. Verify MusicPlayerManager builds server-side Ogg Opus transcode URL at the configured bitrate cap
    val playerManager = com.example.data.player.MusicPlayerManager(context)
    playerManager.updateActiveServer("http://192.168.1.50:32400", "plex_token_123")
    playerManager.updatePlaybackSettings(currentSettings)

    val nonOfflineFlacTrack = com.example.model.Track(
      id = "trk_cellular_flac_1",
      ratingKey = "9901",
      title = "Digital Love",
      artist = "Daft Punk",
      album = "Discovery",
      durationMs = 301_000L,
      format = "FLAC",
      bitrate = "1411 kbps",
      streamUrl = "http://192.168.1.50:32400/library/parts/9901/file.flac?X-Plex-Token=plex_token_123"
    )
    assertEquals(false, playerManager.isTrackAvailableOffline(nonOfflineFlacTrack))

    val oggTranscodeUrl = playerManager.buildPlexOggTranscodeUrl(
      track = nonOfflineFlacTrack,
      maxBitrate = currentSettings.mobileDataMaxBitrateKbps,
      audioCodec = "opus"
    ).orEmpty()
    assertTrue("Server-side transcode URL must target start.ogg", oggTranscodeUrl.contains("/music/:/transcode/universal/start.ogg"))
    assertTrue("Server-side transcode URL must enforce maxAudioBitrate=192", oggTranscodeUrl.contains("maxAudioBitrate=192"))
    assertTrue("Server-side transcode URL must set directPlay=0&directStream=0", oggTranscodeUrl.contains("directPlay=0&directStream=0"))

    playerManager.release()
  }

  @Test
  fun nowPlayingGuestDjOptions_autoPopulatesPlaylistAndPartiallyBuffersNextFewTracksForSmoothSkips() {
    val catalog = (1..15).map { idx ->
      com.example.model.Track(
        id = "dj_buf_trk_$idx",
        ratingKey = "dj_buf_$idx",
        title = "Algorithmic Track $idx",
        artist = if (idx % 2 == 0) "Daft Punk" else "Justice",
        album = "Electronic Anthology ${(idx - 1) / 3 + 1}",
        genre = if (idx % 3 == 0) "French House" else "Synthwave",
        year = 2001 + idx,
        durationMs = 210_000L + idx * 3_000L,
        format = "FLAC",
        bitrate = "1411 kbps",
        streamUrl = "http://127.0.0.1:32400/library/parts/dj_buf_$idx/file.flac"
      )
    }

    val playerManager = com.example.data.player.MusicPlayerManager(context)
    val playlistStorage = com.example.data.local.PlaylistStorage(context)
    var autoPopulatedDjPlaylist: com.example.model.Playlist? = null

    playerManager.onDjQueuePopulated = { djMode, djQueue, summary ->
      if (djMode != com.example.model.DjMode.OFF && djQueue.isNotEmpty()) {
        val pl = com.example.model.Playlist(
          id = "pl_guest_dj_session",
          title = "Guest DJ: ${djMode.title}",
          description = summary.ifBlank { djMode.subtitle },
          trackCount = djQueue.size,
          durationTotalMs = djQueue.sumOf { it.durationMs },
          tracks = djQueue
        )
        playlistStorage.saveOrUpdatePlaylist(pl)
        autoPopulatedDjPlaylist = pl
      }
    }

    playerManager.configureSonicGuestDj(
      sectionId = "1",
      dataSourceProvider = {
        object : com.example.data.player.PlexSonicDataSource {
          override suspend fun fetchNearestTracks(ratingKey: String, limit: Int, maxDistance: Float?) =
            catalog.filter { it.ratingKey != ratingKey }.take(limit)
          override suspend fun fetchSonicPath(startRatingKey: String, endRatingKey: String, maxBridgeTracks: Int) =
            catalog.filter { it.ratingKey != startRatingKey && it.ratingKey != endRatingKey }.take(maxBridgeTracks)
          override suspend fun fetchArtistTracks(artistName: String, limit: Int) =
            catalog.filter { it.artist.equals(artistName, ignoreCase = true) }.take(limit)
          override suspend fun fetchEraTracks(targetYear: Int, spanYears: Int, limit: Int) =
            catalog.take(limit)
        }
      }
    )
    playerManager.updateSonicCapability(
      com.example.model.PlexSonicCapabilityState(
        status = com.example.model.PlexSonicAnalysisStatus.ENABLED,
        detailMessage = "Plex Sonic Analysis active on server"
      )
    )
    playerManager.updateLibraryCatalog(catalog)
    // Start with only a single track in the queue
    playerManager.playTrack(catalog.first(), listOf(catalog.first()))

    var testPlaybackSettings by androidx.compose.runtime.mutableStateOf(
      com.example.model.PlaybackSettings()
    )
    var liveState by androidx.compose.runtime.mutableStateOf(
      playerManager.playbackState.value
    )

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.screens.NowPlayingScreen(
          playbackState = liveState,
          playbackSettings = testPlaybackSettings,
          onTogglePlayPause = {},
          onNext = {
            playerManager.playNext()
            liveState = playerManager.playbackState.value
          },
          onPrevious = {
            playerManager.playPrevious()
            liveState = playerManager.playbackState.value
          },
          onSeekTo = {},
          onToggleShuffle = {
            playerManager.toggleShuffle()
            liveState = playerManager.playbackState.value
          },
          onToggleRepeat = {
            playerManager.toggleRepeat()
            liveState = playerManager.playbackState.value
          },
          onUpdatePlaybackSettings = { newSettings ->
            testPlaybackSettings = newSettings
            playerManager.updatePlaybackSettings(newSettings)
            liveState = playerManager.playbackState.value
          },
          onSelectQueueIndex = { idx ->
            playerManager.playTrackAtQueueIndex(idx)
            liveState = playerManager.playbackState.value
          },
          onToggleFavorite = {},
          onCollapse = {}
        )
      }
    }

    composeTestRule.waitForIdle()

    // 1. Verify large inline Guest DJ console, duplicate top-right Lyrics icon, and duplicate backdrop bitrate chip are removed
    composeTestRule.onNodeWithTag("now_playing_guest_dj_console").assertDoesNotExist()
    composeTestRule.onNodeWithTag("toggle_lyrics_button").assertDoesNotExist()
    composeTestRule.onNodeWithTag("now_playing_backdrop_quality_chip").assertDoesNotExist()

    // 2. Tap the compact top-right Guest DJ icon -> opens Guest DJ sheet -> select DJ Stretch to auto-populate queue & playlist
    composeTestRule.onNodeWithTag("now_playing_guest_dj_button").assertExists().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("guest_dj_modal_sheet").assertExists()
    composeTestRule.onNodeWithTag("guest_dj_sheet_option_${com.example.model.DjMode.DJ_STRETCH.id}")
      .assertExists()
      .performClick()
    composeTestRule.waitForIdle()

    val updatedState = playerManager.playbackState.value
    assertEquals(com.example.model.DjMode.DJ_STRETCH, updatedState.djMode)
    assertTrue(
      "Selecting a Guest DJ mode on Now Playing must automatically populate the queue from the library catalog (got ${updatedState.queue.size})",
      updatedState.queue.size >= 8
    )
    assertNotNull("Selecting a Guest DJ mode must automatically populate and persist the Guest DJ playlist", autoPopulatedDjPlaylist)
    assertEquals("Guest DJ: ${com.example.model.DjMode.DJ_STRETCH.title}", autoPopulatedDjPlaylist?.title)
    assertTrue((autoPopulatedDjPlaylist?.tracks?.size ?: 0) >= 8)

    // 3. Verify partial buffer sizes and offline exemption for next song (+1) and next few songs (+2..+4)
    assertEquals(1536L * 1024L, com.example.data.player.PlexAudioCacheManager.NEXT_TRACK_PARTIAL_BUFFER_BYTES)
    assertEquals(640L * 1024L, com.example.data.player.PlexAudioCacheManager.UPCOMING_SKIP_PARTIAL_BUFFER_BYTES)
    assertTrue(
      "Next track partial buffer must be larger than upcoming skip partial buffer",
      com.example.data.player.PlexAudioCacheManager.NEXT_TRACK_PARTIAL_BUFFER_BYTES >
        com.example.data.player.PlexAudioCacheManager.UPCOMING_SKIP_PARTIAL_BUFFER_BYTES
    )

    val cacheManager = com.example.data.player.PlexAudioCacheManager(context)
    val nextTrackKey = updatedState.queue[1].ratingKey
    val skipTrack2Key = updatedState.queue[2].ratingKey
    val prefixFileNext = cacheManager.getPartialPrefixFile(nextTrackKey)
    val prefixFileSkip2 = cacheManager.getPartialPrefixFile(skipTrack2Key)
    prefixFileNext.parentFile?.mkdirs()

    // Simulate a valid FLAC header partial prefix for next song (+1) and upcoming skip (+2)
    val flacNextBytes = ByteArray(512 * 1024)
    flacNextBytes[0] = 'f'.code.toByte()
    flacNextBytes[1] = 'L'.code.toByte()
    flacNextBytes[2] = 'a'.code.toByte()
    flacNextBytes[3] = 'C'.code.toByte()
    prefixFileNext.writeBytes(flacNextBytes)

    val flacSkipBytes = ByteArray(256 * 1024)
    flacSkipBytes[0] = 'f'.code.toByte()
    flacSkipBytes[1] = 'L'.code.toByte()
    flacSkipBytes[2] = 'a'.code.toByte()
    flacSkipBytes[3] = 'C'.code.toByte()
    prefixFileSkip2.writeBytes(flacSkipBytes)

    assertTrue(
      "Partial prefix buffer for next track must be recognized as valid partial buffer",
      cacheManager.hasPartialOrFullBuffer(nextTrackKey, minBytes = 256L * 1024L)
    )
    assertTrue(
      "Partial prefix buffer for upcoming skip track must be recognized as valid partial buffer",
      cacheManager.hasPartialOrFullBuffer(skipTrack2Key, minBytes = 128L * 1024L)
    )
    assertEquals(
      "Partially buffered track must not be marked as permanently cached offline",
      false,
      cacheManager.isCached(nextTrackKey)
    )

    prefixFileNext.delete()
    prefixFileSkip2.delete()
    cacheManager.release()
    playerManager.release()
  }

  @Test
  fun aiMixStudioHiddenWhenAiDisconnected_andWeakNonWifiSignalBuffersAggressivelyWhenNetworkGood() {
    val sampleTracks = listOf(
      com.example.model.Track(
        id = "sig_trk_1",
        ratingKey = "sig_trk_1",
        title = "Signal Test 1",
        artist = "Daft Punk",
        album = "Discovery",
        durationMs = 210_000L,
        streamUrl = "http://127.0.0.1:32400/library/parts/sig_trk_1/file.flac"
      )
    )

    var aiConfig by androidx.compose.runtime.mutableStateOf(
      com.example.model.OpenAiProviderConfig(
        enabled = false,
        apiBaseUrl = "",
        apiKey = "",
        model = ""
      )
    )

    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.screens.PlaylistsScreen(
          playlists = emptyList(),
          favoriteTracks = emptyList(),
          allTracks = sampleTracks,
          onPlayTrack = { _, _ -> },
          openAiProviderConfig = aiConfig
        )
      }
    }

    composeTestRule.waitForIdle()

    // 1. When AI is NOT connected, AI Mix Studio card must NOT be shown
    composeTestRule.onNodeWithTag("ai_playlist_studio_card").assertDoesNotExist()
    composeTestRule.onNodeWithTag("ai_provider_status_chip").assertDoesNotExist()

    // 2. When AI IS connected, AI Mix Studio card becomes visible
    aiConfig = com.example.model.OpenAiProviderConfig(
      enabled = true,
      providerLabel = "OpenAI",
      apiBaseUrl = "https://api.openai.com/v1",
      apiKey = "sk-live-test-key",
      model = "gpt-4o-mini"
    )
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("ai_playlist_studio_card").assertExists()
    composeTestRule.onNodeWithTag("ai_provider_status_chip").assertExists()

    // 3. Verify non-Wi-Fi signal strength tracking and aggressive opportunistic buffering when network is good
    val playerManager = com.example.data.player.MusicPlayerManager(context)
    val monitor = playerManager.networkMonitor

    // Switch to Cellular (non-Wi-Fi) and record mostly weak signal samples (levels 0 and 1)
    monitor.overrideNetworkStateForTesting(
      type = com.example.data.player.NetworkType.CELLULAR,
      isMetered = true,
      isConnected = true,
      downstreamBandwidthKbps = 350,
      measuredKbps = 300,
      signalLevel = 1,
      signalDbm = -110,
      clearSignalHistory = true
    )
    monitor.recordNonWifiSignalSample(signalLevel = 0, signalDbm = -118)
    monitor.recordNonWifiSignalSample(signalLevel = 1, signalDbm = -108)
    monitor.recordNonWifiSignalSample(signalLevel = 1, signalDbm = -106)

    val weakState = monitor.connectivityState.value
    assertTrue("Signal history must be detected as mostly weak", weakState.isSignalMostlyWeak)
    assertTrue("Weak signal ratio must be >= 0.5", weakState.weakSignalRatio >= 0.75f)
    assertEquals(
      "While network is still weak (level 1, 300 kbps), aggressive buffering waits for a good network window",
      false,
      weakState.shouldBufferAggressively
    )

    // Now cellular signal recovers to a good network window (level 4, -78 dBm, 4500 kbps)
    monitor.overrideNetworkStateForTesting(
      type = com.example.data.player.NetworkType.CELLULAR,
      isMetered = true,
      isConnected = true,
      downstreamBandwidthKbps = 4500,
      measuredKbps = 3800,
      signalLevel = 4,
      signalDbm = -78,
      clearSignalHistory = false
    )

    val goodWindowAfterWeakSignal = monitor.connectivityState.value
    assertTrue("Signal history remains mostly weak (3 weak out of 5 samples = 60%)", goodWindowAfterWeakSignal.isSignalMostlyWeak)
    assertTrue(
      "When signal history is mostly weak and network becomes good, shouldBufferAggressively must activate",
      goodWindowAfterWeakSignal.shouldBufferAggressively
    )
    assertTrue(
      "AdaptiveTransitLoadControl must engage 90s-240s aggressive recovery buffering when network is good after weak signal",
      playerManager.adaptiveLoadControl.isAggressiveRecoveryBuffering()
    )

    playerManager.release()
  }

  @Test
  fun clickingPlaylistOpensPlaylist_likingTrackAddsToFavoritesPlaylist_andIdleBackdropDoesNotSpinCpuLoop() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()
    val viewModel = com.example.viewmodel.ZuneViewModel(app)

    val testTrack1 = com.example.model.Track(
      id = "fav_test_track_101",
      ratingKey = "fav_test_track_101",
      title = "Starlight Velocity",
      artist = "Zune Horizon",
      album = "Midnight Pulse",
      durationMs = 215000L,
      streamUrl = "http://127.0.0.1:32400/library/parts/fav_test_track_101/file.flac",
      thumbUrl = "",
      isFavorite = false
    )
    val testTrack2 = com.example.model.Track(
      id = "pl_test_track_202",
      ratingKey = "pl_test_track_202",
      title = "Neon Drift",
      artist = "Zune Horizon",
      album = "Midnight Pulse",
      durationMs = 198000L,
      streamUrl = "http://127.0.0.1:32400/library/parts/pl_test_track_202/file.flac",
      thumbUrl = "",
      isFavorite = false
    )

    // 1. Liking a track immediately adds it to the "pl-favorites" ("Favorite Tracks") playlist
    viewModel.toggleFavorite(testTrack1)

    val favPlaylistAfterLike = viewModel.playlists.value.firstOrNull { it.id == "pl-favorites" }
    assertNotNull("Liking a track must immediately create or update the pl-favorites playlist", favPlaylistAfterLike)
    assertTrue(
      "pl-favorites playlist must contain the newly liked track",
      favPlaylistAfterLike!!.tracks.any { it.ratingKey == "fav_test_track_101" && it.isFavorite }
    )

    // Create a custom playlist as well
    viewModel.createCustomPlaylist(
      title = "Synthwave Drive",
      description = "Late night cruising",
      tracks = listOf(testTrack2)
    )
    val customPlaylist = viewModel.playlists.value.first { it.title == "Synthwave Drive" }

    // 2. Render PlaylistsScreen and verify clicking both Favorites & Starred and a playlist card opens that playlist
    var playedTrack: com.example.model.Track? = null
    composeTestRule.setContent {
      com.example.ui.theme.MyApplicationTheme {
        com.example.ui.screens.PlaylistsScreen(
          playlists = viewModel.playlists.value,
          favoriteTracks = viewModel.favoriteTracksFlow.value,
          allTracks = listOf(testTrack1, testTrack2),
          onPlayTrack = { trk, _ -> playedTrack = trk }
        )
      }
    }
    composeTestRule.waitForIdle()

    // Clicking the Favorites & Starred playlist card opens its track list showing the liked track
    composeTestRule.onNodeWithTag("favorites_playlist_card").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("favorites_playlist_tracks_section").assertExists()
    composeTestRule.onNodeWithTag("favorites_track_row_fav_test_track_101").assertExists()

    // Clicking the custom playlist card opens that playlist and displays its tracks
    composeTestRule.onNodeWithTag("playlists_kinetic_list")
      .performScrollToNode(androidx.compose.ui.test.hasTestTag("playlist_card_${customPlaylist.id}"))
    composeTestRule.onNodeWithTag("playlist_card_${customPlaylist.id}").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("playlist_opened_tracks_${customPlaylist.id}").assertExists()
    composeTestRule.onNodeWithTag("playlist_${customPlaylist.id}_track_row_pl_test_track_202").assertExists()

    // Clicking a track inside the opened playlist plays that track
    composeTestRule.onNodeWithTag("playlist_${customPlaylist.id}_track_row_pl_test_track_202").performClick()
    composeTestRule.waitForIdle()
    assertEquals("pl_test_track_202", playedTrack?.ratingKey)

    // 3. Verify ZuneBackdropLightingSurfaceView does not schedule a continuous background drift loop when playing without an active color transition
    val lightingView = com.example.ui.screens.ZuneBackdropLightingSurfaceView(app)
    lightingView.isPlaying = true
    assertEquals(
      "Steady-state playback without an active color transition must not schedule a continuous drift loop",
      false,
      lightingView.isDriftLoopScheduled
    )
  }

  @Test
  fun persistentMediaSessionInstance_reusedAcrossServiceAndTracks_andAtmosphericViewsUseHardwareCanvasAndGpuLayers() {
    val app = ApplicationProvider.getApplicationContext<android.app.Application>()

    // 1. Verify SystemMediaSessionController and ZuneMediaSessionService share a single persistent MediaSession instance
    val controller1 = com.example.data.player.SystemMediaSessionController(
      context = app,
      onPlayPauseToggle = {},
      onPlay = {},
      onPause = {},
      onSkipNext = {},
      onSkipPrevious = {},
      onSeekTo = {},
      onToggleShuffle = {},
      onToggleRepeat = {},
      onToggleFavorite = {},
      onStopPlayback = {},
      onSkipToQueueIndex = {}
    )
    val initialSessionInstance = controller1.mediaSession
    val initialSessionToken = initialSessionInstance.sessionToken

    // Releasing a controller instance must deactivate callbacks without destroying the single persistent MediaSession
    controller1.release()

    val controller2 = com.example.data.player.SystemMediaSessionController(
      context = app,
      onPlayPauseToggle = {},
      onPlay = {},
      onPause = {},
      onSkipNext = {},
      onSkipPrevious = {},
      onSeekTo = {},
      onToggleShuffle = {},
      onToggleRepeat = {},
      onToggleFavorite = {},
      onStopPlayback = {},
      onSkipToQueueIndex = {}
    )
    assertTrue(
      "Playback service and controllers must reuse the exact same persistent MediaSession instance",
      initialSessionInstance === controller2.mediaSession
    )
    assertEquals(initialSessionToken, controller2.mediaSession.sessionToken)

    val serviceController = org.robolectric.Robolectric.buildService(
      com.example.data.player.ZuneMediaSessionService::class.java
    ).create()
    val service = serviceController.get()
    assertEquals(
      "ZuneMediaSessionService must bind to the single persistent MediaSession token",
      controller2.mediaSession.sessionToken,
      service.sessionToken
    )

    // 2. Verify all Plex playback and transcode URLs share the single persistent media session ID across tracks
    val playerManager = com.example.data.player.MusicPlayerManager(app)
    playerManager.updateActiveServer("http://192.168.1.50:32400", "plex-token-xyz")
    val expectedSessionId = playerManager.persistentMediaSessionId
    assertTrue("Persistent media session ID must be non-blank", expectedSessionId.isNotBlank())
    assertEquals(expectedSessionId, controller2.persistentPlexMediaSessionId)

    val trackA = com.example.model.Track(
      id = "track_a_100",
      ratingKey = "track_a_100",
      title = "First Song",
      artist = "Artist A",
      album = "Album A",
      durationMs = 180_000L,
      streamUrl = "http://192.168.1.50:32400/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2Ftrack_a_100"
    )
    val trackB = com.example.model.Track(
      id = "track_b_200",
      ratingKey = "track_b_200",
      title = "Second Song",
      artist = "Artist B",
      album = "Album B",
      durationMs = 210_000L,
      streamUrl = "http://192.168.1.50:32400/music/:/transcode/universal/start.mp3?path=%2Flibrary%2Fmetadata%2Ftrack_b_200"
    )

    val oggUrlA = playerManager.buildPlexOggTranscodeUrl(trackA, maxBitrate = 192)!!
    val oggUrlB = playerManager.buildPlexOggTranscodeUrl(trackB, maxBitrate = 128)!!
    val mp3UrlA = playerManager.buildUniversalTranscodeUrl(trackA, maxBitrate = 320)!!
    val mp3UrlB = playerManager.buildUniversalTranscodeUrl(trackB, maxBitrate = 192)!!
    val bpUrlA = playerManager.buildBitPerfectDirectUrl(trackA)!!
    val bpUrlB = playerManager.buildBitPerfectDirectUrl(trackB)!!

    for (url in listOf(oggUrlA, oggUrlB, mp3UrlA, mp3UrlB, bpUrlA, bpUrlB)) {
      assertTrue(
        "Every Plex playback/transcode URL must use the single persistent session=$expectedSessionId (url=$url)",
        url.contains("session=$expectedSessionId")
      )
      assertTrue(
        "Every Plex playback/transcode URL must include X-Plex-Session-Identifier=$expectedSessionId (url=$url)",
        url.contains("X-Plex-Session-Identifier=$expectedSessionId")
      )
    }

    // 3. Verify background atmospheric animations render directly on the View's native hardware canvas
    // without allocating unsafe full-screen LAYER_TYPE_HARDWARE FBO layers inside Compose AndroidView
    val atmosphereView = com.example.ui.components.AtmosphereSurfaceView(app)
    assertEquals(android.view.View.LAYER_TYPE_NONE, atmosphereView.layerType)
    assertTrue(atmosphereView.usesDirectHardwareCanvas)
    assertTrue(atmosphereView.isGpuHardwareLayerEnabled)
    assertTrue(atmosphereView.isHardwareCanvasSupported)

    val backdropLightingView = com.example.ui.screens.ZuneBackdropLightingSurfaceView(app)
    assertEquals(android.view.View.LAYER_TYPE_NONE, backdropLightingView.layerType)
    assertTrue(backdropLightingView.usesDirectHardwareCanvas)
    assertTrue(backdropLightingView.isGpuHardwareLayerEnabled)
    assertTrue(backdropLightingView.isHardwareCanvasSupported)

    playerManager.release()
    serviceController.destroy()
  }

  @Test
  fun nowPlayingKeepScreenOnToggle_persistsSettingAndKeepsViewAwakeOnlyOnNowPlaying() {
    val storage = com.example.data.local.PlaybackSettingsStorage(context)

    // Default should be false
    val initial = storage.getSettings()
    assertFalse("keepScreenOnNowPlaying should default to false", initial.keepScreenOnNowPlaying)

    // Persisting true should round-trip cleanly
    storage.saveSettings(initial.copy(keepScreenOnNowPlaying = true))
    assertTrue(storage.getSettings().keepScreenOnNowPlaying)

    // Verify NowPlayingScreen sets view.keepScreenOn = true when enabled and restores it on dispose
    var showNowPlaying by mutableStateOf(true)
    var capturedView: android.view.View? = null
    val testTrack = com.example.model.Track(
      id = "keep_on_1",
      ratingKey = "keep_on_1",
      title = "Night Drive",
      artist = "Synthwave Artist",
      album = "Midnight LP",
      durationMs = 200_000L,
      streamUrl = ""
    )

    composeTestRule.setContent {
      capturedView = androidx.compose.ui.platform.LocalView.current
      androidx.compose.material3.MaterialTheme {
        if (showNowPlaying) {
          com.example.ui.screens.NowPlayingScreen(
            playbackState = com.example.model.PlaybackState(
              currentTrack = testTrack,
              queue = listOf(testTrack),
              isPlaying = true,
              durationMs = testTrack.durationMs
            ),
            playbackSettings = com.example.model.PlaybackSettings(keepScreenOnNowPlaying = true),
            onTogglePlayPause = {},
            onNext = {},
            onPrevious = {},
            onSeekTo = {},
            onToggleShuffle = {},
            onToggleRepeat = {},
            onUpdatePlaybackSettings = {},
            onSelectQueueIndex = {},
            onToggleFavorite = {},
            onCollapse = {}
          )
        }
      }
    }

    composeTestRule.waitForIdle()
    assertTrue(
      "LocalView.keepScreenOn must be true while NowPlayingScreen is active with keepScreenOnNowPlaying enabled",
      capturedView?.keepScreenOn == true
    )

    // Leaving Now Playing must restore keepScreenOn to false
    showNowPlaying = false
    composeTestRule.waitForIdle()
    assertFalse(
      "LocalView.keepScreenOn must be restored when leaving NowPlayingScreen",
      capturedView?.keepScreenOn == true
    )
  }

  @Test
  fun quickJumpFirstAttempt_scrollsToLateLetterImmediatelyEvenWithProgressiveRendering() {
    // Build 100+ tracks across A..Z (initial progressive render window is 45 items, so 'Z' is initially unrendered)
    val letters = ('A'..'Z').toList()
    val tracks = mutableListOf<com.example.model.Track>()
    var idx = 0
    for (ch in letters) {
      val count = if (ch == 'Z') 3 else 4
      for (n in 1..count) {
        idx++
        tracks.add(
          com.example.model.Track(
            id = "qj_$idx",
            ratingKey = "qj_$idx",
            title = "${ch}enith Track $n",
            artist = "Artist $ch",
            album = "Album $ch",
            durationMs = 180_000L,
            streamUrl = ""
          )
        )
      }
    }

    composeTestRule.setContent {
      androidx.compose.material3.MaterialTheme {
        com.example.ui.screens.SongsScreen(
          tracks = tracks,
          searchQuery = "",
          currentTrackId = null,
          isPlaying = false,
          onSearchQueryChange = {},
          onPlayTrack = { _, _ -> },
          onToggleFavorite = {}
        )
      }
    }

    composeTestRule.waitForIdle()

    // Open the Quick Jump overlay by tapping the 'A' letter header
    composeTestRule.onNodeWithTag("letter_header_a").assertExists().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("alphabet_jump_grid_overlay").assertExists()

    // 1st attempt: tap 'Z' directly
    composeTestRule.onNodeWithTag("jump_tile_z").assertExists().performClick()
    composeTestRule.waitForIdle()

    // Overlay should close and 'Z' header/item must be scrolled into view on the very 1st attempt
    composeTestRule.onNodeWithTag("alphabet_jump_grid_overlay").assertDoesNotExist()
    composeTestRule.onNodeWithTag("letter_header_z").assertExists()
  }

  @Test
  fun plexAudioCacheManager_prefixFingerprintAndContentRangeValidation_preventMidSongMismatch() {
    val directUrl1 = "http://192.168.1.10:32400/library/parts/42/1700000/file.flac?X-Plex-Token=abc123&session=sess1"
    val directUrl2 = "http://192.168.1.10:32400/library/parts/42/1700000/file.flac?X-Plex-Token=xyz999&session=sess2"
    val transcodeUrl = "http://192.168.1.10:32400/music/:/transcode/universal/start.ogg?path=%2Flibrary%2Fmetadata%2F42&maxAudioBitrate=128&X-Plex-Token=abc123"

    val fp1 = com.example.data.player.PlexAudioCacheManager.normalizePrefixSourceFingerprint(directUrl1)
    val fp2 = com.example.data.player.PlexAudioCacheManager.normalizePrefixSourceFingerprint(directUrl2)
    val fpTranscode = com.example.data.player.PlexAudioCacheManager.normalizePrefixSourceFingerprint(transcodeUrl)

    assertEquals("Same direct-play stream with rotated token/session must share prefix fingerprint", fp1, fp2)
    assertTrue("Direct-play and transcode URLs must never share prefix fingerprint", fp1 != fpTranscode)

    val parsedValid = com.example.data.player.PlexAudioCacheManager.parseContentRangeStartAndTotal("bytes 524288-10485759/10485760")
    assertEquals(524288L, parsedValid?.first)
    assertEquals(10485760L, parsedValid?.second)

    val parsedUnknownTotal = com.example.data.player.PlexAudioCacheManager.parseContentRangeStartAndTotal("bytes 0-1023/*")
    assertEquals(0L, parsedUnknownTotal?.first)
    assertEquals(-1L, parsedUnknownTotal?.second)

    assertEquals(null, com.example.data.player.PlexAudioCacheManager.parseContentRangeStartAndTotal("invalid-header"))
  }

  @Test
  fun atmosphereSoundPackRepository_v4BinauralSurround_producesWideDecorrelatedImmersiveAudio() {
    val repo = com.example.data.player.AtmosphereSoundPackRepository(context)
    val sampleCount = com.example.data.player.AtmosphereSoundPackRepository.SAMPLE_RATE * 2 // 2 seconds

    for (atm in listOf(
      com.example.model.AtmosphereType.RAINING,
      com.example.model.AtmosphereType.BEACH_SIDE,
      com.example.model.AtmosphereType.FIREPLACE,
      com.example.model.AtmosphereType.NIGHT_FOREST
    )) {
      val left = FloatArray(sampleCount)
      val right = FloatArray(sampleCount)
      repo.synthesizeStereoAcousticSamples(
        atmosphere = atm,
        isSecondaryLayer = false,
        isOneShotEffect = false,
        leftOut = left,
        rightOut = right,
        seed = 42019L + atm.ordinal
      )
      val metrics = com.example.data.player.AtmosphereSoundPackRepository.analyzeSynthesizedRealismMetrics(left, right)
      assertTrue("${atm.name} must produce audible non-silent stereo audio (rms=${metrics.rmsEnergy})", metrics.rmsEnergy > 0.01f)
      assertTrue("${atm.name} must remain clip-free (peak=${metrics.peakAmplitude})", metrics.peakAmplitude <= 0.99f)
      assertTrue(
        "${atm.name} must exhibit wide 3D surround stereo decorrelation (decorrelation=${metrics.stereoDecorrelation})",
        metrics.stereoDecorrelation >= 0.25f
      )
    }
  }

  @Test
  fun duneAmpArrakisSoundscapes_synthesize44100Hz3dBinauralAudioAndTransitionVariants() {
    val repo = com.example.data.player.AtmosphereSoundPackRepository(context)
    val sampleCount = com.example.data.player.AtmosphereSoundPackRepository.SAMPLE_RATE * 2 // 2 seconds

    val duneAtmospheres = listOf(
      com.example.model.AtmosphereType.CORIOLIS_SPICE_STORM,
      com.example.model.AtmosphereType.SIETCH_WATER_CAVERN,
      com.example.model.AtmosphereType.THUMPER_SHAI_HULUD,
      com.example.model.AtmosphereType.ORNITHOPTER_COCKPIT
    )

    for (atm in duneAtmospheres) {
      assertEquals(com.example.model.AppSkinMode.DUNE_ARRAKIS, atm.linkedSkin)
      val variants = com.example.model.AtmosphereTransitionVariant.variantsFor(atm)
      assertEquals("${atm.name} must expose 3 distinct track-change transition variants", 3, variants.size)

      val left = FloatArray(sampleCount)
      val right = FloatArray(sampleCount)
      repo.synthesizeStereoAcousticSamples(
        atmosphere = atm,
        isSecondaryLayer = false,
        isOneShotEffect = false,
        leftOut = left,
        rightOut = right,
        seed = 84001L + atm.ordinal
      )
      val metrics = com.example.data.player.AtmosphereSoundPackRepository.analyzeSynthesizedRealismMetrics(left, right)
      assertTrue("${atm.name} must produce audible 3D stereo audio (rms=${metrics.rmsEnergy})", metrics.rmsEnergy > 0.01f)
      assertTrue("${atm.name} must remain clip-free (peak=${metrics.peakAmplitude})", metrics.peakAmplitude <= 0.99f)
      assertTrue(
        "${atm.name} must exhibit wide 3D binaural stereo decorrelation (decorrelation=${metrics.stereoDecorrelation})",
        metrics.stereoDecorrelation >= 0.20f
      )
    }
  }

  @Test
  fun customizationPackManager_discoversDownloadsInstallsAndMapsSkinLinkedAtmospheres() = runBlocking {
    val packManager = com.example.data.skins.CustomizationPackManager(context)
    val soundRepo = com.example.data.player.AtmosphereSoundPackRepository(context)
    val storage = com.example.data.local.PlaybackSettingsStorage(context)

    // Ensure clean state first
    packManager.removeInstalledPack("dune_arrakis", com.example.model.AppSkinMode.ZUNE_CLASSIC)

    // 1. Discover packs from the connected project GitHub repository catalog
    val snapshot1 = packManager.checkProjectRepositoryForPacks(
      activeSkinMode = com.example.model.AppSkinMode.ZUNE_CLASSIC
    )
    assertTrue("Project repository catalog must list DuneAmp pack", snapshot1.packs.any { it.id == "dune_arrakis" })
    val duneEntry = snapshot1.packs.first { it.id == "dune_arrakis" }
    assertEquals(com.example.model.AppSkinMode.DUNE_ARRAKIS, duneEntry.skinMode)
    assertEquals("#00D8FF", duneEntry.highContrastAccentHex)
    assertEquals(4, duneEntry.atmospheres.size)

    // 2. Verify skin-linked atmosphere filtering & mapping
    val zuneAtmospheres = com.example.model.AtmosphereType.entriesForSkin(com.example.model.AppSkinMode.ZUNE_CLASSIC)
    val duneAtmospheres = com.example.model.AtmosphereType.entriesForSkin(com.example.model.AppSkinMode.DUNE_ARRAKIS)
    assertEquals(5, zuneAtmospheres.size) // NONE + 4 Zune nature soundscapes
    assertEquals(5, duneAtmospheres.size) // NONE + 4 Dune Arrakis soundscapes
    assertEquals(
      com.example.model.AtmosphereType.CORIOLIS_SPICE_STORM,
      com.example.model.AtmosphereType.RAINING.mapToSkin(com.example.model.AppSkinMode.DUNE_ARRAKIS)
    )
    assertEquals(
      com.example.model.AtmosphereType.SIETCH_WATER_CAVERN,
      com.example.model.AtmosphereType.BEACH_SIDE.mapToSkin(com.example.model.AppSkinMode.DUNE_ARRAKIS)
    )

    // 3. Download and install DuneAmp pack on demand to device storage
    val installResult = packManager.downloadAndInstallPack(
      packId = "dune_arrakis",
      activeSkinMode = com.example.model.AppSkinMode.DUNE_ARRAKIS,
      atmosphereSoundPackRepository = soundRepo
    )
    assertTrue("DuneAmp pack download and install must succeed", installResult.isSuccess)
    assertTrue("DuneAmp pack must be installed on disk", packManager.isPackInstalledOnDisk("dune_arrakis"))

    // 4. Persist DuneAmp skin mode & verify theme palette uses Spice Orange + Water of Life Poison Blue (#00D8FF)
    com.example.ui.theme.ZuneThemeColorController.setSkinMode(com.example.model.AppSkinMode.DUNE_ARRAKIS)
    assertEquals(com.example.ui.theme.DunePoisonBlue, com.example.ui.theme.ZuneCyan)
    assertEquals(com.example.ui.theme.DuneSietchBasalt, com.example.ui.theme.ZuneDarkBackground)

    storage.saveSettings(
      com.example.model.PlaybackSettings(
        activeSkinMode = com.example.model.AppSkinMode.DUNE_ARRAKIS,
        installedSkinPackIds = setOf("dune_arrakis"),
        selectedAtmosphere = com.example.model.AtmosphereType.RAINING // should automatically map to CORIOLIS_SPICE_STORM
      )
    )
    val persisted = storage.getSettings()
    assertEquals(com.example.model.AppSkinMode.DUNE_ARRAKIS, persisted.activeSkinMode)
    assertTrue(persisted.installedSkinPackIds.contains("dune_arrakis"))
    assertEquals(com.example.model.AtmosphereType.CORIOLIS_SPICE_STORM, persisted.selectedAtmosphere)

    // Restore default skin mode for subsequent tests
    com.example.ui.theme.ZuneThemeColorController.setSkinMode(com.example.model.AppSkinMode.ZUNE_CLASSIC)
  }
}


