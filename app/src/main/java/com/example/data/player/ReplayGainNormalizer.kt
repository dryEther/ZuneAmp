package com.example.data.player

import com.example.model.Track
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

/**
 * Loudness normalization strategy for keeping shuffled playlists and albums volume-balanced.
 * Automatically bypassed whenever Bit-Perfect mode is active.
 */
enum class ReplayGainMode(
    val id: String,
    val displayName: String,
    val subtitle: String
) {
    OFF(
        id = "off",
        displayName = "Off",
        subtitle = "Native source dynamics"
    ),
    TRACK(
        id = "track",
        displayName = "Track",
        subtitle = "Best for shuffled playlists"
    ),
    ALBUM(
        id = "album",
        displayName = "Album",
        subtitle = "Preserves album dynamics"
    );

    companion object {
        fun fromId(id: String?): ReplayGainMode =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: TRACK
    }
}

/**
 * Result of evaluating ReplayGain / loudness normalization for a specific [Track].
 */
data class ReplayGainEvaluation(
    val gainDb: Float,
    val gainLinear: Double,
    val isActive: Boolean,
    val bypassedByBitPerfect: Boolean,
    val summaryLabel: String
)

/**
 * Pure-Kotlin ReplayGain & loudness normalizer supporting Plex stream loudness tags
 * (`gain`, `albumGain`, `loudness`, `peak`) with true-peak anti-clipping protection and
 * guaranteed 100% unity bypass whenever Bit-Perfect playback is active.
 */
object ReplayGainNormalizer {
    /** Plex loudness target in LUFS (standard Plexamp / EBU R128 reference). */
    const val PLEX_TARGET_LUFS = -18.0f

    /** Safe gain bounds so extreme metadata outliers never distort or mute playback. */
    const val MIN_GAIN_DB = -12.0f
    const val MAX_GAIN_DB = 6.0f

    /** True-peak digital ceiling (~ -0.18 dBFS) preventing inter-sample clipping. */
    const val TRUE_PEAK_CEILING = 0.98

    fun evaluate(
        track: Track?,
        mode: ReplayGainMode,
        isBitPerfectActive: Boolean,
        preampDb: Float = 0.0f
    ): ReplayGainEvaluation {
        if (isBitPerfectActive) {
            return ReplayGainEvaluation(
                gainDb = 0f,
                gainLinear = 1.0,
                isActive = false,
                bypassedByBitPerfect = true,
                summaryLabel = if (mode == ReplayGainMode.OFF) "" else "RG Bypassed (Bit-Perfect)"
            )
        }

        if (mode == ReplayGainMode.OFF || track == null) {
            return ReplayGainEvaluation(
                gainDb = 0f,
                gainLinear = 1.0,
                isActive = false,
                bypassedByBitPerfect = false,
                summaryLabel = ""
            )
        }

        val lufsDerivedGain = track.loudnessLufs
            ?.takeIf { it.isFinite() && it in -50f..0f }
            ?.let { PLEX_TARGET_LUFS - it }

        val rawGainDb = when (mode) {
            ReplayGainMode.OFF -> null
            ReplayGainMode.TRACK -> track.gainDb ?: lufsDerivedGain ?: track.albumGainDb
            ReplayGainMode.ALBUM -> track.albumGainDb ?: track.gainDb ?: lufsDerivedGain
        }?.takeIf { it.isFinite() }

        if (rawGainDb == null) {
            return ReplayGainEvaluation(
                gainDb = 0f,
                gainLinear = 1.0,
                isActive = false,
                bypassedByBitPerfect = false,
                summaryLabel = ""
            )
        }

        var targetGainDb = (rawGainDb + preampDb).coerceIn(MIN_GAIN_DB, MAX_GAIN_DB)
        var linearGain = dbToLinear(targetGainDb)

        // True-peak anti-clipping guard when peak metadata is available from Plex
        val peak = track.peakAmplitude?.takeIf { it.isFinite() && it > 0.01f }
        if (peak != null && linearGain * peak > TRUE_PEAK_CEILING) {
            linearGain = (TRUE_PEAK_CEILING / peak.toDouble()).coerceIn(0.1, 2.0)
            targetGainDb = (20.0 * log10(linearGain)).toFloat()
        }

        val effective = abs(targetGainDb) >= 0.05f && abs(linearGain - 1.0) >= 0.005
        val formattedDb = if (targetGainDb >= 0f) {
            "+%.1fdB".format(targetGainDb)
        } else {
            "%.1fdB".format(targetGainDb)
        }

        return ReplayGainEvaluation(
            gainDb = if (effective) targetGainDb else 0f,
            gainLinear = if (effective) linearGain else 1.0,
            isActive = effective,
            bypassedByBitPerfect = false,
            summaryLabel = if (effective) "RG $formattedDb" else ""
        )
    }

    fun dbToLinear(db: Float): Double = 10.0.pow(db.toDouble() / 20.0)
}
