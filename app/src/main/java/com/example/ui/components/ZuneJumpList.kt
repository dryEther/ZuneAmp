package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import kotlin.math.roundToInt
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ui.animation.zuneHorizontalScrollStrip
import com.example.ui.animation.zuneParallaxLayer
import com.example.ui.animation.zuneTilt
import com.example.ui.theme.PlexGold
import com.example.ui.theme.ZuneDarkBackground
import com.example.ui.theme.ZuneOrange
import com.example.ui.theme.ZunePink
import com.example.ui.theme.ZuneSurface
import com.example.ui.theme.ZuneSurfaceHighlight
import com.example.ui.theme.ZuneSurfaceVariant
import com.example.ui.theme.ZuneTextSecondary
import com.example.ui.theme.ZuneTextTertiary
import com.example.ui.theme.ZuneWhite
import java.text.Normalizer

val ALL_ZUNE_LETTERS: List<Char> = listOf('#') + ('A'..'Z').toList()

/**
 * Represents the contiguous item index range of a single alphabet section in a LazyColumn or LazyVerticalGrid.
 */
data class StickyLetterSectionRange(
    val letter: Char,
    val itemCount: Int,
    val headerIndex: Int,
    val lastItemIndex: Int
)

/**
 * Lightweight layout snapshot of a visible item in a LazyColumn or LazyVerticalGrid.
 */
data class VisibleListItemSnapshot(
    val index: Int,
    val offsetY: Int,
    val sizeY: Int
)

/**
 * Represents the active sticky alphabet group tile at the top of the list and its vertical
 * push-out offset (in pixels, <= 0) when the next alphabet group header scrolls up into place.
 */
data class ZuneStickyLetterState(
    val currentLetter: Char,
    val currentItemCount: Int,
    val currentHeaderIndex: Int,
    val nextLetter: Char? = null,
    val pushOffsetPx: Int = 0
)

/**
 * Builds the ordered list of [StickyLetterSectionRange] from [groupedCounts] and [letterHeaderIndices].
 */
fun buildStickyLetterSections(
    groupedCounts: Map<Char, Int>,
    letterHeaderIndices: Map<Char, Int>
): List<StickyLetterSectionRange> {
    if (groupedCounts.isEmpty() || letterHeaderIndices.isEmpty()) return emptyList()
    return groupedCounts.mapNotNull { (letter, count) ->
        val headerIdx = letterHeaderIndices[letter] ?: return@mapNotNull null
        if (count <= 0) return@mapNotNull null
        StickyLetterSectionRange(
            letter = letter,
            itemCount = count,
            headerIndex = headerIdx,
            lastItemIndex = headerIdx + count
        )
    }.sortedBy { it.headerIndex }
}

/**
 * Computes the active sticky alphabet group tile and its vertical push-out offset (in pixels).
 *
 * - As long as any item from section `A` is visible at the top of the screen, `currentLetter` is `A`.
 * - As the user continues scrolling and the `B` header tile + `B` items scroll up from below,
 *   `A` remains pinned (`pushOffsetPx = 0`) until the last `A` item scrolls out and the `B` header
 *   tile enters the top `[0, stickyHeaderHeightPx]` band.
 * - While `0 < nextHeaderOffsetY < stickyHeaderHeightPx`, the `B` header tile pushes the `A` tile
 *   upward (`pushOffsetPx = nextHeaderOffsetY - stickyHeaderHeightPx`).
 * - Once the last `A` item is out of the screen and the `B` header reaches `y <= 0`, `B` takes
 *   `A`'s place (`currentLetter = 'B'`, `pushOffsetPx = 0`).
 */
fun computeStickyLetterState(
    sections: List<StickyLetterSectionRange>,
    visibleItems: List<VisibleListItemSnapshot>,
    stickyHeaderHeightPx: Int
): ZuneStickyLetterState? {
    if (sections.isEmpty() || visibleItems.isEmpty()) return null

    val minVisibleIndex = visibleItems.minOf { it.index }
    val firstSection = sections.first()
    val firstHeaderVisible = visibleItems.firstOrNull { it.index == firstSection.headerIndex }

    // Before the first alphabet header reaches the top of the viewport, its in-list tile is
    // already visible below the search/filter header and does not need a sticky overlay yet.
    if (firstHeaderVisible != null && firstHeaderVisible.offsetY > 0) {
        return null
    }
    if (firstHeaderVisible == null && minVisibleIndex < firstSection.headerIndex) {
        return null
    }

    var activeSectionIndex = -1
    for (i in sections.indices) {
        val section = sections[i]
        val headerItem = visibleItems.firstOrNull { it.index == section.headerIndex }
        val hasReachedTop = if (headerItem != null) {
            headerItem.offsetY <= 0
        } else {
            minVisibleIndex > section.headerIndex
        }
        if (hasReachedTop) {
            activeSectionIndex = i
        } else {
            break
        }
    }

    if (activeSectionIndex == -1) return null

    val currentSection = sections[activeSectionIndex]
    val nextSection = sections.getOrNull(activeSectionIndex + 1)
    val nextHeaderItem = nextSection?.let { next ->
        visibleItems.firstOrNull { it.index == next.headerIndex }
    }

    val hasVisibleItemInSection = visibleItems.any { item ->
        item.index in currentSection.headerIndex..currentSection.lastItemIndex &&
            (item.offsetY + item.sizeY) > 0
    }

    if (!hasVisibleItemInSection && (nextHeaderItem == null || nextHeaderItem.offsetY <= 0)) {
        return null
    }

    val effectiveHeaderHeight = when {
        stickyHeaderHeightPx > 0 -> stickyHeaderHeightPx
        nextHeaderItem != null && nextHeaderItem.sizeY > 0 -> nextHeaderItem.sizeY
        else -> 0
    }

    val pushOffsetPx = if (
        nextHeaderItem != null &&
        effectiveHeaderHeight > 0 &&
        nextHeaderItem.offsetY in 1 until effectiveHeaderHeight
    ) {
        nextHeaderItem.offsetY - effectiveHeaderHeight
    } else {
        0
    }

    return ZuneStickyLetterState(
        currentLetter = currentSection.letter,
        currentItemCount = currentSection.itemCount,
        currentHeaderIndex = currentSection.headerIndex,
        nextLetter = nextSection?.letter,
        pushOffsetPx = pushOffsetPx
    )
}

/**
 * Remembers the reactive [ZuneStickyLetterState] for a [LazyListState] (used in Songs and Artists screens).
 */
@Composable
fun rememberZuneStickyLetterListState(
    listState: LazyListState,
    groupedCounts: Map<Char, Int>,
    letterHeaderIndices: Map<Char, Int>,
    stickyHeaderHeightPx: Int,
    enabled: Boolean = true
): State<ZuneStickyLetterState?> {
    val sections = remember(groupedCounts, letterHeaderIndices) {
        buildStickyLetterSections(groupedCounts, letterHeaderIndices)
    }
    return remember(listState, sections, stickyHeaderHeightPx, enabled) {
        derivedStateOf {
            if (!enabled || sections.isEmpty()) {
                null
            } else {
                val visibleSnapshots = listState.layoutInfo.visibleItemsInfo.map { info ->
                    VisibleListItemSnapshot(
                        index = info.index,
                        offsetY = info.offset,
                        sizeY = info.size
                    )
                }
                computeStickyLetterState(
                    sections = sections,
                    visibleItems = visibleSnapshots,
                    stickyHeaderHeightPx = stickyHeaderHeightPx
                )
            }
        }
    }
}

/**
 * Reliable first-attempt Alphabet Quick Jump executor for [LazyListState] screens (Songs, Artists).
 *
 * Waits for:
 * 1. Alphabet grouping to be active,
 * 2. [progressiveState] to expand far enough to include [pendingLetter] plus [buffer] trailing items,
 * 3. [listState] layout composition to actually measure `totalItemsCount > targetIdx`,
 * before executing `scrollToItem(targetIdx, 0)`. This eliminates the 1st-attempt clamp bug where
 * `scrollToItem` previously ran before Compose recomposed the newly expanded progressive list.
 */
@Composable
fun ZunePendingLetterListJumpEffect(
    pendingLetter: Char?,
    jumpNonce: Int,
    onClearPending: () -> Unit,
    isLetterGrouped: Boolean,
    letterHeaderIndices: Map<Char, Int>,
    fullLetterHeaderIndicesAndLimits: Pair<Map<Char, Int>, Map<Char, Int>>,
    totalItemCount: Int,
    progressiveState: ProgressiveListState,
    listState: LazyListState,
    buffer: Int = 50
) {
    LaunchedEffect(
        pendingLetter,
        jumpNonce,
        isLetterGrouped,
        letterHeaderIndices,
        fullLetterHeaderIndicesAndLimits,
        progressiveState.visibleCount,
        totalItemCount
    ) {
        val letter = pendingLetter ?: return@LaunchedEffect
        if (!isLetterGrouped) return@LaunchedEffect

        val (fullIndexMap, cumulativeCounts) = fullLetterHeaderIndicesAndLimits
        val requiredItems = (cumulativeCounts[letter] ?: totalItemCount).coerceAtMost(totalItemCount)
        if (totalItemCount > 0 && progressiveState.visibleCount < requiredItems) {
            progressiveState.ensureIndexVisible(requiredItems, buffer = buffer)
            return@LaunchedEffect
        }

        val targetIdx = letterHeaderIndices[letter] ?: fullIndexMap[letter] ?: run {
            if (totalItemCount > 0 && progressiveState.visibleCount >= totalItemCount) {
                onClearPending()
            }
            return@LaunchedEffect
        }

        val ready = withTimeoutOrNull(1500L) {
            snapshotFlow { listState.layoutInfo.totalItemsCount }
                .first { it > targetIdx }
        }
        withFrameNanos { }
        val safeTarget = if (ready != null) {
            targetIdx
        } else {
            val currentTotal = listState.layoutInfo.totalItemsCount
            if (currentTotal > 0) targetIdx.coerceAtMost(currentTotal - 1) else 0
        }
        listState.scrollToItem(index = safeTarget, scrollOffset = 0)
        onClearPending()
    }
}

/**
 * Reliable first-attempt Alphabet Quick Jump executor for [LazyGridState] screens (Albums, Recently Added).
 */
@Composable
fun ZunePendingLetterGridJumpEffect(
    pendingLetter: Char?,
    jumpNonce: Int,
    onClearPending: () -> Unit,
    isLetterGrouped: Boolean,
    letterGridIndices: Map<Char, Int>,
    fullLetterGridIndicesAndLimits: Pair<Map<Char, Int>, Map<Char, Int>>,
    totalItemCount: Int,
    progressiveState: ProgressiveListState,
    gridState: LazyGridState,
    buffer: Int = 32
) {
    LaunchedEffect(
        pendingLetter,
        jumpNonce,
        isLetterGrouped,
        letterGridIndices,
        fullLetterGridIndicesAndLimits,
        progressiveState.visibleCount,
        totalItemCount
    ) {
        val letter = pendingLetter ?: return@LaunchedEffect
        if (!isLetterGrouped) return@LaunchedEffect

        val (fullIndexMap, cumulativeCounts) = fullLetterGridIndicesAndLimits
        val requiredItems = (cumulativeCounts[letter] ?: totalItemCount).coerceAtMost(totalItemCount)
        if (totalItemCount > 0 && progressiveState.visibleCount < requiredItems) {
            progressiveState.ensureIndexVisible(requiredItems, buffer = buffer)
            return@LaunchedEffect
        }

        val targetIdx = letterGridIndices[letter] ?: fullIndexMap[letter] ?: run {
            if (totalItemCount > 0 && progressiveState.visibleCount >= totalItemCount) {
                onClearPending()
            }
            return@LaunchedEffect
        }

        val ready = withTimeoutOrNull(1500L) {
            snapshotFlow { gridState.layoutInfo.totalItemsCount }
                .first { it > targetIdx }
        }
        withFrameNanos { }
        val safeTarget = if (ready != null) {
            targetIdx
        } else {
            val currentTotal = gridState.layoutInfo.totalItemsCount
            if (currentTotal > 0) targetIdx.coerceAtMost(currentTotal - 1) else 0
        }
        gridState.scrollToItem(index = safeTarget, scrollOffset = 0)
        onClearPending()
    }
}

/**
 * Remembers the reactive [ZuneStickyLetterState] for a [LazyGridState] (used in Albums and Recently Added screens).
 */
@Composable
fun rememberZuneStickyLetterGridState(
    gridState: LazyGridState,
    groupedCounts: Map<Char, Int>,
    letterHeaderIndices: Map<Char, Int>,
    stickyHeaderHeightPx: Int,
    enabled: Boolean = true
): State<ZuneStickyLetterState?> {
    val sections = remember(groupedCounts, letterHeaderIndices) {
        buildStickyLetterSections(groupedCounts, letterHeaderIndices)
    }
    return remember(gridState, sections, stickyHeaderHeightPx, enabled) {
        derivedStateOf {
            if (!enabled || sections.isEmpty()) {
                null
            } else {
                val visibleSnapshots = gridState.layoutInfo.visibleItemsInfo.map { info ->
                    VisibleListItemSnapshot(
                        index = info.index,
                        offsetY = info.offset.y,
                        sizeY = info.size.height
                    )
                }
                computeStickyLetterState(
                    sections = sections,
                    visibleItems = visibleSnapshots,
                    stickyHeaderHeightPx = stickyHeaderHeightPx
                )
            }
        }
    }
}

/**
 * Pinned Windows Phone 7 / Zune HD alphabet group header overlay that stays visible while
 * scrolling through a letter's items and smoothly gets pushed upward out of the viewport
 * when the next alphabet group header scrolls into place.
 */
@Composable
fun ZuneStickyLetterHeaderOverlay(
    stickyState: ZuneStickyLetterState?,
    onHeaderHeightMeasured: (Int) -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp
) {
    val currentState = stickyState ?: return
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .testTag("sticky_letter_header_overlay")
    ) {
        ZuneLetterHeaderTile(
            letter = currentState.currentLetter,
            itemCount = currentState.currentItemCount,
            onClick = onClick,
            horizontalPadding = horizontalPadding,
            isStickyOverlay = true,
            modifier = Modifier
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        onHeaderHeightMeasured(size.height)
                    }
                }
                .graphicsLayer {
                    translationY = currentState.pushOffsetPx.toFloat()
                }
        )
    }
}

private val COMBINING_DIACRITICAL_REGEX = Regex("\\p{InCombiningDiacriticalMarks}+")
private val zuneSortKeyCache = java.util.concurrent.ConcurrentHashMap<String, String>(4096)

private fun isAsciiOnly(text: String): Boolean {
    for (i in 0 until text.length) {
        if (text[i].code >= 128) return false
    }
    return true
}

private fun isLeadingPunctuation(ch: Char): Boolean {
    return ch == '"' || ch == '\'' || ch == '“' || ch == '”' || ch == '‘' || ch == '’' || ch == '(' || ch == '['
}

/**
 * Normalizes a title/name for Zune A–Z sorting and grouping:
 * - Strips leading "The " (case-insensitive)
 * - Strips leading quotes/brackets so titles like `"Heroes"` or `'Round Midnight` sort by their first letter
 * - Decomposes accented Latin characters (e.g., É -> E, Á -> A, Ü -> U)
 * - Uses an ASCII fast-path and bounded in-memory cache so sorting 25,000+ items never recompiles Regex or re-normalizes strings.
 */
fun normalizeZuneSortKey(rawText: String): String {
    if (rawText.isEmpty()) return ""
    zuneSortKeyCache[rawText]?.let { return it }

    val trimmed = rawText.trim()
    if (trimmed.isEmpty()) return ""
    val withoutLeadingPunctuation = trimmed.trimStart { isLeadingPunctuation(it) }
        .trim()
        .ifEmpty { trimmed }
    val stripped = when {
        withoutLeadingPunctuation.startsWith("the ", ignoreCase = true) && withoutLeadingPunctuation.length > 4 ->
            withoutLeadingPunctuation.substring(4).trim()
        else -> withoutLeadingPunctuation
    }.ifEmpty { withoutLeadingPunctuation }

    val computed = if (isAsciiOnly(stripped)) {
        stripped.lowercase(java.util.Locale.ROOT)
    } else {
        val decomposed = Normalizer.normalize(stripped, Normalizer.Form.NFD)
        COMBINING_DIACRITICAL_REGEX.replace(decomposed, "").lowercase(java.util.Locale.ROOT)
    }

    if (zuneSortKeyCache.size > 32768) {
        zuneSortKeyCache.clear()
    }
    zuneSortKeyCache[rawText] = computed
    return computed
}

/**
 * Computes the Windows Phone / Zune alphabetical grouping character ('#' or 'A'..'Z').
 * Uses an O(1) index scan for ASCII titles and single-character NFD decomposition for accented initials.
 */
fun normalizeZuneGroupChar(rawText: String): Char {
    val len = rawText.length
    var idx = 0
    while (idx < len && rawText[idx].isWhitespace()) idx++
    if (idx >= len) return '#'

    val startAfterTrim = idx
    while (idx < len && isLeadingPunctuation(rawText[idx])) idx++
    while (idx < len && rawText[idx].isWhitespace()) idx++
    if (idx >= len) idx = startAfterTrim

    if (len - idx > 4 && rawText.regionMatches(idx, "the ", 0, 4, ignoreCase = true)) {
        var afterThe = idx + 4
        while (afterThe < len && rawText[afterThe].isWhitespace()) afterThe++
        if (afterThe < len) {
            idx = afterThe
        }
    }

    val firstChar = rawText[idx]
    if (firstChar.code < 128) {
        val upper = firstChar.uppercaseChar()
        return if (upper in 'A'..'Z') upper else '#'
    }

    val decomposed = Normalizer.normalize(firstChar.toString(), Normalizer.Form.NFD)
    val baseChar = decomposed.firstOrNull()?.uppercaseChar() ?: '#'
    return if (baseChar in 'A'..'Z') baseChar else '#'
}

/**
 * Sorts a list by [normalizeZuneSortKey], skipping TimSort altogether if the list is already ordered.
 */
fun <T> List<T>.sortedByZuneKey(keySelector: (T) -> String): List<T> {
    if (size <= 1) return this
    var alreadyOrdered = true
    var prevKey = normalizeZuneSortKey(keySelector(this[0]))
    for (i in 1 until size) {
        val currKey = normalizeZuneSortKey(keySelector(this[i]))
        if (prevKey > currKey) {
            alreadyOrdered = false
            break
        }
        prevKey = currKey
    }
    if (alreadyOrdered) return this
    return sortedBy { normalizeZuneSortKey(keySelector(it)) }
}

/**
 * Iconic Windows Phone 7 / Zune HD interactive letter header tile.
 * Tapping any letter header opens the full-screen Alphabet Jump Grid overlay.
 */
@Composable
fun ZuneLetterHeaderTile(
    letter: Char,
    itemCount: Int? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 16.dp,
    isStickyOverlay: Boolean = false,
    isHiddenByStickyOverlay: Boolean = false
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (isHiddenByStickyOverlay) {
                    Modifier.graphicsLayer { alpha = 0f }
                } else {
                    Modifier
                }
            )
            .background(ZuneDarkBackground.copy(alpha = 0.98f))
            .padding(horizontal = horizontalPadding, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        val tagPrefix = if (isStickyOverlay) "sticky_letter_header_" else "letter_header_"
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .clickable { onClick() }
                .zuneTilt(scaleDown = 0.92f)
                .testTag("$tagPrefix${letter.lowercaseChar()}")
        ) {
            // Iconic Windows Phone square Metro accent tile
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                ZunePink.copy(alpha = 0.28f),
                                ZuneOrange.copy(alpha = 0.14f)
                            )
                        )
                    )
                    .border(
                        width = 1.5.dp,
                        brush = Brush.linearGradient(listOf(ZunePink, ZuneOrange.copy(alpha = 0.7f))),
                        shape = RoundedCornerShape(6.dp)
                    ),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = letter.lowercaseChar().toString(),
                    style = MaterialTheme.typography.headlineSmall,
                    color = ZunePink,
                    fontWeight = FontWeight.Bold,
                    fontSize = 22.sp
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column {
                if (itemCount != null) {
                    Text(
                        text = "$itemCount ${if (itemCount == 1) "ITEM" else "ITEMS"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ZuneTextTertiary,
                        letterSpacing = 1.2.sp,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Text(
                    text = "tap to jump",
                    style = MaterialTheme.typography.bodySmall,
                    color = ZuneTextSecondary.copy(alpha = 0.65f),
                    fontSize = 10.sp
                )
            }
        }

        // Subtle horizontal Metro divider line
        Box(
            modifier = Modifier
                .weight(1f)
                .padding(start = 16.dp)
                .height(1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(ZuneSurfaceHighlight, Color.Transparent)
                    )
                )
        )
    }
}

/**
 * Quick "a-z" pill button placed in screen headers to summon the Jump Grid from anywhere.
 */
@Composable
fun ZuneQuickJumpButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .zuneTilt(scaleDown = 0.93f, onClick = onClick)
            .testTag("quick_jump_az_button"),
        shape = RoundedCornerShape(10.dp),
        color = ZuneSurfaceVariant
    ) {
        Row(
            modifier = Modifier
                .border(
                    width = 1.dp,
                    brush = Brush.horizontalGradient(listOf(ZunePink, ZuneOrange)),
                    shape = RoundedCornerShape(10.dp)
                )
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Default.GridView,
                contentDescription = "Alphabet Jump Grid",
                tint = ZunePink,
                modifier = Modifier.size(15.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = "# a–z",
                style = MaterialTheme.typography.labelMedium,
                color = ZuneWhite,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            )
        }
    }
}

/**
 * Full-screen Windows Phone 7 / Zune Alphabet Jump Grid Overlay.
 * Displays '#' and 'a'..'z' in a responsive 4-column Metro tile grid.
 * Active letters glow with ZunePink/ZuneOrange and tilt on touch; inactive letters are dimmed.
 */
@Composable
fun ZuneAlphabetJumpGridOverlay(
    visible: Boolean,
    sectionTitle: String,
    availableLetters: Set<Char>,
    letterCounts: Map<Char, Int> = emptyMap(),
    onLetterSelected: (Char) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(
            animationSpec = spring(dampingRatio = 0.84f, stiffness = Spring.StiffnessMediumLow),
            initialOffsetX = { (it * 0.14f).roundToInt() }
        ) + fadeIn(spring(stiffness = Spring.StiffnessMedium)) +
            scaleIn(initialScale = 0.92f, animationSpec = spring(dampingRatio = 0.80f, stiffness = Spring.StiffnessMedium)),
        exit = slideOutHorizontally(
            animationSpec = spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow),
            targetOffsetX = { (it * 0.14f).roundToInt() }
        ) + fadeOut(spring(stiffness = Spring.StiffnessMedium)) +
            scaleOut(targetScale = 0.94f, animationSpec = spring(stiffness = Spring.StiffnessMedium)),
        modifier = modifier
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(ZuneDarkBackground.copy(alpha = 0.95f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
                .testTag("alphabet_jump_grid_overlay")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                val totalItemsInGrid = remember(letterCounts) { letterCounts.values.sum() }

                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "QUICK JUMP // ${sectionTitle.uppercase()}",
                            style = MaterialTheme.typography.labelSmall,
                            color = PlexGold,
                            letterSpacing = 2.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "select letter",
                            style = MaterialTheme.typography.headlineMedium,
                            color = ZuneWhite,
                            fontWeight = FontWeight.Light,
                            letterSpacing = (-0.8).sp
                        )
                        if (totalItemsInGrid > 0) {
                            Text(
                                text = "$totalItemsInGrid ${sectionTitle.lowercase()} across ${availableLetters.size} letters",
                                style = MaterialTheme.typography.bodySmall,
                                color = ZuneTextSecondary,
                                modifier = Modifier.testTag("jump_grid_total_summary")
                            )
                        }
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("close_jump_grid_button")
                    ) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(ZuneSurfaceHighlight),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Close Jump Grid",
                                tint = ZuneWhite
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // 4x7 Windows Phone Metro Alphabet Grid (# + A..Z)
                val rows = ALL_ZUNE_LETTERS.chunked(4)
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    rows.forEach { rowLetters ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowLetters.forEach { letter ->
                                val isAvailable = availableLetters.contains(letter)
                                val count = letterCounts[letter] ?: 0

                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            if (isAvailable) {
                                                Brush.linearGradient(
                                                    listOf(
                                                        ZunePink.copy(alpha = 0.85f),
                                                        ZuneOrange.copy(alpha = 0.65f)
                                                    )
                                                )
                                            } else {
                                                Brush.linearGradient(
                                                    listOf(
                                                        ZuneSurfaceVariant.copy(alpha = 0.45f),
                                                        ZuneSurface.copy(alpha = 0.45f)
                                                    )
                                                )
                                            }
                                        )
                                        .then(
                                            if (isAvailable) {
                                                Modifier
                                                    .border(
                                                        width = 1.dp,
                                                        color = ZuneWhite.copy(alpha = 0.25f),
                                                        shape = RoundedCornerShape(8.dp)
                                                    )
                                                    .clickable { onLetterSelected(letter) }
                                                    .zuneTilt(scaleDown = 0.90f)
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .padding(horizontal = 10.dp, vertical = 6.dp)
                                        .testTag("jump_tile_${letter.lowercaseChar()}")
                                ) {
                                    // Lowercase Metro letter in bottom-left corner (authentic Windows Phone 7 style)
                                    Text(
                                        text = letter.lowercaseChar().toString(),
                                        style = MaterialTheme.typography.headlineMedium,
                                        color = if (isAvailable) ZuneWhite else ZuneTextTertiary.copy(alpha = 0.28f),
                                        fontWeight = if (isAvailable) FontWeight.Bold else FontWeight.Light,
                                        fontSize = 24.sp,
                                        modifier = Modifier.align(Alignment.BottomStart)
                                    )

                                    if (isAvailable && count > 0) {
                                        Text(
                                            text = count.toString(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = ZuneWhite.copy(alpha = 0.8f),
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.align(Alignment.TopEnd)
                                        )
                                    }
                                }
                            }
                            // Fill remaining slots in the last row (27 letters -> 1 slot left in 4x7 grid)
                            repeat(4 - rowLetters.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(80.dp))
            }
        }
    }
}

/**
 * Reusable Zune Metro Search Bar for Artists, Albums, Songs, and Universal Quickplay Search.
 */
@Composable
fun ZuneSearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    testTag: String = "search_text_field"
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        modifier = modifier
            .fillMaxWidth()
            .zuneParallaxLayer(depthFactor = 0.35f)
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag(testTag),
        placeholder = {
            Text(
                text = placeholder,
                color = ZuneTextTertiary,
                style = MaterialTheme.typography.bodyMedium
            )
        },
        leadingIcon = {
            Icon(
                imageVector = Icons.Default.Search,
                contentDescription = "Search",
                tint = if (query.isNotEmpty()) ZunePink else ZuneTextSecondary
            )
        },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear search",
                        tint = ZuneTextSecondary
                    )
                }
            }
        },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = ZunePink,
            unfocusedBorderColor = ZuneSurfaceHighlight,
            focusedContainerColor = ZuneSurfaceVariant,
            unfocusedContainerColor = ZuneSurfaceVariant,
            focusedTextColor = ZuneWhite,
            unfocusedTextColor = ZuneWhite
        )
    )
}

/**
 * Horizontal Zune filter/sort pills (e.g., "a–z", "recently added", "recently played", "favorites").
 */
@Composable
fun ZuneFilterPillRow(
    options: List<Pair<String, String>>, // key to label
    selectedKey: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val scrollState = rememberScrollState()
    val stripId = remember(options) {
        "filter_strip_" + options.joinToString("_") { it.first }
    }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .zuneHorizontalScrollStrip(state = scrollState, id = stripId)
            .zuneParallaxLayer(depthFactor = 0.55f)
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        options.forEach { (key, label) ->
            val isSelected = key == selectedKey
            Surface(
                modifier = Modifier
                    .zuneTilt(scaleDown = 0.94f, onClick = { onSelect(key) })
                    .testTag("filter_pill_$key"),
                shape = RoundedCornerShape(20.dp),
                color = if (isSelected) ZunePink else ZuneSurfaceVariant
            ) {
                Text(
                    text = label.lowercase(),
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) ZuneWhite else ZuneTextSecondary,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    letterSpacing = 0.4.sp,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }
    }
}
