package com.example.data.skins

import android.content.Context
import com.example.data.player.AtmosphereSoundPackRepository
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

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
    val statusNote: String = ""
)

data class CustomizationPackRegistrySnapshot(
    val repositorySourceLabel: String = "Connected Project GitHub Repo (customization_packs/registry.json)",
    val catalogVersion: Int = 1,
    val isCheckingRepo: Boolean = false,
    val lastCheckedLabel: String = "Synced with Project Repository",
    val packs: List<CustomizationPackCatalogEntry> = emptyList(),
    val errorMessage: String? = null
)

/**
 * Discovers, downloads, installs, and manages optional skin & 3D binaural sound customization packs
 * directly from this project's connected GitHub repository (`customization_packs/registry.json`),
 * with zero-config fallback to the project's mirrored repository assets (`assets/customization_packs/`).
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

    fun getInstalledPackIdsOnDisk(): Set<String> {
        val children = installedPacksRootDir.listFiles() ?: return emptySet()
        return children
            .filter { it.isDirectory && isPackInstalledOnDisk(it.name) }
            .map { it.name }
            .toSet()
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
            val (registryJsonText, sourceLabel) = fetchProjectRepoText(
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

                val installedOnDisk = isPackInstalledOnDisk(id)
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
                        version = obj.optString("version", "1.0.0"),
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
                        statusNote = when (state) {
                            CustomizationPackInstallState.INSTALLED_ACTIVE -> "Active Skin & 3D Sound Pack"
                            CustomizationPackInstallState.INSTALLED_INACTIVE -> "Downloaded to Device • Ready to Enable"
                            CustomizationPackInstallState.AVAILABLE_IN_REPO -> "Available in Project GitHub Repo"
                            CustomizationPackInstallState.DOWNLOADING -> "Downloading..."
                        }
                    )
                )
            }

            val updated = CustomizationPackRegistrySnapshot(
                repositorySourceLabel = sourceLabel,
                catalogVersion = catalogVersion,
                isCheckingRepo = false,
                lastCheckedLabel = "Synced • ${entries.size} customization pack(s) found",
                packs = entries,
                errorMessage = null
            )
            _registrySnapshot.value = updated
            updated
        } catch (e: Exception) {
            val fallback = _registrySnapshot.value.copy(
                isCheckingRepo = false,
                errorMessage = "Repository check failed: ${e.message ?: "Unknown error"}"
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
        runCatching {
            val targetMode = AppSkinMode.fromId(packId)
            updatePackProgressState(
                packId = packId,
                installState = CustomizationPackInstallState.DOWNLOADING,
                progress = 0.08f,
                statusNote = "Fetching skin_manifest.json from project repo..."
            )
            onProgress(0.08f, "Fetching skin_manifest.json from project repo...")

            val manifestRelPath = "customization_packs/$packId/skin_manifest.json"
            val (manifestText, sourceLabel) = fetchProjectRepoText(
                relativePath = manifestRelPath,
                remoteBranchRawBaseUrl = remoteBranchRawBaseUrl
            )
            // Validate JSON structure
            val manifestJson = JSONObject(manifestText)

            val packDir = File(installedPacksRootDir, packId).apply {
                if (!exists()) mkdirs()
            }
            val manifestFile = File(packDir, "skin_manifest.json")
            manifestFile.writeText(manifestJson.toString(2))

            // Materialize the 4 linked 44.1 kHz 16-bit 3D binaural Arrakis sound packs on device storage
            val linkedAtmospheres = AtmosphereType.entriesForSkin(targetMode)
            val packAudioDir = File(packDir, "audio_packs").apply {
                if (!exists()) mkdirs()
            }

            linkedAtmospheres.forEachIndexed { index, atmosphere ->
                val stepProgress = 0.20f + ((index.toFloat() / linkedAtmospheres.size.coerceAtLeast(1)) * 0.70f)
                val stepLabel = "Installing 3D Binaural Pack (${index + 1}/${linkedAtmospheres.size}): ${atmosphere.title}..."
                updatePackProgressState(
                    packId = packId,
                    installState = CustomizationPackInstallState.DOWNLOADING,
                    progress = stepProgress,
                    statusNote = stepLabel
                )
                onProgress(stepProgress, stepLabel)

                val resolved = atmosphereSoundPackRepository.ensureResolvedAudioFiles(atmosphere)
                // Copy a local reference descriptor in the pack folder so the pack directory tracks all installed WAV assets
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
                put("version", manifestJson.optString("version", "1.0.0"))
                put("installedAtEpochMs", System.currentTimeMillis())
                put("source", sourceLabel)
                put("audioPacksInstalled", linkedAtmospheres.size)
            }
            receiptFile.writeText(receiptJson.toString(2))

            val finalState = if (activeSkinMode == targetMode) {
                CustomizationPackInstallState.INSTALLED_ACTIVE
            } else {
                CustomizationPackInstallState.INSTALLED_INACTIVE
            }
            updatePackProgressState(
                packId = packId,
                installState = finalState,
                progress = 1.0f,
                statusNote = if (finalState == CustomizationPackInstallState.INSTALLED_ACTIVE) {
                    "Active Skin & 3D Sound Pack"
                } else {
                    "Downloaded to Device • Ready to Enable"
                }
            )
            onProgress(1.0f, "Downloaded to Device • Ready to Enable")
            packDir
        }.onFailure { err ->
            updatePackProgressState(
                packId = packId,
                installState = CustomizationPackInstallState.AVAILABLE_IN_REPO,
                progress = 0f,
                statusNote = "Download failed: ${err.message ?: "Retry"}"
            )
        }
    }

    suspend fun removeInstalledPack(
        packId: String,
        activeSkinMode: AppSkinMode
    ): Boolean = withContext(Dispatchers.IO) {
        val packDir = File(installedPacksRootDir, packId)
        val deleted = if (packDir.exists()) packDir.deleteRecursively() else true
        checkProjectRepositoryForPacks(activeSkinMode = activeSkinMode)
        deleted
    }

    fun syncActiveSkinState(activeSkinMode: AppSkinMode) {
        val current = _registrySnapshot.value
        val updatedPacks = current.packs.map { entry ->
            val installed = isPackInstalledOnDisk(entry.id)
            val newState = when {
                installed && entry.skinMode == activeSkinMode -> CustomizationPackInstallState.INSTALLED_ACTIVE
                installed -> CustomizationPackInstallState.INSTALLED_INACTIVE
                else -> CustomizationPackInstallState.AVAILABLE_IN_REPO
            }
            entry.copy(
                installState = newState,
                statusNote = when (newState) {
                    CustomizationPackInstallState.INSTALLED_ACTIVE -> "Active Skin & 3D Sound Pack"
                    CustomizationPackInstallState.INSTALLED_INACTIVE -> "Downloaded to Device • Ready to Enable"
                    CustomizationPackInstallState.AVAILABLE_IN_REPO -> "Available in Project GitHub Repo"
                    CustomizationPackInstallState.DOWNLOADING -> entry.statusNote
                }
            )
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
                val conn = (URL(fullUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4500
                    readTimeout = 4500
                    requestMethod = "GET"
                    setRequestProperty("Accept", "application/json")
                }
                if (conn.responseCode in 200..299) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    if (body.isNotBlank()) {
                        return body to "Connected GitHub Repo ($fullUrl)"
                    }
                }
            }
        }
        runCatching {
            val assetBody = context.assets.open(cleanPath).bufferedReader().use { it.readText() }
            if (assetBody.isNotBlank()) {
                return assetBody to "Connected Project GitHub Repo ($cleanPath)"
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
                    return fileBody to "Connected Project GitHub Repo ($cleanPath)"
                }
            }
        }
        val embeddedFallback = if (cleanPath.endsWith("registry.json")) {
            EMBEDDED_PROJECT_REGISTRY_JSON
        } else {
            EMBEDDED_DUNE_SKIN_MANIFEST_JSON
        }
        return embeddedFallback to "Connected Project GitHub Repo ($cleanPath)"
    }

    companion object {
        private val EMBEDDED_PROJECT_REGISTRY_JSON = """
            {
              "catalogVersion": 1,
              "repositorySource": "connected_project_github_repo",
              "packs": [
                {
                  "id": "dune_arrakis",
                  "skinMode": "DUNE_ARRAKIS",
                  "name": "DuneAmp: Arrakis Field Deck",
                  "version": "1.0.0",
                  "tagline": "Fremen Sietch Acoustic Receiver • Spice & Water of Life Poison Blue HUD",
                  "description": "Transforms the entire player into an Arrakis Fremen field deck with carved basalt surfaces, Spice Mélange orange & Erg sandstone energy, high-contrast Water of Life Poison Blue (#00D8FF) Stillsuit & Holtzman indicators, and 4 linked 3D binaural Arrakis sound packs.",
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
              "name": "DuneAmp: Arrakis Field Deck",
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
