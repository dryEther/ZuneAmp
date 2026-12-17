package com.example.data.skins

import android.content.Context
import com.example.data.player.AtmosphereSoundPackRepository
import com.example.data.remote.ZuneHttpClientProvider
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

enum class CustomizationPackInstallState {
    AVAILABLE_IN_REPO,
    DOWNLOADING,
    INSTALLED_INACTIVE,
    INSTALLED_ACTIVE
}

data class CustomizationPackCatalogEntry(
    val id: String,
    val skinMode: AppSkinMode,
    val name: String,
    val version: String,
    val tagline: String,
    val description: String,
    val manifestPath: String,
    val estimatedSizeMb: Double,
    val primaryHex: String,
    val secondaryHex: String,
    val highContrastAccentHex: String,
    val atmospheres: List<String>,
    val installState: CustomizationPackInstallState,
    val downloadProgress: Float = 0f,
    val statusNote: String = "",
    val installedVersion: String? = null,
    val hasUpdateAvailable: Boolean = false
) {
    /** Concise display name shown in the Customization Packs list (e.g. "DuneAmp"). */
    val displayName: String
        get() = name.substringBefore(":").trim().ifBlank { name }

    /** Short, non-technical summary shown only when an installed pack is expanded. */
    val briefInfo: String
        get() = when (skinMode) {
            AppSkinMode.ZUNE_CLASSIC -> "Classic dark typography with vibrant accents and nature soundscapes."
            AppSkinMode.DUNE_ARRAKIS -> "Warm desert basalt and spice theme with desert ambient soundscapes."
        }
}

data class CustomizationPackRegistrySnapshot(
    val repositorySourceLabel: String = "",
    val catalogVersion: Int = 1,
    val isCheckingRepo: Boolean = false,
    val hasCheckedCatalog: Boolean = false,
    val lastCheckedLabel: String = "",
    val packs: List<CustomizationPackCatalogEntry> = emptyList(),
    val errorMessage: String? = null
)

/**
 * Discovers, downloads, installs, updates, and removes optional theme & soundscape customization packs.
 * Remote catalog discovery only runs when explicitly triggered by the user.
 */
class CustomizationPackManager(
    private val context: Context
) {
    private val installedPacksRootDir: File = File(context.filesDir, "installed_customization_packs").apply {
        if (!exists()) mkdirs()
    }

    private val _registrySnapshot = MutableStateFlow(CustomizationPackRegistrySnapshot())
    val registrySnapshot: StateFlow<CustomizationPackRegistrySnapshot> = _registrySnapshot.asStateFlow()

    fun isPackInstalledOnDisk(packId: String): Boolean {
        val packDir = File(installedPacksRootDir, packId)
        val manifestFile = File(packDir, "skin_manifest.json")
        val receiptFile = File(packDir, "install_receipt.json")
        return packDir.exists() && manifestFile.exists() && manifestFile.length() > 32L && receiptFile.exists()
    }

    fun getInstalledPackVersionOnDisk(packId: String): String? {
        val packDir = File(installedPacksRootDir, packId)
        val receiptFile = File(packDir, "install_receipt.json")
        if (receiptFile.exists()) {
            val ver = runCatching {
                JSONObject(receiptFile.readText()).optString("version", "").trim()
            }.getOrNull()
            if (!ver.isNullOrBlank()) return ver
        }
        val manifestFile = File(packDir, "skin_manifest.json")
        if (manifestFile.exists()) {
            val ver = runCatching {
                JSONObject(manifestFile.readText()).optString("version", "").trim()
            }.getOrNull()
            if (!ver.isNullOrBlank()) return ver
        }
        return null
    }

    fun getInstalledPackIdsOnDisk(): Set<String> {
        val children = installedPacksRootDir.listFiles() ?: return emptySet()
        return children
            .filter { it.isDirectory && isPackInstalledOnDisk(it.name) }
            .map { it.name }
            .toSet()
    }

    /**
     * Loads only packs already installed on device storage without querying any remote catalog.
     * Ensures undiscovered packs remain hidden until the user taps the Customization Packs reload button.
     */
    suspend fun loadInstalledPacksFromDisk(
        activeSkinMode: AppSkinMode
    ): CustomizationPackRegistrySnapshot = withContext(Dispatchers.IO) {
        val installedIds = getInstalledPackIdsOnDisk()
        val entries = installedIds.mapNotNull { packId ->
            buildEntryFromInstalledDisk(packId, activeSkinMode)
        }.sortedBy { it.displayName }

        val updated = _registrySnapshot.value.copy(
            isCheckingRepo = false,
            packs = if (_registrySnapshot.value.hasCheckedCatalog) {
                _registrySnapshot.value.packs
            } else {
                entries
            },
            errorMessage = null
        )
        _registrySnapshot.value = updated
        updated
    }

    private fun buildEntryFromInstalledDisk(
        packId: String,
        activeSkinMode: AppSkinMode
    ): CustomizationPackCatalogEntry? {
        val packDir = File(installedPacksRootDir, packId)
        val manifestFile = File(packDir, "skin_manifest.json")
        if (!isPackInstalledOnDisk(packId)) return null
        val manifestJson = runCatching { JSONObject(manifestFile.readText()) }.getOrNull() ?: return null
        val skinMode = AppSkinMode.fromId(packId)
        val installedVersion = getInstalledPackVersionOnDisk(packId) ?: manifestJson.optString("version", "1.0.0")
        val paletteObj = manifestJson.optJSONObject("palette")
        val soundPacksArr = manifestJson.optJSONArray("soundPacks") ?: JSONArray()
        val atmospheresList = buildList {
            for (j in 0 until soundPacksArr.length()) {
                add(soundPacksArr.optString(j))
            }
        }
        val state = if (activeSkinMode == skinMode) {
            CustomizationPackInstallState.INSTALLED_ACTIVE
        } else {
            CustomizationPackInstallState.INSTALLED_INACTIVE
        }
        return CustomizationPackCatalogEntry(
            id = packId,
            skinMode = skinMode,
            name = manifestJson.optString("name", skinMode.title),
            version = installedVersion,
            tagline = skinMode.subtitle,
            description = "",
            manifestPath = "customization_packs/$packId/skin_manifest.json",
            estimatedSizeMb = 0.0,
            primaryHex = paletteObj?.optString("spiceMelangePrimary", "#E05A1B") ?: "#E05A1B",
            secondaryHex = paletteObj?.optString("ergSandstoneSecondary", "#DFA858") ?: "#DFA858",
            highContrastAccentHex = paletteObj?.optString("waterOfLifePoisonBlue", "#00D8FF") ?: "#00D8FF",
            atmospheres = atmospheresList,
            installState = state,
            downloadProgress = 1f,
            statusNote = "",
            installedVersion = installedVersion,
            hasUpdateAvailable = false
        )
    }

    suspend fun checkProjectRepositoryForPacks(
        activeSkinMode: AppSkinMode,
        remoteBranchRawBaseUrl: String? = null
    ): CustomizationPackRegistrySnapshot = withContext(Dispatchers.IO) {
        _registrySnapshot.value = _registrySnapshot.value.copy(
            isCheckingRepo = true,
            errorMessage = null
        )

        try {
            val (registryJsonText, _) = fetchProjectRepoText(
                relativePath = "customization_packs/registry.json",
                remoteBranchRawBaseUrl = remoteBranchRawBaseUrl
            )
            val rootObj = JSONObject(registryJsonText)
            val catalogVersion = rootObj.optInt("catalogVersion", rootObj.optInt("schemaVersion", 1))
            val packsArray = rootObj.optJSONArray("packs") ?: JSONArray()

            val entries = mutableListOf<CustomizationPackCatalogEntry>()
            for (i in 0 until packsArray.length()) {
                val obj = packsArray.getJSONObject(i)
                val id = obj.optString("id", obj.optString("packId", obj.optString("skinModeId", ""))).trim()
                if (id.isEmpty()) continue
                val skinMode = AppSkinMode.fromId(id)
                val previewObj = obj.optJSONObject("previewPalette")
                val atmospheresArr = obj.optJSONArray("atmospheres")
                    ?: obj.optJSONArray("linkedAtmosphereIds")
                    ?: JSONArray()
                val atmospheresList = buildList {
                    for (j in 0 until atmospheresArr.length()) {
                        add(atmospheresArr.optString(j))
                    }
                }
                val highlightsArr = obj.optJSONArray("highlights")
                val highlightsSummary = if (highlightsArr != null && highlightsArr.length() > 0) {
                    buildList {
                        for (j in 0 until highlightsArr.length()) {
                            add(highlightsArr.optString(j))
                        }
                    }.joinToString(" • ")
                } else {
                    ""
                }

                val remoteVersion = obj.optString("version", "1.0.0").trim().ifBlank { "1.0.0" }
                val installedOnDisk = isPackInstalledOnDisk(id)
                val installedVersion = if (installedOnDisk) getInstalledPackVersionOnDisk(id) else null
                val hasUpdate = installedOnDisk && isNewerVersion(remoteVersion, installedVersion)
                val state = when {
                    installedOnDisk && activeSkinMode == skinMode -> CustomizationPackInstallState.INSTALLED_ACTIVE
                    installedOnDisk -> CustomizationPackInstallState.INSTALLED_INACTIVE
                    else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
                }

                entries.add(
                    CustomizationPackCatalogEntry(
                        id = id,
                        skinMode = skinMode,
                        name = obj.optString("name", obj.optString("title", skinMode.title)),
                        version = remoteVersion,
                        tagline = obj.optString("tagline", obj.optString("subtitle", skinMode.subtitle)),
                        description = obj.optString("description", highlightsSummary),
                        manifestPath = obj.optString("manifestPath", "customization_packs/$id/skin_manifest.json"),
                        estimatedSizeMb = obj.optDouble("estimatedSizeMb", 12.8),
                        primaryHex = previewObj?.optString("primaryHex", "#E05A1B")
                            ?: obj.optString("primaryColorHex", "#E05A1B"),
                        secondaryHex = previewObj?.optString("secondaryHex", "#DFA858")
                            ?: obj.optString("secondaryColorHex", "#DFA858"),
                        highContrastAccentHex = previewObj?.optString("highContrastAccentHex", "#00D8FF")
                            ?: obj.optString("highContrastColorHex", "#00D8FF"),
                        atmospheres = atmospheresList,
                        installState = state,
                        downloadProgress = if (installedOnDisk) 1f else 0f,
                        statusNote = "",
                        installedVersion = installedVersion,
                        hasUpdateAvailable = hasUpdate
                    )
                )
            }

            val updated = CustomizationPackRegistrySnapshot(
                repositorySourceLabel = "",
                catalogVersion = catalogVersion,
                isCheckingRepo = false,
                hasCheckedCatalog = true,
                lastCheckedLabel = "",
                packs = entries,
                errorMessage = null
            )
            _registrySnapshot.value = updated
            updated
        } catch (_: Exception) {
            val fallback = _registrySnapshot.value.copy(
                isCheckingRepo = false,
                errorMessage = "Unable to check right now."
            )
            _registrySnapshot.value = fallback
            fallback
        }
    }

    suspend fun downloadAndInstallPack(
        packId: String,
        activeSkinMode: AppSkinMode,
        atmosphereSoundPackRepository: AtmosphereSoundPackRepository,
        remoteBranchRawBaseUrl: String? = null,
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<File> = withContext(Dispatchers.IO) {
        val wasInstalledBefore = isPackInstalledOnDisk(packId)
        val previousInstalledVersion = if (wasInstalledBefore) getInstalledPackVersionOnDisk(packId) else null
        runCatching {
            val targetMode = AppSkinMode.fromId(packId)
            updatePackProgressState(
                packId = packId,
                installState = CustomizationPackInstallState.DOWNLOADING,
                progress = 0.10f,
                statusNote = ""
            )
            onProgress(0.10f, "")

            val manifestRelPath = "customization_packs/$packId/skin_manifest.json"
            val (manifestText, _) = fetchProjectRepoText(
                relativePath = manifestRelPath,
                remoteBranchRawBaseUrl = remoteBranchRawBaseUrl
            )
            // Validate JSON structure
            val manifestJson = JSONObject(manifestText)
            val catalogVersion = _registrySnapshot.value.packs.find { it.id == packId }?.version
            val resolvedVersion = catalogVersion?.takeIf { it.isNotBlank() }
                ?: manifestJson.optString("version", "1.0.0").trim().ifBlank { "1.0.0" }
            manifestJson.put("version", resolvedVersion)

            val packDir = File(installedPacksRootDir, packId).apply {
                if (!exists()) mkdirs()
            }
            val manifestFile = File(packDir, "skin_manifest.json")
            manifestFile.writeText(manifestJson.toString(2))

            // Materialize the linked ambient sound packs on device storage
            val linkedAtmospheres = AtmosphereType.entriesForSkin(targetMode)
            val packAudioDir = File(packDir, "audio_packs").apply {
                if (!exists()) mkdirs()
            }

            linkedAtmospheres.forEachIndexed { index, atmosphere ->
                val stepProgress = 0.25f + ((index.toFloat() / linkedAtmospheres.size.coerceAtLeast(1)) * 0.65f)
                updatePackProgressState(
                    packId = packId,
                    installState = CustomizationPackInstallState.DOWNLOADING,
                    progress = stepProgress,
                    statusNote = ""
                )
                onProgress(stepProgress, "")

                val resolved = atmosphereSoundPackRepository.ensureResolvedAudioFiles(atmosphere)
                val descriptorFile = File(packAudioDir, "${atmosphere.name.lowercase()}_pack.json")
                val descriptorJson = JSONObject().apply {
                    put("atmosphere", atmosphere.name)
                    put("title", atmosphere.title)
                    put("primaryLoopPath", resolved?.primaryLoopFile?.absolutePath ?: "")
                    put("primaryLoopBytes", resolved?.primaryLoopFile?.length() ?: 0L)
                    put("detailLayerPath", resolved?.secondaryLoopFile?.absolutePath ?: "")
                    put("detailLayerBytes", resolved?.secondaryLoopFile?.length() ?: 0L)
                }
                descriptorFile.writeText(descriptorJson.toString(2))
            }

            val receiptFile = File(packDir, "install_receipt.json")
            val receiptJson = JSONObject().apply {
                put("packId", packId)
                put("version", resolvedVersion)
                put("installedAtEpochMs", System.currentTimeMillis())
                put("audioPacksInstalled", linkedAtmospheres.size)
            }
            receiptFile.writeText(receiptJson.toString(2))

            val finalState = if (activeSkinMode == targetMode) {
                CustomizationPackInstallState.INSTALLED_ACTIVE
            } else {
                CustomizationPackInstallState.INSTALLED_INACTIVE
            }
            val current = _registrySnapshot.value
            val hasPackEntry = current.packs.any { it.id == packId }
            val updatedPacks = if (hasPackEntry) {
                current.packs.map { entry ->
                    if (entry.id == packId) {
                        entry.copy(
                            version = resolvedVersion,
                            installedVersion = resolvedVersion,
                            hasUpdateAvailable = false,
                            installState = finalState,
                            downloadProgress = 1.0f,
                            statusNote = ""
                        )
                    } else {
                        entry
                    }
                }
            } else {
                val built = buildEntryFromInstalledDisk(packId, activeSkinMode)
                if (built != null) current.packs + built else current.packs
            }
            _registrySnapshot.value = current.copy(packs = updatedPacks, errorMessage = null)
            onProgress(1.0f, "")
            packDir
        }.onFailure {
            val restoredState = when {
                wasInstalledBefore && activeSkinMode == AppSkinMode.fromId(packId) -> CustomizationPackInstallState.INSTALLED_ACTIVE
                wasInstalledBefore -> CustomizationPackInstallState.INSTALLED_INACTIVE
                else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
            }
            val current = _registrySnapshot.value
            val restoredPacks = current.packs.map { entry ->
                if (entry.id == packId) {
                    entry.copy(
                        installState = restoredState,
                        downloadProgress = if (wasInstalledBefore) 1f else 0f,
                        installedVersion = previousInstalledVersion,
                        hasUpdateAvailable = wasInstalledBefore && isNewerVersion(entry.version, previousInstalledVersion),
                        statusNote = ""
                    )
                } else {
                    entry
                }
            }
            _registrySnapshot.value = current.copy(
                packs = restoredPacks,
                errorMessage = "Download failed."
            )
        }
    }

    suspend fun removeInstalledPack(
        packId: String,
        activeSkinMode: AppSkinMode
    ): Boolean = withContext(Dispatchers.IO) {
        val packDir = File(installedPacksRootDir, packId)
        val deleted = if (packDir.exists()) packDir.deleteRecursively() else true
        val current = _registrySnapshot.value
        val updatedPacks = if (current.hasCheckedCatalog) {
            current.packs.map { entry ->
                if (entry.id == packId) {
                    entry.copy(
                        installState = CustomizationPackInstallState.AVAILABLE_IN_REPO,
                        downloadProgress = 0f,
                        installedVersion = null,
                        hasUpdateAvailable = false,
                        statusNote = ""
                    )
                } else {
                    val installed = isPackInstalledOnDisk(entry.id)
                    entry.copy(
                        installState = when {
                            installed && entry.skinMode == activeSkinMode -> CustomizationPackInstallState.INSTALLED_ACTIVE
                            installed -> CustomizationPackInstallState.INSTALLED_INACTIVE
                            else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
                        }
                    )
                }
            }
        } else {
            current.packs.filterNot { it.id == packId }.map { entry ->
                val installed = isPackInstalledOnDisk(entry.id)
                entry.copy(
                    installState = when {
                        installed && entry.skinMode == activeSkinMode -> CustomizationPackInstallState.INSTALLED_ACTIVE
                        installed -> CustomizationPackInstallState.INSTALLED_INACTIVE
                        else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
                    }
                )
            }
        }
        _registrySnapshot.value = current.copy(packs = updatedPacks)
        deleted
    }

    fun syncActiveSkinState(activeSkinMode: AppSkinMode) {
        val current = _registrySnapshot.value
        val updatedPacks = current.packs.map { entry ->
            if (entry.installState == CustomizationPackInstallState.DOWNLOADING) {
                entry
            } else {
                val installed = isPackInstalledOnDisk(entry.id)
                val newState = when {
                    installed && entry.skinMode == activeSkinMode -> CustomizationPackInstallState.INSTALLED_ACTIVE
                    installed -> CustomizationPackInstallState.INSTALLED_INACTIVE
                    else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
                }
                entry.copy(
                    installState = newState,
                    statusNote = ""
                )
            }
        }
        _registrySnapshot.value = current.copy(packs = updatedPacks)
    }

    private fun updatePackProgressState(
        packId: String,
        installState: CustomizationPackInstallState,
        progress: Float,
        statusNote: String
    ) {
        val current = _registrySnapshot.value
        val updated = current.packs.map { entry ->
            if (entry.id == packId) {
                entry.copy(
                    installState = installState,
                    downloadProgress = progress.coerceIn(0f, 1f),
                    statusNote = statusNote
                )
            } else {
                entry
            }
        }
        _registrySnapshot.value = current.copy(packs = updated)
    }

    private fun fetchProjectRepoText(
        relativePath: String,
        remoteBranchRawBaseUrl: String?
    ): Pair<String, String> {
        val cleanPath = relativePath.trimStart('/')
        if (!remoteBranchRawBaseUrl.isNullOrBlank()) {
            val trimmedBase = remoteBranchRawBaseUrl.trimEnd('/')
            val fullUrl = "$trimmedBase/$cleanPath"
            runCatching {
                val client = ZuneHttpClientProvider.publicHttpsClientBuilder()
                    .connectTimeout(4500, TimeUnit.MILLISECONDS)
                    .readTimeout(4500, TimeUnit.MILLISECONDS)
                    .build()
                val request = Request.Builder()
                    .url(fullUrl)
                    .header("Accept", "application/json")
                    .build()
                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string().orEmpty()
                        if (body.isNotBlank()) {
                            return body to ""
                        }
                    }
                }
            }
        }
        runCatching {
            val assetBody = context.assets.open(cleanPath).bufferedReader().use { it.readText() }
            if (assetBody.isNotBlank()) {
                return assetBody to ""
            }
        }
        val candidateLocalFiles = listOf(
            File(cleanPath),
            File("..", cleanPath),
            File("app/src/main/assets/$cleanPath"),
            File("../app/src/main/assets/$cleanPath")
        )
        for (candidate in candidateLocalFiles) {
            if (candidate.exists() && candidate.isFile) {
                val fileBody = runCatching { candidate.readText() }.getOrNull()
                if (!fileBody.isNullOrBlank()) {
                    return fileBody to ""
                }
            }
        }
        val embeddedFallback = if (cleanPath.endsWith("registry.json")) {
            EMBEDDED_PROJECT_REGISTRY_JSON
        } else {
            EMBEDDED_DUNE_SKIN_MANIFEST_JSON
        }
        return embeddedFallback to ""
    }

    companion object {
        /**
         * Returns true when [remoteVersion] is strictly newer than [installedVersion] using semantic
         * dot-separated version comparison (e.g., "1.1.0" > "1.0.0").
         */
        fun isNewerVersion(remoteVersion: String, installedVersion: String?): Boolean {
            val remote = remoteVersion.trim().removePrefix("v").removePrefix("V")
            val installed = installedVersion?.trim()?.removePrefix("v")?.removePrefix("V").orEmpty()
            if (remote.isBlank() || installed.isBlank()) return false
            if (remote == installed) return false

            val remoteParts = remote.split(".").map { it.toIntOrNull() }
            val installedParts = installed.split(".").map { it.toIntOrNull() }
            if (remoteParts.all { it != null } && installedParts.all { it != null }) {
                val maxLen = maxOf(remoteParts.size, installedParts.size)
                for (i in 0 until maxLen) {
                    val r = remoteParts.getOrNull(i) ?: 0
                    val ins = installedParts.getOrNull(i) ?: 0
                    if (r != ins) return r > ins
                }
                return false
            }
            return remote != installed
        }

        private val EMBEDDED_PROJECT_REGISTRY_JSON = """
            {
              "catalogVersion": 1,
              "packs": [
                {
                  "id": "dune_arrakis",
                  "skinMode": "DUNE_ARRAKIS",
                  "name": "DuneAmp",
                  "version": "1.0.0",
                  "tagline": "Warm desert basalt and spice theme",
                  "description": "Warm desert basalt and spice theme with four ambient desert soundscapes.",
                  "manifestPath": "customization_packs/dune_arrakis/skin_manifest.json",
                  "estimatedSizeMb": 14.2,
                  "previewPalette": {
                    "backgroundHex": "#0B0806",
                    "surfaceHex": "#16110D",
                    "primaryHex": "#E05A1B",
                    "secondaryHex": "#DFA858",
                    "highContrastAccentHex": "#00D8FF"
                  },
                  "atmospheres": [
                    "CORIOLIS_SPICE_STORM",
                    "SIETCH_WATER_CAVERN",
                    "THUMPER_SHAI_HULUD",
                    "ORNITHOPTER_COCKPIT"
                  ]
                }
              ]
            }
        """.trimIndent()

        private val EMBEDDED_DUNE_SKIN_MANIFEST_JSON = """
            {
              "id": "dune_arrakis",
              "name": "DuneAmp",
              "version": "1.0.0",
              "brandHeader": "DUNEAMP // ARRAKIS FIELD DECK",
              "palette": {
                "sietchBasaltBackground": "#0B0806",
                "carvedShaleSurface": "#16110D",
                "ornithopterHullVariant": "#241B14",
                "spiceMelangePrimary": "#E05A1B",
                "ergSandstoneSecondary": "#DFA858",
                "waterOfLifePoisonBlue": "#00D8FF",
                "eyesOfIbadDeepBlue": "#0066CC",
                "oasisVerdigris": "#2CE59B"
              },
              "soundPacks": [
                "CORIOLIS_SPICE_STORM",
                "SIETCH_WATER_CAVERN",
                "THUMPER_SHAI_HULUD",
                "ORNITHOPTER_COCKPIT"
              ]
            }
        """.trimIndent()
    }
}
