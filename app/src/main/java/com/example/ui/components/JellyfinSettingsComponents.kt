package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.JellyfinAccount
import com.example.model.JellyfinQuickConnectState
import com.example.model.JellyfinSyncState
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite

val JellyfinAccent = Color(0xFF9C7CFF)

/**
 * Compact, icon-driven Settings card for connected or optional Jellyfin servers.
 * Matches the quiet single-row visual footprint of Device Music.
 */
@Composable
fun JellyfinCompactSettingsCard(
    accounts: List<JellyfinAccount>,
    syncState: JellyfinSyncState,
    onOpenConnectDialog: () -> Unit,
    onSyncAccount: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val hasAccounts = accounts.isNotEmpty()
    val totalTracks = accounts.sumOf { it.indexedTrackCount }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        modifier = modifier
            .fillMaxWidth()
            .testTag("jellyfin_settings_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .then(
                        if (!hasAccounts) {
                            Modifier.clickable(onClick = onOpenConnectDialog)
                        } else {
                            Modifier
                        }
                    )
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Dns,
                    contentDescription = null,
                    tint = if (hasAccounts) JellyfinAccent else ZuneTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.jellyfin_section_title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ZuneTextPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (totalTracks > 0) {
                        Text(
                            text = "$totalTracks songs",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextSecondary,
                            maxLines = 1
                        )
                    }
                }
                IconButton(
                    onClick = onOpenConnectDialog,
                    modifier = Modifier.testTag("settings_add_jellyfin_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Add,
                        contentDescription = stringResource(R.string.jellyfin_add_server_cd),
                        tint = JellyfinAccent,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (hasAccounts) {
                accounts.forEach { acc ->
                    HorizontalDivider(
                        color = ZuneSurfaceHighlight.copy(alpha = 0.6f),
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = acc.serverName,
                                style = MaterialTheme.typography.bodyMedium,
                                color = ZuneTextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (acc.userName.isNotBlank()) {
                                Text(
                                    text = acc.userName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = ZuneTextTertiary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        if (acc.indexedTrackCount > 0) {
                            Text(
                                text = "${acc.indexedTrackCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = ZuneTextTertiary
                            )
                        }
                        IconButton(
                            onClick = { onSyncAccount(acc.sourceId) },
                            enabled = !syncState.isSyncing,
                            modifier = Modifier.testTag("sync_jellyfin_${acc.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = stringResource(R.string.jellyfin_sync_server_cd, acc.serverName),
                                tint = ZuneTextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                        IconButton(
                            onClick = { onRemoveAccount(acc.sourceId) },
                            modifier = Modifier.testTag("remove_jellyfin_${acc.id}")
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = stringResource(R.string.jellyfin_remove_server_cd, acc.serverName),
                                tint = ZuneTextTertiary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            if (syncState.isSyncing) {
                val progress = if (syncState.totalTracks > 0) {
                    (syncState.indexedTracks.toFloat() / syncState.totalTracks.toFloat()).coerceIn(0.05f, 1f)
                } else null
                if (progress != null) {
                    LinearProgressIndicator(
                        progress = { progress },
                        color = JellyfinAccent,
                        trackColor = ZuneSurfaceHighlight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                } else {
                    LinearProgressIndicator(
                        color = JellyfinAccent,
                        trackColor = ZuneSurfaceHighlight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                }
            }
        }
    }
}

/**
 * Clean, subtle Jellyfin sign-in dialog supporting Quick Connect (6-digit code) and
 * Server URL + Username/Password login.
 */
@Composable
fun JellyfinConnectDialog(
    quickConnectState: JellyfinQuickConnectState,
    isConnecting: Boolean,
    initialAccountCount: Int,
    currentAccountCount: Int,
    onStartQuickConnect: (serverUrl: String) -> Unit,
    onCancelQuickConnect: () -> Unit,
    onSignInWithPassword: (serverUrl: String, username: String, password: String, onDone: (Boolean, String?) -> Unit) -> Unit,
    onDismiss: () -> Unit
) {
    var serverUrl by remember { mutableStateOf(quickConnectState.serverUrl) }
    var usePasswordMode by remember { mutableStateOf(false) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    var copiedCode by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    // Auto-close as soon as a new Jellyfin account connects
    LaunchedEffect(currentAccountCount) {
        if (currentAccountCount > initialAccountCount) {
            onDismiss()
        }
    }

    val activeError = localError ?: quickConnectState.errorMessage
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = JellyfinAccent,
        unfocusedBorderColor = ZuneSurfaceHighlight,
        focusedTextColor = ZuneWhite,
        unfocusedTextColor = ZuneWhite,
        cursorColor = JellyfinAccent
    )

    AlertDialog(
        onDismissRequest = {
            onCancelQuickConnect()
            onDismiss()
        },
        containerColor = ZuneSurface,
        modifier = Modifier.testTag("jellyfin_connect_dialog"),
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Default.Dns,
                    contentDescription = null,
                    tint = JellyfinAccent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.jellyfin_connect_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = ZuneWhite,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = {
                        serverUrl = it
                        localError = null
                    },
                    label = { Text(stringResource(R.string.jellyfin_server_url_label), color = ZuneTextSecondary) },
                    placeholder = { Text("https://jellyfin.local:8096", color = ZuneTextTertiary) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("jellyfin_server_url_input")
                )

                // Subtle auth mode switcher: Quick Connect | Password
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    AuthModePill(
                        label = stringResource(R.string.jellyfin_mode_quick_connect),
                        selected = !usePasswordMode,
                        onClick = {
                            usePasswordMode = false
                            localError = null
                        },
                        tag = "jellyfin_mode_quick_connect",
                        modifier = Modifier.weight(1f)
                    )
                    AuthModePill(
                        label = stringResource(R.string.jellyfin_mode_password),
                        selected = usePasswordMode,
                        onClick = {
                            usePasswordMode = true
                            onCancelQuickConnect()
                            localError = null
                        },
                        tag = "jellyfin_mode_password",
                        modifier = Modifier.weight(1f)
                    )
                }

                if (!usePasswordMode) {
                    if (quickConnectState.code.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = ZuneSurfaceVariant,
                            border = BorderStroke(0.75.dp, JellyfinAccent.copy(alpha = 0.45f)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (quickConnectState.serverName.isNotBlank()) {
                                    Text(
                                        text = quickConnectState.serverName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Text(
                                        text = quickConnectState.code.chunked(3).joinToString(" "),
                                        style = MaterialTheme.typography.headlineSmall,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = JellyfinAccent,
                                        letterSpacing = 3.sp,
                                        modifier = Modifier.testTag("jellyfin_quick_connect_code")
                                    )
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(AnnotatedString(quickConnectState.code))
                                            copiedCode = true
                                        },
                                        modifier = Modifier.testTag("jellyfin_copy_code_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = stringResource(R.string.jellyfin_copy_code_cd),
                                            tint = ZuneTextSecondary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    if (quickConnectState.isPolling || quickConnectState.isAuthenticating) {
                                        CircularProgressIndicator(
                                            color = JellyfinAccent,
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Text(
                                        text = if (copiedCode) {
                                            stringResource(R.string.jellyfin_code_copied_waiting)
                                        } else {
                                            stringResource(R.string.jellyfin_quick_connect_waiting)
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = ZuneTextSecondary
                                    )
                                }
                            }
                        }
                    } else if (quickConnectState.isAuthenticating) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                color = JellyfinAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.jellyfin_connecting),
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary
                            )
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = username,
                        onValueChange = {
                            username = it
                            localError = null
                        },
                        label = { Text(stringResource(R.string.jellyfin_username_label), color = ZuneTextSecondary) },
                        singleLine = true,
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("jellyfin_username_input")
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = {
                            password = it
                            localError = null
                        },
                        label = { Text(stringResource(R.string.jellyfin_password_label), color = ZuneTextSecondary) },
                        singleLine = true,
                        visualTransformation = if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(
                                    imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = stringResource(R.string.jellyfin_toggle_password_cd),
                                    tint = ZuneTextSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        },
                        colors = fieldColors,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("jellyfin_password_input")
                    )
                }

                if (!activeError.isNullOrBlank()) {
                    Text(
                        text = activeError,
                        style = MaterialTheme.typography.labelSmall,
                        color = ZunePink
                    )
                }
            }
        },
        confirmButton = {
            if (!usePasswordMode) {
                if (quickConnectState.code.isBlank()) {
                    Button(
                        onClick = {
                            localError = null
                            copiedCode = false
                            onStartQuickConnect(serverUrl)
                        },
                        enabled = serverUrl.isNotBlank() && !quickConnectState.isAuthenticating,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = JellyfinAccent,
                            contentColor = ZuneDarkBackground
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("jellyfin_start_quick_connect_button")
                    ) {
                        Text(
                            text = stringResource(R.string.jellyfin_get_code_cta),
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            } else {
                Button(
                    onClick = {
                        localError = null
                        onSignInWithPassword(serverUrl, username, password) { ok, err ->
                            if (ok) {
                                onDismiss()
                            } else {
                                localError = err
                            }
                        }
                    },
                    enabled = serverUrl.isNotBlank() && username.isNotBlank() && !isConnecting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = JellyfinAccent,
                        contentColor = ZuneDarkBackground
                    ),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("jellyfin_password_sign_in_button")
                ) {
                    Text(
                        text = if (isConnecting) stringResource(R.string.jellyfin_connecting) else stringResource(R.string.jellyfin_sign_in_cta),
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = {
                    onCancelQuickConnect()
                    onDismiss()
                },
                modifier = Modifier.heightIn(min = 48.dp)
            ) {
                Text(stringResource(R.string.jellyfin_cancel), color = ZuneTextSecondary)
            }
        }
    )
}

@Composable
private fun AuthModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    tag: String,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(9.dp),
        color = if (selected) JellyfinAccent.copy(alpha = 0.18f) else ZuneSurfaceVariant,
        border = BorderStroke(
            width = if (selected) 1.dp else 0.5.dp,
            color = if (selected) JellyfinAccent else ZuneSurfaceHighlight
        ),
        modifier = modifier
            .minimumInteractiveComponentSize()
            .testTag(tag)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = if (selected) ZuneWhite else ZuneTextSecondary,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
