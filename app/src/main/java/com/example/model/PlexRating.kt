package com.example.model

import kotlin.math.roundToInt

/**
 * Official Plex Media Server rating scale helpers.
 *
 * Plex stores [userRating] on a 0.0..10.0 scale where each 1.0 unit equals 0.5 stars:
 *  - 0.0  = Unrated locally (sent as `-1` to `/:/rate` to clear a rating on the Plex server)
 *  - 1.0  = 0.5 ★
 *  - 2.0  = 1.0 ★
 *  - ...
 *  - 9.0  = 4.5 ★
 *  - 10.0 = 5.0 ★
 */
object PlexRating {
    const val UNRATED: Float = 0f
    const val MIN_PLEX_RATING: Float = 1f
    const val MAX_PLEX_RATING: Float = 10f
    const val MAX_STARS: Float = 5f

    /** Plex rating threshold (>= 4.0 ★ / 8.0 on 0..10 scale) that automatically marks a track as Favorited. */
    const val FAVORITE_THRESHOLD_PLEX_RATING: Float = 8f

    /** Rating applied when quick-toggling Favorite ON from a single-tap heart control (5.0 ★). */
    const val QUICK_FAVORITE_PLEX_RATING: Float = MAX_PLEX_RATING

    /** Returns true when [plexRating] meets or exceeds the unified Favorite threshold (>= 4.0 ★). */
    fun isFavoriteRating(plexRating: Float): Boolean =
        normalizePlexRating(plexRating) >= FAVORITE_THRESHOLD_PLEX_RATING

    /**
     * Computes the target Plex rating for a single-tap Favorite toggle:
     * - Already favorited (or rated >= 4.0 ★) -> clears to [UNRATED] (0f).
     * - Not favorited -> sets [QUICK_FAVORITE_PLEX_RATING] (5.0 ★).
     */
    fun toggleFavoriteRating(currentPlexRating: Float, currentIsFavorite: Boolean): Float {
        return if (currentIsFavorite || isFavoriteRating(currentPlexRating)) {
            UNRATED
        } else {
            QUICK_FAVORITE_PLEX_RATING
        }
    }

    /**
     * Normalizes any raw Plex rating into 0f (unrated) or an integer half-star step in 1f..10f.
     */
    fun normalizePlexRating(raw: Float): Float {
        if (!raw.isFinite() || raw <= 0f) return UNRATED
        val clamped = raw.coerceIn(0f, MAX_PLEX_RATING)
        val rounded = clamped.roundToInt().toFloat()
        return if (rounded <= 0f) UNRATED else rounded.coerceIn(MIN_PLEX_RATING, MAX_PLEX_RATING)
    }

    /**
     * Converts a 0.0..5.0 star rating (half-star increments) to Plex's 0.0..10.0 scale.
     */
    fun starsToPlexRating(stars: Float): Float {
        if (!stars.isFinite() || stars <= 0f) return UNRATED
        return normalizePlexRating(stars * 2f)
    }

    /**
     * Converts Plex's 0.0..10.0 [userRating] to a 0.0..5.0 star value in 0.5 increments.
     */
    fun plexRatingToStars(plexRating: Float): Float {
        val normalized = normalizePlexRating(plexRating)
        return if (normalized <= 0f) 0f else normalized / 2f
    }

    /**
     * Returns the value to pass as `rating=` to Plex's `PUT /:/rate` endpoint:
     * `"-1"` clears the rating; otherwise an integer string `"1"`..`"10"`.
     */
    fun toPlexApiRatingParam(plexRating: Float): String {
        val normalized = normalizePlexRating(plexRating)
        return if (normalized <= 0f) "-1" else normalized.roundToInt().toString()
    }

    /**
     * Builds the official Plex Media Server `/:/rate` endpoint URL.
     */
    fun buildRateEndpointUrl(
        cleanServerUrl: String,
        ratingKey: String,
        plexRating: Float
    ): String {
        val base = cleanServerUrl.trim().trimEnd('/')
        val key = ratingKey.trim()
        val ratingParam = toPlexApiRatingParam(plexRating)
        return "$base/:/rate?key=$key&identifier=com.plexapp.plugins.library&rating=$ratingParam"
    }

    /**
     * Formats a Plex 0..10 rating into a compact user-facing star label, e.g. "4.5 ★" or "5 ★".
     */
    fun formatStarsLabel(plexRating: Float): String {
        val stars = plexRatingToStars(plexRating)
        if (stars <= 0f) return "Unrated"
        val whole = stars.toInt()
        val isHalf = (stars - whole) >= 0.25f
        return if (isHalf) "${whole}.5 ★" else "$whole ★"
    }

    /**
     * Formats just the numeric star value without the star glyph, e.g. "4.5" or "5", or "".
     */
    fun formatStarsNumber(plexRating: Float): String {
        val stars = plexRatingToStars(plexRating)
        if (stars <= 0f) return ""
        val whole = stars.toInt()
        val isHalf = (stars - whole) >= 0.25f
        return if (isHalf) "${whole}.5" else "$whole"
    }

    /**
     * Plexamp-inspired tap cycle on star [starIndex1To5] (1..5):
     * - If current rating is NOT full N★ and NOT half (N-0.5)★ -> set full N★ (`2 * N`).
     * - If current rating IS full N★ -> step down to half (N - 0.5)★ (`2 * N - 1`).
     * - If current rating IS half (N - 0.5)★ -> clear rating (`0f`).
     */
    fun nextRatingOnStarTap(
        currentPlexRating: Float,
        starIndex1To5: Int,
        allowHalfStars: Boolean = true
    ): Float {
        val clampedStar = starIndex1To5.coerceIn(1, 5)
        val current = normalizePlexRating(currentPlexRating)
        val fullValue = (clampedStar * 2).toFloat()
        val halfValue = (clampedStar * 2 - 1).toFloat()
        if (!allowHalfStars) {
            return if (current == fullValue) UNRATED else fullValue
        }
        return when (current) {
            fullValue -> halfValue
            halfValue -> UNRATED
            else -> fullValue
        }
    }

    /**
     * Converts a horizontal drag fraction in `0f..1f` across a 5-star bar into a Plex rating (0..10).
     */
    fun ratingFromDragFraction(fraction: Float, allowHalfStars: Boolean = true): Float {
        if (!fraction.isFinite() || fraction <= 0.03f) return UNRATED
        val clamped = fraction.coerceIn(0f, 1f)
        return if (allowHalfStars) {
            val steps = (clamped * 10f).roundToInt().coerceIn(1, 10)
            steps.toFloat()
        } else {
            val stars = (clamped * 5f).roundToInt().coerceIn(1, 5)
            (stars * 2).toFloat()
        }
    }

    /**
     * Returns whether a single star position [starIndex1To5] (1..5) is FULL, HALF, or EMPTY.
     */
    enum class StarFillState { EMPTY, HALF, FULL }

    fun starFillState(plexRating: Float, starIndex1To5: Int): StarFillState {
        val normalized = normalizePlexRating(plexRating)
        val fullThreshold = (starIndex1To5 * 2).toFloat()
        val halfThreshold = (starIndex1To5 * 2 - 1).toFloat()
        return when {
            normalized >= fullThreshold -> StarFillState.FULL
            normalized >= halfThreshold -> StarFillState.HALF
            else -> StarFillState.EMPTY
        }
    }
}
