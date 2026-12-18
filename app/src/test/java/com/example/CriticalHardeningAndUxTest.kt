package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlexServerStorage
import com.example.data.remote.ScopedPlexTlsConfig
import com.example.model.SonicAdventurePickerState
import com.example.model.Track
import com.example.ui.screens.PlaylistEditorDialog
import com.example.ui.theme.MyApplicationTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.lang.reflect.Proxy
import java.math.BigInteger
import java.net.Socket
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.HandshakeCompletedListener
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSession
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CriticalHardeningAndUxTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("plex_server_connections_v1", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        PlexServerStorage.resetCachedIdentityForTests()
    }

    @Test
    fun scopedTls_strictlyRejectsPublicHostsAndPermitsOnlyPrivateLocalPlexHosts() {
        val publicHosts = listOf(
            null,
            "",
            "   ",
            "plex.tv",
            "clients.plex.tv",
            "api.deezer.com",
            "musicbrainz.org",
            "itunes.apple.com",
            "api.openai.com",
            "8.8.8.8",
            "203.0.113.10",
            "172.15.0.1",
            "172.32.0.1",
            "100.63.0.1",
            "100.128.0.1",
            "203-0-113-10.abcdef123456.plex.direct",
            "2001:4860:4860::8888"
        )
        for (host in publicHosts) {
            assertFalse(
                "Public host '$host' must NOT bypass platform CA/hostname verification",
                ScopedPlexTlsConfig.isPrivateOrLocalPlexHost(host)
            )
        }

        val privateLocalHosts = listOf(
            "localhost",
            "plex.localhost",
            "127.0.0.1",
            "10.0.0.5",
            "172.16.4.1",
            "172.31.255.254",
            "192.168.1.50",
            "169.254.1.10",
            "100.64.12.34",
            "100.127.255.1",
            "myserver.local",
            "plex.lan",
            "nas.home",
            "192-168-1-50.deadbeef1234.plex.direct",
            "10-0-0-12.deadbeef1234.plex.direct",
            "[::1]",
            "[fe80::1]",
            "[fd12:3456::1]"
        )
        for (host in privateLocalHosts) {
            assertTrue(
                "Private/local Plex host '$host' should be permitted by ScopedPlexTlsConfig",
                ScopedPlexTlsConfig.isPrivateOrLocalPlexHost(host)
            )
        }
    }

    @Test
    fun backupRulesManifestAndReleaseBuildHardening_areConfiguredProperly() {
        val backupRules = File("src/main/res/xml/backup_rules.xml").readText()
        val dataExtractionRules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        assertTrue(backupRules.contains("<include domain=\"sharedpref\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(backupRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))
        assertTrue(dataExtractionRules.contains("<include domain=\"sharedpref\""))
        assertFalse(dataExtractionRules.contains("<include domain=\"sharedpref\" path=\"plex_server_connections_v1.xml\""))
        assertFalse(dataExtractionRules.contains("<include domain=\"sharedpref\" path=\"zune_playback_settings_v1.xml\""))

        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(
            "MediaNotificationActionReceiver must not be exported to third-party apps",
            Regex(
                """android:name="\.data\.player\.MediaNotificationActionReceiver"\s+android:exported="false""""
            ).containsMatchIn(manifest)
        )

        val gradleScript = File("build.gradle.kts").readText()
        assertTrue(gradleScript.contains("debugImplementation(libs.leakcanary.watcher.android)"))
        assertFalse(gradleScript.contains("implementation(libs.leakcanary.watcher.android)"))

        val memoryManagerSource = File("src/main/java/com/example/data/memory/ZuneMemoryManager.kt").readText()
        assertFalse(
            "ZuneMemoryManager must delegate to LeakWatcherBridge instead of importing leakcanary directly",
            memoryManagerSource.contains("import leakcanary.")
        )
    }

    @Test
    fun plexDeviceName_canBeCustomizedSanitizedAndRegenerated() {
        val initial = PlexServerStorage.getOrCreatePersistentDeviceName(context)
        assertTrue(Regex("""^Zune-[A-Za-z]+-[0-9A-F]{4}$""").matches(initial))

        val custom = PlexServerStorage.setCustomDeviceName(context, "  Living Room Zune?&#  ")
        assertEquals("Living Room Zune", custom)

        // Persists across cache reset
        PlexServerStorage.resetCachedIdentityForTests()
        assertEquals("Living Room Zune", PlexServerStorage.getOrCreatePersistentDeviceName(context))

        // Blank input preserves existing name
        assertEquals("Living Room Zune", PlexServerStorage.setCustomDeviceName(context, "   "))

        // Regenerating creates a fresh distinct Zune-<Word>-<4Hex> name
        val regenerated = PlexServerStorage.regenerateDeviceName(context)
        assertNotEquals("Living Room Zune", regenerated)
        assertTrue(Regex("""^Zune-[A-Za-z]+-[0-9A-F]{4}$""").matches(regenerated))
    }

    @Test
    fun playlistEditorDialog_supportsFullLibrarySearchAndInfiniteScrollLoadMore() {
        val page1 = (1..20).map { i ->
            Track(
                id = "trk_$i",
                ratingKey = "trk_$i",
                title = "Catalog Song $i",
                artist = "Artist $i",
                album = "Album $i",
                durationMs = 200_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
            )
        }
        val page2 = (21..40).map { i ->
            Track(
                id = "trk_$i",
                ratingKey = "trk_$i",
                title = "Catalog Song $i",
                artist = "Artist $i",
                album = "Album $i",
                durationMs = 200_000L,
                streamUrl = "http://127.0.0.1:32400/library/parts/$i/file.flac"
            )
        }

        var openCalls = 0
        var lastQuery = ""
        var loadMoreCalls = 0
        var state by mutableStateOf(
            SonicAdventurePickerState(
                query = "",
                tracks = page1,
                totalCount = 450,
                isLoading = false,
                isLoadingMore = false,
                hasMore = true,
                isServerBacked = true
            )
        )

        composeTestRule.setContent {
            MyApplicationTheme {
                PlaylistEditorDialog(
                    initialPlaylist = null,
                    allLibraryTracks = emptyList(),
                    onDismiss = {},
                    onSave = { _, _, _ -> },
                    pickerState = state,
                    onOpenPicker = { openCalls++ },
                    onSearchQueryChange = { q -> lastQuery = q },
                    onLoadMoreCandidates = {
                        loadMoreCalls++
                        state = state.copy(
                            tracks = page1 + page2,
                            hasMore = false
                        )
                    }
                )
            }
        }

        composeTestRule.waitForIdle()
        assertEquals(1, openCalls)
        composeTestRule.onNodeWithTag("editor_add_track_status_text").assertIsDisplayed()

        // Search forwards directly to full-library Plex picker controller
        composeTestRule.onNodeWithTag("editor_add_track_search_input").performTextInput("Miles")
        composeTestRule.waitForIdle()
        assertEquals("Miles", lastQuery)

        // Clear button resets query
        composeTestRule.onNodeWithTag("editor_clear_track_search_button").performClick()
        composeTestRule.waitForIdle()
        assertEquals("", lastQuery)

        // Scrolling down triggers automatic infinite scroll pagination or explicit Load More
        composeTestRule.onNodeWithTag("editor_add_track_candidates_list")
            .performScrollToNode(hasTestTag("editor_add_track_trk_20"))
        composeTestRule.waitForIdle()
        assertTrue("Expected pagination loadMore to fire while scrolling", loadMoreCalls >= 1)

        // Page 2 track is now reachable
        composeTestRule.onNodeWithTag("editor_add_track_candidates_list")
            .performScrollToNode(hasTestTag("editor_add_track_trk_40"))
        composeTestRule.onNodeWithText("Catalog Song 40").assertIsDisplayed()
    }

    @Test
    fun scopedTls_delegatesHostnameAwareChecksForAndroidDomainConfigRootTrustManager() {
        var trustPublicDomain = true
        var socketChecks = 0
        var engineChecks = 0
        var unsafeTwoArgChecks = 0

        // Mimics Android API 24+ RootTrustManager when network_security_config.xml defines <domain-config>:
        // the 2-arg checkServerTrusted(chain, authType) throws unconditionally and only hostname-aware
        // X509ExtendedTrustManager overloads validate public hosts like plex.tv.
        val fakeRootTrustManager = object : X509ExtendedTrustManager() {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {}
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: javax.net.ssl.SSLEngine?) {}

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                unsafeTwoArgChecks++
                throw CertificateException(
                    "Domain specific configurations require that hostname aware checkServerTrusted(X509Certificate[], String, String) is used"
                )
            }

            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) {
                socketChecks++
                val host = (socket as? SSLSocket)?.handshakeSession?.peerHost
                if (!trustPublicDomain || host != "plex.tv") {
                    throw CertificateException("Untrusted certificate for host=$host")
                }
            }

            override fun checkServerTrusted(
                chain: Array<out X509Certificate>?,
                authType: String?,
                engine: javax.net.ssl.SSLEngine?
            ) {
                engineChecks++
                val host = engine?.handshakeSession?.peerHost ?: engine?.peerHost
                if (!trustPublicDomain || host != "plex.tv") {
                    throw CertificateException("Untrusted certificate for host=$host")
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        val scopedTrustManager = ScopedPlexTlsConfig.ScopedPlexTrustManager(fakeRootTrustManager)
        val certChain = arrayOf<X509Certificate>(FakeX509Certificate())

        // 1. Trusted public host ("plex.tv") succeeds via both SSLSocket and SSLEngine without hitting 2-arg method
        scopedTrustManager.checkServerTrusted(certChain, "RSA", StubSSLSocket("plex.tv"))
        scopedTrustManager.checkServerTrusted(
            certChain,
            "RSA",
            SSLContext.getDefault().createSSLEngine("plex.tv", 443)
        )
        assertEquals(1, socketChecks)
        assertEquals(1, engineChecks)
        assertEquals(0, unsafeTwoArgChecks)

        // 2. Untrusted/mitm cert on public host ("plex.tv") is STILL rejected
        trustPublicDomain = false
        var rejectedSocket = false
        try {
            scopedTrustManager.checkServerTrusted(certChain, "RSA", StubSSLSocket("plex.tv"))
        } catch (_: CertificateException) {
            rejectedSocket = true
        }
        assertTrue("Untrusted cert for plex.tv via SSLSocket must throw", rejectedSocket)

        var rejectedEngine = false
        try {
            scopedTrustManager.checkServerTrusted(
                certChain,
                "RSA",
                SSLContext.getDefault().createSSLEngine("plex.tv", 443)
            )
        } catch (_: CertificateException) {
            rejectedEngine = true
        }
        assertTrue("Untrusted cert for plex.tv via SSLEngine must throw", rejectedEngine)

        // 3. Self-signed cert on private LAN / private .plex.direct host is still permitted when chain is non-empty
        scopedTrustManager.checkServerTrusted(certChain, "RSA", StubSSLSocket("192.168.1.50"))
        scopedTrustManager.checkServerTrusted(
            certChain,
            "RSA",
            SSLContext.getDefault().createSSLEngine("192-168-1-50.deadbeef.plex.direct", 32400)
        )

        // 4. Reflective X509TrustManagerExtensions method must be kept for R8 release builds
        val proguardRules = File("proguard-rules.pro").readText()
        assertTrue(
            "R8 keep rules must preserve ScopedPlexTrustManager reflective 3-arg checkServerTrusted",
            proguardRules.contains("ScopedPlexTlsConfig\$ScopedPlexTrustManager") &&
                proguardRules.contains("checkServerTrusted(java.security.cert.X509Certificate[], java.lang.String, java.lang.String)")
        )
    }

    private class StubSSLSocket(private val peerHostValue: String) : SSLSocket() {
        private val sessionProxy = Proxy.newProxyInstance(
            SSLSession::class.java.classLoader,
            arrayOf(SSLSession::class.java)
        ) { _, method, _ ->
            when (method.name) {
                "getPeerHost" -> peerHostValue
                "getPeerPort" -> 443
                "isValid" -> true
                "getValueNames" -> emptyArray<String>()
                else -> null
            }
        } as SSLSession

        override fun getHandshakeSession(): SSLSession = sessionProxy
        override fun getSession(): SSLSession = sessionProxy
        override fun getSupportedCipherSuites(): Array<String> = emptyArray()
        override fun getEnabledCipherSuites(): Array<String> = emptyArray()
        override fun setEnabledCipherSuites(suites: Array<out String>?) {}
        override fun getSupportedProtocols(): Array<String> = emptyArray()
        override fun getEnabledProtocols(): Array<String> = emptyArray()
        override fun setEnabledProtocols(protocols: Array<out String>?) {}
        override fun addHandshakeCompletedListener(listener: HandshakeCompletedListener?) {}
        override fun removeHandshakeCompletedListener(listener: HandshakeCompletedListener?) {}
        override fun startHandshake() {}
        override fun setUseClientMode(mode: Boolean) {}
        override fun getUseClientMode(): Boolean = true
        override fun setNeedClientAuth(need: Boolean) {}
        override fun getNeedClientAuth(): Boolean = false
        override fun setWantClientAuth(want: Boolean) {}
        override fun getWantClientAuth(): Boolean = false
        override fun setEnableSessionCreation(flag: Boolean) {}
        override fun getEnableSessionCreation(): Boolean = true
    }

    private class FakeX509Certificate : X509Certificate() {
        override fun getEncoded(): ByteArray = byteArrayOf(1)
        override fun verify(key: PublicKey?) {}
        override fun verify(key: PublicKey?, sigProvider: String?) {}
        override fun toString(): String = "FakeX509Certificate"
        override fun getPublicKey(): PublicKey = Proxy.newProxyInstance(
            PublicKey::class.java.classLoader,
            arrayOf(PublicKey::class.java)
        ) { _, _, _ -> null } as PublicKey
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getNonCriticalExtensionOIDs(): MutableSet<String> = mutableSetOf()
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun checkValidity() {}
        override fun checkValidity(date: Date?) {}
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getIssuerDN(): Principal = Principal { "CN=Fake" }
        override fun getSubjectDN(): Principal = Principal { "CN=Fake" }
        override fun getNotBefore(): Date = Date(0L)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = byteArrayOf(1)
        override fun getSignature(): ByteArray = byteArrayOf(1)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
    }
}
