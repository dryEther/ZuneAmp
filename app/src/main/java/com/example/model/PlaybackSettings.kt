package com.example.model

import androidx.compose.runtime.Immutable

enum class AtmosphereType(
    val id: String,
    val title: String,
    val subtitle: String,
    val tag: String,
    val baseBackdropBlurDp: Float,
    val blurProfileLabel: String
) {
    NONE("none", "none", "pure music playback", "Off", 0f, "Crisp Focus"),
    RAINING("raining", "raining", "rain with dynamic lightning & thunder", "Rain", 14f, "Rain Mist Blur"),
    BEACH_SIDE("beach", "beach side", "ocean waves with tidal swell", "Beach", 10f, "Tidal Haze Blur"),
    FIREPLACE("fireplace", "fireplace", "crackling hearth with ember sparks", "Fire", 8.5f, "Hearth Bokeh Blur"),
    NIGHT_FOREST("forest", "night forest", "crickets & wind with firefly aura", "Forest", 12f, "Canopy Mist Blur")
}

/**
 * Distinct track-change visual and audio impact variations for each [AtmosphereType].
 * Ensures track transitions never feel repetitive or monotonous by rotating through
 * multi-modal acoustic and visual impact profiles on every crossfade or track change.
 */
enum class AtmosphereTransitionVariant(
    val id: String,
    val atmosphere: AtmosphereType,
    val variantIndex: Int,
    val title: String,
    val visualSummary: String,
    val audioSummary: String
) {
    NONE(
        id = "none",
        atmosphere = AtmosphereType.NONE,
        variantIndex = 0,
        title = "Pure Transition",
        visualSummary = "Clean crossfade",
        audioSummary = "Direct music transition"
    ),

    // RAINING variations
    RAIN_FORKED_THUNDERBOLT(
        id = "rain_forked_thunderbolt",
        atmosphere = AtmosphereType.RAINING,
        variantIndex = 0,
        title = "Forked Twin Thunderbolt & Squall",
        visualSummary = "Twin forked lightning bolts with wind-whipped rain squall",
        audioSummary = "Close crack thunderclap followed by rolling canyon aftershock"
    ),
    RAIN_SHEET_LIGHTNING_DELUGE(
        id = "rain_sheet_lightning_deluge",
        atmosphere = AtmosphereType.RAINING,
        variantIndex = 1,
        title = "Cloud Sheet Lightning & Deluge Surge",
        visualSummary = "Upper-canopy sheet illumination with dense downpour acceleration",
        audioSummary = "Deep sub-bass rolling thunder swell & heavy foliage rain rush"
    ),
    RAIN_STACCATO_STORM_FRONT(
        id = "rain_staccato_storm_front",
        atmosphere = AtmosphereType.RAINING,
        variantIndex = 2,
        title = "Staccato Storm Front & Gust Reversal",
        visualSummary = "Triple staccato sky flicker with sweeping wind angle shift",
        audioSummary = "Binaural cross-panned thunder shockwave & eaves patter burst"
    ),

    // BEACH_SIDE variations
    BEACH_CRESTING_BREAKER_SURGE(
        id = "beach_cresting_breaker_surge",
        atmosphere = AtmosphereType.BEACH_SIDE,
        variantIndex = 0,
        title = "Cresting Breaker Wave & Sea Spray",
        visualSummary = "High-cresting turquoise breaker wave with whitewater foam spray",
        audioSummary = "Crashing coastal breaker surge with pebble shore backwash"
    ),
    BEACH_BIOLUMINESCENT_TIDE_WASH(
        id = "beach_bioluminescent_tide_wash",
        atmosphere = AtmosphereType.BEACH_SIDE,
        variantIndex = 1,
        title = "Bioluminescent Dual Swell & Tide Wash",
        visualSummary = "Counter-rolling ocean swells with luminous cyan crest shimmer",
        audioSummary = "Wide binaural undertow wash & foaming shoreline splash"
    ),
    BEACH_SEVENTH_WAVE_UNDERTOW(
        id = "beach_seventh_wave_undertow",
        atmosphere = AtmosphereType.BEACH_SIDE,
        variantIndex = 2,
        title = "Seventh-Wave Deep Swell & Mist",
        visualSummary = "Deep rolling coastal surge with rising sea-mist droplets",
        audioSummary = "Deep low-frequency ocean swell cresting into stereo surf"
    ),

    // FIREPLACE variations
    FIRE_LOG_COLLAPSE_SPARK_SHOWER(
        id = "fire_log_collapse_spark_shower",
        atmosphere = AtmosphereType.FIREPLACE,
        variantIndex = 0,
        title = "Settling Log Collapse & Spark Shower",
        visualSummary = "Dense upward fountain of golden-white sparks & glowing embers",
        audioSummary = "Deep hardwood log settle thud with cascading resin crackle burst"
    ),
    FIRE_CHIMNEY_UPDRAFT_VORTEX(
        id = "fire_chimney_updraft_vortex",
        atmosphere = AtmosphereType.FIREPLACE,
        variantIndex = 1,
        title = "Chimney Updraft & Swirling Ember Vortex",
        visualSummary = "Helical swirling ember vortex with warm radiant hearth flare",
        audioSummary = "Turbulent chimney draft roar & stereo cedar snap flurry"
    ),
    FIRE_RESIN_POCKET_FLARE(
        id = "fire_resin_pocket_flare",
        atmosphere = AtmosphereType.FIREPLACE,
        variantIndex = 2,
        title = "Twin Resin Pocket Pop & Flame Wave",
        visualSummary = "Left/right twin ember bursts with dancing lower flame glow",
        audioSummary = "Sharp sap-pocket micro-pops & sizzling ember bed swell"
    ),

    // NIGHT_FOREST variations
    FOREST_CANOPY_GUST_FIREFLY_SWARM(
        id = "forest_canopy_gust_firefly_swarm",
        atmosphere = AtmosphereType.NIGHT_FOREST,
        variantIndex = 0,
        title = "Canopy Wind Gust & Firefly Swarm Swirl",
        visualSummary = "Synchronized wind-swept firefly vortex with emerald canopy mist",
        audioSummary = "Sweeping pine/deciduous foliage gust & binaural cricket swell"
    ),
    FOREST_MOONLIGHT_OWL_ECHO(
        id = "forest_moonlight_owl_echo",
        atmosphere = AtmosphereType.NIGHT_FOREST,
        variantIndex = 1,
        title = "Moonlit Glade & Distant Owl Echo",
        visualSummary = "Silvery-emerald canopy light beams with synchronized firefly pulse",
        audioSummary = "Echoing nocturnal owl call across stereo tree-cricket chorus"
    ),
    FOREST_BIOLUMINESCENT_GLADE_PULSE(
        id = "forest_bioluminescent_glade_pulse",
        atmosphere = AtmosphereType.NIGHT_FOREST,
        variantIndex = 2,
        title = "Bioluminescent Spore Drift & Night Breeze",
        visualSummary = "Rising golden-lime firefly drift with pulsing woodland aura",
        audioSummary = "Warm evening breeze swell, twig rustle & antiphonal crickets"
    );

    companion object {
        fun variantsFor(atmosphere: AtmosphereType): List<AtmosphereTransitionVariant> = when (atmosphere) {
            AtmosphereType.NONE -> listOf(NONE)
            AtmosphereType.RAINING -> listOf(
                RAIN_FORKED_THUNDERBOLT,
                RAIN_SHEET_LIGHTNING_DELUGE,
                RAIN_STACCATO_STORM_FRONT
            )
            AtmosphereType.BEACH_SIDE -> listOf(
                BEACH_CRESTING_BREAKER_SURGE,
                BEACH_BIOLUMINESCENT_TIDE_WASH,
                BEACH_SEVENTH_WAVE_UNDERTOW
            )
            AtmosphereType.FIREPLACE -> listOf(
                FIRE_LOG_COLLAPSE_SPARK_SHOWER,
                FIRE_CHIMNEY_UPDRAFT_VORTEX,
                FIRE_RESIN_POCKET_FLARE
            )
            AtmosphereType.NIGHT_FOREST -> listOf(
                FOREST_CANOPY_GUST_FIREFLY_SWARM,
                FOREST_MOONLIGHT_OWL_ECHO,
                FOREST_BIOLUMINESCENT_GLADE_PULSE
            )
        }

        /**
         * Selects the next randomized [AtmosphereTransitionVariant] for [atmosphere], guaranteeing
         * it never repeats [previousVariant] back-to-back so track changes always feel fresh.
         */
        fun selectNextRandomVariant(
            atmosphere: AtmosphereType,
            previousVariant: AtmosphereTransitionVariant? = null,
            random: kotlin.random.Random = kotlin.random.Random.Default
        ): AtmosphereTransitionVariant {
            val candidates = variantsFor(atmosphere)
            if (candidates.size <= 1) return candidates.firstOrNull() ?: NONE
            val filtered = if (previousVariant != null && previousVariant.atmosphere == atmosphere) {
                candidates.filter { it != previousVariant }.ifEmpty { candidates }
            } else {
                candidates
            }
            return filtered[random.nextInt(filtered.size)]
        }
    }
}

/**
 * Computed real-time mix parameters coupling the background atmosphere with active crossfade settings
 * and non-monotonous stochastic pattern modulation.
 */
@Immutable
data class CrossfadeAtmosphereMixProfile(
    val effectiveMasterGain: Float,
    val primaryDeckLeftGain: Float,
    val primaryDeckRightGain: Float,
    val secondaryDeckLeftGain: Float,
    val secondaryDeckRightGain: Float,
    val crossfadeBridgeBoost: Float,
    val musicDuckingCompensation: Float,
    val stereoWidthFactor: Float,
    val foleyImpactGain: Float
)

enum class ProgressBarStyle(
    val id: String,
    val title: String,
    val subtitle: String,
    val shortLabel: String
) {
    SIMPLE(
        id = "simple",
        title = "Simple Bar",
        subtitle = "Clean linear scrub bar with smooth glowing playhead",
        shortLabel = "Simple"
    ),
    WAVY(
        id = "wavy",
        title = "Wavy Bar",
        subtitle = "Pixel-style animated sinusoidal wave that flows while playing",
        shortLabel = "Pixel Wavy"
    ),
    FREQUENCY_DIAGRAM(
        id = "frequency_diagram",
        title = "Pitch & Frequency",
        subtitle = "Plexamp-style acoustic pitch & frequency waveform diagram",
        shortLabel = "Pitch / Freq"
    )
}

enum class DjMode(
    val id: String,
    val title: String,
    val shortLabel: String,
    val subtitle: String
) {
    OFF(
        id = "off",
        title = "DJ Off",
        shortLabel = "DJ OFF",
        subtitle = "Standard queue playback without Guest DJ intervention"
    ),
    DJ_STRETCH(
        id = "stretch",
        title = "DJ Stretch",
        shortLabel = "DJ STRETCH",
        subtitle = "Sonic bridge: inserts & sequences tracks for smooth transitions between songs"
    ),
    DJ_GEMINI(
        id = "gemini",
        title = "DJ Gemini",
        shortLabel = "DJ GEMINI",
        subtitle = "Same-artist two-fers: follows each song with another track by the same artist"
    ),
    DJ_FREEZE(
        id = "freeze",
        title = "DJ Freeze",
        shortLabel = "DJ FREEZE",
        subtitle = "Vibe lock: freezes the current track's sonic mood & genre pocket"
    ),
    DJ_TWOFER(
        id = "twofer",
        title = "DJ Twofer",
        shortLabel = "DJ TWOFER",
        subtitle = "Version hunter: pairs songs with covers, live/remix takes, or title matches"
    ),
    DJ_DOPPELGANGER(
        id = "doppelganger",
        title = "DJ Doppelgänger",
        shortLabel = "DOPPELGÄNGER",
        subtitle = "Sonic twin: follows each song with a track by a sonically similar artist"
    ),
    DJ_GROUPIE(
        id = "groupie",
        title = "DJ Groupie",
        shortLabel = "DJ GROUPIE",
        subtitle = "Artist mini-set: digs into 3-track blocks from each artist's catalog"
    ),
    DJ_CONTEMPO(
        id = "contempo",
        title = "DJ Contempo",
        shortLabel = "DJ CONTEMPO",
        subtitle = "Time machine: plays tracks released in the same era (±5 years) as the current song"
    ),
    DJ_CRATE_DIGGER(
        id = "crate_digger",
        title = "DJ Crate Digger",
        shortLabel = "DEEP CUTS",
        subtitle = "Crate digger: surfaces unplayed B-sides, album deep cuts & dormant gems"
    );

    companion object {
        /** Alias for backwards compatibility with Two-Fer artist blocks. */
        val DJ_TWINS: DjMode = DJ_GEMINI

        fun fromId(id: String): DjMode {
            if (id.equals("twins", ignoreCase = true)) return DJ_GEMINI
            return entries.find { it.id.equals(id, ignoreCase = true) } ?: OFF
        }
    }
}

@Immutable
data class OpenAiProviderConfig(
    val enabled: Boolean = false,
    val providerLabel: String = "OpenAI Compatible",
    val apiBaseUrl: String = "https://api.openai.com/v1",
    val apiKey: String = "",
    val model: String = "gpt-4o-mini"
) {
    fun isReadyForRequests(): Boolean {
        val trimmedUrl = apiBaseUrl.trim()
        if (!enabled || trimmedUrl.isBlank() || model.trim().isBlank()) return false
        val isLocalEndpoint = trimmedUrl.contains("://localhost", ignoreCase = true) ||
            trimmedUrl.contains("://127.0.0.1") ||
            trimmedUrl.contains("://10.") ||
            trimmedUrl.contains("://192.168.")
        return isLocalEndpoint || apiKey.trim().isNotEmpty()
    }
}

@Immutable
data class PlaybackSettings(
    val crossfadeEnabled: Boolean = true,
    val crossfadeDurationSeconds: Int = 6, // 2s, 4s, 6s, 8s, 10s, 12s
    val selectedAtmosphere: AtmosphereType = AtmosphereType.NONE,
    val atmosphereVolume: Float = 0.35f,
    val dynamicEffectsEnabled: Boolean = true,
    val dynamicBackdropBlurEnabled: Boolean = true,
    val backdropBlurScale: Float = 1.0f, // 0.25f .. 2.0f multiplier
    val shuffleEnabled: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val smartShuffleEnabled: Boolean = true,
    val djMode: DjMode = DjMode.OFF,
    val notificationPlayerEnabled: Boolean = true,
    val lockScreenInfoEnabled: Boolean = true,
    val keepScreenOnNowPlaying: Boolean = false,
    val watchControlEnabled: Boolean = true,
    val bitPerfectStreamingEnabled: Boolean = false,
    val adaptiveAudioStreamingEnabled: Boolean = true,
    val alwaysTranscodeOnMobileData: Boolean = true,
    val mobileDataMaxBitrateKbps: Int = 128, // 64, 96, 128, 192, 256 kbps Ogg Opus on cellular
    val usbDacSupportEnabled: Boolean = true,
    val usbDacAutoBitPerfect: Boolean = true,
    val usbDacUnplugAutoPause: Boolean = true,
    val progressBarStyle: ProgressBarStyle = ProgressBarStyle.SIMPLE,
    val openAiProvider: OpenAiProviderConfig = OpenAiProviderConfig()
) {
    /**
     * Returns true when Bit-Perfect Streaming is explicitly enabled or when USB DAC Support
     * with Auto Bit-Perfect is enabled and an external USB DAC is connected.
     */
    fun isEffectiveBitPerfect(isUsbDacConnected: Boolean = false): Boolean {
        return bitPerfectStreamingEnabled || (usbDacSupportEnabled && usbDacAutoBitPerfect && isUsbDacConnected)
    }

    /**
     * Mixes the background atmosphere with the user's crossfade settings and stochastic pattern state:
     * - During steady playback, applies subtle organic ducking so vocals/instruments remain clear while
     *   stochastic Deck A / Deck B cross-modulation and binaural stereo drift prevent monotony.
     * - During a track crossfade or track-change transition, swells the atmosphere bed in inverse
     *   proportion to the music crossfade dip, scaling stereo width and swell depth by [crossfadeDurationSeconds]
     *   so the atmosphere bridges the gap between outgoing and incoming songs.
     */
    fun computeCrossfadeAtmosphereMix(
        isTransitioning: Boolean = false,
        crossfadeProgress: Float = 0f,
        isIncomingTrackFadeIn: Boolean = false,
        stochasticIntensityMultiplier: Float = 1.0f,
        stochasticDeckBalance: Float = 0.38f, // 0.0 = mostly Deck A, 1.0 = mostly Deck B
        stochasticStereoPan: Float = 0.0f // -1.0 = left bias, +1.0 = right bias
    ): CrossfadeAtmosphereMixProfile {
        if (selectedAtmosphere == AtmosphereType.NONE || atmosphereVolume <= 0.001f) {
            return CrossfadeAtmosphereMixProfile(0f, 0f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)
        }

        val baseVol = atmosphereVolume.coerceIn(0f, 1f)
        val safeProgress = crossfadeProgress.coerceIn(0f, 1f)
        val safeDurationSec = crossfadeDurationSeconds.coerceIn(2, 12)
        // Longer crossfades (e.g. 8-12s) allow a deeper, wider cinematic ambient bridge swell
        val durationDepthFactor = 0.82f + ((safeDurationSec - 2).toFloat() / 10f) * 0.43f // 0.82f .. 1.25f

        val bridgeBoost: Float
        val musicDuckComp: Float
        if (isTransitioning) {
            if (crossfadeEnabled) {
                val bellCurve = kotlin.math.sin(safeProgress * Math.PI).toFloat().coerceIn(0f, 1f)
                val envelope = if (isIncomingTrackFadeIn) {
                    // Incoming track fading in (progress 0 -> 1): smoothly settle from peak swell back to bed
                    (1f - safeProgress * 0.85f).coerceIn(0.15f, 1f)
                } else {
                    // Outgoing track fading out: swell up with crossfade progress + bell crest
                    (0.35f + 0.65f * maxOf(safeProgress, bellCurve)).coerceIn(0f, 1f)
                }
                bridgeBoost = (0.42f * durationDepthFactor * envelope).coerceIn(0f, 0.65f)
                musicDuckComp = 1.0f + bridgeBoost
            } else {
                // Crossfade disabled: short natural track-boundary bloom so track changes still feel cohesive
                val pulse = kotlin.math.sin(safeProgress * Math.PI).toFloat().coerceIn(0f, 1f)
                bridgeBoost = 0.22f * maxOf(pulse, 0.5f)
                musicDuckComp = 1.0f + bridgeBoost
            }
        } else {
            bridgeBoost = 0f
            // When crossfade is enabled, steady-state music sits slightly ducked so crossfade swell has headroom
            musicDuckComp = if (crossfadeEnabled) 0.90f else 0.95f
        }

        val clampedIntensity = stochasticIntensityMultiplier.coerceIn(0.68f, 1.28f)
        val effectiveMaster = (baseVol * musicDuckComp * clampedIntensity).coerceIn(0.02f, 1.0f)

        // During crossfade transitions, bring secondary detail deck forward and widen stereo image
        val balance = (stochasticDeckBalance + bridgeBoost * 0.35f).coerceIn(0.18f, 0.82f)
        val primaryWeight = (1.08f - balance * 0.48f).coerceIn(0.52f, 1.05f)
        val secondaryWeight = (0.42f + balance * 0.62f).coerceIn(0.35f, 1.02f)

        val stereoWidth = (1.0f + bridgeBoost * 0.55f).coerceIn(1.0f, 1.40f)
        val pan = (stochasticStereoPan * stereoWidth).coerceIn(-0.48f, 0.48f)

        // Deck A and Deck B pan in complementary counter-phase for 3D binaural width
        val deckALeft = (effectiveMaster * primaryWeight * (0.94f - pan * 0.28f)).coerceIn(0f, 1f)
        val deckARight = (effectiveMaster * primaryWeight * (0.90f + pan * 0.28f)).coerceIn(0f, 1f)
        val deckBLeft = (effectiveMaster * secondaryWeight * (0.78f + pan * 0.32f)).coerceIn(0f, 1f)
        val deckBRight = (effectiveMaster * secondaryWeight * (0.82f - pan * 0.32f)).coerceIn(0f, 1f)

        val foleyImpact = (baseVol * (0.88f + bridgeBoost * 0.60f) * durationDepthFactor).coerceIn(0.12f, 1.0f)

        return CrossfadeAtmosphereMixProfile(
            effectiveMasterGain = effectiveMaster,
            primaryDeckLeftGain = deckALeft,
            primaryDeckRightGain = deckARight,
            secondaryDeckLeftGain = deckBLeft,
            secondaryDeckRightGain = deckBRight,
            crossfadeBridgeBoost = bridgeBoost,
            musicDuckingCompensation = musicDuckComp,
            stereoWidthFactor = stereoWidth,
            foleyImpactGain = foleyImpact
        )
    }

    /**
     * Computes the dynamic Gaussian blur radius (in dp) for artist backdrops based on
     * the active [selectedAtmosphere], [atmosphereVolume], [isTransitioning] state,
     * presentation [modeBlurBonusDp], and continuous ambient [wavePhase] (-1f..1f).
     */
    fun computeTargetBackdropBlurDp(
        isTransitioning: Boolean = false,
        modeBlurBonusDp: Float = 0f,
        wavePhase: Float = 0f
    ): Float {
        if (!dynamicBackdropBlurEnabled) {
            return modeBlurBonusDp.coerceIn(0f, 36f)
        }

        val clampedPhase = wavePhase.coerceIn(-1f, 1f)
        val volumeFactor = (0.65f + (atmosphereVolume.coerceIn(0f, 1f) * 0.70f))
        val scale = backdropBlurScale.coerceIn(0.25f, 2.0f)
        val xfadeScale = if (crossfadeEnabled) {
            0.85f + (crossfadeDurationSeconds.coerceIn(2, 12) / 12f) * 0.35f
        } else {
            0.80f
        }

        val atmosphereBlur = when (selectedAtmosphere) {
            AtmosphereType.NONE -> {
                val transitionPulse = if (isTransitioning && crossfadeEnabled) 3.5f * xfadeScale else 0f
                transitionPulse * scale
            }
            AtmosphereType.RAINING -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val ripple = clampedPhase * 2.5f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 6.5f * xfadeScale else 0f
                (base + ripple + transitionSurge) * scale
            }
            AtmosphereType.BEACH_SIDE -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val swell = clampedPhase * 3.5f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 5.0f * xfadeScale else 0f
                (base + swell + transitionSurge) * scale
            }
            AtmosphereType.FIREPLACE -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val shimmer = clampedPhase * 2.0f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 4.5f * xfadeScale else 0f
                (base + shimmer + transitionSurge) * scale
            }
            AtmosphereType.NIGHT_FOREST -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val mist = clampedPhase * 2.8f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 5.5f * xfadeScale else 0f
                (base + mist + transitionSurge) * scale
            }
        }

        return (atmosphereBlur + modeBlurBonusDp).coerceIn(0f, 36f)
    }
}
