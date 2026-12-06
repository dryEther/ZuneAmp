package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.data.player.AtmosphereSoundPackRepository
import com.example.data.skins.CustomizationPackCatalogEntry
import com.example.data.skins.CustomizationPackInstallState
import com.example.data.skins.CustomizationPackManager
import com.example.data.skins.CustomizationPackRegistrySnapshot
import com.example.model.AppSkinMode
import com.example.model.PlaybackSettings
import com.example.ui.screens.SettingsCustomizationPacksCard
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomizationPacksUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun sampleDuneEntry(
        installState: CustomizationPackInstallState,
        hasUpdateAvailable: Boolean = false
    ) = CustomizationPackCatalogEntry(
        id = "dune_arrakis",
        skinMode = AppSkinMode.DUNE_ARRAKIS,
        name = "DuneAmp: Arrakis Field Deck",
        version = if (hasUpdateAvailable) "1.1.0" else "1.0.0",
        tagline = "Warm desert basalt and spice theme",
        description = "Warm desert basalt and spice theme with desert ambient soundscapes.",
        manifestPath = "customization_packs/dune_arrakis/skin_manifest.json",
        estimatedSizeMb = 12.8,
        primaryHex = "#E05A1B",
        secondaryHex = "#DFA858",
        highContrastAccentHex = "#00D8FF",
        atmospheres = listOf("CORIOLIS_SPICE_STORM"),
        installState = installState,
        installedVersion = if (installState == CustomizationPackInstallState.INSTALLED_ACTIVE ||
            installState == CustomizationPackInstallState.INSTALLED_INACTIVE
        ) "1.0.0" else null,
        hasUpdateAvailable = hasUpdateAvailable
    )

    @Test
    fun `before reload only ZuneAmp Classic is visible with no delete icon and no technical text`() {
        val settings = PlaybackSettings(activeSkinMode = AppSkinMode.ZUNE_CLASSIC)
        val snapshot = CustomizationPackRegistrySnapshot(hasCheckedCatalog = false, packs = emptyList())

        composeRule.setContent {
            MyApplicationTheme {
                SettingsCustomizationPacksCard(
                    playbackSettings = settings,
                    registrySnapshot = snapshot,
                    onCheckForPacks = {},
                    onDownloadPack = {},
                    onSelectSkinMode = {},
                    onRemovePack = {}
                )
            }
        }

        composeRule.onNodeWithText("Customization Packs").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_packs_reload_button").assertIsDisplayed()
        composeRule.onNodeWithText("ZuneAmp Classic").assertIsDisplayed()
        composeRule.onNodeWithText("DuneAmp").assertDoesNotExist()
        composeRule.onNodeWithTag("customization_pack_delete_zune_classic").assertDoesNotExist()
        composeRule.onNodeWithText("GitHub", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Repo", substring = true).assertDoesNotExist()

        // Expand ZuneAmp Classic -> shows Apply (greyed out / disabled because it is active)
        composeRule.onNodeWithTag("customization_pack_row_zune_classic").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_zune_classic").assertIsDisplayed().assertIsNotEnabled()

        // Clicking again collapses it
        composeRule.onNodeWithTag("customization_pack_row_zune_classic").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_zune_classic").assertDoesNotExist()
    }

    @Test
    fun `reload reveals DuneAmp download flow, circular progress, delete icon, expand and apply toggle, and update icon`() {
        var settings by mutableStateOf(PlaybackSettings(activeSkinMode = AppSkinMode.ZUNE_CLASSIC))
        var snapshot by mutableStateOf(CustomizationPackRegistrySnapshot(hasCheckedCatalog = false, packs = emptyList()))

        composeRule.setContent {
            MyApplicationTheme {
                SettingsCustomizationPacksCard(
                    playbackSettings = settings,
                    registrySnapshot = snapshot,
                    onCheckForPacks = {
                        snapshot = snapshot.copy(
                            hasCheckedCatalog = true,
                            packs = listOf(sampleDuneEntry(CustomizationPackInstallState.AVAILABLE_IN_REPO))
                        )
                    },
                    onDownloadPack = {
                        snapshot = snapshot.copy(
                            packs = listOf(sampleDuneEntry(CustomizationPackInstallState.DOWNLOADING))
                        )
                    },
                    onSelectSkinMode = { mode ->
                        settings = settings.copy(activeSkinMode = mode)
                    },
                    onRemovePack = {
                        settings = settings.copy(
                            activeSkinMode = AppSkinMode.ZUNE_CLASSIC,
                            installedSkinPackIds = emptySet()
                        )
                        snapshot = snapshot.copy(
                            packs = listOf(sampleDuneEntry(CustomizationPackInstallState.AVAILABLE_IN_REPO))
                        )
                    }
                )
            }
        }

        // 1. Click reload -> DuneAmp appears with download icon and no description/Apply button
        composeRule.onNodeWithTag("customization_packs_reload_button").performClick()
        composeRule.onNodeWithText("DuneAmp").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_pack_download_dune_arrakis").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_pack_row_dune_arrakis").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_dune_arrakis").assertDoesNotExist()

        // 2. Click download -> circular progress indicator replaces download icon
        composeRule.onNodeWithTag("customization_pack_download_dune_arrakis").performClick()
        composeRule.onNodeWithTag("customization_pack_progress_dune_arrakis").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_pack_download_dune_arrakis").assertDoesNotExist()

        // 3. Complete download -> delete icon appears, clicking DuneAmp expands to show enabled Apply button
        composeRule.runOnIdle {
            settings = settings.copy(installedSkinPackIds = setOf("dune_arrakis"))
            snapshot = snapshot.copy(
                packs = listOf(sampleDuneEntry(CustomizationPackInstallState.INSTALLED_INACTIVE))
            )
        }
        composeRule.onNodeWithTag("customization_pack_delete_dune_arrakis").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_pack_download_dune_arrakis").assertDoesNotExist()
        composeRule.onNodeWithTag("customization_pack_row_dune_arrakis").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_dune_arrakis").assertIsDisplayed().assertIsEnabled()

        // 4. Click Apply -> DuneAmp Apply greys out, ZuneAmp Classic becomes available to Apply
        composeRule.onNodeWithTag("customization_pack_apply_dune_arrakis").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_dune_arrakis").assertIsNotEnabled()
        composeRule.onNodeWithTag("customization_pack_row_zune_classic").performClick()
        composeRule.onNodeWithTag("customization_pack_apply_zune_classic").assertIsDisplayed().assertIsEnabled()

        // 5. Update available -> download icon appears beside delete icon
        composeRule.runOnIdle {
            snapshot = snapshot.copy(
                packs = listOf(
                    sampleDuneEntry(
                        installState = CustomizationPackInstallState.INSTALLED_ACTIVE,
                        hasUpdateAvailable = true
                    )
                )
            )
        }
        composeRule.onNodeWithTag("customization_pack_update_dune_arrakis").assertIsDisplayed()
        composeRule.onNodeWithTag("customization_pack_delete_dune_arrakis").assertIsDisplayed()
    }

    @Test
    fun `pack manager hides undiscovered packs on disk load and detects version updates`() {
        runBlocking {
            val context: Context = ApplicationProvider.getApplicationContext()
            val manager = CustomizationPackManager(context)
            val soundRepo = AtmosphereSoundPackRepository(context)

            // Ensure clean state
            manager.removeInstalledPack("dune_arrakis", AppSkinMode.ZUNE_CLASSIC)

            // Loading from disk without reload must NOT reveal DuneAmp
            val initialDiskSnapshot = manager.loadInstalledPacksFromDisk(AppSkinMode.ZUNE_CLASSIC)
            assertFalse(initialDiskSnapshot.hasCheckedCatalog)
            assertTrue("Undiscovered packs must stay hidden until reload", initialDiskSnapshot.packs.isEmpty())

            // Semantic version update comparisons
            assertTrue(CustomizationPackManager.isNewerVersion("1.1.0", "1.0.0"))
            assertTrue(CustomizationPackManager.isNewerVersion("2.0.0", "1.9.9"))
            assertFalse(CustomizationPackManager.isNewerVersion("1.0.0", "1.0.0"))
            assertFalse(CustomizationPackManager.isNewerVersion("1.0.0", "1.1.0"))

            // Install pack, simulate older installed version in receipt, then reload to verify update detection
            val installResult = manager.downloadAndInstallPack(
                packId = "dune_arrakis",
                activeSkinMode = AppSkinMode.ZUNE_CLASSIC,
                atmosphereSoundPackRepository = soundRepo
            )
            assertTrue(installResult.isSuccess)
            val receiptFile = File(context.filesDir, "installed_customization_packs/dune_arrakis/install_receipt.json")
            receiptFile.writeText("""{"packId":"dune_arrakis","version":"0.9.0"}""")

            val reloaded = manager.checkProjectRepositoryForPacks(AppSkinMode.ZUNE_CLASSIC)
            val dunePack = reloaded.packs.first { it.id == "dune_arrakis" }
            assertTrue("Reloading catalog should detect update when remote version > installed version", dunePack.hasUpdateAvailable)

            // Cleanup
            manager.removeInstalledPack("dune_arrakis", AppSkinMode.ZUNE_CLASSIC)
        }
    }
}
