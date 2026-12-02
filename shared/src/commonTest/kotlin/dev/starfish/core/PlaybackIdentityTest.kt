package dev.starfish.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame

class PlaybackIdentityTest {
    @Test fun matchingDescriptorsCannotConflateANewPlaybackLifetime() {
        val first = Playback(MediaItem("movie", "Fixture"), "https://fixture.invalid/video.mp4",
            "source", "reused-service-session", emptyMap(), "Direct play", server = "https://fixture.invalid")
        val replacement = first.copy()
        val originalState = LibraryState(playback = first)
        val state = MutableStateFlow(originalState)
        state.value = originalState.copy(playback = replacement)
        assertSame(replacement, state.value.playback, "StateFlow must publish a new lifetime even when every descriptor field matches")
        assertNotEquals(first, replacement, "Native remember/effect keys must distinguish the two lifetimes")
        assertEquals(2, setOf(first, replacement, first).size)
        assertEquals(originalState, originalState.copy(playback = first), "Unchanged lifetime must remain an equal state")
    }
}
