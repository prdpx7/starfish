@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
package dev.starfish.tv

import org.junit.Assert.*
import org.junit.Test

class FocusVisibilityTest {
    @Test fun fittingAndOversizedTargetsConvergeInsteadOfScrollingBetweenOppositeEdges() {
        val spec = TvSafeBringIntoViewSpec(6f)
        for (size in listOf(48f, 250f, 320f)) for (start in listOf(-80f, 0f, 24f, 280f)) {
            var offset = start
            repeat(4) { offset -= spec.calculateScrollDistance(offset, size, 270f) }
            assertEquals("Unstable focus scroll for size=$size start=$start", 0f,
                spec.calculateScrollDistance(offset, size, 270f), .001f)
            assertTrue(offset <= 270 && offset + size >= 0)
        }
    }
}
