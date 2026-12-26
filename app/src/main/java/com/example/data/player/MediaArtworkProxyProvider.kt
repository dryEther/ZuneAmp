package com.example.data.player

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.Process
import android.util.Log
import android.util.LruCache
import com.example.data.local.KeystoreSecretVault
import com.example.data.remote.ZuneHttpClientProvider
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.security.MessageDigest
import okhttp3.Request

/**
 * Validates external `MediaBrowserService` callers so arbitrary third-party apps cannot enumerate
 * the user's Plex library or queue metadata.
 */
object MediaBrowserCallerValidator {

    private val TRUSTED_SYSTEM_AND_MEDIA_PACKAGES: Set<String> = setOf(
        "android",
        "com.android.systemui",
        "com.android.bluetooth",
        "com.google.android.bluetooth",
        "com.android.car.media",
        "com.android.car.radio",
        "com.android.car.assistant",
        "com.google.android.projection.gearhead",
        "com.google.android.apps.automotive.templates.host",
        "com.google.android.apps.auto.components",
        "com.google.android.apps.auto.data",
        "com.google.android.carassistant",
        "com.google.android.wearable.app",
        "com.google.android.googlequicksearchbox",
        "com.google.android.gms",
        "com.samsung.android.app.watchmanager"
    )

    fun isTrustedCaller(
        context: Context,
        clientPackageName: String?,
        clientUid: Int
    ): Boolean {
        val pkg = clientPackageName?.trim().orEmpty()
        if (pkg.isEmpty()) return false

        // Always allow our own app process & system/root UIDs (Android SystemUI, Bluetooth, Auto host)
        if (clientUid == Process.myUid() || pkg == context.packageName) return true
        if (clientUid == Process.SYSTEM_UID || clientUid == Process.ROOT_UID) return true

        val pm = context.packageManager
        val packagesForUid = if (pm != null && clientUid > 0) {
            runCatching { pm.getPackagesForUid(clientUid) }.getOrNull()
        } else {
            null
        }
        val uidExplicitlyMatches = packagesForUid != null && packagesForUid.any { it == pkg }
        val uidExplicitlyConflicts = packagesForUid != null && packagesForUid.isNotEmpty() && !uidExplicitlyMatches

        if (uidExplicitlyConflicts) {
            return false
        }

        val appInfo = if (pm != null) {
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0L))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getApplicationInfo(pkg, 0)
                }
            }.getOrNull()
        } else {
            null
        }

        if (appInfo != null && appInfo.uid != clientUid) {
            return false
        }

        // Known Android Auto / Wear OS / SystemUI / Bluetooth / Assistant media hosts.
        // Note: On Android 11+ (package visibility), PackageManager may hide non-queried or OEM-renamed
        // car host APKs from getApplicationInfo, while the platform MediaBrowserService already supplies
        // the binder-verified clientPackageName + clientUid. Allow known trusted hosts unless UID conflicts.
        if (pkg in TRUSTED_SYSTEM_AND_MEDIA_PACKAGES) {
            return clientUid > 0
        }

        if (appInfo == null) return false

        val isSystemApp = (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (appInfo.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0

        // Allow OEM system media/car/watch surfaces that are preinstalled system apps
        if (isSystemApp && (
                pkg.contains("systemui", ignoreCase = true) ||
                    pkg.contains("bluetooth", ignoreCase = true) ||
                    pkg.contains("automotive", ignoreCase = true) ||
                    pkg.contains("gearhead", ignoreCase = true) ||
                    pkg.contains("car.media", ignoreCase = true) ||
                    pkg.contains("carassistant", ignoreCase = true) ||
                    pkg.contains("wearable", ignoreCase = true)
                )
        ) {
            return true
        }

        return false
    }
}

/**
 * Local read-only artwork proxy `ContentProvider` that serves album/track/playlist artwork to
 * trusted external media browsers (Android Auto, Wear OS, System UI) via opaque token-free URIs:
 *
 * `content://<applicationId>.mediaartwork/art/<32-hex-sha256>`
 *
 * Security guarantees:
 * 1. Raw Plex URLs and `?X-Plex-Token=...` query parameters never leave the app process.
 * 2. Callers can only request opaque IDs previously registered by this app (no SSRF, no arbitrary paths).
 * 3. Strictly read-only (`openFile` rejects write modes); exported=false with explicit URI permission grants.
 */
class MediaArtworkProxyProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        return if (extractValidArtId(uri) != null) "image/jpeg" else null
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode != "r") {
            throw SecurityException("MediaArtworkProxyProvider is strictly read-only")
        }
        val artId = extractValidArtId(uri)
            ?: throw FileNotFoundException("Invalid artwork proxy URI")
        val remoteUrl = artUrlRegistry.get(artId)
            ?: throw FileNotFoundException("Artwork ID not registered")

        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val cacheDir = File(ctx.cacheDir, CACHE_DIR_NAME).apply { mkdirs() }
        val targetFile = File(cacheDir, "$artId.img")

        if (!targetFile.exists() || targetFile.length() == 0L) {
            fetchIntoCacheFile(remoteUrl, targetFile, cacheDir)
        }
        if (!targetFile.exists() || targetFile.length() == 0L) {
            throw FileNotFoundException("Artwork unavailable for $artId")
        }
        return ParcelFileDescriptor.open(targetFile, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private val artworkHttpClient by lazy {
        ZuneHttpClientProvider.plexClientBuilder()
            .connectTimeout(8, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(12, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun fetchIntoCacheFile(remoteUrl: String, targetFile: File, cacheDir: File) {
        val clean = remoteUrl.trim()
        if (!clean.startsWith("http://") && !clean.startsWith("https://")) return
        val tempFile = File(cacheDir, "${targetFile.name}.tmp")
        runCatching {
            val request = Request.Builder().url(clean).get().build()
            artworkHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return
                val body = response.body ?: return
                var totalBytes = 0L
                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            totalBytes += read
                            if (totalBytes > MAX_ARTWORK_BYTES) {
                                tempFile.delete()
                                return
                            }
                            output.write(buffer, 0, read)
                        }
                    }
                }
                if (tempFile.exists() && tempFile.length() > 0L) {
                    if (!tempFile.renameTo(targetFile)) {
                        tempFile.copyTo(targetFile, overwrite = true)
                        tempFile.delete()
                    }
                    trimDiskCacheIfNeeded(cacheDir)
                }
            }
        }.onFailure { err ->
            tempFile.delete()
            Log.w(TAG, "Artwork proxy fetch failed", err)
        }
    }

    private fun trimDiskCacheIfNeeded(cacheDir: File) {
        runCatching {
            val files = cacheDir.listFiles()?.filter { it.isFile && it.name.endsWith(".img") } ?: return
            if (files.size <= MAX_DISK_ENTRIES) return
            files.sortedBy { it.lastModified() }
                .take(files.size - MAX_DISK_ENTRIES)
                .forEach { it.delete() }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?
    ): Int = 0

    companion object {
        private const val TAG = "MediaArtworkProxy"
        private const val PATH_SEGMENT_ART = "art"
        private const val CACHE_DIR_NAME = "media_proxy_artwork"
        private const val MAX_ARTWORK_BYTES = 5L * 1024L * 1024L
        private const val MAX_DISK_ENTRIES = 128
        private val VALID_ID_REGEX = Regex("^[0-9a-f]{32}$")

        private val artUrlRegistry = LruCache<String, String>(512)

        fun authority(context: Context): String = "${context.packageName}.mediaartwork"

        /**
         * Registers [rawUrl] in the in-process artwork table and returns a token-free local
         * `content://` URI safe to publish in `MediaMetadata` and `MediaBrowser.MediaItem`.
         */
        fun registerAndBuildProxyUri(context: Context?, rawUrl: String?): Uri? {
            val trimmed = rawUrl?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed.startsWith("content://") || trimmed.startsWith("android.resource://")) {
                return runCatching { Uri.parse(trimmed) }.getOrNull()
            }
            if (context == null) {
                val sanitized = KeystoreSecretVault.stripPlexTokenFromUrl(trimmed)
                return runCatching { Uri.parse(sanitized) }.getOrNull()
            }
            val artId = computeOpaqueId(trimmed)
            artUrlRegistry.put(artId, trimmed)
            return Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(PATH_SEGMENT_ART)
                .appendPath(artId)
                .build()
        }

        /**
         * Grants temporary read-only URI permission for [proxyUri] strictly to [callerPackageName].
         */
        fun grantReadPermissionToCaller(
            context: Context,
            callerPackageName: String?,
            proxyUri: Uri?
        ) {
            if (callerPackageName.isNullOrBlank() || proxyUri == null) return
            if (proxyUri.scheme != "content" || proxyUri.authority != authority(context)) return
            runCatching {
                context.grantUriPermission(
                    callerPackageName,
                    proxyUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
        }

        /**
         * Grants temporary read-only URI permission for [proxyUri] to Android Auto, AAOS,
         * SystemUI, Bluetooth, and any actively connected MediaBrowser caller packages so
         * Now Playing artwork renders reliably on car dashboards without exporting the provider.
         */
        fun grantReadPermissionToTrustedMediaHosts(
            context: Context,
            proxyUri: Uri?,
            connectedCallerPackages: Set<String> = emptySet()
        ) {
            if (proxyUri == null) return
            if (proxyUri.scheme != "content" || proxyUri.authority != authority(context)) return
            val targets = LinkedHashSet<String>(connectedCallerPackages.size + 6).apply {
                add("com.google.android.projection.gearhead")
                add("com.android.car.media")
                add("com.google.android.apps.automotive.templates.host")
                add("com.android.systemui")
                add("com.google.android.googlequicksearchbox")
                add("com.google.android.wearable.app")
                addAll(connectedCallerPackages)
            }
            for (pkg in targets) {
                grantReadPermissionToCaller(context, pkg, proxyUri)
            }
        }

        internal fun resolveRegisteredUrlForTests(artId: String): String? = artUrlRegistry.get(artId)

        internal fun extractValidArtId(uri: Uri): String? {
            val segments = uri.pathSegments ?: return null
            if (segments.size != 2 || segments[0] != PATH_SEGMENT_ART) return null
            val candidate = segments[1]
            return candidate.takeIf { VALID_ID_REGEX.matches(it) }
        }

        internal fun computeOpaqueId(rawUrl: String): String {
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(rawUrl.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(32)
            for (i in 0 until 16) {
                val b = digest[i].toInt() and 0xFF
                sb.append(HEX_CHARS[b ushr 4])
                sb.append(HEX_CHARS[b and 0x0F])
            }
            return sb.toString()
        }

        private const val HEX_CHARS = "0123456789abcdef"
    }
}
