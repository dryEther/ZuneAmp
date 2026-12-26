package com.example

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.browse.MediaBrowser
import android.media.session.PlaybackState as AndroidPlaybackState
import android.os.Bundle
import android.service.media.MediaBrowserService
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SmartLibraryWarmStartCache
import com.example.data.player.AndroidAutoBrowseTree
import com.example.data.player.AutoBrowseSnapshot
import com.example.data.player.AutoRootConstraints
import com.example.data.player.MediaBrowserCallerValidator
import com.example.data.player.PlexAudioCacheManager
import com.example.data.player.SystemMediaSessionController
import com.example.data.player.ZuneMediaSessionService
import com.example.data.storage.ZuneStorageManager
import com.example.model.Album
import com.example.model.Artist
import com.example.model.PlaybackSettings
import com.example.model.PlaybackState
import com.example.model.Track
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AndroidAutoAndOfflineReadyTest {

    private fun writeValidFakeMp3(file: File, sizeBytes: Int = 64 * 1024) {
        file.parentFile?.mkdirs()
        val data = ByteArray(sizeBytes)
        // Valid ID3v2 header so audio signature validation passes
        data[0] = 'I'.code.toByte()
        data[1] = 'D'.code.toByte()
        data[2] = '3'.code.toByte()
        data[3] = 3
        data[4] = 0
        file.writeBytes(data)
    }

    @Test
    fun mediaBrowserCallerValidator_allowsAndroidAutoEvenWhenHiddenByPackageVisibility(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()

        assertTrue(
            "Android Auto host (gearhead) must be accepted even when PackageManager hides it on Android 11+",
            MediaBrowserCallerValidator.isTrustedCaller(
                context = context,
                clientPackageName = "com.google.android.projection.gearhead",
                clientUid = 10250
            )
        )
        assertTrue(
            "Google App / Assistant voice search must be accepted",
            MediaBrowserCallerValidator.isTrustedCaller(
                context = context,
                clientPackageName = "com.google.android.googlequicksearchbox",
                clientUid = 10251
            )
        )
        assertFalse(
            "Unknown third-party package must still be rejected",
            MediaBrowserCallerValidator.isTrustedCaller(
                context = context,
                clientPackageName = "com.untrusted.thirdparty.scraper",
                clientUid = 10999
            )
        )
    }

    @Test
    fun zuneMediaSessionService_coldStartReturnsValidRootAndPopulatesOfflineBrowseTree(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val warmCache = SmartLibraryWarmStartCache(context)
        val storage = ZuneStorageManager(context)
        val cachedAudioFile = storage.getSmartCacheFile("cold_1")

        try {
            writeValidFakeMp3(cachedAudioFile)
            val sampleTrack = Track(
                id = "cold_1",
                ratingKey = "cold_1",
                parentRatingKey = "alb_cold_1",
                title = "Midnight Telemetry",
                artist = "Metro Ensemble",
                album = "Obsidian Sessions",
                durationMs = 180_000L,
                streamUrl = ""
            )
            warmCache.saveSnapshot(
                server = SmartLibraryWarmStartCache.ServerMetaSnapshot(
                    serverId = "srv_auto_1",
                    serverName = "Car Test Plex",
                    serverUrl = "http://192.168.1.90:32400",
                    selectedSectionIds = "1",
                    availableSectionsJson = "[{\"id\":\"1\",\"title\":\"Music\"}]",
                    lastSyncedAt = System.currentTimeMillis(),
                    backgroundSyncEnabled = true,
                    hasMusicLibraries = true
                ),
                totalIndexedTracks = 1,
                totalIndexedAlbums = 1,
                totalIndexedArtists = 1,
                tracks = listOf(sampleTrack),
                albums = listOf(
                    Album(
                        id = "alb_cold_1",
                        ratingKey = "alb_cold_1",
                        title = "Obsidian Sessions",
                        artist = "Metro Ensemble",
                        year = 2025,
                        trackCount = 1
                    )
                ),
                artists = listOf(
                    Artist(
                        id = "art_cold_1",
                        ratingKey = "art_cold_1",
                        name = "Metro Ensemble",
                        albumCount = 1,
                        trackCount = 1
                    )
                ),
                recentlyAddedAlbums = listOf(
                    Album(
                        id = "alb_cold_1",
                        ratingKey = "alb_cold_1",
                        title = "Obsidian Sessions",
                        artist = "Metro Ensemble",
                        year = 2025,
                        trackCount = 1
                    )
                ),
                recentlyAddedTracks = listOf(sampleTrack),
                recentlyPlayedTracks = listOf(sampleTrack)
            )

            val serviceController = Robolectric.buildService(ZuneMediaSessionService::class.java).create()
            val service = serviceController.get()

            val root = service.onGetRoot(
                "com.google.android.projection.gearhead",
                10250,
                Bundle()
            )
            assertNotNull("Android Auto must receive a non-null BrowserRoot on cold start", root)
            assertEquals(ZuneMediaSessionService.MEDIA_ROOT_ID, root!!.rootId)
            assertTrue(root.extras.getBoolean(MediaBrowserService.BrowserRoot.EXTRA_OFFLINE, false))
            assertTrue(root.extras.getBoolean(ZuneMediaSessionService.EXTRA_MEDIA_SEARCH_SUPPORTED, false))

            val coldSnapshot = runBlocking { service.loadColdStartBrowseSnapshot(forceRefresh = true) }
            assertEquals(1, coldSnapshot.offlineReadyTracks.size)
            assertEquals("cold_1", coldSnapshot.offlineReadyTracks.first().ratingKey)

            val rootTabs = AndroidAutoBrowseTree.buildChildren(ZuneMediaSessionService.MEDIA_ROOT_ID, coldSnapshot)
            assertEquals(4, rootTabs.size)

            val mixes = AndroidAutoBrowseTree.buildChildren(AndroidAutoBrowseTree.TAB_QUICK_MIXES, coldSnapshot)
            assertTrue(
                "Quick Mixes tab must expose Offline Ready instant mix",
                mixes.any { it.mediaId == "${AndroidAutoBrowseTree.PREFIX_MIX}${AndroidAutoBrowseTree.OFFLINE_MIX_ID}" }
            )

            val playlists = AndroidAutoBrowseTree.buildChildren(AndroidAutoBrowseTree.TAB_PLAYLISTS, coldSnapshot)
            assertTrue(
                "Playlists tab must expose Offline Ready playlist",
                playlists.any { it.mediaId == "${AndroidAutoBrowseTree.PREFIX_PLAYLIST}${AndroidAutoBrowseTree.OFFLINE_PLAYLIST_ID}" }
            )

            val searchResults = AndroidAutoBrowseTree.searchNodes("Midnight", coldSnapshot)
            assertEquals(1, searchResults.size)
            assertEquals("Midnight Telemetry", searchResults.first().title)

            serviceController.destroy()
        } finally {
            cachedAudioFile.delete()
            warmCache.clearSnapshot()
        }
    }

    @Test
    fun plexAudioCacheManager_proxySelfHealsAndDistinguishesFullVsPartialOfflineFiles(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cacheManager = PlexAudioCacheManager(context)
        val fullFile = cacheManager.getCacheFile("full_1")
        val partialFile = File(cacheManager.getCacheFile("partial_1").parentFile, "prefix_partial_1.part")

        try {
            // 1. Proxy self-heals after socket close / release
            assertTrue("Loopback proxy should start running", cacheManager.ensureProxyServerRunning())
            val firstPort = cacheManager.proxyPort
            assertTrue("Loopback proxy should bind an ephemeral port", firstPort > 0)

            cacheManager.release()
            assertTrue("Loopback proxy must recover when ensureProxyServerRunning is called after suspension", cacheManager.ensureProxyServerRunning())
            assertTrue("Recovered proxy must bind a valid port", cacheManager.proxyPort > 0)

            // 2. Partial prefix chunk is NOT offline-playable; complete audio file IS offline-playable
            writeValidFakeMp3(partialFile, sizeBytes = 300 * 1024)
            writeValidFakeMp3(fullFile, sizeBytes = 256 * 1024)

            assertFalse(
                "Partial prefix_*.part head buffer must NOT report as offline-playable",
                cacheManager.isTrackPlayableOffline("partial_1", isOfflineDownloaded = false, expectedDurationMs = 180_000L)
            )
            assertTrue(
                "Complete smart-cached trk_*.audio file must report as offline-playable",
                cacheManager.isTrackPlayableOffline("full_1", isOfflineDownloaded = false, expectedDurationMs = 60_000L)
            )
            val cachedKeys = cacheManager.listFullyCachedTrackKeys()
            assertTrue("listFullyCachedTrackKeys must include full_1", "full_1" in cachedKeys)
            assertFalse("listFullyCachedTrackKeys must NOT include partial_1", "partial_1" in cachedKeys)
        } finally {
            fullFile.delete()
            partialFile.delete()
            cacheManager.release()
        }
    }

    @Test
    fun zuneStorageManager_synchronouslyLoadsDownloadedTracksOnInit(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val seedStorage = ZuneStorageManager(context)
        val dlFile = seedStorage.getOfflineDownloadFile("dl_sync_1")
        val regFile = File(seedStorage.getActiveStorageRoot(), "offline_downloads_registry.json")

        try {
            writeValidFakeMp3(dlFile, sizeBytes = 96 * 1024)
            val obj = JSONObject().apply {
                put("ratingKey", "dl_sync_1")
                put("title", "Desert Wind")
                put("artist", "Arrakis Trio")
                put("album", "Sietch Tapes")
                put("thumbUrl", "")
                put("durationMs", 210_000L)
                put("format", "MP3")
                put("downloadedAt", System.currentTimeMillis())
                put("filePath", dlFile.absolutePath)
            }
            val root = JSONObject().apply { put("downloads", JSONArray().put(obj)) }
            regFile.writeText(root.toString())

            // Re-instantiate ZuneStorageManager as on a fresh app launch — must populate synchronously
            val freshStorage = ZuneStorageManager(context)
            val loaded = freshStorage.downloadedTracks.value["dl_sync_1"]
            assertNotNull("Downloaded track must be loaded synchronously on init", loaded)
            assertEquals("Desert Wind", loaded!!.title)
            assertEquals("Arrakis Trio", loaded.artist)
            assertTrue(freshStorage.isDownloaded("dl_sync_1"))
        } finally {
            dlFile.delete()
            regFile.delete()
        }
    }

    @Test
    fun zuneMediaSessionService_enforcesAutomotiveRootHintsSuggestedOfflineAndMonochromeTabIcons(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val serviceController = Robolectric.buildService(ZuneMediaSessionService::class.java).create()
        val service = serviceController.get()

        try {
            // 1. Default Android Auto root hints + custom 3-tab limit
            val limitedHints = Bundle().apply {
                putInt(ZuneMediaSessionService.BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_LIMIT, 3)
                putInt(
                    ZuneMediaSessionService.BROWSER_ROOT_HINTS_KEY_ROOT_CHILDREN_SUPPORTED_FLAGS,
                    MediaBrowser.MediaItem.FLAG_BROWSABLE
                )
            }
            val parsedConstraints = ZuneMediaSessionService.parseRootConstraints(limitedHints)
            assertEquals(3, parsedConstraints.maxRootChildren)
            assertEquals(MediaBrowser.MediaItem.FLAG_BROWSABLE, parsedConstraints.supportedRootFlags)

            val defaultRoot = service.onGetRoot("com.google.android.projection.gearhead", 10250, limitedHints)
            assertNotNull(defaultRoot)
            assertEquals(ZuneMediaSessionService.MEDIA_ROOT_ID, defaultRoot!!.rootId)
            assertTrue(defaultRoot.extras.getBoolean(ZuneMediaSessionService.CONTENT_STYLE_SUPPORTED, false))
            assertEquals(
                ZuneMediaSessionService.CONTENT_STYLE_GRID_ITEM_HINT_VALUE,
                defaultRoot.extras.getInt(ZuneMediaSessionService.CONTENT_STYLE_BROWSABLE_HINT)
            )
            assertEquals(
                ZuneMediaSessionService.CONTENT_STYLE_LIST_ITEM_HINT_VALUE,
                defaultRoot.extras.getInt(ZuneMediaSessionService.CONTENT_STYLE_PLAYABLE_HINT)
            )
            assertTrue(defaultRoot.extras.getBoolean(ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_PREVIOUS, false))
            assertTrue(defaultRoot.extras.getBoolean(ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_NEXT, false))

            // 2. EXTRA_SUGGESTED returns dedicated playable Dashboard suggestion root
            val suggestedHints = Bundle().apply { putBoolean(MediaBrowserService.BrowserRoot.EXTRA_SUGGESTED, true) }
            val suggestedRoot = service.onGetRoot("com.google.android.projection.gearhead", 10250, suggestedHints)
            assertNotNull(suggestedRoot)
            assertEquals(ZuneMediaSessionService.MEDIA_SUGGESTED_ROOT_ID, suggestedRoot!!.rootId)

            // 3. EXTRA_OFFLINE returns dedicated offline root
            val offlineHints = Bundle().apply { putBoolean(MediaBrowserService.BrowserRoot.EXTRA_OFFLINE, true) }
            val offlineRoot = service.onGetRoot("com.google.android.projection.gearhead", 10250, offlineHints)
            assertNotNull(offlineRoot)
            assertEquals(ZuneMediaSessionService.MEDIA_OFFLINE_ROOT_ID, offlineRoot!!.rootId)

            val track = Track(
                id = "auto_t1",
                ratingKey = "auto_t1",
                title = "Highway Nocturne",
                artist = "Kavinsky",
                album = "OutRun",
                durationMs = 200_000L,
                streamUrl = ""
            )
            val snapshot = AutoBrowseSnapshot(
                recentlyAddedTracks = listOf(track),
                allTracks = listOf(track),
                offlineReadyTracks = listOf(track)
            )

            // Root tabs strictly honor caller's 3-tab limit, browsable-only flag, and monochrome vector URI
            val limitedTabs = AndroidAutoBrowseTree.buildChildren(
                ZuneMediaSessionService.MEDIA_ROOT_ID,
                snapshot,
                parsedConstraints
            )
            assertEquals(3, limitedTabs.size)
            for (tab in limitedTabs) {
                assertTrue("Root tab must be browsable", tab.isBrowsable)
                assertFalse("Root tab must not be playable", tab.isPlayable)
                val item = ZuneMediaSessionService.buildAutoMediaItem(tab, context)
                assertEquals(MediaBrowser.MediaItem.FLAG_BROWSABLE, item.flags)
                val iconUriStr = item.description.iconUri?.toString().orEmpty()
                assertTrue(
                    "Root tab must expose monochrome android.resource vector icon (got $iconUriStr)",
                    iconUriStr.startsWith("android.resource://${context.packageName}/drawable/ic_auto_tab_")
                )
            }

            // Suggested Dashboard nodes must be directly playable with download badge for offline-ready mix
            val suggestedNodes = AndroidAutoBrowseTree.buildChildren(
                ZuneMediaSessionService.MEDIA_SUGGESTED_ROOT_ID,
                snapshot,
                AutoRootConstraints()
            )
            assertTrue("Suggested dashboard rail must expose playable items", suggestedNodes.isNotEmpty())
            assertTrue(suggestedNodes.all { it.isPlayable && !it.isBrowsable })
            val firstSuggestedItem = ZuneMediaSessionService.buildAutoMediaItem(suggestedNodes.first(), context)
            assertEquals(
                ZuneMediaSessionService.STATUS_DOWNLOADED,
                firstSuggestedItem.description.extras?.getLong(ZuneMediaSessionService.EXTRA_DOWNLOAD_STATUS, 0L)
            )
        } finally {
            serviceController.destroy()
        }
    }

    @Test
    fun systemMediaSessionAndManifest_satisfyAndroidAutoDashboardSessionConstraints(): Unit {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 1. Verify manifest declares Android Auto metadata & exported MediaBrowserService
        val appInfo = context.packageManager.getApplicationInfo(
            context.packageName,
            PackageManager.GET_META_DATA
        )
        val meta = appInfo.metaData
        assertNotNull("Manifest application metadata must exist", meta)
        assertTrue(
            "Manifest must declare com.google.android.gms.car.application",
            meta.getInt("com.google.android.gms.car.application", 0) != 0
        )
        assertTrue(
            "Manifest must declare com.google.android.gms.car.notification.SmallIcon",
            meta.getInt("com.google.android.gms.car.notification.SmallIcon", 0) != 0
        )
        assertTrue(
            "Manifest must declare androidx.car.app.TintableAttributionIcon",
            meta.getInt("androidx.car.app.TintableAttributionIcon", 0) != 0
        )

        val browseIntent = Intent("android.media.browse.MediaBrowserService").setPackage(context.packageName)
        val resolvedServices = context.packageManager.queryIntentServices(browseIntent, 0)
        assertTrue(
            "ZuneMediaSessionService must resolve for android.media.browse.MediaBrowserService",
            resolvedServices.any { it.serviceInfo.name.endsWith("ZuneMediaSessionService") && it.serviceInfo.exported }
        )

        // 2. Verify SystemMediaSessionController keeps MediaSession active in STATE_STOPPED with required Auto actions when idle
        val controller = SystemMediaSessionController(
            context = context,
            onPlayPauseToggle = {},
            onPlay = {},
            onPause = {},
            onSkipNext = {},
            onSkipPrevious = {},
            onSeekTo = {},
            onToggleShuffle = {},
            onToggleRepeat = {},
            onToggleFavorite = {},
            onStopPlayback = {}
        )
        try {
            controller.syncState(
                PlaybackState(currentTrack = null, isPlaying = false),
                PlaybackSettings(notificationPlayerEnabled = true, lockScreenInfoEnabled = true, watchControlEnabled = true)
            )
            assertTrue("Idle MediaSession must stay active for Android Auto discovery", controller.mediaSession.isActive)
            assertTrue("Session snapshot must report active when idle with system features enabled", controller.sessionSnapshot.value.isSessionActive)
            val pbState = controller.mediaSession.controller.playbackState ?: controller.lastPublishedPlaybackState
            assertNotNull("Idle MediaSession must publish non-null PlaybackState", pbState)
            assertEquals(AndroidPlaybackState.STATE_STOPPED, pbState!!.state)
            val requiredActions = AndroidPlaybackState.ACTION_PLAY or
                AndroidPlaybackState.ACTION_PAUSE or
                AndroidPlaybackState.ACTION_STOP or
                AndroidPlaybackState.ACTION_PLAY_FROM_MEDIA_ID or
                AndroidPlaybackState.ACTION_PLAY_FROM_SEARCH or
                AndroidPlaybackState.ACTION_PREPARE
            assertEquals(requiredActions, pbState.actions and requiredActions)

            val sessionExtras = controller.mediaSession.controller.extras ?: controller.lastPublishedSessionExtras
            assertNotNull("MediaSession extras must be set for Automotive UI slot reservation", sessionExtras)
            assertTrue(sessionExtras!!.getBoolean(ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_PREVIOUS, false))
            assertTrue(sessionExtras.getBoolean(ZuneMediaSessionService.EXTRA_RESERVE_SKIP_TO_NEXT, false))
            assertTrue(sessionExtras.getBoolean(ZuneMediaSessionService.CONTENT_STYLE_SUPPORTED, false))
        } finally {
            controller.release()
        }
    }
}
