package com.example.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.example.model.LocalMusicFolder
import com.example.model.TrackSonicFeatures

/**
 * Room table persisting Android Storage Access Framework (SAF) music folders selected
 * via `ACTION_OPEN_DOCUMENT_TREE` with durable read permissions.
 */
@Entity(
    tableName = "local_music_folders",
    indices = [
        Index(value = ["isEnabled"]),
        Index(value = ["lastScannedAtMs"])
    ]
)
data class LocalMusicFolderEntity(
    @PrimaryKey val treeUri: String,
    val displayName: String,
    val trackCount: Int = 0,
    val lastScannedAtMs: Long = 0L,
    val isEnabled: Boolean = true,
    val addedAtMs: Long = System.currentTimeMillis()
) {
    fun toModel(): LocalMusicFolder = LocalMusicFolder(
        treeUri = treeUri,
        displayName = displayName,
        trackCount = trackCount,
        lastScannedAtMs = lastScannedAtMs,
        isEnabled = isEnabled
    )
}

/**
 * Room table storing compact on-device acoustic Sonic Analysis fingerprints for local tracks
 * and optionally analyzed cached/downloaded server streams.
 *
 * Keyed by `(sourceId, ratingKey)` so local device tracks (`local_device`) and server-backed
 * tracks never collide and survive server switches cleanly.
 */
@Entity(
    tableName = "track_sonic_profiles",
    primaryKeys = ["sourceId", "ratingKey"],
    indices = [
        Index(value = ["sourceId"]),
        Index(value = ["analyzerVersion"]),
        Index(value = ["bpm"])
    ]
)
data class TrackSonicProfileEntity(
    val sourceId: String,
    val ratingKey: String,
    val bpm: Float,
    val bpmConfidence: Float,
    val loudnessLufs: Float,
    val replayGainDb: Float,
    val truePeakLinear: Float,
    val dynamicRangeDb: Float,
    val energy: Float,
    val spectralCentroidNorm: Float,
    val spectralRolloffNorm: Float,
    val spectralFlatness: Float,
    val zeroCrossingRate: Float,
    val chromaCsv: String,
    val melTimbreCsv: String,
    val origin: String = TrackSonicFeatures.ORIGIN_LOCAL_DSP,
    val analyzerVersion: Int = TrackSonicFeatures.CURRENT_ANALYZER_VERSION,
    val fileSignature: String = "",
    val analyzedAtMs: Long = System.currentTimeMillis()
) {
    fun toModel(): TrackSonicFeatures = TrackSonicFeatures(
        sourceId = sourceId,
        ratingKey = ratingKey,
        bpm = bpm,
        bpmConfidence = bpmConfidence,
        loudnessLufs = loudnessLufs,
        replayGainDb = replayGainDb,
        truePeakLinear = truePeakLinear,
        dynamicRangeDb = dynamicRangeDb,
        energy = energy,
        spectralCentroidNorm = spectralCentroidNorm,
        spectralRolloffNorm = spectralRolloffNorm,
        spectralFlatness = spectralFlatness,
        zeroCrossingRate = zeroCrossingRate,
        chroma12 = parseFixedFloatVector(chromaCsv, 12),
        melTimbre8 = parseFixedFloatVector(melTimbreCsv, 8),
        origin = origin,
        analyzerVersion = analyzerVersion,
        analyzedAtMs = analyzedAtMs
    )

    companion object {
        fun fromModel(
            features: TrackSonicFeatures,
            fileSignature: String = ""
        ): TrackSonicProfileEntity = TrackSonicProfileEntity(
            sourceId = features.sourceId,
            ratingKey = features.ratingKey,
            bpm = features.bpm,
            bpmConfidence = features.bpmConfidence,
            loudnessLufs = features.loudnessLufs,
            replayGainDb = features.replayGainDb,
            truePeakLinear = features.truePeakLinear,
            dynamicRangeDb = features.dynamicRangeDb,
            energy = features.energy,
            spectralCentroidNorm = features.spectralCentroidNorm,
            spectralRolloffNorm = features.spectralRolloffNorm,
            spectralFlatness = features.spectralFlatness,
            zeroCrossingRate = features.zeroCrossingRate,
            chromaCsv = encodeFloatVector(features.chroma12, 12),
            melTimbreCsv = encodeFloatVector(features.melTimbre8, 8),
            origin = features.origin,
            analyzerVersion = features.analyzerVersion,
            fileSignature = fileSignature,
            analyzedAtMs = if (features.analyzedAtMs > 0L) features.analyzedAtMs else System.currentTimeMillis()
        )

        fun encodeFloatVector(values: List<Float>, expectedSize: Int): String {
            val sb = StringBuilder(expectedSize * 8)
            for (i in 0 until expectedSize) {
                if (i > 0) sb.append(',')
                val v = values.getOrNull(i)?.takeIf { it.isFinite() } ?: 0f
                sb.append(String.format(java.util.Locale.US, "%.5f", v))
            }
            return sb.toString()
        }

        fun parseFixedFloatVector(csv: String, expectedSize: Int): List<Float> {
            val parts = csv.split(',')
            return List(expectedSize) { idx ->
                parts.getOrNull(idx)?.trim()?.toFloatOrNull()?.takeIf { it.isFinite() } ?: 0f
            }
        }
    }
}
