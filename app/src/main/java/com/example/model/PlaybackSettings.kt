package com.example.model

import androidx.compose.runtime.Immutable
import com.example.data.player.ReplayGainMode

/**
 * Defines the switchable visual & acoustic skin modes of the player.
 * [ZUNE_CLASSIC] is the built-in default; [DUNE_ARRAKIS] is an optional downloadable customization pack
 * managed in this project's GitHub repository.
 */
enum class AppSkinMode(
    val id: String,
    val title: String,
    val subtitle: String,
    val brandHeader: String
) {
    ZUNE_CLASSIC(
        id = "zune_classic",
        title = "ZuneAmp Classic",
        subtitle = "Metro Swiss typography, OLED magenta/gold & nature atmospheres",
        brandHeader = "ZUNE // PLEXAMP"
    ),
    DUNE_ARRAKIS(
        id = "dune_arrakis",
        title = "DuneAmp: Arrakis Field Deck",
        subtitle = "Fremen sietch acoustic receiver, Spice & Water of Life Poison Blue HUD",
        brandHeader = "DUNEAMP // ARRAKIS FIELD DECK"
    );

    val isDune: Boolean
        get() = this == DUNE_ARRAKIS

    val isBuiltInDefault: Boolean
        get() = this == ZUNE_CLASSIC

    companion object {
        fun fromId(id: String): AppSkinMode {
            return entries.find { it.id.equals(id, ignoreCase = true) } ?: ZUNE_CLASSIC
        }
    }
}

enum class AtmosphereType(
    val id: String,
    val title: String,
    val subtitle: String,
    val tag: String,
    val baseBackdropBlurDp: Float,
    val blurProfileLabel: String,
    val linkedSkin: AppSkinMode? = null,
    val iconEmoji: String = "🎵"
) {
    NONE("none", "none", "pure music playback", "Off", 0f, "Crisp Focus", linkedSkin = null, iconEmoji = "🎵"),

    // ZuneAmp Classic Live Generative Nature & Analog Atmospheres (curated for seamless music blending)
    RAINING("raining", "raining", "living rainstorm with dynamic swells & random lightning", "Rain", 14f, "Rain Mist Blur", linkedSkin = AppSkinMode.ZUNE_CLASSIC, iconEmoji = "🌧️"),
    BEACH_SIDE("beach", "beach side", "living ocean surf with wave sets, foam & sea breeze", "Beach", 10f, "Tidal Haze Blur", linkedSkin = AppSkinMode.ZUNE_CLASSIC, iconEmoji = "🌊"),
    MIDNIGHT_VINYL("midnight_vinyl", "midnight vinyl", "late-night turntable room tone, soft platter hum & needle warmth", "Vinyl", 11f, "Amber Bokeh Blur", linkedSkin = AppSkinMode.ZUNE_CLASSIC, iconEmoji = "💿"),
    // Legacy enum entries retained only for serialization backward-compatibility; excluded from Classic UI
    FIREPLACE("fireplace", "fireplace", "legacy hearth", "Fire", 8.5f, "Hearth Bokeh Blur", linkedSkin = null, iconEmoji = "🔥"),
    NIGHT_FOREST("forest", "night forest", "legacy forest", "Forest", 12f, "Canopy Mist Blur", linkedSkin = null, iconEmoji = "🌲"),

    // DuneAmp Arrakis 3D Binaural Atmospheres
    CORIOLIS_SPICE_STORM(
        id = "coriolis_storm",
        title = "coriolis spice storm",
        subtitle = "hagga basin gale with silica dust & static discharge",
        tag = "Storm",
        baseBackdropBlurDp = 13.5f,
        blurProfileLabel = "Spice Haze Blur",
        linkedSkin = AppSkinMode.DUNE_ARRAKIS,
        iconEmoji = "🌪️"
    ),
    SIETCH_WATER_CAVERN(
        id = "sietch_cavern",
        title = "sietch water cavern",
        subtitle = "subterranean catchbasin with sacred water rings",
        tag = "Cavern",
        baseBackdropBlurDp = 10.5f,
        blurProfileLabel = "Cistern Mist Blur",
        linkedSkin = AppSkinMode.DUNE_ARRAKIS,
        iconEmoji = "💧"
    ),
    THUMPER_SHAI_HULUD(
        id = "thumper_worm",
        title = "thumper & shai-hulud",
        subtitle = "rhythmic desert thumper with seismic worm tremor",
        tag = "Thumper",
        baseBackdropBlurDp = 9.0f,
        blurProfileLabel = "Seismic Heat Blur",
        linkedSkin = AppSkinMode.DUNE_ARRAKIS,
        iconEmoji = "🏜️"
    ),
    ORNITHOPTER_COCKPIT(
        id = "ornithopter_hud",
        title = "ornithopter cockpit",
        subtitle = "dragonfly wing flutter with holtzman shield hum",
        tag = "Thopter",
        baseBackdropBlurDp = 11.5f,
        blurProfileLabel = "Avionics Canopy Blur",
        linkedSkin = AppSkinMode.DUNE_ARRAKIS,
        iconEmoji = "🛸"
    );

    /**
     * Maps this atmosphere to its counterpart when switching between [AppSkinMode.ZUNE_CLASSIC]
     * and [AppSkinMode.DUNE_ARRAKIS] so skin-linked atmospheres stay strictly paired with their skin,
     * and retires legacy Classic Fire/Forest selections cleanly.
     */
    fun mapToSkin(targetSkin: AppSkinMode): AtmosphereType {
        if (this == NONE) return NONE
        if (this.linkedSkin == targetSkin) return this
        return when (targetSkin) {
            AppSkinMode.DUNE_ARRAKIS -> when (this) {
                RAINING -> CORIOLIS_SPICE_STORM
                BEACH_SIDE -> SIETCH_WATER_CAVERN
                MIDNIGHT_VINYL -> THUMPER_SHAI_HULUD
                FIREPLACE -> THUMPER_SHAI_HULUD
                NIGHT_FOREST -> ORNITHOPTER_COCKPIT
                else -> this
            }
            AppSkinMode.ZUNE_CLASSIC -> when (this) {
                CORIOLIS_SPICE_STORM -> RAINING
                SIETCH_WATER_CAVERN, ORNITHOPTER_COCKPIT -> BEACH_SIDE
                THUMPER_SHAI_HULUD -> MIDNIGHT_VINYL
                FIREPLACE, NIGHT_FOREST -> NONE
                else -> this
            }
        }
    }

    val usesLiveGenerativeEngine: Boolean
        get() = this == RAINING || this == BEACH_SIDE || this == MIDNIGHT_VINYL

    companion object {
        /**
         * Returns [NONE] plus the curated atmospheres strictly linked to [skinMode].
         * In [AppSkinMode.ZUNE_CLASSIC], only [RAINING] and [BEACH_SIDE] are offered because
         * water-based broadband atmospheres blend naturally with every genre of music.
         */
        fun entriesForSkin(skinMode: AppSkinMode): List<AtmosphereType> {
            return entries.filter { it == NONE || it.linkedSkin == skinMode }
        }

        fun fromId(id: String): AtmosphereType {
            return entries.find {
                it.id.equals(id, ignoreCase = true) || it.name.equals(id, ignoreCase = true)
            } ?: NONE
        }
    }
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

    // MIDNIGHT_VINYL variations
    VINYL_NEEDLE_DROP(
        id = "vinyl_needle_drop",
        atmosphere = AtmosphereType.MIDNIGHT_VINYL,
        variantIndex = 0,
        title = "Stylus Needle Drop & Lead-In Warmth",
        visualSummary = "Warm amber turntable bokeh pulse with drifting dust motes",
        audioSummary = "Soft stylus touchdown into 33 1/3 RPM lead-in groove"
    ),
    VINYL_SIDE_B_FLIP(
        id = "vinyl_side_b_flip",
        atmosphere = AtmosphereType.MIDNIGHT_VINYL,
        variantIndex = 1,
        title = "Side B Platter Spin & Tube Bloom",
        visualSummary = "Golden vinyl groove halo expanding across the obsidian backdrop",
        audioSummary = "Gentle platter resonance swell with warm room-tone bloom"
    ),
    VINYL_LATE_GROOVE_WARMTH(
        id = "vinyl_late_groove_warmth",
        atmosphere = AtmosphereType.MIDNIGHT_VINYL,
        variantIndex = 2,
        title = "Late-Night Inner Groove Shimmer",
        visualSummary = "Soft candle-gold dust drift with subtle analog halo glow",
        audioSummary = "Intimate vintage pressing dust ticks & cozy phono warmth"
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
    ),

    // CORIOLIS_SPICE_STORM variations (DuneAmp)
    STORM_STATIC_LIGHTNING_DISCHARGE(
        id = "storm_static_lightning_discharge",
        atmosphere = AtmosphereType.CORIOLIS_SPICE_STORM,
        variantIndex = 0,
        title = "Triboelectric Sand-Static Arc & Gale",
        visualSummary = "Poison-blue static arcs slicing through horizontally whipped spice clouds",
        audioSummary = "High-velocity silica sand blast & triboelectric static discharge snap"
    ),
    STORM_SPICE_BLOW_ERUPTION(
        id = "storm_spice_blow_eruption",
        atmosphere = AtmosphereType.CORIOLIS_SPICE_STORM,
        variantIndex = 1,
        title = "Pre-Spice Mass Blow & Cinnamon Plume",
        visualSummary = "Erupting cinnamon-orange spice plume with glowing amber dust vortex",
        audioSummary = "Sub-bass pre-spice pressure eruption & swirling dune ridge gale"
    ),
    STORM_SHIELD_WALL_VORTEX(
        id = "storm_shield_wall_vortex",
        atmosphere = AtmosphereType.CORIOLIS_SPICE_STORM,
        variantIndex = 2,
        title = "Shield Wall Coriolis Shear & Dust Squall",
        visualSummary = "Cross-shearing sandstone dust ribbons with high-contrast blue ozone flash",
        audioSummary = "Binaural canyon wind shear & crystal-grain hull abrasion"
    ),

    // SIETCH_WATER_CAVERN variations (DuneAmp)
    SIETCH_WATER_OF_LIFE_DROPLET_RING(
        id = "sietch_water_of_life_droplet_ring",
        atmosphere = AtmosphereType.SIETCH_WATER_CAVERN,
        variantIndex = 0,
        title = "Water of Life Droplet & Poison-Blue Ring",
        visualSummary = "Expanding bioluminescent poison-blue caustic rings across dark cavern water",
        audioSummary = "Sacred catchbasin water plunge with 3D stone vault reflections"
    ),
    SIETCH_WINDTRAP_RESONANCE_SWELL(
        id = "sietch_windtrap_resonance_swell",
        atmosphere = AtmosphereType.SIETCH_WATER_CAVERN,
        variantIndex = 1,
        title = "Windtrap Condenser Harmonic Swell",
        visualSummary = "Twin turquoise-blue condensation waves with warm glowglobe reflections",
        audioSummary = "Deep windtrap harmonic drone & binaural stillsuit reclamation chimes"
    ),
    SIETCH_CISTERN_MEASURE_CHIME(
        id = "sietch_cistern_measure_chime",
        atmosphere = AtmosphereType.SIETCH_WATER_CAVERN,
        variantIndex = 2,
        title = "Tribal Water-Ring Measure & Echo",
        visualSummary = "Floating blue-and-amber water rings shimmering across subterranean basalt",
        audioSummary = "Metallic Fremen water-ring bell chime & deep cistern ripple wash"
    ),

    // THUMPER_SHAI_HULUD variations (DuneAmp)
    THUMPER_MAKER_SEISMIC_BREACH(
        id = "thumper_maker_seismic_breach",
        atmosphere = AtmosphereType.THUMPER_SHAI_HULUD,
        variantIndex = 0,
        title = "Thumper Strike & Shai-Hulud Sand Breach",
        visualSummary = "Concentric seismic shockwave rings with poison-blue static lightning",
        audioSummary = "Mechanical thumper piston strike followed by 32Hz sandworm breach roar"
    ),
    THUMPER_DOUBLE_PISTON_CADENCE(
        id = "thumper_double_piston_cadence",
        atmosphere = AtmosphereType.THUMPER_SHAI_HULUD,
        variantIndex = 1,
        title = "Twin Thumper Cadence & Dune Avalanche",
        visualSummary = "Dual radiating sandstone pressure waves & rising spice-ember cascade",
        audioSummary = "Spring-wound clockwork release, double thud & cascading dune slipface"
    ),
    THUMPER_MAKER_HOOK_STATIC_SURGE(
        id = "thumper_maker_hook_static_surge",
        atmosphere = AtmosphereType.THUMPER_SHAI_HULUD,
        variantIndex = 2,
        title = "Maker Hook Metallic Ring & Friction Surge",
        visualSummary = "High-contrast blue static corona over golden-orange sand wave",
        audioSummary = "Binaural Maker-hook ring & massive dry sand displacement hiss"
    ),

    // ORNITHOPTER_COCKPIT variations (DuneAmp)
    THOPTER_HOLTZMAN_SHIELD_IGNITION(
        id = "thopter_holtzman_shield_ignition",
        atmosphere = AtmosphereType.ORNITHOPTER_COCKPIT,
        variantIndex = 0,
        title = "Holtzman Shield Harmonics & Wing Dive",
        visualSummary = "Poison-blue Holtzman barrier shimmer with amber rangefinder sweep",
        audioSummary = "Phase-locked Holtzman field hum & articulated dragonfly wing dive"
    ),
    THOPTER_ARTICULATED_WING_BANK(
        id = "thopter_articulated_wing_bank",
        atmosphere = AtmosphereType.ORNITHOPTER_COCKPIT,
        variantIndex = 1,
        title = "High-G Wing-Beat Bank & Telemetry Lock",
        visualSummary = "Tilting ornithopter reticle scanlines with high-altitude spice mist",
        audioSummary = "Doppler-panned ornithopter wing flutter & cockpit gyro chime"
    ),
    THOPTER_SPICE_HARVESTER_BEACON(
        id = "thopter_spice_harvester_beacon",
        atmosphere = AtmosphereType.ORNITHOPTER_COCKPIT,
        variantIndex = 2,
        title = "Carryall Radar Ping & Jet Afterburner",
        visualSummary = "Sweeping cyan-blue radar pulse across warm amber cockpit glass",
        audioSummary = "Binaural carryall transponder ping & turbine surge"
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
            AtmosphereType.MIDNIGHT_VINYL -> listOf(
                VINYL_NEEDLE_DROP,
                VINYL_SIDE_B_FLIP,
                VINYL_LATE_GROOVE_WARMTH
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
            AtmosphereType.CORIOLIS_SPICE_STORM -> listOf(
                STORM_STATIC_LIGHTNING_DISCHARGE,
                STORM_SPICE_BLOW_ERUPTION,
                STORM_SHIELD_WALL_VORTEX
            )
            AtmosphereType.SIETCH_WATER_CAVERN -> listOf(
                SIETCH_WATER_OF_LIFE_DROPLET_RING,
                SIETCH_WINDTRAP_RESONANCE_SWELL,
                SIETCH_CISTERN_MEASURE_CHIME
            )
            AtmosphereType.THUMPER_SHAI_HULUD -> listOf(
                THUMPER_MAKER_SEISMIC_BREACH,
                THUMPER_DOUBLE_PISTON_CADENCE,
                THUMPER_MAKER_HOOK_STATIC_SURGE
            )
            AtmosphereType.ORNITHOPTER_COCKPIT -> listOf(
                THOPTER_HOLTZMAN_SHIELD_IGNITION,
                THOPTER_ARTICULATED_WING_BANK,
                THOPTER_SPICE_HARVESTER_BEACON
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
    );

    fun displayTitle(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return title
        return when (this) {
            SIMPLE -> "Lasgun Beam Line"
            WAVY -> "Sandworm Seismic Wave"
            FREQUENCY_DIAGRAM -> "Dune Topography & Poison Needle"
        }
    }

    fun displayShortLabel(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return shortLabel
        return when (this) {
            SIMPLE -> "Lasgun"
            WAVY -> "Worm Wave"
            FREQUENCY_DIAGRAM -> "Dune Crest"
        }
    }

    fun displaySubtitle(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return subtitle
        return when (this) {
            SIMPLE -> "Focused spice-orange lasgun trace with Water of Life poison-blue reticle"
            WAVY -> "Seismic Shai-Hulud pressure wave flowing through Arrakeen sand"
            FREQUENCY_DIAGRAM -> "Erg dune-ridge topography with high-contrast poison-blue playhead needle"
        }
    }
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
        subtitle = "Standard queue playback without Guest DJ"
    ),
    DJ_STRETCH(
        id = "stretch",
        title = "DJ Stretch",
        shortLabel = "DJ STRETCH",
        subtitle = "Adds a Sonic Adventure bridge between tracks in your queue"
    ),
    DJ_GEMINI(
        id = "gemini",
        title = "DJ Gemini",
        shortLabel = "DJ GEMINI",
        subtitle = "Follows each track with the most sonically similar track on your server"
    ),
    DJ_FREEZE(
        id = "freeze",
        title = "DJ Freeze",
        shortLabel = "DJ FREEZE",
        subtitle = "Freezes on the current track's sonic vibe with similar tracks"
    ),
    DJ_TWOFER(
        id = "twofer",
        title = "DJ Twofer",
        shortLabel = "DJ TWOFER",
        subtitle = "Follows each track with a second track by the same artist"
    ),
    DJ_GROUPIE(
        id = "groupie",
        title = "DJ Groupie",
        shortLabel = "DJ GROUPIE",
        subtitle = "Keeps playing tracks by the current artist and kindred artists"
    ),
    DJ_CONTEMPO(
        id = "contempo",
        title = "DJ Contempo",
        shortLabel = "DJ CONTEMPO",
        subtitle = "Queues sonically related tracks from the same release era"
    ),
    DJ_DOPPELGANGER(
        id = "doppelganger",
        title = "DJ Doppelgänger",
        shortLabel = "DOPPELGÄNGER",
        subtitle = "Follows each track with a sonically similar track by a different artist"
    );

    fun displayTitle(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return title
        return when (this) {
            OFF -> "Sandwalk Off"
            DJ_STRETCH -> "Sandwalk Bridge"
            DJ_GEMINI -> "Sonic Twin-Step"
            DJ_FREEZE -> "Stillsuit Lock"
            DJ_TWOFER -> "Fedaykin Twofer"
            DJ_GROUPIE -> "Sietch Groupie"
            DJ_CONTEMPO -> "Imperial Chronicle"
            DJ_DOPPELGANGER -> "Face Dancer Twin"
        }
    }

    fun displayShortLabel(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return shortLabel
        return when (this) {
            OFF -> "CADENCE OFF"
            DJ_STRETCH -> "SANDWALK"
            DJ_GEMINI -> "GEMINI"
            DJ_FREEZE -> "STILLSUIT"
            DJ_TWOFER -> "TWOFER"
            DJ_GROUPIE -> "SIETCH"
            DJ_CONTEMPO -> "CHRONICLE"
            DJ_DOPPELGANGER -> "TWIN"
        }
    }

    fun displaySubtitle(skinMode: AppSkinMode): String {
        if (!skinMode.isDune) return subtitle
        return when (this) {
            OFF -> "Direct linear march without Plex Sonic Guest DJ"
            DJ_STRETCH -> "Sonic Adventure bridge: links tracks smoothly via Plex Sonic Path"
            DJ_GEMINI -> "Follows each transmission with the nearest Plex Sonic match"
            DJ_FREEZE -> "Stillsuit seal: locks onto the current track's Plex Sonic vibe"
            DJ_TWOFER -> "Fedaykin pair: follows each transmission with a second track by the same artist"
            DJ_GROUPIE -> "Sietch focus: stays with the current artist and sonically kindred archives"
            DJ_CONTEMPO -> "Imperial calendar: plays Plex Sonic tracks from the same release era"
            DJ_DOPPELGANGER -> "Face Dancer mimic: follows each track with a sonically similar different artist"
        }
    }

    companion object {
        /** Alias for backwards compatibility with legacy callers. */
        val DJ_TWINS: DjMode = DJ_TWOFER

        fun fromId(id: String): DjMode {
            if (id.equals("twins", ignoreCase = true)) return DJ_TWOFER
            if (id.equals("crate_digger", ignoreCase = true)) return OFF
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

/**
 * Curated tuning presets for the **Vinyl Warmth & Crackle** special audio filter.
 * Users can tap any preset directly or dial Warmth and Crackle continuously (`0%..100%`).
 */
enum class VinylFilterPreset(
    val id: String,
    val label: String,
    val warmth: Float,
    val crackle: Float,
    val description: String
) {
    WARM(
        id = "warm",
        label = "WARM",
        warmth = 0.45f,
        crackle = 0.20f,
        description = "Audiophile tube phono stage with delicate lead-in micro-ticks"
    ),
    MIDNIGHT(
        id = "midnight",
        label = "MIDNIGHT",
        warmth = 0.68f,
        crackle = 0.45f,
        description = "Cozy late-night pressing — rich low-mid analog bloom & organic groove dust"
    ),
    VINTAGE(
        id = "vintage",
        label = "VINTAGE",
        warmth = 0.88f,
        crackle = 0.74f,
        description = "Well-loved 1970s crate LP with silky cartridge roll-off & nostalgic crackle"
    );

    companion object {
        fun fromId(id: String): VinylFilterPreset? =
            entries.find { it.id.equals(id, ignoreCase = true) }
    }
}

/**
 * Configuration for the real-time **Vinyl Warmth & Crackle** special PCM DSP filter.
 * Strictly mutually exclusive with The Zune Effect, 8-Band Graphical PEQ, and Bit-Perfect Audio.
 */
@Immutable
data class VinylFilterConfig(
    val enabled: Boolean = false,
    val warmth: Float = VinylFilterPreset.MIDNIGHT.warmth,   // 0.0f..1.0f analog warmth, tube bloom & cartridge roll-off
    val crackle: Float = VinylFilterPreset.MIDNIGHT.crackle  // 0.0f..1.0f dust pops, micro-ticks & 33 1/3 RPM groove floor
) {
    fun normalized(): VinylFilterConfig = copy(
        warmth = warmth.coerceIn(0f, 1f),
        crackle = crackle.coerceIn(0f, 1f)
    )

    fun matchedPreset(): VinylFilterPreset? {
        if (!enabled) return null
        return VinylFilterPreset.entries.find { preset ->
            kotlin.math.abs(warmth - preset.warmth) <= 0.03f &&
                kotlin.math.abs(crackle - preset.crackle) <= 0.03f
        }
    }

    fun statusBadgeLabel(): String = when {
        !enabled -> "OFF"
        else -> matchedPreset()?.label ?: "CUSTOM"
    }

    fun serialize(): String {
        val norm = normalized()
        val wPct = (norm.warmth * 1000f).toInt()
        val cPct = (norm.crackle * 1000f).toInt()
        return "${if (norm.enabled) 1 else 0}|$wPct|$cPct"
    }

    companion object {
        fun fromPreset(preset: VinylFilterPreset): VinylFilterConfig = VinylFilterConfig(
            enabled = true,
            warmth = preset.warmth,
            crackle = preset.crackle
        )

        fun deserialize(raw: String?): VinylFilterConfig {
            if (raw.isNullOrBlank()) return VinylFilterConfig()
            val parts = raw.split('|')
            if (parts.size < 3) return VinylFilterConfig()
            val enabled = parts[0] == "1"
            val warmth = (parts[1].toIntOrNull() ?: 680) / 1000f
            val crackle = (parts[2].toIntOrNull() ?: 450) / 1000f
            return VinylFilterConfig(
                enabled = enabled,
                warmth = warmth.coerceIn(0f, 1f),
                crackle = crackle.coerceIn(0f, 1f)
            )
        }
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
    val keepScreenOnDockMode: Boolean = true,
    val tabletPersistentNowPlayingPaneEnabled: Boolean = true,
    val widgetShowAudioModeBadge: Boolean = true,
    val widgetShowCarModeAction: Boolean = true,
    val watchControlEnabled: Boolean = true,
    val bitPerfectStreamingEnabled: Boolean = false,
    val adaptiveAudioStreamingEnabled: Boolean = false,
    val alwaysTranscodeOnMobileData: Boolean = false,
    val mobileDataMaxBitrateKbps: Int = 128, // Server-side transcode cap on cellular: 64, 96, 128, 192, 256, 320 kbps Ogg Opus
    val usbDacSupportEnabled: Boolean = true,
    val usbDacAutoBitPerfect: Boolean = true,
    val usbDacUnplugAutoPause: Boolean = true,
    val progressBarStyle: ProgressBarStyle = ProgressBarStyle.SIMPLE,
    val openAiProvider: OpenAiProviderConfig = OpenAiProviderConfig(),
    val activeSkinMode: AppSkinMode = AppSkinMode.ZUNE_CLASSIC,
    val installedSkinPackIds: Set<String> = emptySet(),
    val parametricEq: ParametricEqConfig = ParametricEqConfig(),
    val zuneEffectLevel: Int = 0, // 0 = Off, 1 = Zune Effect, 2 = Zune Effect +
    val vinylFilter: VinylFilterConfig = VinylFilterConfig(),
    val replayGainMode: ReplayGainMode = ReplayGainMode.TRACK,
    val autoEqPerDeviceEnabled: Boolean = false,
    val predictiveRadioCacheEnabled: Boolean = true,
    val predictiveCacheWifiOnly: Boolean = true,
    val predictiveQueueLookaheadTracks: Int = 6, // 3, 6, or 10 upcoming queue tracks
    val predictiveLyricsPrefetchEnabled: Boolean = true
) {
    val zuneEffectEnabled: Boolean
        get() = zuneEffectLevel > 0

    val vinylFilterEnabled: Boolean
        get() = vinylFilter.enabled

    /**
     * Cycles The Zune Effect mode `0 (Off) -> 1 (Zune Effect) -> 2 (Zune Effect +) -> 0 (Off)`
     * and enforces strict 4-way mutual exclusion with Vinyl Warmth, Graphical PEQ, and Bit-Perfect.
     */
    fun cycleZuneEffectLevel(disableAutoBitPerfect: Boolean = false): PlaybackSettings {
        val nextLevel = when (zuneEffectLevel) {
            0 -> 1
            1 -> 2
            else -> 0
        }
        return withZuneEffectLevel(nextLevel, disableAutoBitPerfect = disableAutoBitPerfect)
    }

    /**
     * Double-tap action on the Now Playing **Zune Effect** button:
     * shifts directly between **The Zune Effect** and **Vinyl Warmth & Crackle**.
     * - If Vinyl Effects are currently active, shifts back to Zune Effect (Level 1).
     * - Otherwise shifts into Vinyl Effects (preserving the user's fine-tuned Warmth & Crackle
     *   slider values from Settings, defaulting to the Midnight Vinyl preset).
     */
    fun toggleSpecialFilterFamily(disableAutoBitPerfect: Boolean = false): PlaybackSettings {
        return if (vinylFilter.enabled) {
            withZuneEffectLevel(1, disableAutoBitPerfect = disableAutoBitPerfect)
        } else {
            val restored = vinylFilter.normalized()
            val targetConfig = if (restored.warmth <= 0.001f && restored.crackle <= 0.001f) {
                VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT)
            } else {
                restored.copy(enabled = true)
            }
            withVinylFilter(targetConfig, disableAutoBitPerfect = disableAutoBitPerfect)
        }
    }

    /**
     * Single-tap action on the unified Now Playing **Zune Effect / Vinyl Effect** button:
     * - When Vinyl Effects are active, cycles `WARM -> MIDNIGHT -> VINTAGE -> OFF` (or turns
     *   custom slider settings `OFF` while preserving the custom warmth/crackle sliders).
     * - Otherwise cycles The Zune Effect (`OFF -> ZUNE EFFECT -> ZUNE EFFECT + -> OFF`).
     */
    fun cycleActiveSpecialFilter(disableAutoBitPerfect: Boolean = false): PlaybackSettings {
        if (!vinylFilter.enabled) {
            return cycleZuneEffectLevel(disableAutoBitPerfect = disableAutoBitPerfect)
        }
        return when (vinylFilter.matchedPreset()) {
            VinylFilterPreset.WARM -> withVinylFilter(
                VinylFilterConfig.fromPreset(VinylFilterPreset.MIDNIGHT),
                disableAutoBitPerfect = disableAutoBitPerfect
            )
            VinylFilterPreset.MIDNIGHT -> withVinylFilter(
                VinylFilterConfig.fromPreset(VinylFilterPreset.VINTAGE),
                disableAutoBitPerfect = disableAutoBitPerfect
            )
            VinylFilterPreset.VINTAGE, null -> withVinylFilter(
                vinylFilter.copy(enabled = false),
                disableAutoBitPerfect = disableAutoBitPerfect
            )
        }
    }

    /**
     * Sets [zuneEffectLevel] (`0..2`) and automatically disables [vinylFilter], [parametricEq],
     * and [bitPerfectStreamingEnabled] whenever `level > 0` so all special DSP modes remain
     * strictly mutually exclusive.
     */
    fun withZuneEffectLevel(
        level: Int,
        disableAutoBitPerfect: Boolean = false
    ): PlaybackSettings {
        val clamped = level.coerceIn(0, 2)
        val enabling = clamped > 0
        return copy(
            zuneEffectLevel = clamped,
            vinylFilter = if (enabling && vinylFilter.enabled) {
                vinylFilter.copy(enabled = false)
            } else {
                vinylFilter
            },
            parametricEq = if (enabling && parametricEq.enabled) {
                parametricEq.copy(enabled = false)
            } else {
                parametricEq
            },
            bitPerfectStreamingEnabled = if (enabling) false else bitPerfectStreamingEnabled,
            usbDacAutoBitPerfect = if (enabling && disableAutoBitPerfect) false else usbDacAutoBitPerfect
        )
    }

    /**
     * Updates [vinylFilter] and automatically disables [zuneEffectLevel], [parametricEq], and
     * [bitPerfectStreamingEnabled] whenever `updatedVinyl.enabled` is `true` so Vinyl Warmth &
     * Crackle operates as an exclusive special audio filter just like The Zune Effect.
     */
    fun withVinylFilter(
        updatedVinyl: VinylFilterConfig,
        disableAutoBitPerfect: Boolean = false
    ): PlaybackSettings {
        val normalized = updatedVinyl.normalized()
        val enabling = normalized.enabled
        return copy(
            vinylFilter = normalized,
            zuneEffectLevel = if (enabling) 0 else zuneEffectLevel,
            parametricEq = if (enabling && parametricEq.enabled) {
                parametricEq.copy(enabled = false)
            } else {
                parametricEq
            },
            bitPerfectStreamingEnabled = if (enabling) false else bitPerfectStreamingEnabled,
            usbDacAutoBitPerfect = if (enabling && disableAutoBitPerfect) false else usbDacAutoBitPerfect
        )
    }

    /**
     * Updates [parametricEq] and automatically disables [zuneEffectLevel], [vinylFilter], and
     * [bitPerfectStreamingEnabled] whenever [updatedPeq] is enabled.
     */
    fun withParametricEq(
        updatedPeq: ParametricEqConfig,
        disableAutoBitPerfect: Boolean = false
    ): PlaybackSettings {
        val enabling = updatedPeq.enabled
        return copy(
            parametricEq = updatedPeq,
            zuneEffectLevel = if (enabling) 0 else zuneEffectLevel,
            vinylFilter = if (enabling && vinylFilter.enabled) {
                vinylFilter.copy(enabled = false)
            } else {
                vinylFilter
            },
            bitPerfectStreamingEnabled = if (enabling) false else bitPerfectStreamingEnabled,
            usbDacAutoBitPerfect = if (enabling && disableAutoBitPerfect) false else usbDacAutoBitPerfect
        )
    }

    /**
     * Toggles Bit-Perfect Streaming and automatically disables [parametricEq], [zuneEffectLevel],
     * and [vinylFilter] whenever [enabled] is `true`.
     */
    fun withBitPerfectStreaming(
        enabled: Boolean,
        disableAutoBitPerfectWhenOff: Boolean = false
    ): PlaybackSettings {
        return copy(
            bitPerfectStreamingEnabled = enabled,
            usbDacAutoBitPerfect = if (!enabled && disableAutoBitPerfectWhenOff) false else usbDacAutoBitPerfect,
            zuneEffectLevel = if (enabled) 0 else zuneEffectLevel,
            vinylFilter = if (enabled && vinylFilter.enabled) {
                vinylFilter.copy(enabled = false)
            } else {
                vinylFilter
            },
            parametricEq = if (enabled && parametricEq.enabled) {
                parametricEq.copy(enabled = false)
            } else {
                parametricEq
            }
        )
    }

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
            AtmosphereType.RAINING, AtmosphereType.CORIOLIS_SPICE_STORM -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val ripple = clampedPhase * 2.5f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 6.5f * xfadeScale else 0f
                (base + ripple + transitionSurge) * scale
            }
            AtmosphereType.BEACH_SIDE, AtmosphereType.SIETCH_WATER_CAVERN -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val swell = clampedPhase * 3.5f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 5.0f * xfadeScale else 0f
                (base + swell + transitionSurge) * scale
            }
            AtmosphereType.MIDNIGHT_VINYL, AtmosphereType.FIREPLACE, AtmosphereType.THUMPER_SHAI_HULUD -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val shimmer = clampedPhase * 2.0f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 4.5f * xfadeScale else 0f
                (base + shimmer + transitionSurge) * scale
            }
            AtmosphereType.NIGHT_FOREST, AtmosphereType.ORNITHOPTER_COCKPIT -> {
                val base = selectedAtmosphere.baseBackdropBlurDp * volumeFactor
                val mist = clampedPhase * 2.8f
                val transitionSurge = if (isTransitioning && dynamicEffectsEnabled) 5.5f * xfadeScale else 0f
                (base + mist + transitionSurge) * scale
            }
        }

        return (atmosphereBlur + modeBlurBonusDp).coerceIn(0f, 36f)
    }
}
