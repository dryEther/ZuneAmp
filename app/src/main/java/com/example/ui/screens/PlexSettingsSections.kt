package com.example.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Spa
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Watch
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.data.player.UsbDacSignalSnapshot
import com.example.data.remote.OpenAiConnectionTestResult
import com.example.model.AtmosphereType
import com.example.model.OpenAiProviderConfig
import com.example.model.PlaybackSettings
import com.example.model.PlexAccount
import com.example.ui.animation.zuneHorizontalControl
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import kotlin.math.roundToInt

private data class AiProviderPreset(
    val label: String,
    val baseUrl: String,
    val defaultModel: String
)

private val AiProviderPresets = listOf(
    AiProviderPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
    AiProviderPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    AiProviderPreset("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
    AiProviderPreset("Ollama", "http://127.0.0.1:11434/v1", "llama3.2"),
    AiProviderPreset("Custom", "", "")
)

private val CrossfadeDurationOptions = listOf(2, 4, 6, 8, 12)
private val MobileDataBitrateOptions = listOf(64, 96, 128, 192, 256)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsMusicLibrarySection(
    accounts: List<PlexAccount>,
    activeAccount: PlexAccount?,
    otherAccounts: List<PlexAccount>,
    formattedLastSync: String?,
    isConnecting: Boolean,
    isIndexing: Boolean,
    indexedCount: Int,
    estimatedTotalTracks: Int,
    plexPinCode: String?,
    showAddServerSheet: Boolean,
    onToggleAddServerSheet: () -> Unit,
    showManualServerForm: Boolean,
    onToggleManualServerForm: () -> Unit,
    serverUrlInput: String,
    onServerUrlInputChange: (String) -> Unit,
    tokenInput: String,
    onTokenInputChange: (String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onToggleLibrarySection: (serverId: String, sectionId: String) -> Unit,
    onConnectNewServer: (url: String, token: String, sectionId: String?) -> Unit,
    onRescanLibrary: (() -> Unit)?,
    onDeltaSyncLibrary: (() -> Unit)?,
    onToggleBackgroundSync: ((Boolean) -> Unit)?,
    onStartPinFlow: () -> Unit,
    onCancelPinFlow: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subsection_plex_active_server")
    ) {
        AppleSectionHeader(title = "Music Library")

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                if (activeAccount != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        AppleSettingIcon(
                            icon = Icons.Default.MusicNote,
                            backgroundColor = PlexGold
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = activeAccount.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .clip(CircleShape)
                                        .background(if (isIndexing) PlexGold else ZuneGreen)
                                )
                            }
                            val songsLabel = when {
                                isIndexing && estimatedTotalTracks > 0 -> "Syncing $indexedCount / $estimatedTotalTracks songs…"
                                isIndexing -> "Syncing library ($indexedCount songs)…"
                                indexedCount > 0 -> "$indexedCount songs"
                                else -> "Connected"
                            }
                            val syncLabel = if (!isIndexing && formattedLastSync != null) " • Updated $formattedLastSync" else ""
                            Text(
                                text = "$songsLabel$syncLabel",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isIndexing) PlexGold else ZuneTextSecondary
                            )
                        }

                        if (onDeltaSyncLibrary != null) {
                            Button(
                                onClick = onDeltaSyncLibrary,
                                enabled = !isConnecting,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ZuneSurfaceHighlight,
                                    contentColor = ZuneWhite
                                ),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                shape = RoundedCornerShape(50),
                                modifier = Modifier.testTag("delta_sync_now_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Update Library",
                                    tint = PlexGold,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (isIndexing) "Updating…" else "Update",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }

                    if (activeAccount.availableSections.size > 1) {
                        AppleDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = "Included Music Folders",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneTextSecondary
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                activeAccount.availableSections.forEach { (secId, secTitle) ->
                                    val isSelected = activeAccount.selectedSectionIds.contains(secId)
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = { onToggleLibrarySection(activeAccount.id, secId) },
                                        label = { Text(secTitle) },
                                        leadingIcon = if (isSelected) {
                                            {
                                                Icon(
                                                    imageVector = Icons.Default.Check,
                                                    contentDescription = null,
                                                    tint = ZuneWhite,
                                                    modifier = Modifier.size(14.dp)
                                                )
                                            }
                                        } else null,
                                        shape = RoundedCornerShape(50),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = ZunePink,
                                            selectedLabelColor = ZuneWhite,
                                            containerColor = ZuneSurfaceVariant,
                                            labelColor = ZuneTextSecondary
                                        )
                                    )
                                }
                            }
                        }
                    }

                    AppleDivider()
                    AppleToggleRow(
                        icon = Icons.Default.CloudSync,
                        iconColor = ZuneCyan,
                        title = "Automatic Updates",
                        subtitle = "Keep your library index synced in the background at night (12 AM – 6 AM)",
                        checked = activeAccount.backgroundSyncEnabled,
                        onCheckedChange = { enabled -> onToggleBackgroundSync?.invoke(enabled) },
                        switchTestTag = "background_sync_switch"
                    )

                    if (otherAccounts.isNotEmpty()) {
                        otherAccounts.forEach { acc ->
                            AppleDivider()
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = acc.name,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Text(
                                        text = "${acc.totalIndexedTracks} songs",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { onSwitchAccount(acc.id) }) {
                                        Text("Use Server", color = ZunePink, fontWeight = FontWeight.SemiBold)
                                    }
                                    IconButton(onClick = { onRemoveAccount(acc.id) }) {
                                        Icon(
                                            imageVector = Icons.Default.Delete,
                                            contentDescription = "Remove server",
                                            tint = ZuneTextTertiary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    AppleDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onToggleAddServerSheet,
                            modifier = Modifier.testTag("toggle_add_server_button")
                        ) {
                            Icon(
                                imageVector = if (showAddServerSheet) Icons.Default.Close else Icons.Default.Add,
                                contentDescription = null,
                                tint = PlexGold,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (showAddServerSheet) "Close" else "Add Another Server…",
                                color = PlexGold,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }

                        if (onRescanLibrary != null) {
                            TextButton(
                                onClick = onRescanLibrary,
                                enabled = !isConnecting,
                                modifier = Modifier.testTag("rescan_library_button")
                            ) {
                                Text(
                                    text = "Full Refresh",
                                    color = ZuneTextSecondary,
                                    style = MaterialTheme.typography.labelMedium
                                )
                            }
                        }
                    }
                } else {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        AppleSettingIcon(
                            icon = Icons.Default.MusicNote,
                            backgroundColor = PlexGold,
                            size = 44
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = "Connect Your Plex Music",
                            style = MaterialTheme.typography.titleMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Sign in quickly with a 4-digit Plex code to bring in your albums, artists, and playlists.",
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onStartPinFlow,
                            colors = ButtonDefaults.buttonColors(containerColor = PlexGold),
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("start_pin_flow_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Link,
                                contentDescription = null,
                                tint = ZuneDarkBackground,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Sign In with Plex Code",
                                color = ZuneDarkBackground,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                AnimatedVisibility(visible = plexPinCode != null) {
                    if (plexPinCode != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(ZuneSurfaceVariant)
                                .padding(18.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Link Your Account",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.SemiBold
                                )
                                IconButton(onClick = onCancelPinFlow) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Cancel",
                                        tint = ZuneTextSecondary
                                    )
                                }
                            }

                            Text(
                                text = "Visit plex.tv/link in your browser and enter:",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )

                            Spacer(modifier = Modifier.height(10.dp))

                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ZuneDarkBackground
                            ) {
                                Text(
                                    text = plexPinCode,
                                    style = MaterialTheme.typography.displaySmall,
                                    color = PlexGold,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 28.dp, vertical = 10.dp),
                                    letterSpacing = 6.sp
                                )
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = PlexGold,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Waiting for confirmation…",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextTertiary
                                )
                            }
                        }
                    }
                }

                AnimatedVisibility(visible = showAddServerSheet) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ZuneSurfaceVariant.copy(alpha = 0.5f))
                            .padding(16.dp)
                    ) {
                        if (activeAccount != null) {
                            Button(
                                onClick = onStartPinFlow,
                                colors = ButtonDefaults.buttonColors(containerColor = PlexGold),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .testTag("start_pin_flow_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Link,
                                    contentDescription = null,
                                    tint = ZuneDarkBackground,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Sign In with Plex Code",
                                    color = ZuneDarkBackground,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                        }

                        TextButton(
                            onClick = onToggleManualServerForm,
                            modifier = Modifier
                                .align(Alignment.CenterHorizontally)
                                .testTag("toggle_manual_server_setup_button")
                        ) {
                            Text(
                                text = if (showManualServerForm) "Hide Manual Setup" else "Connect Using Server Address",
                                color = ZuneTextSecondary,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }

                        AnimatedVisibility(visible = showManualServerForm) {
                            Column(modifier = Modifier.padding(top = 6.dp)) {
                                OutlinedTextField(
                                    value = serverUrlInput,
                                    onValueChange = onServerUrlInputChange,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("plex_url_input"),
                                    label = { Text("Server Address") },
                                    placeholder = { Text("http://192.168.1.100:32400") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Dns,
                                            contentDescription = null,
                                            tint = ZuneTextSecondary
                                        )
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = ZunePink,
                                        unfocusedBorderColor = ZuneSurfaceHighlight,
                                        focusedTextColor = ZuneWhite,
                                        unfocusedTextColor = ZuneWhite
                                    )
                                )

                                Spacer(modifier = Modifier.height(10.dp))

                                OutlinedTextField(
                                    value = tokenInput,
                                    onValueChange = onTokenInputChange,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("plex_token_input"),
                                    label = { Text("Access Token") },
                                    placeholder = { Text("Paste your token") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Default.Key,
                                            contentDescription = null,
                                            tint = ZuneTextSecondary
                                        )
                                    },
                                    singleLine = true,
                                    shape = RoundedCornerShape(12.dp),
                                    colors = OutlinedTextFieldDefaults.colors(
                                        focusedBorderColor = ZunePink,
                                        unfocusedBorderColor = ZuneSurfaceHighlight,
                                        focusedTextColor = ZuneWhite,
                                        unfocusedTextColor = ZuneWhite
                                    )
                                )

                                Spacer(modifier = Modifier.height(12.dp))

                                Button(
                                    onClick = { onConnectNewServer(serverUrlInput, tokenInput, null) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(48.dp)
                                        .testTag("connect_plex_server_button"),
                                    colors = ButtonDefaults.buttonColors(containerColor = ZunePink),
                                    shape = RoundedCornerShape(12.dp),
                                    enabled = !isConnecting && serverUrlInput.isNotBlank()
                                ) {
                                    Text(
                                        text = if (isConnecting) "Connecting…" else "Connect Server",
                                        color = ZuneWhite,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAiProviderSection(
    openAiConfig: OpenAiProviderConfig,
    isTestingAiProvider: Boolean,
    aiProviderTestStatus: OpenAiConnectionTestResult?,
    onUpdateConfig: (OpenAiProviderConfig) -> Unit,
    onTestAiProviderConnection: ((OpenAiProviderConfig) -> Unit)?
) {
    var aiLabelInput by remember(openAiConfig.providerLabel) {
        mutableStateOf(openAiConfig.providerLabel)
    }
    var aiBaseUrlInput by remember(openAiConfig.apiBaseUrl) {
        mutableStateOf(openAiConfig.apiBaseUrl)
    }
    var aiApiKeyInput by remember(openAiConfig.apiKey) {
        mutableStateOf(openAiConfig.apiKey)
    }
    var aiModelInput by remember(openAiConfig.model) {
        mutableStateOf(openAiConfig.model)
    }
    var showAiApiKeyPlaintext by remember { mutableStateOf(false) }
    var aiConfigSavedNotice by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subsection_ai_provider_config")
    ) {
        AppleSectionHeader(title = "AI Provider (OpenAI-Compatible)")

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_ai_provider_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                val toggleSubtitle = if (openAiConfig.enabled) {
                    val activeName = aiLabelInput.trim().ifBlank { openAiConfig.providerLabel }
                    val activeModel = aiModelInput.trim().ifBlank { openAiConfig.model }
                    "Active: $activeName ($activeModel)"
                } else {
                    "Off — Using local CLDD/1 mix engine. Turn on to configure an external API."
                }

                AppleToggleRow(
                    icon = Icons.Default.AutoAwesome,
                    iconColor = ZuneCyan,
                    title = "Enable External OpenAI-Compatible AI",
                    subtitle = toggleSubtitle,
                    checked = openAiConfig.enabled,
                    onCheckedChange = { enabled ->
                        val updatedConfig = openAiConfig.copy(
                            enabled = enabled,
                            providerLabel = aiLabelInput.trim().ifBlank { "OpenAI" },
                            apiBaseUrl = aiBaseUrlInput.trim(),
                            apiKey = aiApiKeyInput.trim(),
                            model = aiModelInput.trim()
                        )
                        onUpdateConfig(updatedConfig)
                        aiConfigSavedNotice = null
                    },
                    switchTestTag = "settings_openai_enabled_switch"
                )

                // Detailed API configuration collapsed cleanly when External AI is turned OFF
                AnimatedVisibility(visible = openAiConfig.enabled) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AppleDivider()

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp)
                                .testTag("settings_openai_details_panel"),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                text = "Quick Presets",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneTextSecondary
                            )

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AiProviderPresets.forEach { preset ->
                                    val isSelected = aiLabelInput.equals(preset.label, ignoreCase = true)
                                    FilterChip(
                                        selected = isSelected,
                                        onClick = {
                                            aiLabelInput = preset.label
                                            if (preset.label != "Custom") {
                                                aiBaseUrlInput = preset.baseUrl
                                                aiModelInput = preset.defaultModel
                                            }
                                            aiConfigSavedNotice = null
                                        },
                                        label = { Text(preset.label) },
                                        colors = FilterChipDefaults.filterChipColors(
                                            containerColor = ZuneSurfaceVariant,
                                            labelColor = ZuneTextSecondary,
                                            selectedContainerColor = ZuneCyan,
                                            selectedLabelColor = ZuneDarkBackground
                                        ),
                                        border = null,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("settings_openai_preset_${preset.label.lowercase()}")
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = aiLabelInput,
                                onValueChange = {
                                    aiLabelInput = it
                                    aiConfigSavedNotice = null
                                },
                                label = { Text("Provider Name") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = ZuneWhite,
                                    unfocusedTextColor = ZuneWhite,
                                    focusedBorderColor = ZuneCyan,
                                    unfocusedBorderColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_openai_label_input")
                            )

                            OutlinedTextField(
                                value = aiBaseUrlInput,
                                onValueChange = {
                                    aiBaseUrlInput = it
                                    aiConfigSavedNotice = null
                                },
                                label = { Text("API Base URL") },
                                placeholder = { Text("https://api.openai.com/v1") },
                                singleLine = true,
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Link,
                                        contentDescription = null,
                                        tint = ZuneCyan
                                    )
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = ZuneWhite,
                                    unfocusedTextColor = ZuneWhite,
                                    focusedBorderColor = ZuneCyan,
                                    unfocusedBorderColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_openai_base_url_input")
                            )

                            OutlinedTextField(
                                value = aiApiKeyInput,
                                onValueChange = {
                                    aiApiKeyInput = it
                                    aiConfigSavedNotice = null
                                },
                                label = { Text("API Key (optional for local Ollama/LM Studio)") },
                                placeholder = { Text("sk-...") },
                                singleLine = true,
                                visualTransformation = if (showAiApiKeyPlaintext) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Key,
                                        contentDescription = null,
                                        tint = PlexGold
                                    )
                                },
                                trailingIcon = {
                                    IconButton(onClick = { showAiApiKeyPlaintext = !showAiApiKeyPlaintext }) {
                                        Icon(
                                            imageVector = if (showAiApiKeyPlaintext) {
                                                Icons.Default.VisibilityOff
                                            } else {
                                                Icons.Default.Visibility
                                            },
                                            contentDescription = if (showAiApiKeyPlaintext) "Hide API Key" else "Show API Key",
                                            tint = ZuneTextSecondary
                                        )
                                    }
                                },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = ZuneWhite,
                                    unfocusedTextColor = ZuneWhite,
                                    focusedBorderColor = ZuneCyan,
                                    unfocusedBorderColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_openai_api_key_input")
                            )

                            OutlinedTextField(
                                value = aiModelInput,
                                onValueChange = {
                                    aiModelInput = it
                                    aiConfigSavedNotice = null
                                },
                                label = { Text("Model ID") },
                                placeholder = { Text("gpt-4o-mini") },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedTextColor = ZuneWhite,
                                    unfocusedTextColor = ZuneWhite,
                                    focusedBorderColor = ZuneCyan,
                                    unfocusedBorderColor = ZuneSurfaceHighlight
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("settings_openai_model_input")
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val savedCfg = OpenAiProviderConfig(
                                            enabled = true,
                                            providerLabel = aiLabelInput.trim().ifBlank { "OpenAI" },
                                            apiBaseUrl = aiBaseUrlInput.trim(),
                                            apiKey = aiApiKeyInput.trim(),
                                            model = aiModelInput.trim().ifBlank { "gpt-4o-mini" }
                                        )
                                        onUpdateConfig(savedCfg)
                                        aiConfigSavedNotice = "Saved ${savedCfg.providerLabel} (${savedCfg.model})"
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_openai_save_button")
                                ) {
                                    Text("Save Settings", color = ZuneWhite)
                                }

                                Button(
                                    onClick = {
                                        val cfg = OpenAiProviderConfig(
                                            enabled = true,
                                            providerLabel = aiLabelInput.trim().ifBlank { "OpenAI" },
                                            apiBaseUrl = aiBaseUrlInput.trim(),
                                            apiKey = aiApiKeyInput.trim(),
                                            model = aiModelInput.trim().ifBlank { "gpt-4o-mini" }
                                        )
                                        aiConfigSavedNotice = null
                                        if (onTestAiProviderConnection != null) {
                                            onTestAiProviderConnection.invoke(cfg)
                                        } else {
                                            onUpdateConfig(cfg)
                                            aiConfigSavedNotice = "Saved ${cfg.providerLabel} (${cfg.model})"
                                        }
                                    },
                                    enabled = !isTestingAiProvider,
                                    colors = ButtonDefaults.buttonColors(containerColor = ZuneCyan),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("settings_openai_test_button")
                                ) {
                                    if (isTestingAiProvider) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(16.dp),
                                            strokeWidth = 2.dp,
                                            color = ZuneDarkBackground
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = if (isTestingAiProvider) "Testing…" else "Save & Test API",
                                        color = ZuneDarkBackground,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            val displayStatusText = when {
                                aiProviderTestStatus != null -> aiProviderTestStatus.message
                                aiConfigSavedNotice != null -> aiConfigSavedNotice
                                else -> null
                            }
                            val isPositiveStatus = aiProviderTestStatus?.success == true || aiConfigSavedNotice != null
                            if (!displayStatusText.isNullOrBlank()) {
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isPositiveStatus) {
                                        ZuneGreen.copy(alpha = 0.16f)
                                    } else {
                                        ZunePink.copy(alpha = 0.16f)
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_openai_test_status")
                                ) {
                                    Text(
                                        text = displayStatusText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isPositiveStatus) ZuneGreen else ZunePink,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsAtmosphereSection(
    playbackSettings: PlaybackSettings,
    onUpdatePlaybackSettings: ((PlaybackSettings) -> Unit)?
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subsection_more_settings")
    ) {
        AppleSectionHeader(title = "Ambient Soundscapes")

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppleSettingIcon(
                        icon = Icons.Default.Spa,
                        backgroundColor = ZuneCyan
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Background Atmosphere",
                            style = MaterialTheme.typography.titleMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (playbackSettings.selectedAtmosphere == AtmosphereType.NONE) {
                                "Off — Pure music playback"
                            } else {
                                "Active: ${playbackSettings.selectedAtmosphere.tag} (${(playbackSettings.atmosphereVolume * 100).roundToInt()}%)"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AtmosphereType.entriesForSkin(playbackSettings.activeSkinMode).forEach { atm ->
                        val isSelected = playbackSettings.selectedAtmosphere == atm
                        val emoji = atm.iconEmoji
                        val label = if (atm == AtmosphereType.NONE) "Off" else atm.tag
                        Surface(
                            modifier = Modifier
                                .clip(RoundedCornerShape(14.dp))
                                .clickable {
                                    onUpdatePlaybackSettings?.invoke(
                                        playbackSettings.copy(selectedAtmosphere = atm)
                                    )
                                }
                                .testTag("settings_atmosphere_option_${atm.id}"),
                            shape = RoundedCornerShape(14.dp),
                            color = if (isSelected) ZunePink else ZuneSurfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(text = emoji, fontSize = 15.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (isSelected) ZuneWhite else ZuneTextPrimary,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            }
                        }
                    }
                }

                // Volume slider & Visual Effects collapsed when Background Atmosphere is Off
                AnimatedVisibility(visible = playbackSettings.selectedAtmosphere != AtmosphereType.NONE) {
                    Column(
                        modifier = Modifier
                            .padding(top = 16.dp)
                            .testTag("settings_atmosphere_details_panel")
                    ) {
                        HorizontalDivider(
                            thickness = 0.5.dp,
                            color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
                        )
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                                    contentDescription = null,
                                    tint = ZuneTextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "Atmosphere Volume",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ZuneTextPrimary
                                )
                            }
                            Text(
                                text = "${(playbackSettings.atmosphereVolume * 100).roundToInt()}%",
                                style = MaterialTheme.typography.labelLarge,
                                color = PlexGold,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Slider(
                            value = playbackSettings.atmosphereVolume,
                            onValueChange = { vol ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(atmosphereVolume = vol)
                                )
                            },
                            valueRange = 0.05f..1.0f,
                            colors = SliderDefaults.colors(
                                thumbColor = PlexGold,
                                activeTrackColor = PlexGold,
                                inactiveTrackColor = ZuneSurfaceHighlight
                            ),
                            modifier = Modifier
                                .zuneHorizontalControl("settings_atmosphere_volume_slider")
                                .testTag("settings_atmosphere_volume_slider")
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val next = !playbackSettings.dynamicEffectsEnabled
                                    onUpdatePlaybackSettings?.invoke(
                                        playbackSettings.copy(
                                            dynamicEffectsEnabled = next,
                                            dynamicBackdropBlurEnabled = next
                                        )
                                    )
                                },
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "Visual Effects",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "Weather animations and soft artwork glow",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ZuneTextSecondary
                                )
                            }
                            Switch(
                                checked = playbackSettings.dynamicEffectsEnabled,
                                onCheckedChange = { enabled ->
                                    onUpdatePlaybackSettings?.invoke(
                                        playbackSettings.copy(
                                            dynamicEffectsEnabled = enabled,
                                            dynamicBackdropBlurEnabled = enabled
                                        )
                                    )
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = ZuneWhite,
                                    checkedTrackColor = ZunePink
                                ),
                                modifier = Modifier.testTag("settings_atmosphere_visual_effects_switch")
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsSoundAndPlaybackSection(
    playbackSettings: PlaybackSettings,
    usbDacSnapshot: UsbDacSignalSnapshot,
    onUpdatePlaybackSettings: ((PlaybackSettings) -> Unit)?,
    onOpenPlaybackSettings: (() -> Unit)?
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subsection_bit_perfect_and_dac")
    ) {
        AppleSectionHeader(title = "Sound & Playback")

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_bit_perfect_dac_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                // Row 1: Smooth Crossfade
                AppleToggleRow(
                    icon = Icons.Default.GraphicEq,
                    iconColor = ZunePink,
                    title = "Smooth Crossfade",
                    subtitle = if (playbackSettings.crossfadeEnabled) {
                        "Blend songs for ${playbackSettings.crossfadeDurationSeconds}s between tracks"
                    } else {
                        "Off — Standard gapless or direct transitions"
                    },
                    checked = playbackSettings.crossfadeEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(crossfadeEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_crossfade_switch"
                )

                AnimatedVisibility(visible = playbackSettings.crossfadeEnabled) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 64.dp, end = 16.dp, bottom = 14.dp)
                            .testTag("settings_crossfade_duration_row"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CrossfadeDurationOptions.forEach { seconds ->
                            val isSelected = playbackSettings.crossfadeDurationSeconds == seconds
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (isSelected) ZunePink else ZuneSurfaceVariant)
                                    .clickable {
                                        onUpdatePlaybackSettings?.invoke(
                                            playbackSettings.copy(crossfadeDurationSeconds = seconds)
                                        )
                                    }
                                    .padding(vertical = 8.dp)
                                    .testTag("settings_crossfade_duration_${seconds}s"),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "${seconds}s",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }

                AppleDivider()

                // Row 2: Smart Shuffle
                AppleToggleRow(
                    icon = Icons.Default.Shuffle,
                    iconColor = ZuneGreen,
                    title = "Smart Shuffle",
                    subtitle = "Prioritize favorite and underplayed tracks when shuffling",
                    checked = playbackSettings.smartShuffleEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(smartShuffleEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_smart_shuffle_switch"
                )

                AppleDivider()

                // Row 3: Lossless Audio (Bit-Perfect)
                AppleToggleRow(
                    icon = Icons.Default.HighQuality,
                    iconColor = PlexGold,
                    title = "Lossless Audio",
                    subtitle = if (playbackSettings.bitPerfectStreamingEnabled) {
                        "Always stream original studio quality on unmetered networks"
                    } else {
                        "Off — Allow adaptive streaming based on network speed"
                    },
                    checked = playbackSettings.bitPerfectStreamingEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(bitPerfectStreamingEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_bit_perfect_switch"
                )

                AppleDivider()

                // Row 3b: Adaptive Network Audio Quality (hidden when forced Lossless is ON)
                AnimatedVisibility(visible = !playbackSettings.bitPerfectStreamingEnabled) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        AppleToggleRow(
                            icon = Icons.Default.CloudSync,
                            iconColor = ZuneCyan,
                            title = "Adaptive Network Audio Quality",
                            subtitle = "Automatically transcode to Ogg only when bandwidth is slow",
                            checked = playbackSettings.adaptiveAudioStreamingEnabled,
                            onCheckedChange = { enabled ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(adaptiveAudioStreamingEnabled = enabled)
                                )
                            },
                            switchTestTag = "settings_adaptive_audio_switch"
                        )
                        AppleDivider()
                    }
                }

                // Row 3c: Automatic Server-Side Transcoding on Mobile Data
                AppleToggleRow(
                    icon = Icons.Default.CloudSync,
                    iconColor = ZuneGreen,
                    title = "Automatic Server-Side Transcoding on Mobile Data",
                    subtitle = if (playbackSettings.alwaysTranscodeOnMobileData) {
                        "Transcode non-offline tracks server-side to ${playbackSettings.mobileDataMaxBitrateKbps} kbps Ogg on mobile data for consistent playback without excessive data usage"
                    } else {
                        "Off — Stream full un-transcoded quality even over mobile data"
                    },
                    checked = playbackSettings.alwaysTranscodeOnMobileData,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(alwaysTranscodeOnMobileData = enabled)
                        )
                    },
                    switchTestTag = "settings_mobile_data_transcode_switch"
                )

                AnimatedVisibility(visible = playbackSettings.alwaysTranscodeOnMobileData) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                            .testTag("settings_mobile_data_bitrate_panel")
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Mobile Data Bitrate Cap",
                                color = ZuneTextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = "${playbackSettings.mobileDataMaxBitrateKbps} kbps Ogg",
                                color = ZuneGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            MobileDataBitrateOptions.forEach { kbps ->
                                val isSelected = playbackSettings.mobileDataMaxBitrateKbps == kbps
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (isSelected) ZuneGreen.copy(alpha = 0.22f)
                                            else Color.White.copy(alpha = 0.05f)
                                        )
                                        .border(
                                            width = 1.dp,
                                            color = if (isSelected) ZuneGreen else Color.White.copy(alpha = 0.1f),
                                            shape = RoundedCornerShape(8.dp)
                                        )
                                        .clickable {
                                            onUpdatePlaybackSettings?.invoke(
                                                playbackSettings.copy(mobileDataMaxBitrateKbps = kbps)
                                            )
                                        }
                                        .padding(vertical = 8.dp)
                                        .testTag("settings_mobile_data_bitrate_${kbps}"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = "${kbps}k",
                                        color = if (isSelected) ZuneGreen else ZuneWhite.copy(alpha = 0.75f),
                                        fontSize = 12.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                                    )
                                }
                            }
                        }
                    }
                }

                AppleDivider()

                // Row 4: USB Audio Accessory
                val usbSubtitle = when {
                    !playbackSettings.usbDacSupportEnabled -> "Off — Use standard Android audio routing"
                    usbDacSnapshot.isUsbDacConnected -> "Connected: ${usbDacSnapshot.activeDeviceName}"
                    else -> "Automatically switch to USB-C headphones or external DACs"
                }
                AppleToggleRow(
                    icon = Icons.Default.Headphones,
                    iconColor = ZuneCyan,
                    title = "USB Audio Accessory",
                    subtitle = usbSubtitle,
                    checked = playbackSettings.usbDacSupportEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(usbDacSupportEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_usb_dac_support_switch"
                )

                AnimatedVisibility(visible = playbackSettings.usbDacSupportEnabled) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_usb_dac_details_panel")
                    ) {
                        AppleDivider()
                        AppleToggleRow(
                            icon = Icons.Default.AutoAwesome,
                            iconColor = ZuneGreen,
                            title = "Automatic Lossless on USB",
                            subtitle = "Use original quality automatically when USB audio is plugged in",
                            checked = playbackSettings.usbDacAutoBitPerfect,
                            onCheckedChange = { enabled ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(usbDacAutoBitPerfect = enabled)
                                )
                            },
                            switchTestTag = "settings_usb_dac_auto_bit_perfect_switch"
                        )
                        AppleDivider()
                        AppleToggleRow(
                            icon = Icons.Default.Headphones,
                            iconColor = ZunePink,
                            title = "Pause When Unplugged",
                            subtitle = "Pause music immediately if headphones are disconnected",
                            checked = playbackSettings.usbDacUnplugAutoPause,
                            onCheckedChange = { enabled ->
                                onUpdatePlaybackSettings?.invoke(
                                    playbackSettings.copy(usbDacUnplugAutoPause = enabled)
                                )
                            },
                            switchTestTag = "settings_usb_dac_unplug_pause_switch"
                        )
                    }
                }

                if (onOpenPlaybackSettings != null) {
                    AppleDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onOpenPlaybackSettings,
                            modifier = Modifier.testTag("open_playback_settings_from_tab_button")
                        ) {
                            Text(
                                text = "Guest DJ & Quick Sound Sheet…",
                                color = ZunePink,
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsControlsSection(
    playbackSettings: PlaybackSettings,
    onUpdatePlaybackSettings: ((PlaybackSettings) -> Unit)?,
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("subsection_system_media_and_watch")
    ) {
        AppleSectionHeader(title = "Lock Screen & Controls")

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_system_media_card"),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                AppleToggleRow(
                    icon = Icons.Default.Notifications,
                    iconColor = ZunePink,
                    title = "Playback Notification",
                    subtitle = "Control music from your phone's notification shade",
                    checked = playbackSettings.notificationPlayerEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(notificationPlayerEnabled = enabled)
                        )
                        if (enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                onRequestNotificationPermission()
                            }
                        }
                    },
                    switchTestTag = "settings_notification_player_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.Lock,
                    iconColor = ZuneCyan,
                    title = "Show on Lock Screen",
                    subtitle = "Display album artwork and current song on your lock screen",
                    checked = playbackSettings.lockScreenInfoEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(lockScreenInfoEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_lock_screen_info_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.Visibility,
                    iconColor = PlexGold,
                    title = "Keep Screen On (Now Playing)",
                    subtitle = "Prevent the display from sleeping while on the Now Playing screen",
                    checked = playbackSettings.keepScreenOnNowPlaying,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(keepScreenOnNowPlaying = enabled)
                        )
                    },
                    switchTestTag = "settings_keep_screen_on_now_playing_switch"
                )

                AppleDivider()

                AppleToggleRow(
                    icon = Icons.Default.Watch,
                    iconColor = ZuneGreen,
                    title = "Watch & Headphone Controls",
                    subtitle = "Play, pause, and skip songs from your watch or headphones",
                    checked = playbackSettings.watchControlEnabled,
                    onCheckedChange = { enabled ->
                        onUpdatePlaybackSettings?.invoke(
                            playbackSettings.copy(watchControlEnabled = enabled)
                        )
                    },
                    switchTestTag = "settings_watch_control_switch"
                )
            }
        }
    }
}

@Composable
internal fun AppleSectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        color = ZuneTextSecondary,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 8.dp, bottom = 8.dp)
    )
}

@Composable
internal fun AppleDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 64.dp, end = 16.dp),
        thickness = 0.5.dp,
        color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
    )
}

@Composable
internal fun AppleSettingIcon(
    icon: ImageVector,
    backgroundColor: Color,
    size: Int = 34
) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(backgroundColor.copy(alpha = 0.20f))
            .border(
                width = 1.dp,
                color = backgroundColor.copy(alpha = 0.35f),
                shape = RoundedCornerShape(9.dp)
            ),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = backgroundColor,
            modifier = Modifier.size((size * 0.54f).dp)
        )
    }
}

@Composable
internal fun AppleToggleRow(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    switchTestTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppleSettingIcon(icon = icon, backgroundColor = iconColor)
        Spacer(modifier = Modifier.width(14.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                color = ZuneWhite,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = ZuneTextSecondary
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = ZuneWhite,
                checkedTrackColor = iconColor,
                uncheckedThumbColor = ZuneTextTertiary,
                uncheckedTrackColor = ZuneSurfaceHighlight
            ),
            modifier = Modifier.testTag(switchTestTag)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsCustomizationPacksCard(
    playbackSettings: PlaybackSettings,
    registrySnapshot: com.example.data.skins.CustomizationPackRegistrySnapshot,
    onCheckForPacks: () -> Unit,
    onDownloadPack: (String) -> Unit,
    onSelectSkinMode: (com.example.model.AppSkinMode) -> Unit,
    onRemovePack: (String) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("settings_customization_packs_section")
    ) {
        AppleSectionHeader(title = "Customization Packs (Project GitHub Repo)")

        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(containerColor = ZuneSurface)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = registrySnapshot.repositorySourceLabel,
                            style = MaterialTheme.typography.titleSmall,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = registrySnapshot.errorMessage ?: registrySnapshot.lastCheckedLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            fontSize = 11.sp
                        )
                    }
                    OutlinedButton(
                        onClick = onCheckForPacks,
                        enabled = !registrySnapshot.isCheckingRepo,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("check_project_repo_packs_button")
                    ) {
                        if (registrySnapshot.isCheckingRepo) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                color = PlexGold,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = "Check Project Repo for Packs",
                                tint = PlexGold,
                                modifier = Modifier.size(15.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = if (registrySnapshot.isCheckingRepo) "Checking…" else "Check Project Repo",
                            style = MaterialTheme.typography.labelMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                HorizontalDivider(
                    thickness = 0.5.dp,
                    color = ZuneSurfaceHighlight.copy(alpha = 0.55f)
                )

                // Built-In Default Skin: ZuneAmp Classic
                val isZuneActive = playbackSettings.activeSkinMode == com.example.model.AppSkinMode.ZUNE_CLASSIC
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .clickable {
                            onSelectSkinMode(com.example.model.AppSkinMode.ZUNE_CLASSIC)
                        }
                        .testTag("customization_pack_card_zune_classic"),
                    shape = RoundedCornerShape(14.dp),
                    color = if (isZuneActive) com.example.ui.theme.DefaultZunePink.copy(alpha = 0.16f) else ZuneSurfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(
                                width = 1.dp,
                                color = if (isZuneActive) com.example.ui.theme.DefaultZunePink else Color.Transparent,
                                shape = RoundedCornerShape(14.dp)
                            )
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = com.example.model.AppSkinMode.ZUNE_CLASSIC.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = ZuneWhite,
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Surface(
                                    shape = RoundedCornerShape(6.dp),
                                    color = ZuneSurfaceHighlight
                                ) {
                                    Text(
                                        text = "Built-In Default",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary,
                                        fontSize = 9.sp,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(3.dp))
                            Text(
                                text = com.example.model.AppSkinMode.ZUNE_CLASSIC.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Button(
                            onClick = { onSelectSkinMode(com.example.model.AppSkinMode.ZUNE_CLASSIC) },
                            enabled = !isZuneActive,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isZuneActive) com.example.ui.theme.DefaultZunePink else ZuneSurfaceHighlight,
                                disabledContainerColor = com.example.ui.theme.DefaultZunePink.copy(alpha = 0.28f)
                            ),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("customization_pack_action_zune_classic")
                        ) {
                            Text(
                                text = if (isZuneActive) "Active Skin" else "Enable Skin",
                                style = MaterialTheme.typography.labelMedium,
                                color = ZuneWhite,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                // Project Repository Downloadable Packs (e.g., DuneAmp: Arrakis Field Deck)
                for (pack in registrySnapshot.packs) {
                    val isDuneActive = playbackSettings.activeSkinMode == pack.skinMode &&
                        pack.installState == com.example.data.skins.CustomizationPackInstallState.INSTALLED_ACTIVE
                    val isInstalled = pack.installState == com.example.data.skins.CustomizationPackInstallState.INSTALLED_INACTIVE ||
                        pack.installState == com.example.data.skins.CustomizationPackInstallState.INSTALLED_ACTIVE ||
                        playbackSettings.installedSkinPackIds.contains(pack.id)
                    val isDownloading = pack.installState == com.example.data.skins.CustomizationPackInstallState.DOWNLOADING

                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .testTag("customization_pack_card_${pack.id}"),
                        shape = RoundedCornerShape(14.dp),
                        color = if (isDuneActive) {
                            com.example.ui.theme.DuneSpiceOrange.copy(alpha = 0.16f)
                        } else {
                            ZuneSurfaceVariant
                        }
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(
                                    width = 1.dp,
                                    color = when {
                                        isDuneActive -> com.example.ui.theme.DuneSpiceOrange
                                        isInstalled -> com.example.ui.theme.DuneWaterPoisonBlue.copy(alpha = 0.45f)
                                        else -> Color.Transparent
                                    },
                                    shape = RoundedCornerShape(14.dp)
                                )
                                .padding(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = pack.name,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = ZuneWhite,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "v${pack.version}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = com.example.ui.theme.DuneWaterPoisonBlue,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 10.sp
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = pack.tagline,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = ZuneTextSecondary,
                                        fontSize = 11.sp
                                    )
                                }

                                // Palette Preview Dots (Spice Orange, Erg Sandstone, Water Poison Blue)
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(com.example.ui.theme.DuneSpiceOrange)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(com.example.ui.theme.DuneErgSandstone)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(com.example.ui.theme.DuneWaterPoisonBlue)
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = pack.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary,
                                fontSize = 11.sp
                            )

                            if (pack.atmospheres.isNotEmpty()) {
                                Spacer(modifier = Modifier.height(8.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    for (atmId in pack.atmospheres) {
                                        val atm = AtmosphereType.fromId(atmId)
                                        val chipLabel = if (atm != AtmosphereType.NONE) {
                                            "${atm.iconEmoji} ${atm.tag}"
                                        } else {
                                            "🏜️ $atmId"
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = ZuneDarkBackground.copy(alpha = 0.65f)
                                        ) {
                                            Text(
                                                text = chipLabel,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextPrimary,
                                                fontSize = 10.sp,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = when {
                                        isDownloading -> "Installing 3D binaural sound packs (${(pack.downloadProgress * 100).roundToInt()}%)…"
                                        isDuneActive -> "Active on Device • 4 Arrakis 3D Sound Packs Ready"
                                        isInstalled -> pack.statusNote.ifBlank { "Downloaded to Device • Ready to Enable" }
                                        else -> "Available in Project Repo (${pack.estimatedSizeMb} MB) • On-Demand Download"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (isInstalled || isDuneActive) com.example.ui.theme.DuneWaterPoisonBlue else ZuneTextTertiary,
                                    fontSize = 10.sp,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                )

                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    if (isInstalled) {
                                        TextButton(
                                            onClick = { onRemovePack(pack.id) },
                                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                                            modifier = Modifier.testTag("customization_pack_remove_${pack.id}")
                                        ) {
                                            Text(
                                                text = "Remove",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = ZuneTextTertiary
                                            )
                                        }
                                    }

                                    Button(
                                        onClick = {
                                            when {
                                                isDownloading -> {}
                                                !isInstalled -> onDownloadPack(pack.id)
                                                !isDuneActive -> onSelectSkinMode(pack.skinMode)
                                                else -> {}
                                            }
                                        },
                                        enabled = !isDownloading && !isDuneActive,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = when {
                                                isDuneActive -> com.example.ui.theme.DuneSpiceOrange
                                                isInstalled -> com.example.ui.theme.DuneWaterPoisonBlue
                                                else -> com.example.ui.theme.DuneSpiceOrange
                                            },
                                            disabledContainerColor = com.example.ui.theme.DuneSpiceOrange.copy(alpha = 0.35f)
                                        ),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.testTag("customization_pack_action_${pack.id}")
                                    ) {
                                        Text(
                                            text = when {
                                                isDownloading -> "Downloading…"
                                                !isInstalled -> "Download Pack"
                                                isDuneActive -> "Active Skin"
                                                else -> "Enable Skin"
                                            },
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (isInstalled && !isDuneActive) ZuneDarkBackground else ZuneWhite,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

