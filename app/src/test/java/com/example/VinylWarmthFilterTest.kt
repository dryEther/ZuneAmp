package com.example

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.annotation.OptIn
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.PlaybackSettingsStorage
import com.example.data.player.GenerativeAtmosphereFactory
import com.example.data.player.ParametricEqDspController
import com.example.data.player.VinylWarmthAudioProcessor
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import com.example.model.DeviceAudioProfile
import com.example.model.ParametricEqConfig
import com.example.model.PlaybackSettings
import com.example.model.VinylFilterConfig
import com.example.model.VinylFilterPreset
import androidx.compose.foundation.layout.size
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import com.example.ui.components.NowPlayingAudioModeGroup
import com.example.ui.components.RotatingVinylRecordArtwork
import com.example.ui.components.VinylWarmthSettingsCard
import com.example.ui.theme.MyApplicationTheme
import com.example.widget.ZuneWidgetStateStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

@OptIn(UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VinylWarmthFilterTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun vinylFilterConfig_presetsSerializationAndBadges() {
        val midnight = VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT)
        assertTrue(midnight.enabled)
        assertEquals(VinylFilterPreset.MIDNIGHT, midnight.matchedPreset())
        assertEquals("MIDNIGHT", midnight.statusBadgeLabel())

        val restored = VinylFilterConfig.deserialize(midnight.serialize())
        assertEquals(midnight.enabled, restored.enabled)
        assertEquals(midnight.warmth, restored.warmth, 0.001f)
        assertEquals(midnight.crackle, restored.crackle, 0.001f)

        val custom = VinylFilterConfig(enabled = true, warmth = 0.82f, crackle = 0.17f)
        assertNull(custom.matchedPreset())
        assertEquals("CUSTOM", custom.statusBadgeLabel())

        val off = custom.copy(enabled = false)
        assertEquals("OFF", off.statusBadgeLabel())
    }

    @Test
    fun playbackSettings_enforcesFourWayMutualExclusion() {
        val base = PlaybackSettings()

        // 1. Turning on Vinyl Warmth disables Zune Effect, PEQ, and Bit-Perfect
        val withZune = base.withZuneEffectLevel(2)
        assertEquals(2, withZune.zuneEffectLevel)
        assertFalse(withZune.vinylFilterEnabled)

        val withVinyl = withZune.withVinylFilter(VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT))
        assertTrue(withVinyl.vinylFilterEnabled)
        assertEquals(0, withVinyl.zuneEffectLevel)
        assertFalse(withVinyl.parametricEq.enabled)
        assertFalse(withVinyl.bitPerfectStreamingEnabled)

        // 2. Turning on Zune Effect disables Vinyl Warmth
        val backToZune = withVinyl.withZuneEffectLevel(1)
        assertEquals(1, backToZune.zuneEffectLevel)
        assertFalse(backToZune.vinylFilterEnabled)

        // 3. Turning on PEQ disables Vinyl Warmth
        val withPeq = withVinyl.withParametricEq(ParametricEqConfig(enabled = true))
        assertTrue(withPeq.parametricEq.enabled)
        assertFalse(withPeq.vinylFilterEnabled)
        assertEquals(0, withPeq.zuneEffectLevel)

        // 4. Turning on Bit-Perfect disables Vinyl Warmth
        val withBitPerfect = withVinyl.withBitPerfectStreaming(true)
        assertTrue(withBitPerfect.bitPerfectStreamingEnabled)
        assertFalse(withBitPerfect.vinylFilterEnabled)
        assertEquals(0, withBitPerfect.zuneEffectLevel)
        assertFalse(withBitPerfect.parametricEq.enabled)
    }

    @Test
    fun storageDeviceProfileAndWidgetBadge_roundTripVinylFilter() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val storage = PlaybackSettingsStorage(context)

        val saved = PlaybackSettings(
            selectedAtmosphere = AtmosphereType.MIDNIGHT_VINYL,
            atmosphereVolume = 0.48f
        ).withVinylFilter(VinylFilterConfig(enabled = true, warmth = 0.76f, crackle = 0.52f))

        storage.saveSettings(saved)
        val loaded = storage.getSettings()
        assertEquals(AtmosphereType.MIDNIGHT_VINYL, loaded.selectedAtmosphere)
        assertTrue(loaded.vinylFilter.enabled)
        assertEquals(0.76f, loaded.vinylFilter.warmth, 0.002f)
        assertEquals(0.52f, loaded.vinylFilter.crackle, 0.002f)
        assertEquals(0, loaded.zuneEffectLevel)
        assertFalse(loaded.parametricEq.enabled)

        // Widget audio mode badge reflects active Vinyl Warmth filter
        assertEquals(
            "VINYL WARMTH",
            ZuneWidgetStateStore.resolveAudioModeBadge(loaded)
        )

        // Per-device Auto EQ profile preserves Vinyl Warmth config & mutual exclusion
        val profile = DeviceAudioProfile.fromPlaybackSettings(
            deviceKey = "bt:sony_wh1000xm5",
            displayName = "WH-1000XM5",
            deviceTypeLabel = "Bluetooth",
            settings = PlaybackSettings().withVinylFilter(
                VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT)
            )
        )
        assertTrue(profile.toSummaryLabel().startsWith("Vinyl (MIDNIGHT)"))

        val parsed = requireNotNull(DeviceAudioProfile.fromJson(profile.toJson()))
        assertTrue(parsed.vinylFilter.enabled)
        assertEquals(VinylFilterPreset.MIDNIGHT, parsed.vinylFilter.matchedPreset())

        val applied = DeviceAudioProfile.applyToPlaybackSettings(
            current = PlaybackSettings().withZuneEffectLevel(2),
            profile = parsed
        )
        assertTrue(applied.vinylFilter.enabled)
        assertEquals(0, applied.zuneEffectLevel)
        assertFalse(applied.parametricEq.enabled)
    }

    @Test
    fun vinylWarmthAudioProcessor_bitExactBypassWhenOffOrBitPerfect() {
        val controller = ParametricEqDspController()
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = false, warmth = 0.8f, crackle = 0.8f)
        )
        val processor = controller.createVinylWarmthAudioProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        processor.configure(format)
        processor.flush()

        val inputSamples = generateSineStereoPcm16(frameCount = 2048, sampleRate = 48_000, freqHz = 440.0, amp = 0.35)
        val outputOff = processPcm16(processor, inputSamples)
        assertEquals(inputSamples.size, outputOff.size)
        for (i in inputSamples.indices) {
            assertEquals("Off mode must be bit-exact passthrough at index $i", inputSamples[i], outputOff[i])
        }

        // Now enable Vinyl filter but engage Bit-Perfect bypass -> still bit-exact passthrough
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = true,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig.fromPreset(VinylFilterPreset.VINTAGE)
        )
        processor.flush()
        val outputBitPerfect = processPcm16(processor, inputSamples)
        for (i in inputSamples.indices) {
            assertEquals("Bit-Perfect bypass must be bit-exact at index $i", inputSamples[i], outputBitPerfect[i])
        }
    }

    @Test
    fun vinylWarmthAudioProcessor_appliesWarmthRollOffCrackleAndSafeHeadroom() {
        val controller = ParametricEqDspController()
        val processor = controller.createVinylWarmthAudioProcessor()
        val format = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_16BIT)
        processor.configure(format)

        // 1. High warmth, zero crackle: 180 Hz warmth shelf boosts low-mids while 10 kHz rolls off smoothly
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = true, warmth = 1.0f, crackle = 0.0f)
        )
        processor.flush()

        val lowMidIn = generateSineStereoPcm16(frameCount = 8192, sampleRate = 48_000, freqHz = 180.0, amp = 0.25)
        val lowMidOut = processPcm16(processor, lowMidIn)
        val lowMidInRms = tailRms(lowMidIn)
        val lowMidOutRms = tailRms(lowMidOut)
        assertTrue(
            "Expected analog warmth to boost 180 Hz energy (in=$lowMidInRms, out=$lowMidOutRms)",
            lowMidOutRms > lowMidInRms * 1.08
        )

        processor.flush()
        val highFreqIn = generateSineStereoPcm16(frameCount = 8192, sampleRate = 48_000, freqHz = 10_000.0, amp = 0.25)
        val highFreqOut = processPcm16(processor, highFreqIn)
        val highFreqInRms = tailRms(highFreqIn)
        val highFreqOutRms = tailRms(highFreqOut)
        assertTrue(
            "Expected moving-magnet cartridge roll-off to tame 10 kHz (in=$highFreqInRms, out=$highFreqOutRms)",
            highFreqOutRms < highFreqInRms * 0.90
        )

        // 2. Crackle texture adds measurable non-zero high-frequency difference vs crackle == 0
        val warmQuietIn = generateSineStereoPcm16(frameCount = 24_000, sampleRate = 48_000, freqHz = 220.0, amp = 0.12)
        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = true, warmth = 0.5f, crackle = 0.0f)
        )
        processor.flush()
        val noCrackleOut = processPcm16(processor, warmQuietIn)

        controller.update(
            config = ParametricEqConfig(enabled = false),
            bypassedByBitPerfect = false,
            zuneEffectLevel = 0,
            vinylFilter = VinylFilterConfig(enabled = true, warmth = 0.5f, crackle = 1.0f)
        )
        processor.flush()
        val maxCrackleOut = processPcm16(processor, warmQuietIn)

        var diffEnergy = 0.0
        for (i in 4096 until warmQuietIn.size) {
            val d = (maxCrackleOut[i] - noCrackleOut[i]) / 32768.0
            diffEnergy += d * d
        }
        val diffRms = sqrt(diffEnergy / (warmQuietIn.size - 4096))
        assertTrue(
            "Expected measurable vinyl crackle energy when crackle=100% (diffRms=$diffRms)",
            diffRms > 0.0015
        )

        // 3. Hot full-scale PCM_FLOAT input stays finite and strictly bounded below clipping
        val floatFormat = AudioProcessor.AudioFormat(48_000, 2, C.ENCODING_PCM_FLOAT)
        processor.configure(floatFormat)
        processor.flush()

        val floatFrames = 4096
        val inFloatBuf = ByteBuffer.allocate(floatFrames * 2 * 4).order(ByteOrder.nativeOrder())
        for (n in 0 until floatFrames) {
            val s = (sin(2.0 * PI * 200.0 * n / 48_000.0) * 0.98).toFloat()
            inFloatBuf.putFloat(s)
            inFloatBuf.putFloat(s)
        }
        inFloatBuf.flip()
        processor.queueInput(inFloatBuf)
        val outFloatBuf = processor.getOutput()
        var maxPeak = 0f
        while (outFloatBuf.remaining() >= 4) {
            val v = outFloatBuf.float
            assertFalse("Output sample must not be NaN", v.isNaN())
            assertFalse("Output sample must not be Infinite", v.isInfinite())
            maxPeak = maxOf(maxPeak, abs(v))
        }
        assertTrue("Safety ceiling must prevent hard clipping (maxPeak=$maxPeak)", maxPeak <= 0.99f)
    }

    @Test
    fun generativeMidnightVinylSynthesizer_rendersStereoBedAndNeedleDropHighlight() {
        val synth = GenerativeAtmosphereFactory.create(AtmosphereType.MIDNIGHT_VINYL)
        assertNotNull(synth)
        requireNotNull(synth)

        val frames = 2048
        val left = FloatArray(frames)
        val right = FloatArray(frames)

        val baselineTelemetry = synth.renderBlock(left, right, frames)
        var baselineEnergy = 0.0
        for (i in 0 until frames) {
            assertFalse(left[i].isNaN())
            assertFalse(right[i].isNaN())
            baselineEnergy += left[i] * left[i] + right[i] * right[i]
        }
        val baselineRms = sqrt(baselineEnergy / (frames * 2))
        assertTrue("Midnight Vinyl bed should produce audible non-silent stereo PCM (rms=$baselineRms)", baselineRms > 0.001)
        assertTrue(baselineTelemetry.phaseLabel.isNotBlank())

        // Trigger strong Stylus Needle Drop highlight -> observable energy bump
        val eventLabel = synth.triggerOrganicHighlight(strong = true)
        assertTrue(eventLabel.contains("Needle", ignoreCase = true))
        val dropTelemetry = synth.renderBlock(left, right, frames)
        var dropEnergy = 0.0
        for (i in 0 until frames) {
            dropEnergy += left[i] * left[i] + right[i] * right[i]
        }
        val dropRms = sqrt(dropEnergy / (frames * 2))
        assertTrue("Needle drop highlight should raise block energy (base=$baselineRms, drop=$dropRms)", dropRms > baselineRms)
        assertTrue(dropTelemetry.waveCrestEnergy > 0f)
    }

    @Test
    fun vinylWarmthSettingsCard_presetsSlidersBypassAndAtmospherePairingWork() {
        var configState by mutableStateOf(VinylFilterConfig())
        var bitPerfectBypassed by mutableStateOf(false)
        var midnightPaired by mutableStateOf(false)
        var pairClicks = 0

        composeRule.setContent {
            MyApplicationTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    VinylWarmthSettingsCard(
                        config = configState,
                        isBitPerfectBypassed = bitPerfectBypassed,
                        isMidnightVinylAtmosphereActive = midnightPaired,
                        skinMode = AppSkinMode.ZUNE_CLASSIC,
                        onUpdateConfig = { configState = it },
                        onPairMidnightVinylAtmosphere = {
                            pairClicks++
                            midnightPaired = true
                        }
                    )
                }
            }
        }

        // Starts OFF
        composeRule.onNodeWithTag("vinyl_filter_status_badge", useUnmergedTree = true).assertTextEquals("OFF")
        composeRule.onNodeWithTag("vinyl_filter_warmth_slider").assertDoesNotExist()

        // Tap MIDNIGHT preset -> enables filter and reveals Warmth + Crackle sliders
        composeRule.onNodeWithTag("vinyl_filter_preset_midnight").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(configState.enabled)
        assertEquals(VinylFilterPreset.MIDNIGHT, configState.matchedPreset())
        composeRule.onNodeWithTag("vinyl_filter_status_badge", useUnmergedTree = true).assertTextEquals("MIDNIGHT")
        composeRule.onNodeWithTag("vinyl_filter_warmth_slider").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("vinyl_filter_crackle_slider").performScrollTo().assertIsDisplayed()

        // Tap Pair with Midnight Vinyl Atmosphere
        composeRule.onNodeWithTag("vinyl_filter_pair_atmosphere_button").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(1, pairClicks)
        assertTrue(midnightPaired)

        // Switch to VINTAGE preset
        composeRule.onNodeWithTag("vinyl_filter_preset_vintage").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(VinylFilterPreset.VINTAGE, configState.matchedPreset())
        composeRule.onNodeWithTag("vinyl_filter_status_badge", useUnmergedTree = true).assertTextEquals("VINTAGE")

        // Bit-Perfect bypass shows BYPASSED badge
        bitPerfectBypassed = true
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("vinyl_filter_status_badge", useUnmergedTree = true).assertTextEquals("BYPASSED")

        // Tap OFF disables filter and collapses sliders
        bitPerfectBypassed = false
        composeRule.onNodeWithTag("vinyl_filter_preset_off").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertFalse(configState.enabled)
        composeRule.onNodeWithTag("vinyl_filter_status_badge", useUnmergedTree = true).assertTextEquals("OFF")
    }

    @Test
    fun playbackSettings_doubleTapShiftsBetweenZuneEffectAndVinylPreservingCustomSliders() {
        val customTweaked = PlaybackSettings(
            vinylFilter = VinylFilterConfig(enabled = false, warmth = 0.84f, crackle = 0.22f)
        ).withZuneEffectLevel(2)

        // Double-tap shifts from Zune Effect + -> Vinyl Effects with saved custom sliders restored
        val shiftedToVinyl = customTweaked.toggleSpecialFilterFamily()
        assertTrue(shiftedToVinyl.vinylFilter.enabled)
        assertEquals(0, shiftedToVinyl.zuneEffectLevel)
        assertEquals(0.84f, shiftedToVinyl.vinylFilter.warmth, 0.001f)
        assertEquals(0.22f, shiftedToVinyl.vinylFilter.crackle, 0.001f)

        // Double-tap again shifts back to Zune Effect (Level 1) while preserving Vinyl sliders
        val shiftedBackToZune = shiftedToVinyl.toggleSpecialFilterFamily()
        assertFalse(shiftedBackToZune.vinylFilter.enabled)
        assertEquals(1, shiftedBackToZune.zuneEffectLevel)
        assertEquals(0.84f, shiftedBackToZune.vinylFilter.warmth, 0.001f)
        assertEquals(0.22f, shiftedBackToZune.vinylFilter.crackle, 0.001f)

        // Single-tap in Vinyl preset mode cycles MIDNIGHT -> VINTAGE -> OFF
        val midnightVinyl = PlaybackSettings().toggleSpecialFilterFamily()
        assertEquals(VinylFilterPreset.MIDNIGHT, midnightVinyl.vinylFilter.matchedPreset())
        val vintageVinyl = midnightVinyl.cycleActiveSpecialFilter()
        assertEquals(VinylFilterPreset.VINTAGE, vintageVinyl.vinylFilter.matchedPreset())
        val offVinyl = vintageVinyl.cycleActiveSpecialFilter()
        assertFalse(offVinyl.vinylFilter.enabled)
    }

    @Test
    fun zuneEffectButton_doubleTapShiftsToVinylAndShowsRotatingVinylRecordArt() {
        var settings by mutableStateOf(PlaybackSettings())
        var isPlaying by mutableStateOf(true)

        composeRule.setContent {
            MyApplicationTheme {
                Column {
                    if (settings.vinylFilter.enabled) {
                        RotatingVinylRecordArtwork(
                            isPlaying = isPlaying,
                            isDuneSkin = false,
                            showTonearm = true,
                            modifier = Modifier.size(220.dp)
                        ) {}
                    }
                    NowPlayingAudioModeGroup(
                        isPeqEnabled = settings.parametricEq.enabled,
                        zuneEffectLevel = settings.zuneEffectLevel,
                        isBitPerfectActive = settings.bitPerfectStreamingEnabled,
                        skinMode = AppSkinMode.ZUNE_CLASSIC,
                        onOpenPeq = {},
                        onCycleZuneEffect = { settings = settings.cycleActiveSpecialFilter() },
                        onToggleBitPerfect = {},
                        vinylFilter = settings.vinylFilter,
                        onDoubleTapVinylShift = { settings = settings.toggleSpecialFilterFamily() }
                    )
                }
            }
        }

        // Initially vinyl record and vinyl badge are not shown
        composeRule.onNodeWithTag("now_playing_vinyl_record").assertDoesNotExist()
        composeRule.onNodeWithTag("now_playing_vinyl_effect_badge", useUnmergedTree = true).assertDoesNotExist()

        // Double-tap Zune Effect button -> shifts to Vinyl Effects & displays rotating vinyl record
        composeRule.onNodeWithTag("now_playing_zune_effect_button").performTouchInput {
            doubleClick()
        }
        composeRule.waitForIdle()
        assertTrue(settings.vinylFilter.enabled)
        assertEquals(0, settings.zuneEffectLevel)
        composeRule.onNodeWithTag("now_playing_vinyl_effect_badge", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("now_playing_vinyl_record").assertIsDisplayed()

        // Pause playback -> rotating vinyl record remains mounted and coasts cleanly
        isPlaying = false
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("now_playing_vinyl_record").assertIsDisplayed()

        // Double-tap again -> shifts back to Zune Effect and hides vinyl record
        composeRule.onNodeWithTag("now_playing_zune_effect_button").performTouchInput {
            doubleClick()
        }
        composeRule.waitForIdle()
        assertFalse(settings.vinylFilter.enabled)
        assertEquals(1, settings.zuneEffectLevel)
        composeRule.onNodeWithTag("now_playing_vinyl_record").assertDoesNotExist()
    }

    private fun generateSineStereoPcm16(
        frameCount: Int,
        sampleRate: Int,
        freqHz: Double,
        amp: Double
    ): ShortArray {
        val out = ShortArray(frameCount * 2)
        for (n in 0 until frameCount) {
            val s = (sin(2.0 * PI * freqHz * n / sampleRate) * amp * 32767.0).toInt().toShort()
            out[n * 2] = s
            out[n * 2 + 1] = s
        }
        return out
    }

    private fun processPcm16(processor: VinylWarmthAudioProcessor, samples: ShortArray): ShortArray {
        val inBuf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.nativeOrder())
        for (s in samples) inBuf.putShort(s)
        inBuf.flip()
        processor.queueInput(inBuf)
        val outBuf = processor.getOutput()
        val out = ShortArray(outBuf.remaining() / 2)
        var idx = 0
        while (outBuf.remaining() >= 2 && idx < out.size) {
            out[idx++] = outBuf.short
        }
        return out
    }

    private fun tailRms(samples: ShortArray): Double {
        val start = samples.size / 2
        var sumSq = 0.0
        for (i in start until samples.size) {
            val v = samples[i] / 32768.0
            sumSq += v * v
        }
        return sqrt(sumSq / (samples.size - start))
    }
}
