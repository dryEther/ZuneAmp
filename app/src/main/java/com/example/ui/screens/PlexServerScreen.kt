package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.player.SystemMediaSessionSnapshot
import com.example.data.player.UsbDacSignalSnapshot
import com.example.data.remote.OpenAiConnectionTestResult
import com.example.data.storage.StorageMetricsSnapshot
import com.example.model.OpenAiProviderConfig
import com.example.model.PlaybackSettings
import com.example.model.PlexAccount
import com.example.model.PlexServerConfig
import com.example.ui.animation.zuneHorizontalScrollStrip
import com.example.ui.animation.zuneParallaxLayer
import com.example.ui.components.ProgressBarStyleSelectorCard
import com.example.ui.components.ZunePullToRefreshBox
import com.example.ui.components.ZuneRainbowColorBar
import com.example.ui.components.ZuneStorageSection
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneThemeColorController
import com.example.ui.theme.ZuneWhite
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class SettingsCategory(val label: String, val icon: ImageVector) {
    ALL("All", Icons.Default.Tune),
    STORAGE("Storage & Offline", Icons.Default.Storage),
    SERVER("Server & Sync", Icons.Default.Dns),
    AI_PROVIDER("AI Provider", Icons.Default.AutoAwesome),
    APPEARANCE("Appearance", Icons.Default.Palette),
    SOUND("Sound & Playback", Icons.Default.GraphicEq),
    ATMOSPHERE("Atmospheres", Icons.Default.Spa),
    CONTROLS("System & Controls", Icons.Default.Lock)
}

data class ZuneAccentChoice(
    val id: String,
    val name: String,
    val primaryColor: Color,
    val secondaryColor: Color? = null,
    val isAuto: Boolean = false
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PlexServerScreen(
    accounts: List<PlexAccount>,
    activeAccount: PlexAccount?,
    serverConfig: PlexServerConfig,
    isConnecting: Boolean,
    isIndexing: Boolean = false,
    indexedCount: Int = 0,
    estimatedTotalTracks: Int = 0,
    statusMessage: String?,
    plexPinCode: String?,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onToggleLibrarySection: (serverId: String, sectionId: String) -> Unit,
    onConnectNewServer: (url: String, token: String, sectionId: String?) -> Unit,
    onRescanLibrary: (() -> Unit)? = null,
    onDeltaSyncLibrary: (() -> Unit)? = null,
    onToggleBackgroundSync: ((Boolean) -> Unit)? = null,
    onOpenPlaybackSettings: (() -> Unit)? = null,
    playbackSettings: PlaybackSettings = PlaybackSettings(),
    mediaSessionSnapshot: SystemMediaSessionSnapshot = SystemMediaSessionSnapshot(),
    usbDacSnapshot: UsbDacSignalSnapshot = UsbDacSignalSnapshot(),
    onUpdatePlaybackSettings: ((PlaybackSettings) -> Unit)? = null,
    onDispatchWatchCommand: ((String) -> Unit)? = null,
    onRescanUsbDacOutputs: (() -> Unit)? = null,
    onSelectPreferredOutputDevice: ((Int?) -> Unit)? = null,
    onStartPinFlow: () -> Unit,
    onCancelPinFlow: () -> Unit,
    storageMetrics: StorageMetricsSnapshot = StorageMetricsSnapshot(),
    onSelectStorageVolume: (String) -> Unit = {},
    onSetSmartCacheLimitMb: (Int) -> Unit = {},
    onSetOfflineDownloadLimitMb: (Int) -> Unit = {},
    onToggleAggressiveSmartCache: (Boolean) -> Unit = {},
    onToggleDownloadOverWifiOnly: (Boolean) -> Unit = {},
    onClearSmartCache: () -> Unit = {},
    onClearAllDownloads: () -> Unit = {},
    isTestingAiProvider: Boolean = false,
    aiProviderTestStatus: OpenAiConnectionTestResult? = null,
    onTestAiProviderConnection: ((OpenAiProviderConfig) -> Unit)? = null,
    customizationPacksSnapshot: com.example.data.skins.CustomizationPackRegistrySnapshot = com.example.data.skins.CustomizationPackRegistrySnapshot(),
    onCheckCustomizationPacks: () -> Unit = {},
    onDownloadCustomizationPack: (String) -> Unit = {},
    onSelectSkinMode: (com.example.model.AppSkinMode) -> Unit = {},
    onRemoveCustomizationPack: (String) -> Unit = {},
    isRefreshing: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    requestedCategory: SettingsCategory? = null,
    onConsumeRequestedCategory: () -> Unit = {},
    appUpdateState: com.example.model.AppUpdateUiState? = null,
    onCheckForAppUpdates: () -> Unit = {},
    onOpenAppUpdateChangelog: () -> Unit = {},
    savedDeviceAudioProfiles: List<com.example.model.DeviceAudioProfile> = emptyList(),
    onDeleteDeviceAudioProfile: (String) -> Unit = {},
    onClearAllDeviceAudioProfiles: () -> Unit = {},
    plexDeviceName: String = "",
    onUpdatePlexDeviceName: ((String) -> Unit)? = null,
    onRegeneratePlexDeviceName: (() -> Unit)? = null,
    localMusicFolders: List<com.example.model.LocalMusicFolder> = emptyList(),
    localSonicIndexStatus: com.example.model.LocalSonicIndexStatus = com.example.model.LocalSonicIndexStatus(),
    onAddLocalMusicFolder: () -> Unit = {},
    onRescanLocalMusicFolders: () -> Unit = {},
    onRemoveLocalMusicFolder: (String) -> Unit = {},
    onStartLocalSonicAnalysis: () -> Unit = {},
    onPauseLocalSonicAnalysis: () -> Unit = {},
    jellyfinAccounts: List<com.example.model.JellyfinAccount> = emptyList(),
    jellyfinSyncState: com.example.model.JellyfinSyncState = com.example.model.JellyfinSyncState(),
    jellyfinQuickConnectState: com.example.model.JellyfinQuickConnectState = com.example.model.JellyfinQuickConnectState(),
    onStartJellyfinQuickConnect: (String) -> Unit = {},
    onCancelJellyfinQuickConnect: () -> Unit = {},
    onConnectJellyfinWithPassword: (String, String, String, (Boolean, String?) -> Unit) -> Unit = { _, _, _, _ -> },
    onSyncJellyfinAccount: (String) -> Unit = {},
    onRemoveJellyfinAccount: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { _ -> }

    var serverUrlInput by remember { mutableStateOf("") }
    var tokenInput by remember { mutableStateOf("") }
    var showAddServerSheet by remember(accounts.isEmpty()) { mutableStateOf(accounts.isEmpty()) }
    var showManualServerForm by remember { mutableStateOf(false) }
    var selectedCategory by remember { mutableStateOf(SettingsCategory.ALL) }
    var showJellyfinConnectDialog by remember { mutableStateOf(false) }
    var jellyfinCountOnOpen by remember { mutableStateOf(0) }

    LaunchedEffect(requestedCategory) {
        if (requestedCategory != null) {
            selectedCategory = requestedCategory
            onConsumeRequestedCategory()
        }
    }

    val formattedLastSync = remember(serverConfig.lastSyncedAt) {
        if (serverConfig.lastSyncedAt > 0L) {
            SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(serverConfig.lastSyncedAt))
        } else {
            null
        }
    }

    val otherAccounts = remember(accounts, activeAccount?.id) {
        accounts.filter { it.id != activeAccount?.id }
    }

    val isErrorStatus = remember(statusMessage) {
        val msg = statusMessage.orEmpty()
        msg.contains("failed", ignoreCase = true) ||
            msg.contains("error", ignoreCase = true) ||
            msg.contains("unreachable", ignoreCase = true) ||
            msg.contains("Could not", ignoreCase = true) ||
            msg.contains("Unauthorized", ignoreCase = true)
    }
    val isWarningStatus = remember(statusMessage) {
        val msg = statusMessage.orEmpty()
        msg.contains("no music library", ignoreCase = true) ||
            msg.contains("no music found", ignoreCase = true)
    }

    ZunePullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefresh ?: onDeltaSyncLibrary ?: onRescanLibrary,
        testTag = "settings_pull_to_refresh",
        modifier = modifier
            .fillMaxSize()
            .background(ZuneDarkBackground)
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground)
                .testTag("settings_screen_list"),
            contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 104.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            // =====================================================================
            // HEADER
            // =====================================================================
            item(key = "settings_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Image(
                        painter = painterResource(id = com.example.R.drawable.zune_app_logo),
                        contentDescription = "Zune App Logo",
                        modifier = Modifier
                            .size(48.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(
                                1.dp,
                                ZuneThemeColorController.targetPalette.primaryAccent.copy(alpha = 0.40f),
                                RoundedCornerShape(12.dp)
                            )
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Settings",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-0.5).sp
                        )
                        Text(
                            text = "Music library, appearance, sound & storage",
                            style = MaterialTheme.typography.bodyMedium,
                            color = ZuneTextSecondary
                        )
                    }
                }
            }

            // =====================================================================
            // CATEGORY FILTER TABS
            // =====================================================================
            item(key = "settings_category_tabs") {
                val categoryTabsScrollState = rememberScrollState()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zuneHorizontalScrollStrip(
                            state = categoryTabsScrollState,
                            id = "settings_category_tabs"
                        )
                        .zuneParallaxLayer(depthFactor = 0.55f)
                        .horizontalScroll(categoryTabsScrollState)
                        .padding(vertical = 2.dp)
                        .testTag("settings_category_tabs_row"),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    SettingsCategory.entries.forEach { category ->
                        val isSelected = selectedCategory == category
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedCategory = category },
                            label = {
                                Text(
                                    text = category.label,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = category.icon,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                    tint = if (isSelected) ZuneDarkBackground else ZuneTextSecondary
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = ZuneSurfaceVariant,
                                labelColor = ZuneTextSecondary,
                                selectedContainerColor = ZuneThemeColorController.targetPalette.primaryAccent,
                                selectedLabelColor = ZuneDarkBackground
                            ),
                            border = null,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("settings_filter_chip_${category.name.lowercase()}")
                        )
                    }
                }
            }

            // =====================================================================
            // APPEARANCE, CUSTOMIZATION PACKS & ACCENT COLOR
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.APPEARANCE) {
                item(key = "section_accent_color") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("subsection_accent_color")
                    ) {
                        SettingsCustomizationPacksCard(
                            playbackSettings = playbackSettings,
                            registrySnapshot = customizationPacksSnapshot,
                            onCheckForPacks = onCheckCustomizationPacks,
                            onDownloadPack = onDownloadCustomizationPack,
                            onSelectSkinMode = onSelectSkinMode,
                            onRemovePack = onRemoveCustomizationPack
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        AppleSectionHeader(title = "Appearance & Accent Color")
                        ZuneRainbowColorBar(modifier = Modifier.fillMaxWidth())

                        Spacer(modifier = Modifier.height(18.dp))

                        AppleSectionHeader(title = "Progress Bar Design")
                        ProgressBarStyleSelectorCard(
                            selectedStyle = playbackSettings.progressBarStyle,
                            onSelectStyle = { style ->
                                onUpdatePlaybackSettings?.invoke(playbackSettings.copy(progressBarStyle = style))
                            }
                        )
                    }
                }
            }

            // =====================================================================
            // SMART CACHE & OFFLINE STORAGE
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.STORAGE) {
                item(key = "section_smart_cache_and_offline") {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("subsection_smart_cache_and_offline")
                    ) {
                        AppleSectionHeader(title = "Smart Cache & Offline Downloads")
                        ZuneStorageSection(
                            metrics = storageMetrics,
                            onSelectVolume = onSelectStorageVolume,
                            onSetSmartCacheLimitMb = onSetSmartCacheLimitMb,
                            onSetOfflineDownloadLimitMb = onSetOfflineDownloadLimitMb,
                            onToggleAggressiveSmartCache = onToggleAggressiveSmartCache,
                            onToggleDownloadOverWifiOnly = onToggleDownloadOverWifiOnly,
                            onClearSmartCache = onClearSmartCache,
                            onClearAllDownloads = onClearAllDownloads,
                            alwaysTranscodeOnMobileData = playbackSettings.alwaysTranscodeOnMobileData,
                            mobileDataMaxBitrateKbps = playbackSettings.mobileDataMaxBitrateKbps,
                            onToggleAlwaysTranscodeOnMobileData = { enabled ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(alwaysTranscodeOnMobileData = enabled)
                                )
                            },
                            onSelectMobileDataMaxBitrateKbps = { kbps ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(mobileDataMaxBitrateKbps = kbps)
                                )
                            }
                        )
                    }
                }
            }

            // Activity & Status Banner
            if (isConnecting || isIndexing || !statusMessage.isNullOrBlank()) {
                item(key = "settings_status_banner") {
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_status_banner"),
                        shape = RoundedCornerShape(16.dp),
                        color = when {
                            isErrorStatus && !isConnecting && !isIndexing -> ZunePink.copy(alpha = 0.16f)
                            isWarningStatus && !isConnecting && !isIndexing -> PlexGold.copy(alpha = 0.16f)
                            else -> ZuneSurfaceVariant
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isConnecting || isIndexing) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        color = if (isIndexing) PlexGold else ZunePink,
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(modifier = Modifier.width(12.dp))
                                }
                                Text(
                                    text = statusMessage?.takeIf { it.isNotBlank() }
                                        ?: if (isConnecting) "Connecting to Plex server…" else "Updating your music library…",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = when {
                                        isErrorStatus && !isConnecting && !isIndexing -> ZunePink
                                        isWarningStatus && !isConnecting && !isIndexing -> PlexGold
                                        else -> ZuneTextPrimary
                                    },
                                    fontWeight = if (isErrorStatus || isWarningStatus) FontWeight.Medium else FontWeight.Normal
                                )
                            }
                            if (isIndexing && estimatedTotalTracks > 0 && indexedCount > 0) {
                                Spacer(modifier = Modifier.height(8.dp))
                                val progressFraction = (indexedCount.toFloat() / estimatedTotalTracks.toFloat()).coerceIn(0.05f, 1f)
                                LinearProgressIndicator(
                                    progress = { progressFraction },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp)),
                                    color = PlexGold,
                                    trackColor = ZuneSurfaceHighlight
                                )
                            }
                        }
                    }
                }
            }

            // =====================================================================
            // MUSIC LIBRARY (Plex Connection & Sync)
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.SERVER) {
                item(key = "section_music_library") {
                    SettingsMusicLibrarySection(
                        accounts = accounts,
                        activeAccount = activeAccount,
                        otherAccounts = otherAccounts,
                        formattedLastSync = formattedLastSync,
                        isConnecting = isConnecting,
                        isIndexing = isIndexing,
                        indexedCount = indexedCount,
                        estimatedTotalTracks = estimatedTotalTracks,
                        plexPinCode = plexPinCode,
                        showAddServerSheet = showAddServerSheet,
                        onToggleAddServerSheet = { showAddServerSheet = !showAddServerSheet },
                        showManualServerForm = showManualServerForm,
                        onToggleManualServerForm = { showManualServerForm = !showManualServerForm },
                        serverUrlInput = serverUrlInput,
                        onServerUrlInputChange = { serverUrlInput = it },
                        tokenInput = tokenInput,
                        onTokenInputChange = { tokenInput = it },
                        onSwitchAccount = onSwitchAccount,
                        onRemoveAccount = onRemoveAccount,
                        onToggleLibrarySection = onToggleLibrarySection,
                        onConnectNewServer = onConnectNewServer,
                        onRescanLibrary = onRescanLibrary,
                        onDeltaSyncLibrary = onDeltaSyncLibrary,
                        onToggleBackgroundSync = onToggleBackgroundSync,
                        onStartPinFlow = onStartPinFlow,
                        onCancelPinFlow = onCancelPinFlow,
                        plexDeviceName = plexDeviceName,
                        onUpdatePlexDeviceName = onUpdatePlexDeviceName,
                        onRegeneratePlexDeviceName = onRegeneratePlexDeviceName,
                        onAddLocalMusicFolder = onAddLocalMusicFolder,
                        onOpenJellyfinConnect = {
                            jellyfinCountOnOpen = jellyfinAccounts.size
                            showJellyfinConnectDialog = true
                        }
                    )
                }
            }

            // Subtle Jellyfin card (positioned cleanly beneath Plex when Plex or Jellyfin is active)
            if ((selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.SERVER) &&
                (activeAccount != null || jellyfinAccounts.isNotEmpty())
            ) {
                item(key = "section_jellyfin_library") {
                    com.example.ui.components.JellyfinCompactSettingsCard(
                        accounts = jellyfinAccounts,
                        syncState = jellyfinSyncState,
                        onOpenConnectDialog = {
                            jellyfinCountOnOpen = jellyfinAccounts.size
                            showJellyfinConnectDialog = true
                        },
                        onSyncAccount = onSyncJellyfinAccount,
                        onRemoveAccount = onRemoveJellyfinAccount,
                        modifier = Modifier.testTag("subsection_jellyfin_library")
                    )
                }
            }

            // Compact Device Music folder manager (positioned cleanly beneath Plex & Jellyfin)
            if (selectedCategory == SettingsCategory.ALL ||
                selectedCategory == SettingsCategory.STORAGE ||
                (selectedCategory == SettingsCategory.SERVER && (activeAccount != null || localMusicFolders.isNotEmpty()))
            ) {
                item(key = "section_local_device_library") {
                    com.example.ui.components.LocalLibrarySettingsCard(
                        folders = localMusicFolders,
                        sonicStatus = localSonicIndexStatus,
                        onAddFolder = onAddLocalMusicFolder,
                        onRescanFolders = onRescanLocalMusicFolders,
                        onRemoveFolder = onRemoveLocalMusicFolder,
                        onStartSonicAnalysis = onStartLocalSonicAnalysis,
                        onPauseSonicAnalysis = onPauseLocalSonicAnalysis,
                        modifier = Modifier.testTag("subsection_local_device_library")
                    )
                }
            }

            // =====================================================================
            // OPENAI-COMPATIBLE AI PROVIDER (No Google API / Keys)
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.AI_PROVIDER) {
                item(key = "section_openai_provider_config") {
                    SettingsAiProviderSection(
                        openAiConfig = playbackSettings.openAiProvider,
                        isTestingAiProvider = isTestingAiProvider,
                        aiProviderTestStatus = aiProviderTestStatus,
                        onUpdateConfig = { updatedConfig ->
                            onUpdatePlaybackSettings?.invoke(
                                playbackSettings.copy(openAiProvider = updatedConfig)
                            )
                        },
                        onTestAiProviderConnection = onTestAiProviderConnection
                    )
                }
            }

            // =====================================================================
            // AMBIENT SOUNDSCAPES
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.ATMOSPHERE) {
                item(key = "section_ambient_soundscapes") {
                    SettingsAtmosphereSection(
                        playbackSettings = playbackSettings,
                        onUpdatePlaybackSettings = onUpdatePlaybackSettings
                    )
                }
            }

            // =====================================================================
            // SOUND & PLAYBACK
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.SOUND) {
                item(key = "section_sound_and_playback") {
                    SettingsSoundAndPlaybackSection(
                        playbackSettings = playbackSettings,
                        usbDacSnapshot = usbDacSnapshot,
                        onUpdatePlaybackSettings = onUpdatePlaybackSettings,
                        onOpenPlaybackSettings = onOpenPlaybackSettings,
                        savedDeviceAudioProfiles = savedDeviceAudioProfiles,
                        onDeleteDeviceAudioProfile = onDeleteDeviceAudioProfile,
                        onClearAllDeviceAudioProfiles = onClearAllDeviceAudioProfiles
                    )
                }
            }

            // =====================================================================
            // LOCK SCREEN & CONTROLS + APP UPDATES
            // =====================================================================
            if (selectedCategory == SettingsCategory.ALL || selectedCategory == SettingsCategory.CONTROLS) {
                item(key = "section_lock_screen_and_controls") {
                    SettingsControlsSection(
                        playbackSettings = playbackSettings,
                        onUpdatePlaybackSettings = onUpdatePlaybackSettings,
                        onRequestNotificationPermission = {
                            try {
                                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            } catch (_: Exception) {}
                        }
                    )
                }

                if (appUpdateState != null) {
                    item(key = "section_app_updates") {
                        com.example.ui.components.SettingsAppUpdatesCard(
                            updateState = appUpdateState,
                            onCheckForUpdates = onCheckForAppUpdates,
                            onOpenChangelog = onOpenAppUpdateChangelog
                        )
                    }
                }
            }
        }

        if (showJellyfinConnectDialog) {
            com.example.ui.components.JellyfinConnectDialog(
                quickConnectState = jellyfinQuickConnectState,
                isConnecting = isConnecting,
                initialAccountCount = jellyfinCountOnOpen,
                currentAccountCount = jellyfinAccounts.size,
                onStartQuickConnect = onStartJellyfinQuickConnect,
                onCancelQuickConnect = onCancelJellyfinQuickConnect,
                onSignInWithPassword = onConnectJellyfinWithPassword,
                onDismiss = {
                    showJellyfinConnectDialog = false
                }
            )
        }
    }
}
