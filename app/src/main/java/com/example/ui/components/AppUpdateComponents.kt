package com.example.ui.components

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.NewReleases
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.AppReleaseInfo
import com.example.model.AppUpdateStatus
import com.example.model.AppUpdateUiState
import com.example.model.TrustedUpdateUrlGuard
import com.example.ui.theme.ZuneCyan
import com.example.ui.theme.ZuneGreen
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextPrimary
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Play-compliant zero-permission external browser handoff for verified GitHub release links.
 * Strictly enforces HTTPS on trusted GitHub hosts before invoking [Intent.ACTION_VIEW].
 */
fun openTrustedUpdateUrl(context: Context, url: String): Boolean {
    if (!TrustedUpdateUrlGuard.isTrustedGitHubHttpsUrl(url)) {
        return false
    }
    return try {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(
            context,
            context.getString(R.string.app_update_browser_unavailable),
            Toast.LENGTH_SHORT
        ).show()
        false
    } catch (_: Exception) {
        false
    }
}

/**
 * Subtle, dismissible Zune Metro banner displayed at the top of Music Home when a newer
 * GitHub Release is available and has not been skipped.
 */
@Composable
fun SubtleAppUpdateBanner(
    updateState: AppUpdateUiState,
    onOpenChangelog: () -> Unit,
    onDismissBanner: () -> Unit,
    modifier: Modifier = Modifier
) {
    val release = updateState.availableRelease
    val visible = updateState.shouldShowHomeBanner && release != null

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = spring(stiffness = Spring.StiffnessMediumLow)) +
            expandVertically(animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)),
        exit = fadeOut(animationSpec = spring(stiffness = Spring.StiffnessMedium)) +
            shrinkVertically(animationSpec = spring(stiffness = Spring.StiffnessMedium)),
        modifier = modifier
    ) {
        if (release != null) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .border(
                        width = 1.dp,
                        color = ZunePink.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(14.dp)
                    )
                    .clickable(onClick = onOpenChangelog)
                    .testTag("app_update_home_banner"),
                shape = RoundedCornerShape(14.dp),
                color = ZuneSurfaceVariant.copy(alpha = 0.92f)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(ZunePink.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.NewReleases,
                            contentDescription = null,
                            tint = ZunePink,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.app_update_banner_title, release.tagName),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ZuneTextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = stringResource(R.string.app_update_banner_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneTextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(
                        onClick = onDismissBanner,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("app_update_banner_dismiss")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.app_update_banner_dismiss_cd),
                            tint = ZuneTextTertiary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Material 3 ModalBottomSheet displaying the full release changelog, version transition,
 * APK size metadata, and zero-permission browser download actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppUpdateChangelogSheet(
    installedVersion: String,
    release: AppReleaseInfo,
    onDismiss: () -> Unit,
    onSkipVersion: () -> Unit
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val parsedLines = remember(release.changelogBody) {
        parseReleaseChangelogLines(release.changelogBody)
    }
    val formattedDate = remember(release.publishedAtIso) {
        formatIsoReleaseDate(release.publishedAtIso)
    }
    val formattedSize = remember(release.apkSizeBytes) {
        formatApkSizeLabel(release.apkSizeBytes)
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = ZuneSurface,
        contentColor = ZuneTextPrimary,
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 12.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(ZuneTextTertiary.copy(alpha = 0.5f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .testTag("app_update_changelog_sheet")
        ) {
            Text(
                text = stringResource(R.string.app_update_sheet_title),
                fontSize = 30.sp,
                fontWeight = FontWeight.Light,
                letterSpacing = (-0.8).sp,
                color = ZuneTextPrimary
            )

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = ZunePink.copy(alpha = 0.16f)
                ) {
                    Text(
                        text = "v$installedVersion → ${release.tagName}",
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = ZunePink,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }

                if (formattedSize != null) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ZuneSurfaceHighlight
                    ) {
                        Text(
                            text = formattedSize,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = ZuneCyan,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                if (formattedDate != null) {
                    Text(
                        text = formattedDate,
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary
                    )
                }
            }

            if (release.releaseName.isNotBlank() &&
                !release.releaseName.equals(release.tagName, ignoreCase = true)
            ) {
                Spacer(modifier = Modifier.height(10.dp))
                Text(
                    text = release.releaseName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = ZuneTextPrimary
                )
            }

            Spacer(modifier = Modifier.height(14.dp))
            HorizontalDivider(color = ZuneSurfaceHighlight)
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = stringResource(R.string.app_update_sheet_notes_heading),
                fontFamily = FontFamily.Monospace,
                fontSize = 11.sp,
                letterSpacing = 1.2.sp,
                color = ZuneTextTertiary
            )

            Spacer(modifier = Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (parsedLines.isEmpty()) {
                    Text(
                        text = stringResource(R.string.app_update_sheet_empty_notes),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ZuneTextSecondary
                    )
                } else {
                    parsedLines.forEach { entry ->
                        when (entry) {
                            is ChangelogLine.Heading -> {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = entry.text,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ZuneTextPrimary
                                )
                            }
                            is ChangelogLine.Bullet -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "•",
                                        color = ZunePink,
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                    Text(
                                        text = entry.text,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = ZuneTextSecondary,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                            is ChangelogLine.Paragraph -> {
                                Text(
                                    text = entry.text,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = ZuneTextSecondary
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            Button(
                onClick = {
                    openTrustedUpdateUrl(context, release.preferredDownloadUrl)
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("app_update_download_apk_button"),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = ZunePink,
                    contentColor = ZuneWhite
                )
            ) {
                Icon(
                    imageVector = Icons.Default.Download,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.app_update_download_apk_button),
                    fontWeight = FontWeight.SemiBold
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        openTrustedUpdateUrl(context, release.releasePageUrl)
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("app_update_view_github_button"),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        tint = ZuneTextPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.app_update_view_github_button),
                        color = ZuneTextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                TextButton(
                    onClick = onSkipVersion,
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("app_update_skip_version_button"),
                    contentPadding = PaddingValues(horizontal = 14.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_update_skip_version_button),
                        color = ZuneTextSecondary
                    )
                }
            }
        }
    }
}

/**
 * Settings section card allowing users to see their installed version, run a manual
 * GitHub release check at any time, view release notes, or open the APK download in browser.
 */
@Composable
fun SettingsAppUpdatesCard(
    updateState: AppUpdateUiState,
    onCheckForUpdates: () -> Unit,
    onOpenChangelog: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val availableRelease = updateState.availableRelease
    val formattedLastChecked = remember(updateState.lastCheckedAtMs) {
        if (updateState.lastCheckedAtMs <= 0L) null
        else SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(updateState.lastCheckedAtMs))
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("settings_app_updates_card"),
        shape = RoundedCornerShape(18.dp),
        color = ZuneSurfaceVariant
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.SystemUpdate,
                    contentDescription = null,
                    tint = if (availableRelease != null) ZunePink else ZuneCyan,
                    modifier = Modifier.size(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_update_section_title),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 1.2.sp,
                        color = ZuneTextPrimary
                    )
                    Text(
                        text = stringResource(R.string.app_update_section_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneTextSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.app_update_installed_version, updateState.installedVersion),
                    fontFamily = FontFamily.Monospace,
                    fontSize = 12.sp,
                    color = ZuneTextPrimary
                )
                Text(
                    text = if (formattedLastChecked != null) {
                        stringResource(R.string.app_update_last_checked, formattedLastChecked)
                    } else {
                        stringResource(R.string.app_update_never_checked)
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = ZuneTextTertiary
                )
            }

            when (val status = updateState.status) {
                is AppUpdateStatus.UpToDate -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = ZuneGreen,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.app_update_up_to_date, updateState.installedVersion),
                            style = MaterialTheme.typography.bodySmall,
                            color = ZuneGreen
                        )
                    }
                }
                is AppUpdateStatus.Error -> {
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = ZunePink
                    )
                }
                is AppUpdateStatus.Checking -> {
                    Text(
                        text = stringResource(R.string.app_update_checking),
                        style = MaterialTheme.typography.bodySmall,
                        color = ZuneCyan
                    )
                }
                else -> Unit
            }

            if (availableRelease != null) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = ZunePink.copy(alpha = 0.12f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ZunePink.copy(alpha = 0.3f), RoundedCornerShape(12.dp))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.app_update_available_summary, availableRelease.tagName),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = ZuneTextPrimary
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = onOpenChangelog,
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_view_changelog_button"),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.app_update_whats_new_button),
                                    color = ZuneTextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Button(
                                onClick = { openTrustedUpdateUrl(context, availableRelease.preferredDownloadUrl) },
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .testTag("settings_download_apk_button"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = ZunePink,
                                    contentColor = ZuneWhite
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.app_update_download_apk_button),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = onCheckForUpdates,
                enabled = !updateState.isChecking,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("settings_check_updates_button"),
                shape = RoundedCornerShape(12.dp)
            ) {
                if (updateState.isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = ZuneCyan
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = ZuneTextPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (updateState.isChecking) {
                        stringResource(R.string.app_update_checking)
                    } else {
                        stringResource(R.string.app_update_check_button)
                    },
                    color = ZuneTextPrimary
                )
            }
        }
    }
}

private sealed interface ChangelogLine {
    data class Heading(val text: String) : ChangelogLine
    data class Bullet(val text: String) : ChangelogLine
    data class Paragraph(val text: String) : ChangelogLine
}

private fun parseReleaseChangelogLines(body: String): List<ChangelogLine> {
    if (body.isBlank()) return emptyList()
    val result = mutableListOf<ChangelogLine>()
    body.lines().forEach { rawLine ->
        val trimmed = rawLine.trim()
        if (trimmed.isEmpty() || trimmed == "---") return@forEach
        val cleaned = trimmed
            .replace("**", "")
            .replace("__", "")
            .replace("`", "")
        when {
            cleaned.startsWith("#") -> {
                val headingText = cleaned.trimStart('#').trim()
                if (headingText.isNotEmpty()) result.add(ChangelogLine.Heading(headingText))
            }
            cleaned.startsWith("- ") || cleaned.startsWith("* ") || cleaned.startsWith("• ") -> {
                val bulletText = cleaned.substring(2).trim()
                if (bulletText.isNotEmpty()) result.add(ChangelogLine.Bullet(bulletText))
            }
            else -> result.add(ChangelogLine.Paragraph(cleaned))
        }
    }
    return result
}

private fun formatIsoReleaseDate(iso: String): String? {
    if (iso.length < 10) return null
    return try {
        val parser = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val parsed = parser.parse(iso.substring(0, 10)) ?: return null
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).format(parsed)
    } catch (_: Exception) {
        null
    }
}

private fun formatApkSizeLabel(sizeBytes: Long): String? {
    if (sizeBytes <= 0L) return null
    val mb = sizeBytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        val kb = (sizeBytes / 1024L).coerceAtLeast(1L)
        "$kb KB"
    }
}
