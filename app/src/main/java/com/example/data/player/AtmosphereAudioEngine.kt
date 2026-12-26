package com.example.data.player

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.audiofx.Virtualizer
import android.util.Log
import com.example.model.AtmosphereTransitionVariant
import com.example.model.AtmosphereType
import com.example.model.CrossfadeAtmosphereMixProfile
import com.example.model.PlaybackSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import kotlin.random.Random

/**
 * Snapshot of the stochastic non-monotonous pattern modulator at a given step.
 */
data class AtmosphereStochasticPatternStep(
    val patternLabel: String,
    val intensityMultiplier: Float,
    val deckBalance: Float,
    val stereoPan: Float,
    val holdDurationMs: Long
)

/**
 * Snapshot of the multi-layer Atmosphere Loop & Foley Effect Engine state for UI telemetry.
 */
data class AtmosphereEngineSnapshot(
    val activeAtmosphere: AtmosphereType = AtmosphereType.NONE,
    val isPlaying: Boolean = false,
    val isCollectingPacks: Boolean = false,
    val isGenerativeLiveEngine: Boolean = false,
    val activePackName: String = "None",
    val activeSourceQualityLabel: String = "44.1 kHz / 16-Bit Live Generative Acoustic Engine",
    val primaryLoopTitle: String = "Off",
    val secondaryLoopTitle: String = "Off",
    val primaryEffectTitle: String = "Off",
    val secondaryEffectTitle: String = "Off",
    val lastTriggeredEffectLabel: String = "Ready",
    val activePatternLabel: String = "Organic Drift",
    val activeWeatherIntensity: Float = 0.55f,
    val liveLightningFlashNonce: Int = 0,
    val liveLightningFlashStrength: Float = 0f,
    val liveWaveCrestEnergy: Float = 0f,
    val lastTransitionVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE,
    val transitionVariationCount: Int = 0,
    val crossfadeMixBoost: Float = 0f,
    val packStatuses: Map<AtmosphereType, AtmospherePackStatus> = emptyMap()
)

/**
 * Dual-Deck Gapless Loop & Multi-Voice Foley Atmosphere Audio Engine:
 *
 * 1. **Crossfade-Coupled Mixing**:
 *    Dynamically mixes the background atmosphere with the user's crossfade settings
 *    (`crossfadeEnabled`, `crossfadeDurationSeconds`, `crossfadeProgress`, `isTransitioning`),
 *    swelling the ambient bed and binaural stereo width across track transitions to bridge songs
 *    and ducking gently as incoming vocals/instruments enter.
 * 2. **Stochastic Non-Monotonous Pattern Modulator**:
 *    Continuously varies L/R binaural panning, Deck A vs. Deck B cross-layer balance,
 *    gust/lull intensity envelopes, and multi-stage Foley micro-events so the atmosphere
 *    never sounds like a static repeating loop.
 * 3. **Track-Change Impact Variations**:
 *    Rotates through 3 distinct acoustic/visual impact profiles per atmosphere (`AtmosphereTransitionVariant`)
 *    with layered primary/secondary/tertiary Foley choreography on every track change.
 */
class AtmosphereAudioEngine(private val context: Context? = null) {

    private val engineScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val packRepository: AtmosphereSoundPackRepository? =
        context?.applicationContext?.let { AtmosphereSoundPackRepository(it) }

    private val deckLock = Any()

    @Volatile
    private var deckAPrimary: MediaPlayer? = null
    @Volatile
    private var deckBSecondary: MediaPlayer? = null
    @Volatile
    private var deckAVirtualizer: Virtualizer? = null
    @Volatile
    private var deckBVirtualizer: Virtualizer? = null
    @Volatile
    private var oneShotEffectPlayer: MediaPlayer? = null
    @Volatile
    private var secondaryEffectPlayer: MediaPlayer? = null
    private var soundPool: SoundPool? = null
    private val loadedSoundIds = mutableMapOf<String, Int>()
    private val readySoundIds = mutableSetOf<Int>()

    private var organicMicroEventsJob: Job? = null
    private var stochasticPatternJob: Job? = null
    private var crossfadeSwellJob: Job? = null
    private var loopPrepareJob: Job? = null
    private var generativeStreamJob: Job? = null

    @Volatile
    private var activeGenerativeSynth: LiveAtmosphereSynthesizer? = null

    @Volatile
    private var activeAudioTrack: AudioTrack? = null

    @Volatile
    private var currentAtmosphere: AtmosphereType = AtmosphereType.NONE

    @Volatile
    private var masterVolume: Float = 0.35f

    @Volatile
    private var crossfadeEnabled: Boolean = true

    @Volatile
    private var crossfadeDurationSeconds: Int = 6

    @Volatile
    private var isCrossfadeTransitioning: Boolean = false

    @Volatile
    private var currentCrossfadeProgress: Float = 0f

    @Volatile
    private var isIncomingTrackFadeIn: Boolean = false

    @Volatile
    private var stochasticIntensity: Float = 1.0f

    @Volatile
    private var stochasticDeckBalance: Float = 0.38f

    @Volatile
    private var stochasticStereoPan: Float = 0.0f

    @Volatile
    private var lastSelectedVariant: AtmosphereTransitionVariant = AtmosphereTransitionVariant.NONE

    @Volatile
    private var lastPatternIndex: Int = -1

    private val _snapshot = MutableStateFlow(AtmosphereEngineSnapshot())
    val snapshot: StateFlow<AtmosphereEngineSnapshot> = _snapshot.asStateFlow()

    private val audioAttributes: AudioAttributes? = try {
        AudioAttributes.Builder()
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .build()
    } catch (_: Exception) {
        null
    }

    companion object {
        private val PATTERN_LABELS: Map<AtmosphereType, List<String>> = mapOf(
            AtmosphereType.RAINING to listOf(
                "Canopy Squall & Eaves Drift",
                "Gentle Steady Foliage Rain",
                "Wind-Swept Downpour Surge",
                "Binaural Rooftop Droplet Patter"
            ),
            AtmosphereType.BEACH_SIDE to listOf(
                "Rolling Seventh-Wave Swell",
                "Gentle Pebble Shore Undertow",
                "Wide Coastal Surf & Spray",
                "Binaural Tidal Breeze Wash"
            ),
            AtmosphereType.MIDNIGHT_VINYL to listOf(
                "33⅓ RPM Velvet Platter & Room Tone",
                "Warm Tube Preamp & Distant Needle Bed",
                "Late-Night Groove Flutter & Dust Motes",
                "Stylus Needle-Drop & Turntable Breath"
            ),
            AtmosphereType.FIREPLACE to listOf(
                "Resin Pocket Crackle Flurry",
                "Deep Glowing Cedar Coals",
                "Warm Hearth Convection Swell",
                "Splitting Hardwood & Sap Sizzle"
            ),
            AtmosphereType.NIGHT_FOREST to listOf(
                "Antiphonal Tree-Cricket Chorus",
                "Pine Canopy Night Breeze",
                "Distant Glade & Foliage Rustle",
                "Nocturnal Woodland Air Swell"
            ),
            AtmosphereType.CORIOLIS_SPICE_STORM to listOf(
                "Open Bleed Silica Gale & Spice Drift",
                "Triboelectric Sand Static Discharge",
                "Hagga Basin Leeward Dune Shear",
                "High-Velocity Coriolis Dust Wall"
            ),
            AtmosphereType.SIETCH_WATER_CAVERN to listOf(
                "Deep Basalt Cistern Ring & Ripple",
                "Subterranean Windtrap Condenser Hum",
                "Sacred Qanat Water Echo & Drip",
                "Stillsuit Catchpocket Acoustic Resonance"
            ),
            AtmosphereType.THUMPER_SHAI_HULUD to listOf(
                "Rhythmic Clockwork Thumper Piston",
                "32Hz Sub-Bass Sandworm Seismic Tremor",
                "Cascading Erg Slip-Face Sand Avalanche",
                "Maker Approach Electrostatic Hiss"
            ),
            AtmosphereType.ORNITHOPTER_COCKPIT to listOf(
                "Articulated Dragonfly Wing Beat",
                "Holtzman Field Phase-Locked Harmonic",
                "Armored Plasteel Canopy Dust Shear",
                "Imperial Avionics Rangefinder Telemetry"
            )
        )

        /**
         * Generates the next non-repeating stochastic pattern step for [atmosphere] so
         * ambient playback continuously evolves in intensity, deck balance, and stereo pan.
         */
        fun generateNextStochasticPatternStep(
            atmosphere: AtmosphereType,
            previousPatternIndex: Int = -1,
            random: Random = Random.Default
        ): Pair<Int, AtmosphereStochasticPatternStep> {
            val labels = PATTERN_LABELS[atmosphere] ?: listOf("Organic Ambient Drift")
            val candidates = labels.indices.filter { it != previousPatternIndex }.ifEmpty { labels.indices.toList() }
            val chosenIdx = candidates[random.nextInt(candidates.size)]
            val label = labels[chosenIdx]

            val intensity = when (chosenIdx % 4) {
                0 -> 1.06f + random.nextFloat() * 0.18f // Energetic gust / flurry (1.06 .. 1.24)
                1 -> 0.74f + random.nextFloat() * 0.14f // Calm lull / intimate bed (0.74 .. 0.88)
                2 -> 0.96f + random.nextFloat() * 0.20f // Swelling wave / draft (0.96 .. 1.16)
                else -> 0.84f + random.nextFloat() * 0.18f // Spatial detail focus (0.84 .. 1.02)
            }
            val deckBalance = when (chosenIdx % 4) {
                0 -> 0.22f + random.nextFloat() * 0.22f // Emphasize Primary Deck A
                1 -> 0.54f + random.nextFloat() * 0.26f // Emphasize Secondary Detail Deck B
                2 -> 0.36f + random.nextFloat() * 0.28f // Balanced dual-deck blend
                else -> 0.48f + random.nextFloat() * 0.30f // Secondary binaural foreground
            }
            val stereoPan = (random.nextFloat() * 1.10f - 0.55f).coerceIn(-0.55f, 0.55f)
            val holdMs = random.nextLong(2_800L, 6_400L)

            return chosenIdx to AtmosphereStochasticPatternStep(
                patternLabel = label,
                intensityMultiplier = intensity,
                deckBalance = deckBalance,
                stereoPan = stereoPan,
                holdDurationMs = holdMs
            )
        }
    }

    init {
        initSoundPool()
        if (packRepository != null) {
            _snapshot.value = _snapshot.value.copy(
                packStatuses = packRepository.queryAllPackStatuses()
            )
        }
    }

    private fun initSoundPool() {
        val attrs = audioAttributes ?: return
        try {
            val sp = SoundPool.Builder()
                .setMaxStreams(3)
                .setAudioAttributes(attrs)
                .build()
            sp.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    synchronized(readySoundIds) {
                        readySoundIds.add(sampleId)
                    }
                }
            }
            soundPool = sp
        } catch (e: Exception) {
            try {
                Log.w("AtmosphereAudioEngine", "SoundPool initialization skipped in current environment", e)
            } catch (_: Exception) {}
        }
    }

    /**
     * Synchronizes user crossfade settings (`crossfadeEnabled`, `crossfadeDurationSeconds`) with
     * the atmosphere mixer so ambient levels and transition swells adapt to the crossfade profile.
     */
    fun syncCrossfadeConfiguration(
        enabled: Boolean,
        durationSeconds: Int
    ) {
        crossfadeEnabled = enabled
        crossfadeDurationSeconds = durationSeconds.coerceIn(2, 12)
        if (currentAtmosphere != AtmosphereType.NONE && masterVolume > 0.001f) {
            applyCurrentMixToDecks()
        }
    }

    /**
     * Updates the real-time crossfade transition envelope from `MusicPlayerManager` so the
     * atmosphere swells during the outgoing track fade-out and settles smoothly during incoming fade-in.
     */
    fun updateCrossfadeMixEnvelope(
        isTransitioning: Boolean,
        crossfadeProgress: Float,
        isIncomingFadeIn: Boolean = false
    ) {
        val changed = (isCrossfadeTransitioning != isTransitioning) ||
            (kotlin.math.abs(currentCrossfadeProgress - crossfadeProgress) >= 0.02f) ||
            (isIncomingTrackFadeIn != isIncomingFadeIn)
        isCrossfadeTransitioning = isTransitioning
        currentCrossfadeProgress = crossfadeProgress.coerceIn(0f, 1f)
        isIncomingTrackFadeIn = isIncomingFadeIn
        if (changed && currentAtmosphere != AtmosphereType.NONE && masterVolume > 0.001f) {
            val profile = applyCurrentMixToDecks()
            _snapshot.value = _snapshot.value.copy(
                crossfadeMixBoost = profile.crossfadeBridgeBoost
            )
        }
    }

    /**
     * Computes the active [CrossfadeAtmosphereMixProfile] for the current engine state.
     */
    fun computeCurrentMixProfile(): CrossfadeAtmosphereMixProfile {
        val syntheticSettings = PlaybackSettings(
            crossfadeEnabled = crossfadeEnabled,
            crossfadeDurationSeconds = crossfadeDurationSeconds,
            selectedAtmosphere = currentAtmosphere,
            atmosphereVolume = masterVolume
        )
        return syntheticSettings.computeCrossfadeAtmosphereMix(
            isTransitioning = isCrossfadeTransitioning,
            crossfadeProgress = currentCrossfadeProgress,
            isIncomingTrackFadeIn = isIncomingTrackFadeIn,
            stochasticIntensityMultiplier = stochasticIntensity,
            stochasticDeckBalance = stochasticDeckBalance,
            stochasticStereoPan = stochasticStereoPan
        )
    }

    /**
     * Triggers an on-demand collection/refresh of all studio field-recording `.ogg` loops & Foley effects,
     * and reloads the active dual-deck loops if an atmosphere is currently playing.
     */
    fun collectStudioSoundPacks(forceRefresh: Boolean = false) {
        val repo = packRepository ?: return
        engineScope.launch {
            _snapshot.value = _snapshot.value.copy(isCollectingPacks = true)
            val statuses = repo.collectStudioSoundPacks(forceRefresh = forceRefresh)
            val activeAtm = currentAtmosphere
            val resolved = if (activeAtm != AtmosphereType.NONE) {
                repo.ensureResolvedAudioFiles(activeAtm)
            } else null

            _snapshot.value = _snapshot.value.copy(
                isCollectingPacks = false,
                packStatuses = statuses,
                activeSourceQualityLabel = resolved?.sourceQualityLabel
                    ?: _snapshot.value.activeSourceQualityLabel
            )

            if (activeAtm != AtmosphereType.NONE && _snapshot.value.isPlaying) {
                startDualDeckLoops(activeAtm)
            }
        }
    }

    /**
     * Updates the active atmosphere type and master volume.
     */
    fun setAtmosphere(atmosphere: AtmosphereType, volume: Float = masterVolume) {
        masterVolume = volume.coerceIn(0.0f, 1.0f)
        val previous = currentAtmosphere
        currentAtmosphere = atmosphere

        if (atmosphere == AtmosphereType.NONE || masterVolume <= 0.001f) {
            stop()
            updateMetadataSnapshot(atmosphere, isPlaying = false)
            return
        }

        if (atmosphere.usesLiveGenerativeEngine) {
            if (previous == atmosphere && activeGenerativeSynth != null && generativeStreamJob?.isActive == true) {
                updateMetadataSnapshot(atmosphere, isPlaying = true)
                return
            }
            updateMetadataSnapshot(atmosphere, isPlaying = true)
            startLiveGenerativeStream(atmosphere)
            return
        }

        if (previous == atmosphere && deckAPrimary != null) {
            applyCurrentMixToDecks()
            updateMetadataSnapshot(atmosphere, isPlaying = true)
            return
        }

        updateMetadataSnapshot(atmosphere, isPlaying = true)
        startDualDeckLoops(atmosphere)
    }

    fun setVolume(volume: Float) {
        masterVolume = volume.coerceIn(0.0f, 1.0f)
        if (masterVolume <= 0.001f) {
            stop()
            return
        }
        if (currentAtmosphere.usesLiveGenerativeEngine) {
            if (activeGenerativeSynth == null || generativeStreamJob?.isActive != true) {
                startLiveGenerativeStream(currentAtmosphere)
            }
            return
        }
        if (currentAtmosphere != AtmosphereType.NONE && deckAPrimary == null) {
            startDualDeckLoops(currentAtmosphere)
        } else {
            applyCurrentMixToDecks()
        }
    }

    /**
     * Triggers a varied, multi-layered stereo Foley transition effect for [type] at track change
     * or user preview, rotating through [AtmosphereTransitionVariant] profiles so consecutive
     * track changes never sound or look monotonous.
     */
    fun triggerTransitionEffect(
        type: AtmosphereType = currentAtmosphere,
        useSecondaryVariant: Boolean = false,
        preferredVariant: AtmosphereTransitionVariant? = null
    ): AtmosphereTransitionVariant {
        if (type == AtmosphereType.NONE) return AtmosphereTransitionVariant.NONE
        val chosenVariant = when {
            preferredVariant != null && preferredVariant.atmosphere == type -> preferredVariant
            useSecondaryVariant -> {
                val variants = AtmosphereTransitionVariant.variantsFor(type)
                if (lastSelectedVariant == variants.getOrNull(1) && variants.size >= 3) {
                    variants[2]
                } else {
                    variants.getOrElse(1) { variants.first() }
                }
            }
            else -> AtmosphereTransitionVariant.selectNextRandomVariant(
                atmosphere = type,
                previousVariant = lastSelectedVariant
            )
        }
        lastSelectedVariant = chosenVariant

        val desc = AtmosphereSoundPackRepository.CATALOG[type]
        val fxTitle = when (chosenVariant.variantIndex) {
            2 -> desc?.tertiaryEffectTitle ?: chosenVariant.title
            1 -> desc?.secondaryEffectTitle ?: chosenVariant.title
            else -> desc?.primaryEffectTitle ?: chosenVariant.title
        }

        val newCount = _snapshot.value.transitionVariationCount + 1
        _snapshot.value = _snapshot.value.copy(
            lastTriggeredEffectLabel = "${chosenVariant.title} ($fxTitle)",
            lastTransitionVariant = chosenVariant,
            transitionVariationCount = newCount
        )
        Log.i(
            "AtmosphereAudioEngine",
            "Triggered varied Foley transition [#${newCount}]: ${chosenVariant.title} ($fxTitle) for ${type.name}"
        )

        // Start a crossfade-coupled ambient swell envelope so the background atmosphere blooms across the transition
        startTemporaryCrossfadeSwell(chosenVariant)

        // When the live generative engine is active (Rain / Beach), inject the lightning strike
        // or seventh-wave breaker directly into the real-time synthesizer instead of playing static WAVs.
        if (type.usesLiveGenerativeEngine) {
            val liveSynth = activeGenerativeSynth
            if (liveSynth != null && liveSynth.atmosphere == type) {
                val eventDesc = liveSynth.triggerOrganicHighlight(strong = !useSecondaryVariant)
                val liveTel = liveSynth.snapshotTelemetry()
                _snapshot.value = _snapshot.value.copy(
                    lastTriggeredEffectLabel = eventDesc,
                    activePatternLabel = liveTel.phaseLabel,
                    activeWeatherIntensity = liveTel.normalizedIntensity,
                    liveLightningFlashNonce = liveTel.lightningFlashNonce,
                    liveLightningFlashStrength = liveTel.lightningFlashStrength,
                    liveWaveCrestEnergy = liveTel.waveCrestEnergy
                )
            } else if (currentAtmosphere == type && masterVolume > 0.001f) {
                startLiveGenerativeStream(type)
            }
            return chosenVariant
        }

        val repo = packRepository ?: return chosenVariant

        engineScope.launch {
            val files = repo.ensureResolvedAudioFiles(type) ?: return@launch
            val mixProfile = computeCurrentMixProfile()
            val impactVol = mixProfile.foleyImpactGain.coerceAtLeast(masterVolume)

            when (chosenVariant.variantIndex) {
                0 -> {
                    // Variant I: Primary close impact panned slightly left + rolling secondary aftershock panned right
                    playOneShotStereoEffectFile(
                        effectFile = files.primaryEffectFile,
                        baseVolume = impactVol,
                        panOverride = -0.18f + Random.nextFloat() * 0.14f,
                        rateOverride = 0.98f + Random.nextFloat() * 0.06f
                    )
                    delay(Random.nextLong(460L, 780L))
                    if (isActive && currentAtmosphere == type) {
                        playOneShotStereoEffectFile(
                            effectFile = files.secondaryEffectFile,
                            baseVolume = (impactVol * 0.58f).coerceAtLeast(0.12f),
                            panOverride = 0.24f + Random.nextFloat() * 0.16f,
                            rateOverride = 0.91f + Random.nextFloat() * 0.05f,
                            useSecondaryChannel = true
                        )
                    }
                }
                1 -> {
                    // Variant II: Deep wide secondary swell + tertiary detail burst
                    playOneShotStereoEffectFile(
                        effectFile = files.secondaryEffectFile,
                        baseVolume = impactVol,
                        panOverride = 0.16f - Random.nextFloat() * 0.32f,
                        rateOverride = 0.92f + Random.nextFloat() * 0.06f
                    )
                    delay(Random.nextLong(340L, 640L))
                    if (isActive && currentAtmosphere == type) {
                        playOneShotStereoEffectFile(
                            effectFile = files.tertiaryEffectFile,
                            baseVolume = (impactVol * 0.65f).coerceAtLeast(0.12f),
                            panOverride = -0.26f + Random.nextFloat() * 0.18f,
                            rateOverride = 1.02f + Random.nextFloat() * 0.06f,
                            useSecondaryChannel = true
                        )
                    }
                }
                else -> {
                    // Variant III: Tertiary multi-transient burst + call-and-response primary echo
                    playOneShotStereoEffectFile(
                        effectFile = files.tertiaryEffectFile,
                        baseVolume = impactVol,
                        panOverride = -0.24f + Random.nextFloat() * 0.48f,
                        rateOverride = 0.95f + Random.nextFloat() * 0.09f
                    )
                    delay(Random.nextLong(520L, 880L))
                    if (isActive && currentAtmosphere == type) {
                        playOneShotStereoEffectFile(
                            effectFile = files.primaryEffectFile,
                            baseVolume = (impactVol * 0.52f).coerceAtLeast(0.12f),
                            panOverride = 0.28f * (if (Random.nextBoolean()) 1f else -1f),
                            rateOverride = 0.90f + Random.nextFloat() * 0.06f,
                            useSecondaryChannel = true
                        )
                    }
                }
            }

            if (currentAtmosphere != AtmosphereType.NONE && deckAPrimary == null && masterVolume > 0.001f) {
                startDualDeckLoops(currentAtmosphere)
            }
        }

        return chosenVariant
    }

    private fun startTemporaryCrossfadeSwell(variant: AtmosphereTransitionVariant) {
        crossfadeSwellJob?.cancel()
        crossfadeSwellJob = engineScope.launch {
            // Shift stochastic deck balance and stereo pan immediately on track change for audible impact
            stochasticDeckBalance = when (variant.variantIndex) {
                0 -> 0.30f
                1 -> 0.64f
                else -> 0.50f
            }
            stochasticStereoPan = when (variant.variantIndex) {
                0 -> -0.26f
                1 -> 0.28f
                else -> 0.18f * (if (Random.nextBoolean()) 1f else -1f)
            }
            stochasticIntensity = 1.18f

            val totalSwellMs = if (crossfadeEnabled) {
                (crossfadeDurationSeconds.coerceIn(2, 12) * 550L).coerceIn(1_600L, 6_000L)
            } else {
                1_800L
            }
            val steps = 8
            val stepDelay = (totalSwellMs / steps).coerceAtLeast(180L)
            for (s in 0..steps) {
                if (!isActive || currentAtmosphere == AtmosphereType.NONE) break
                val prog = s.toFloat() / steps.toFloat()
                if (!isCrossfadeTransitioning) {
                    val bell = kotlin.math.sin(prog * Math.PI).toFloat()
                    stochasticIntensity = 1.0f + 0.22f * bell
                }
                applyCurrentMixToDecks()
                delay(stepDelay)
            }
            stochasticIntensity = 1.0f
            applyCurrentMixToDecks()
        }
    }

    /**
     * Streams infinite, non-repeating 44.1 kHz 16-bit Stereo procedural audio directly to Android's
     * [AudioTrack] for curated music-friendly atmospheres ([AtmosphereType.RAINING] & [AtmosphereType.BEACH_SIDE]).
     * Eliminates static loop repetition and delivers natural rain swells, random lightning/thunder,
     * and rolling multi-wave ocean surf that blend seamlessly with any song.
     */
    @Synchronized
    private fun startLiveGenerativeStream(atmosphere: AtmosphereType) {
        stopGenerativeStreamOnly()
        loopPrepareJob?.cancel()
        organicMicroEventsJob?.cancel()
        stochasticPatternJob?.cancel()
        releaseLoopDecksOnly()

        val synth = GenerativeAtmosphereFactory.create(
            atmosphere = atmosphere,
            sampleRate = GenerativeAtmosphereFactory.SAMPLE_RATE
        ) ?: return
        activeGenerativeSynth = synth

        val initialTel = synth.snapshotTelemetry()
        _snapshot.value = _snapshot.value.copy(
            activeAtmosphere = atmosphere,
            isPlaying = true,
            isGenerativeLiveEngine = true,
            activePackName = if (atmosphere == AtmosphereType.RAINING) {
                "Living Rainstorm & Random Lightning"
            } else {
                "Living Ocean Surf & Wave Sets"
            },
            activeSourceQualityLabel = "44.1 kHz Stereo • Real-Time Generative DSP (Non-Repeating)",
            primaryLoopTitle = if (atmosphere == AtmosphereType.RAINING) {
                "Dynamic Rain Curtain & Droplet Physics"
            } else {
                "Multi-Wave Coastal Surf & Receding Foam"
            },
            secondaryLoopTitle = if (atmosphere == AtmosphereType.RAINING) {
                "Storm-Charge Random Lightning & Rolling Thunder"
            } else {
                "Ocean Tide Arc & Drifting Sea Breeze"
            },
            primaryEffectTitle = if (atmosphere == AtmosphereType.RAINING) {
                "Trigger Lightning & Thunder"
            } else {
                "Trigger Seventh-Wave Set"
            },
            secondaryEffectTitle = if (atmosphere == AtmosphereType.RAINING) {
                "Distant Sheet Lightning"
            } else {
                "Coastal Swell Surge"
            },
            activePatternLabel = initialTel.phaseLabel,
            activeWeatherIntensity = initialTel.normalizedIntensity,
            liveLightningFlashNonce = initialTel.lightningFlashNonce,
            liveLightningFlashStrength = initialTel.lightningFlashStrength,
            liveWaveCrestEnergy = initialTel.waveCrestEnergy
        )

        generativeStreamJob = engineScope.launch {
            val sampleRate = GenerativeAtmosphereFactory.SAMPLE_RATE
            val chunkFrames = 2048 // ~46.4 ms per block — silky smooth, low CPU
            val leftBuf = FloatArray(chunkFrames)
            val rightBuf = FloatArray(chunkFrames)
            val pcmBuf = ShortArray(chunkFrames * 2)

            val track = createLiveStereoAudioTrack(sampleRate, chunkFrames)
            synchronized(deckLock) {
                if (currentAtmosphere != atmosphere || masterVolume <= 0.001f || !isActive) {
                    releaseAudioTrackSafely(track)
                    return@launch
                }
                activeAudioTrack = track
            }

            try {
                track?.play()
            } catch (e: Exception) {
                Log.w("AtmosphereAudioEngine", "AudioTrack.play() unavailable in current environment", e)
            }

            var smoothedGain = 0.0f // Smooth fade-in from silence (zero start pop!)
            var lastPublishedNonce = initialTel.lightningFlashNonce
            var blocksSinceTelemetry = 0

            try {
                while (isActive && currentAtmosphere == atmosphere && masterVolume > 0.001f) {
                    val tel = synth.renderBlock(leftBuf, rightBuf, chunkFrames)

                    val mixProfile = computeCurrentMixProfile()
                    // Gentle perceptual curve tuned so rain/beach stay warm and musical under songs
                    val targetGain = (mixProfile.effectiveMasterGain * 0.92f).coerceIn(0f, 1.0f)
                    val gainStep = (targetGain - smoothedGain) / chunkFrames.toFloat()

                    var outIdx = 0
                    for (i in 0 until chunkFrames) {
                        smoothedGain += gainStep
                        val l = (leftBuf[i] * smoothedGain).coerceIn(-0.995f, 0.995f)
                        val r = (rightBuf[i] * smoothedGain).coerceIn(-0.995f, 0.995f)
                        pcmBuf[outIdx++] = (l * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                        pcmBuf[outIdx++] = (r * 32767f).toInt().coerceIn(-32768, 32767).toShort()
                    }

                    if (track != null) {
                        val written = try {
                            track.write(pcmBuf, 0, pcmBuf.size, AudioTrack.WRITE_BLOCKING)
                        } catch (_: Exception) {
                            -1
                        }
                        if (written < 0) {
                            delay(45L)
                        }
                    } else {
                        // Headless JVM fallback cadence
                        delay(46L)
                    }

                    blocksSinceTelemetry++
                    val lightningFired = tel.lightningFlashNonce != lastPublishedNonce
                    if (lightningFired || blocksSinceTelemetry >= 4) {
                        blocksSinceTelemetry = 0
                        lastPublishedNonce = tel.lightningFlashNonce
                        _snapshot.value = _snapshot.value.copy(
                            activePatternLabel = tel.phaseLabel,
                            activeWeatherIntensity = tel.normalizedIntensity,
                            liveLightningFlashNonce = tel.lightningFlashNonce,
                            liveLightningFlashStrength = tel.lightningFlashStrength,
                            liveWaveCrestEnergy = tel.waveCrestEnergy,
                            lastTriggeredEffectLabel = tel.lastEventLabel.ifBlank { _snapshot.value.lastTriggeredEffectLabel },
                            crossfadeMixBoost = mixProfile.crossfadeBridgeBoost
                        )
                    }
                }
            } finally {
                synchronized(deckLock) {
                    if (activeAudioTrack === track) {
                        activeAudioTrack = null
                    }
                    if (activeGenerativeSynth === synth) {
                        activeGenerativeSynth = null
                    }
                }
                releaseAudioTrackSafely(track)
            }
        }
    }

    private fun createLiveStereoAudioTrack(sampleRate: Int, chunkFrames: Int): AudioTrack? {
        val attrs = audioAttributes ?: return null
        return try {
            val minBufBytes = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBufBytes <= 0) return null
            val targetBufBytes = maxOf(minBufBytes * 2, chunkFrames * 4 * 3)
            val format = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .build()
            AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(format)
                .setBufferSizeInBytes(targetBufBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            Log.w("AtmosphereAudioEngine", "Live AudioTrack unavailable in current environment", e)
            null
        }
    }

    private fun releaseAudioTrackSafely(track: AudioTrack?) {
        if (track == null) return
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.pause()
            }
            track.flush()
            track.stop()
        } catch (_: Exception) {}
        try {
            track.release()
        } catch (_: Exception) {}
    }

    private fun stopGenerativeStreamOnly() {
        generativeStreamJob?.cancel()
        generativeStreamJob = null
        val oldTrack: AudioTrack?
        synchronized(deckLock) {
            oldTrack = activeAudioTrack
            activeAudioTrack = null
            activeGenerativeSynth = null
        }
        releaseAudioTrackSafely(oldTrack)
    }

    @Synchronized
    private fun startDualDeckLoops(atmosphere: AtmosphereType) {
        stopGenerativeStreamOnly()
        val repo = packRepository
        if (repo == null) {
            updateMetadataSnapshot(atmosphere, isPlaying = true)
            return
        }

        loopPrepareJob?.cancel()
        loopPrepareJob = engineScope.launch {
            val resolved = repo.ensureResolvedAudioFiles(atmosphere) ?: return@launch
            val statuses = repo.queryAllPackStatuses()
            val desc = AtmosphereSoundPackRepository.CATALOG[atmosphere]

            _snapshot.value = _snapshot.value.copy(
                activeAtmosphere = atmosphere,
                isPlaying = true,
                activePackName = resolved.packName,
                activeSourceQualityLabel = resolved.sourceQualityLabel,
                primaryLoopTitle = desc?.primaryLoopTitle ?: "Primary Loop",
                secondaryLoopTitle = desc?.secondaryLoopTitle ?: "Secondary Detail Loop",
                primaryEffectTitle = desc?.primaryEffectTitle ?: "Primary Transition FX",
                secondaryEffectTitle = desc?.secondaryEffectTitle ?: "Secondary Transition FX",
                packStatuses = statuses
            )

            // Preload all 3 one-shot effect variants into SoundPool for instant low-latency triggers
            preloadEffectIntoSoundPool(resolved.primaryEffectFile)
            preloadEffectIntoSoundPool(resolved.secondaryEffectFile)
            preloadEffectIntoSoundPool(resolved.tertiaryEffectFile)

            val mix = computeCurrentMixProfile()

            withContext(Dispatchers.Main) {
                releaseLoopDecksOnly()
                if (currentAtmosphere != atmosphere || masterVolume <= 0.001f) return@withContext

                val primaryDeck = createLoopingDeck(
                    audioFile = resolved.primaryLoopFile,
                    leftVol = mix.primaryDeckLeftGain,
                    rightVol = mix.primaryDeckRightGain
                )
                val secondaryDeck = createLoopingDeck(
                    audioFile = resolved.secondaryLoopFile,
                    leftVol = mix.secondaryDeckLeftGain,
                    rightVol = mix.secondaryDeckRightGain
                )
                synchronized(deckLock) {
                    if (currentAtmosphere != atmosphere || masterVolume <= 0.001f) {
                        try { primaryDeck?.release() } catch (_: Exception) {}
                        try { secondaryDeck?.release() } catch (_: Exception) {}
                    } else {
                        deckAPrimary = primaryDeck
                        deckBSecondary = secondaryDeck
                    }
                }
            }

            startStochasticPatternModulatorLoop(atmosphere)
            startOrganicMicroEventsLoop(atmosphere, resolved)
        }
    }

    private fun createLoopingDeck(
        audioFile: File,
        leftVol: Float,
        rightVol: Float
    ): MediaPlayer? {
        if (!audioFile.exists()) return null
        return try {
            val mp = MediaPlayer()
            audioAttributes?.let { mp.setAudioAttributes(it) }
            FileInputStream(audioFile).use { fis ->
                mp.setDataSource(fis.fd)
            }
            mp.isLooping = true
            mp.setVolume(leftVol, rightVol)
            mp.setOnPreparedListener { player ->
                synchronized(deckLock) {
                    if (player !== deckAPrimary && player !== deckBSecondary) {
                        try { player.release() } catch (_: Exception) {}
                        return@setOnPreparedListener
                    }
                    try {
                        player.setVolume(leftVol, rightVol)
                        player.start()
                        attachSurroundVirtualizerLocked(player)
                    } catch (e: Exception) {
                        Log.w("AtmosphereAudioEngine", "Failed starting loop deck", e)
                    }
                }
            }
            mp.setOnErrorListener { player, what, extra ->
                Log.w("AtmosphereAudioEngine", "Loop deck error what=$what extra=$extra for ${audioFile.name}; releasing MediaPlayer")
                var virtToRelease: Virtualizer? = null
                synchronized(deckLock) {
                    if (deckAPrimary === player) {
                        deckAPrimary = null
                        virtToRelease = deckAVirtualizer
                        deckAVirtualizer = null
                    }
                    if (deckBSecondary === player) {
                        deckBSecondary = null
                        if (virtToRelease == null) {
                            virtToRelease = deckBVirtualizer
                        }
                        deckBVirtualizer = null
                    }
                }
                try { virtToRelease?.release() } catch (_: Throwable) {}
                try { player.release() } catch (_: Exception) {}
                true
            }
            mp.prepareAsync()
            mp
        } catch (e: Exception) {
            Log.w("AtmosphereAudioEngine", "Could not create looping MediaPlayer for ${audioFile.name}", e)
            null
        }
    }

    /**
     * Attaches Android's hardware/DSP [Virtualizer] surround spatializer to an active atmosphere loop deck
     * when supported by the device audio pipeline. Guarded safely so unsupported devices/tests never fail.
     */
    @Suppress("DEPRECATION")
    private fun attachSurroundVirtualizerLocked(player: MediaPlayer) {
        val sessionId = try {
            player.audioSessionId
        } catch (_: Throwable) {
            0
        }
        if (sessionId <= 0) return
        try {
            val virt = Virtualizer(0, sessionId)
            if (virt.strengthSupported) {
                virt.setStrength(850.toShort())
            }
            virt.enabled = true
            if (player === deckAPrimary) {
                try { deckAVirtualizer?.release() } catch (_: Throwable) {}
                deckAVirtualizer = virt
            } else if (player === deckBSecondary) {
                try { deckBVirtualizer?.release() } catch (_: Throwable) {}
                deckBVirtualizer = virt
            } else {
                try { virt.release() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
            // Virtualizer unavailable on this device/test runtime; synthesized 3D binaural surround still active
        }
    }

    /**
     * Continuously evolves Deck A / Deck B balance, L/R binaural stereo drift, and gust/lull
     * intensity along non-repeating stochastic trajectories so the ambient soundscape never sounds monotonous.
     */
    private fun startStochasticPatternModulatorLoop(atmosphere: AtmosphereType) {
        stochasticPatternJob?.cancel()
        stochasticPatternJob = engineScope.launch {
            while (isActive && currentAtmosphere == atmosphere) {
                val (nextIdx, step) = generateNextStochasticPatternStep(
                    atmosphere = atmosphere,
                    previousPatternIndex = lastPatternIndex
                )
                lastPatternIndex = nextIdx
                _snapshot.value = _snapshot.value.copy(activePatternLabel = step.patternLabel)

                val startIntensity = stochasticIntensity
                val startBalance = stochasticDeckBalance
                val startPan = stochasticStereoPan
                val subSteps = 12
                val subDelay = (step.holdDurationMs / subSteps).coerceAtLeast(280L)

                for (s in 1..subSteps) {
                    if (!isActive || currentAtmosphere != atmosphere || masterVolume <= 0.001f) break
                    val frac = s.toFloat() / subSteps.toFloat()
                    // Smooth cosine interpolation between random pattern states
                    val smooth = (1f - kotlin.math.cos(frac * Math.PI).toFloat()) * 0.5f
                    stochasticIntensity = startIntensity + (step.intensityMultiplier - startIntensity) * smooth
                    stochasticDeckBalance = startBalance + (step.deckBalance - startBalance) * smooth
                    stochasticStereoPan = startPan + (step.stereoPan - startPan) * smooth
                    applyCurrentMixToDecks()
                    delay(subDelay)
                }
            }
        }
    }

    /**
     * Periodically layers randomized organic Foley micro-events (choosing among primary, secondary,
     * and tertiary variants with randomized pitch, pan, and occasional two-stage call-and-response clusters)
     * so the soundscape feels alive and non-repetitive.
     */
    private fun startOrganicMicroEventsLoop(
        atmosphere: AtmosphereType,
        resolved: ResolvedAtmosphereAudioFiles
    ) {
        organicMicroEventsJob?.cancel()
        organicMicroEventsJob = engineScope.launch {
            while (isActive && currentAtmosphere == atmosphere) {
                val waitMs = Random.nextLong(7_500L, 19_000L)
                delay(waitMs)
                if (!isActive || currentAtmosphere != atmosphere || masterVolume <= 0.01f) break

                val fxChoice = Random.nextInt(3)
                val fxFile = when (fxChoice) {
                    2 -> resolved.tertiaryEffectFile
                    1 -> resolved.secondaryEffectFile
                    else -> resolved.primaryEffectFile
                }
                val panFirst = Random.nextFloat() * 0.72f - 0.36f
                val rateFirst = 0.90f + Random.nextFloat() * 0.18f
                val gainScale = 0.46f + Random.nextFloat() * 0.30f

                playOneShotStereoEffectFile(
                    effectFile = fxFile,
                    baseVolume = (masterVolume * gainScale).coerceIn(0.05f, 0.88f),
                    panOverride = panFirst,
                    rateOverride = rateFirst
                )

                // 42% chance of a spatial call-and-response or distant aftershock micro-event
                if (Random.nextFloat() < 0.42f) {
                    delay(Random.nextLong(680L, 1_650L))
                    if (!isActive || currentAtmosphere != atmosphere || masterVolume <= 0.01f) break
                    val responseFile = if (fxChoice == 0) resolved.secondaryEffectFile else resolved.tertiaryEffectFile
                    playOneShotStereoEffectFile(
                        effectFile = responseFile,
                        baseVolume = (masterVolume * gainScale * 0.56f).coerceIn(0.04f, 0.65f),
                        panOverride = (-panFirst * 0.9f).coerceIn(-0.45f, 0.45f),
                        rateOverride = (rateFirst * 0.93f).coerceIn(0.86f, 1.06f),
                        useSecondaryChannel = true
                    )
                }
            }
        }
    }

    private fun preloadEffectIntoSoundPool(file: File): Int? {
        val sp = soundPool ?: return null
        if (!file.exists()) return null
        val path = file.absolutePath
        synchronized(loadedSoundIds) {
            loadedSoundIds[path]?.let { return it }
            return try {
                val id = sp.load(path, 1)
                if (id > 0) {
                    loadedSoundIds[path] = id
                    id
                } else null
            } catch (_: Exception) {
                null
            }
        }
    }

    private suspend fun playOneShotStereoEffectFile(
        effectFile: File,
        baseVolume: Float,
        panOverride: Float? = null,
        rateOverride: Float? = null,
        useSecondaryChannel: Boolean = false
    ) {
        if (!effectFile.exists()) return
        val gain = (baseVolume * 0.95f).coerceIn(0.06f, 1.0f)
        val panBias = (panOverride ?: (Random.nextFloat() * 0.36f - 0.18f)).coerceIn(-0.65f, 0.65f)
        val leftGain = (gain * (1f - panBias)).coerceIn(0.03f, 1.0f)
        val rightGain = (gain * (1f + panBias)).coerceIn(0.03f, 1.0f)
        val playbackRate = (rateOverride ?: (0.92f + Random.nextFloat() * 0.14f)).coerceIn(0.85f, 1.12f)

        // Try low-latency SoundPool first if sample is already decoded
        val sp = soundPool
        val soundId = preloadEffectIntoSoundPool(effectFile)
        val isReadyInPool = soundId != null && synchronized(readySoundIds) { readySoundIds.contains(soundId) }
        if (sp != null && soundId != null && isReadyInPool) {
            try {
                val streamId = sp.play(soundId, leftGain, rightGain, 1, 0, playbackRate)
                if (streamId != 0) return
            } catch (_: Exception) {}
        }

        // Fallback to dedicated One-Shot MediaPlayer deck
        withContext(Dispatchers.Main) {
            if (useSecondaryChannel) {
                try { secondaryEffectPlayer?.release() } catch (_: Exception) {}
                secondaryEffectPlayer = null
            } else {
                try { oneShotEffectPlayer?.release() } catch (_: Exception) {}
                oneShotEffectPlayer = null
            }

            try {
                val fxMp = MediaPlayer()
                audioAttributes?.let { fxMp.setAudioAttributes(it) }
                FileInputStream(effectFile).use { fis ->
                    fxMp.setDataSource(fis.fd)
                }
                fxMp.isLooping = false
                fxMp.setVolume(leftGain, rightGain)
                fxMp.setOnPreparedListener { player ->
                    try {
                        player.setVolume(leftGain, rightGain)
                        player.start()
                    } catch (_: Exception) {}
                }
                fxMp.setOnCompletionListener { player ->
                    try { player.release() } catch (_: Exception) {}
                    if (oneShotEffectPlayer === player) {
                        oneShotEffectPlayer = null
                    }
                    if (secondaryEffectPlayer === player) {
                        secondaryEffectPlayer = null
                    }
                }
                fxMp.setOnErrorListener { player, what, extra ->
                    Log.w("AtmosphereAudioEngine", "One-shot effect error what=$what extra=$extra for ${effectFile.name}; releasing MediaPlayer")
                    try { player.release() } catch (_: Exception) {}
                    if (oneShotEffectPlayer === player) {
                        oneShotEffectPlayer = null
                    }
                    if (secondaryEffectPlayer === player) {
                        secondaryEffectPlayer = null
                    }
                    true
                }
                fxMp.prepareAsync()
                if (useSecondaryChannel) {
                    secondaryEffectPlayer = fxMp
                } else {
                    oneShotEffectPlayer = fxMp
                }
            } catch (e: Exception) {
                Log.w("AtmosphereAudioEngine", "One-shot effect playback failed for ${effectFile.name}", e)
            }
        }
    }

    private fun applyCurrentMixToDecks(): CrossfadeAtmosphereMixProfile {
        val profile = computeCurrentMixProfile()
        synchronized(deckLock) {
            try {
                deckAPrimary?.setVolume(profile.primaryDeckLeftGain, profile.primaryDeckRightGain)
            } catch (_: Exception) {}
            try {
                deckBSecondary?.setVolume(profile.secondaryDeckLeftGain, profile.secondaryDeckRightGain)
            } catch (_: Exception) {}
        }
        return profile
    }

    private fun updateMetadataSnapshot(atmosphere: AtmosphereType, isPlaying: Boolean) {
        val desc = AtmosphereSoundPackRepository.CATALOG[atmosphere]
        val statuses = packRepository?.queryAllPackStatuses() ?: _snapshot.value.packStatuses
        val statusForAtm = statuses[atmosphere]
        val defaultPattern = PATTERN_LABELS[atmosphere]?.firstOrNull() ?: "Pure Music Playback"
        val isLiveGen = atmosphere.usesLiveGenerativeEngine
        _snapshot.value = _snapshot.value.copy(
            activeAtmosphere = atmosphere,
            isPlaying = isPlaying,
            isGenerativeLiveEngine = isLiveGen,
            activePackName = when {
                atmosphere == AtmosphereType.RAINING -> "Living Rainstorm & Random Lightning"
                atmosphere == AtmosphereType.BEACH_SIDE -> "Living Ocean Surf & Wave Sets"
                atmosphere == AtmosphereType.MIDNIGHT_VINYL -> "Midnight Vinyl Turntable & Room Tone"
                else -> desc?.packName ?: "Pure Music Playback"
            },
            activeSourceQualityLabel = if (isLiveGen) {
                "44.1 kHz Stereo • Real-Time Generative DSP (Non-Repeating)"
            } else {
                statusForAtm?.activeSourceBadge
                    ?: "44.1 kHz / 16-Bit Binaural Stereo Mastered Loops & Foley FX"
            },
            primaryLoopTitle = desc?.primaryLoopTitle ?: "Off",
            secondaryLoopTitle = desc?.secondaryLoopTitle ?: "Off",
            primaryEffectTitle = desc?.primaryEffectTitle ?: "Off",
            secondaryEffectTitle = desc?.secondaryEffectTitle ?: "Off",
            activePatternLabel = if (isLiveGen && activeGenerativeSynth?.atmosphere == atmosphere) {
                activeGenerativeSynth?.snapshotTelemetry()?.phaseLabel ?: defaultPattern
            } else {
                defaultPattern
            },
            packStatuses = statuses
        )
    }

    private fun releaseLoopDecksOnly() {
        val oldDeckA: MediaPlayer?
        val oldDeckB: MediaPlayer?
        val oldVirtA: Virtualizer?
        val oldVirtB: Virtualizer?
        synchronized(deckLock) {
            oldDeckA = deckAPrimary
            deckAPrimary = null
            oldDeckB = deckBSecondary
            deckBSecondary = null
            oldVirtA = deckAVirtualizer
            deckAVirtualizer = null
            oldVirtB = deckBVirtualizer
            deckBVirtualizer = null
        }
        try { oldVirtA?.release() } catch (_: Throwable) {}
        try { oldVirtB?.release() } catch (_: Throwable) {}
        try {
            oldDeckA?.setOnPreparedListener(null)
            oldDeckA?.stop()
        } catch (_: Exception) {}
        try {
            oldDeckA?.release()
        } catch (_: Exception) {}

        try {
            oldDeckB?.setOnPreparedListener(null)
            oldDeckB?.stop()
        } catch (_: Exception) {}
        try {
            oldDeckB?.release()
        } catch (_: Exception) {}
    }

    @Synchronized
    fun stop() {
        stopGenerativeStreamOnly()
        loopPrepareJob?.cancel()
        loopPrepareJob = null
        organicMicroEventsJob?.cancel()
        organicMicroEventsJob = null
        stochasticPatternJob?.cancel()
        stochasticPatternJob = null
        crossfadeSwellJob?.cancel()
        crossfadeSwellJob = null
        isCrossfadeTransitioning = false
        currentCrossfadeProgress = 0f
        releaseLoopDecksOnly()
        val oldFx1: MediaPlayer?
        val oldFx2: MediaPlayer?
        synchronized(deckLock) {
            oldFx1 = oneShotEffectPlayer
            oneShotEffectPlayer = null
            oldFx2 = secondaryEffectPlayer
            secondaryEffectPlayer = null
        }
        try {
            oldFx1?.stop()
        } catch (_: Exception) {}
        try {
            oldFx1?.release()
        } catch (_: Exception) {}
        try {
            oldFx2?.stop()
        } catch (_: Exception) {}
        try {
            oldFx2?.release()
        } catch (_: Exception) {}
        _snapshot.value = _snapshot.value.copy(
            isPlaying = false,
            crossfadeMixBoost = 0f,
            liveLightningFlashStrength = 0f,
            liveWaveCrestEnergy = 0f
        )
    }

    /**
     * Completely releases all native audio resources (`SoundPool`, dual `MediaPlayer` decks,
     * and background coroutine scope) and registers the released engine with LeakCanary.
     */
    @Synchronized
    fun release() {
        stop()
        engineScope.coroutineContext[Job]?.cancel()
        val sp = soundPool
        soundPool = null
        loadedSoundIds.clear()
        synchronized(readySoundIds) {
            readySoundIds.clear()
        }
        try {
            sp?.setOnLoadCompleteListener(null)
            sp?.release()
        } catch (_: Exception) {}
        if (sp != null) {
            com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
                sp,
                "AtmosphereAudioEngine SoundPool released"
            )
        }
        com.example.data.memory.ZuneMemoryManager.watchReleasedObject(
            this,
            "AtmosphereAudioEngine released"
        )
    }
}
