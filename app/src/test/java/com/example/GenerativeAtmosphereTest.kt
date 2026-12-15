package com.example

import com.example.data.player.GenerativeAtmosphereFactory
import com.example.data.player.GenerativeBeachSynthesizer
import com.example.data.player.GenerativeRainSynthesizer
import com.example.model.AppSkinMode
import com.example.model.AtmosphereType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sqrt

class GenerativeAtmosphereTest {

    @Test
    fun classicAtmospheresExcludeFireAndForestAndMigrateLegacySelections() {
        val classic = AtmosphereType.entriesForSkin(AppSkinMode.ZUNE_CLASSIC)
        assertEquals(
            listOf(AtmosphereType.NONE, AtmosphereType.RAINING, AtmosphereType.BEACH_SIDE),
            classic
        )
        assertFalse(classic.contains(AtmosphereType.FIREPLACE))
        assertFalse(classic.contains(AtmosphereType.NIGHT_FOREST))

        // Legacy persisted Fire/Forest values safely migrate to NONE in Zune Classic
        assertEquals(AtmosphereType.NONE, AtmosphereType.FIREPLACE.mapToSkin(AppSkinMode.ZUNE_CLASSIC))
        assertEquals(AtmosphereType.NONE, AtmosphereType.NIGHT_FOREST.mapToSkin(AppSkinMode.ZUNE_CLASSIC))

        // Rain & Beach use the real-time live generative synthesizer
        assertTrue(AtmosphereType.RAINING.usesLiveGenerativeEngine)
        assertTrue(AtmosphereType.BEACH_SIDE.usesLiveGenerativeEngine)
        assertNotNull(GenerativeAtmosphereFactory.create(AtmosphereType.RAINING, seed = 101L))
        assertNotNull(GenerativeAtmosphereFactory.create(AtmosphereType.BEACH_SIDE, seed = 202L))
        assertNull(GenerativeAtmosphereFactory.create(AtmosphereType.NONE, seed = 303L))
    }

    @Test
    fun generativeRainSynthesizerVariesIntensityOverTimeAndTriggersRandomLightning() {
        val sampleRate = 22050 // Faster simulation rate while exercising full DSP physics
        val blockSize = 1024
        val rain = GenerativeRainSynthesizer(sampleRate = sampleRate, seed = 777123L)
        val left = FloatArray(blockSize)
        val right = FloatArray(blockSize)

        var minIntensity = 1.0f
        var maxIntensity = 0.0f
        var peakAbs = 0f
        var sumSq = 0.0
        var sumDiffLR = 0.0
        var totalSamples = 0L
        var maxFlashNonce = 0
        val seenPhases = mutableSetOf<String>()

        // Simulate ~140 seconds of living rainstorm (~3000 blocks @ 22.05kHz)
        var firstBlockSum = 0.0
        var secondBlockSum = 0.0
        for (b in 0 until 3000) {
            val tel = rain.renderBlock(left, right, blockSize)
            if (tel.normalizedIntensity < minIntensity) minIntensity = tel.normalizedIntensity
            if (tel.normalizedIntensity > maxIntensity) maxIntensity = tel.normalizedIntensity
            if (tel.lightningFlashNonce > maxFlashNonce) maxFlashNonce = tel.lightningFlashNonce
            seenPhases.add(tel.phaseLabel)

            var blockSum = 0.0
            for (i in 0 until blockSize) {
                val l = left[i]
                val r = right[i]
                assertTrue("Rain left sample must be finite", l.isFinite())
                assertTrue("Rain right sample must be finite", r.isFinite())
                val a = maxOf(abs(l), abs(r))
                if (a > peakAbs) peakAbs = a
                sumSq += (l * l + r * r) * 0.5
                sumDiffLR += abs(l - r)
                blockSum += abs(l)
                totalSamples++
            }
            if (b == 5) firstBlockSum = blockSum
            if (b == 6) secondBlockSum = blockSum
        }

        val rms = sqrt(sumSq / totalSamples).toFloat()
        assertTrue("Rain RMS should be audible and musical (was $rms)", rms in 0.02f..0.45f)
        assertTrue("Rain peak must never clip (was $peakAbs)", peakAbs <= 0.96f)
        assertTrue("Rain L and R channels must be genuinely stereo-decorrelated", sumDiffLR / totalSamples > 0.01)
        assertTrue("Consecutive rain blocks should never be identical", abs(firstBlockSum - secondBlockSum) > 1e-4)
        assertTrue(
            "Rainstorm should transition across multiple dynamic weather phases (seen: $seenPhases)",
            seenPhases.size >= 3
        )
        assertTrue(
            "Rain intensity should organically swell & ease (range: $minIntensity .. $maxIntensity)",
            (maxIntensity - minIntensity) >= 0.25f
        )
        assertTrue(
            "Random lightning should naturally occur during an extended storm (count=$maxFlashNonce)",
            maxFlashNonce >= 1
        )
    }

    @Test
    fun generativeRainOnDemandLightningEmitsImmediateFlashThenThunder() {
        val sampleRate = 22050
        val blockSize = 1024
        val rain = GenerativeRainSynthesizer(sampleRate = sampleRate, seed = 4242L)
        val left = FloatArray(blockSize)
        val right = FloatArray(blockSize)

        val beforeNonce = rain.snapshotTelemetry().lightningFlashNonce
        rain.triggerOrganicHighlight(strong = true)
        val afterTriggerTel = rain.renderBlock(left, right, blockSize)

        assertEquals(beforeNonce + 1, afterTriggerTel.lightningFlashNonce)
        assertTrue(afterTriggerTel.lightningFlashStrength > 0.5f)

        // Advance 4 seconds so speed-of-sound delayed rolling thunder arrives cleanly without clipping
        var maxPeak = 0f
        for (b in 0 until 90) {
            rain.renderBlock(left, right, blockSize)
            for (i in 0 until blockSize) {
                val a = maxOf(abs(left[i]), abs(right[i]))
                if (a > maxPeak) maxPeak = a
                assertTrue(left[i].isFinite() && right[i].isFinite())
            }
        }
        assertTrue("Thunder must stay within headroom (peak=$maxPeak)", maxPeak <= 0.96f)
        assertTrue("Thunder should produce substantial dynamic energy", maxPeak >= 0.12f)
    }

    @Test
    fun generativeBeachSynthesizerProducesDynamicNonRepeatingWaveSets() {
        val sampleRate = 22050
        val blockSize = 1024
        val beach = GenerativeBeachSynthesizer(sampleRate = sampleRate, seed = 998877L)
        val left = FloatArray(blockSize)
        val right = FloatArray(blockSize)

        var peakAbs = 0f
        var sumSq = 0.0
        var sumDiffLR = 0.0
        var totalSamples = 0L
        var minWaveCrest = 1.0f
        var maxWaveCrest = 0.0f
        var minBlockRms = 1.0f
        var maxBlockRms = 0.0f
        val seenPhases = mutableSetOf<String>()

        // Simulate ~90 seconds of living coastal surf
        for (b in 0 until 1950) {
            val tel = beach.renderBlock(left, right, blockSize)
            seenPhases.add(tel.phaseLabel)
            if (tel.waveCrestEnergy < minWaveCrest) minWaveCrest = tel.waveCrestEnergy
            if (tel.waveCrestEnergy > maxWaveCrest) maxWaveCrest = tel.waveCrestEnergy

            var bSq = 0.0
            for (i in 0 until blockSize) {
                val l = left[i]
                val r = right[i]
                assertTrue("Beach left sample must be finite", l.isFinite())
                assertTrue("Beach right sample must be finite", r.isFinite())
                val a = maxOf(abs(l), abs(r))
                if (a > peakAbs) peakAbs = a
                val sq = (l * l + r * r) * 0.5
                sumSq += sq
                bSq += sq
                sumDiffLR += abs(l - r)
                totalSamples++
            }
            val bRms = sqrt(bSq / blockSize).toFloat()
            if (bRms < minBlockRms) minBlockRms = bRms
            if (bRms > maxBlockRms) maxBlockRms = bRms
        }

        val overallRms = sqrt(sumSq / totalSamples).toFloat()
        assertTrue("Beach RMS should be warm and musical (was $overallRms)", overallRms in 0.02f..0.45f)
        assertTrue("Beach peak must never clip (was $peakAbs)", peakAbs <= 0.96f)
        assertTrue("Beach stereo field must be decorrelated", sumDiffLR / totalSamples > 0.01)
        assertTrue(
            "Ocean surf should exhibit clear rolling wave crests and calmer troughs (crest range: $minWaveCrest .. $maxWaveCrest)",
            (maxWaveCrest - minWaveCrest) >= 0.30f
        )
        assertTrue(
            "Ocean surf energy should rise and recede organically (block RMS $minBlockRms .. $maxBlockRms)",
            maxBlockRms > minBlockRms * 1.4f
        )
        assertTrue("Beach tide engine should evolve across multiple coastal phases (seen: $seenPhases)", seenPhases.size >= 2)

        // On-demand wave set trigger
        val label = beach.triggerOrganicHighlight(strong = true)
        assertTrue(label.contains("Wave", ignoreCase = true))
        val triggeredTel = beach.renderBlock(left, right, blockSize)
        assertEquals("Seventh-Wave Breaker Set", triggeredTel.phaseLabel)
    }
}
