package com.example.data.player

import com.example.model.Track

/**
 * Immutable result of a Play Queue mutation preserving the active playing track index.
 */
data class QueueMutationResult(
    val queue: List<Track>,
    val queueIndex: Int,
    val didChange: Boolean
)

/**
 * Pure-Kotlin queue manipulation engine supporting Play Next, Add to Queue,
 * drag-to-reorder moves, and item removal while keeping [currentIndex] anchored
 * to the currently playing track.
 */
object QueueMutationHelper {

    /**
     * Inserts [track] immediately after [currentIndex] so it plays next.
     * If the queue is empty, creates a single-track queue at index 0.
     */
    fun insertPlayNext(
        queue: List<Track>,
        currentIndex: Int,
        track: Track
    ): QueueMutationResult {
        if (queue.isEmpty()) {
            return QueueMutationResult(
                queue = listOf(track),
                queueIndex = 0,
                didChange = true
            )
        }
        val safeCurrent = currentIndex.coerceIn(0, queue.lastIndex)
        val insertPos = (safeCurrent + 1).coerceIn(0, queue.size)
        val mutable = queue.toMutableList()
        mutable.add(insertPos, track)
        return QueueMutationResult(
            queue = mutable,
            queueIndex = safeCurrent,
            didChange = true
        )
    }

    /**
     * Appends one or more [tracks] to the end of the Play Queue without disturbing [currentIndex].
     */
    fun appendToQueue(
        queue: List<Track>,
        currentIndex: Int,
        tracks: List<Track>
    ): QueueMutationResult {
        if (tracks.isEmpty()) {
            return QueueMutationResult(
                queue = queue,
                queueIndex = currentIndex.coerceAtLeast(0),
                didChange = false
            )
        }
        if (queue.isEmpty()) {
            return QueueMutationResult(
                queue = tracks.toList(),
                queueIndex = 0,
                didChange = true
            )
        }
        val safeCurrent = currentIndex.coerceIn(0, queue.lastIndex)
        return QueueMutationResult(
            queue = queue + tracks,
            queueIndex = safeCurrent,
            didChange = true
        )
    }

    /**
     * Moves the track at [fromIndex] to [toIndex] (e.g., via drag-to-reorder) and shifts
     * [currentIndex] so the currently playing track remains accurately tracked.
     */
    fun moveItem(
        queue: List<Track>,
        currentIndex: Int,
        fromIndex: Int,
        toIndex: Int
    ): QueueMutationResult {
        if (queue.size < 2 ||
            fromIndex !in queue.indices ||
            toIndex !in queue.indices ||
            fromIndex == toIndex
        ) {
            return QueueMutationResult(
                queue = queue,
                queueIndex = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                didChange = false
            )
        }

        val mutable = queue.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved)

        val safeCurrent = currentIndex.coerceIn(0, queue.lastIndex)
        val newCurrentIndex = when {
            safeCurrent == fromIndex -> toIndex
            fromIndex < safeCurrent && toIndex >= safeCurrent -> safeCurrent - 1
            fromIndex > safeCurrent && toIndex <= safeCurrent -> safeCurrent + 1
            else -> safeCurrent
        }.coerceIn(0, mutable.lastIndex)

        return QueueMutationResult(
            queue = mutable,
            queueIndex = newCurrentIndex,
            didChange = true
        )
    }

    /**
     * Removes a non-active track at [indexToRemove] from the Play Queue.
     * Refuses to remove the currently playing track ([currentIndex]) so playback is uninterrupted.
     */
    fun removeItem(
        queue: List<Track>,
        currentIndex: Int,
        indexToRemove: Int
    ): QueueMutationResult {
        if (queue.size <= 1 || indexToRemove !in queue.indices || indexToRemove == currentIndex) {
            return QueueMutationResult(
                queue = queue,
                queueIndex = currentIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0)),
                didChange = false
            )
        }

        val mutable = queue.toMutableList()
        mutable.removeAt(indexToRemove)
        val newCurrentIndex = if (indexToRemove < currentIndex) {
            (currentIndex - 1).coerceAtLeast(0)
        } else {
            currentIndex.coerceIn(0, mutable.lastIndex)
        }

        return QueueMutationResult(
            queue = mutable,
            queueIndex = newCurrentIndex,
            didChange = true
        )
    }
}
