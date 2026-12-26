package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.LocalMusicFolder
import com.example.model.LocalSonicIndexStatus
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary

/**
 * Compact, icon-driven Settings card for on-device music folders.
 * Keeps technical sonic indexing invisible unless active (a hairline progress strip).
 */
@Composable
fun LocalLibrarySettingsCard(
    folders: List<LocalMusicFolder>,
    sonicStatus: LocalSonicIndexStatus,
    onAddFolder: () -> Unit,
    onRescanFolders: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onStartSonicAnalysis: () -> Unit,
    onPauseSonicAnalysis: () -> Unit,
    modifier: Modifier = Modifier
) {
    val hasFolders = folders.isNotEmpty()
    val hasPendingSonic = sonicStatus.totalLocalTracks > sonicStatus.analyzedLocalTracks
    val isBusy = sonicStatus.isScanningFolders || sonicStatus.isAnalyzingSonic

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = ZuneSurface),
        modifier = modifier
            .fillMaxWidth()
            .testTag("local_library_settings_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .then(
                        if (!hasFolders) {
                            Modifier.clickable(onClick = onAddFolder)
                        } else {
                            Modifier
                        }
                    )
                    .padding(start = 16.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Folder,
                    contentDescription = null,
                    tint = if (hasFolders) ZuneCyan else ZuneTextSecondary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.local_library_section_title),
                        style = MaterialTheme.typography.bodyLarge,
                        color = ZuneTextPrimary,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (sonicStatus.totalLocalTracks > 0) {
                        Text(
                            text = "${sonicStatus.totalLocalTracks} songs",
                            style = MaterialTheme.typography.labelSmall,
                            color = ZuneTextSecondary,
                            maxLines = 1
                        )
                    }
                }

                // Subtle icon-only background sonic control only while indexing or pending
                if (sonicStatus.isAnalyzingSonic || hasPendingSonic) {
                    IconButton(
                        onClick = if (sonicStatus.isAnalyzingSonic) onPauseSonicAnalysis else onStartSonicAnalysis,
                        modifier = Modifier.testTag("settings_sonic_analysis_toggle_button")
                    ) {
                        Icon(
                            imageVector = if (sonicStatus.isAnalyzingSonic) Icons.Default.Pause else Icons.Default.GraphicEq,
                            contentDescription = stringResource(R.string.local_sonic_toggle_cd),
                            tint = if (sonicStatus.isAnalyzingSonic) ZunePink else ZuneTextSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                if (hasFolders) {
                    IconButton(
                        onClick = onRescanFolders,
                        enabled = !sonicStatus.isScanningFolders,
                        modifier = Modifier.testTag("settings_rescan_local_folders_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = stringResource(R.string.local_library_rescan_folders_cd),
                            tint = ZuneTextSecondary,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                }

                IconButton(
                    onClick = onAddFolder,
                    modifier = Modifier.testTag("settings_add_local_folder_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.CreateNewFolder,
                        contentDescription = stringResource(R.string.local_library_add_folder_cd),
                        tint = ZuneCyan,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (hasFolders) {
                folders.forEach { folder ->
                    HorizontalDivider(
                        color = ZuneSurfaceHighlight.copy(alpha = 0.6f),
                        thickness = 0.5.dp,
                        modifier = Modifier.padding(horizontal = 16.dp)
                    )
                    LocalFolderRow(
                        folder = folder,
                        onRemove = { onRemoveFolder(folder.treeUri) }
                    )
                }
            }

            if (isBusy) {
                if (sonicStatus.isScanningFolders) {
                    LinearProgressIndicator(
                        color = ZuneCyan,
                        trackColor = ZuneSurfaceHighlight,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { sonicStatus.analysisProgress },
                        color = ZunePink,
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

@Composable
private fun LocalFolderRow(
    folder: LocalMusicFolder,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = folder.displayName,
            style = MaterialTheme.typography.bodyMedium,
            color = ZuneTextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = "${folder.trackCount}",
            style = MaterialTheme.typography.labelSmall,
            color = ZuneTextTertiary
        )
        IconButton(
            onClick = onRemove,
            modifier = Modifier.testTag("remove_local_folder_${folder.displayName}")
        ) {
            Icon(
                imageVector = Icons.Default.DeleteOutline,
                contentDescription = stringResource(R.string.local_library_remove_folder_cd, folder.displayName),
                tint = ZuneTextTertiary,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}
