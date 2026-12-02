@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.starfish.tv

import androidx.compose.foundation.gestures.BringIntoViewSpec

/** Keep the whole focus outline visible; don't recenter an already visible control. */
internal class TvSafeBringIntoViewSpec(private val margin: Float) : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        // Oversized content cannot fit both edges. Once it covers the viewport, stop rather than oscillate.
        if (size > containerSize) return when {
            offset > 0 -> offset
            offset + size < containerSize -> offset + size - containerSize
            else -> 0f
        }
        val inset = if (size + margin * 2 < containerSize) margin else 0f
        return when {
            offset < inset -> offset - inset
            offset + size > containerSize - inset -> offset + size - containerSize + inset
            else -> 0f
        }
    }
}
