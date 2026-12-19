package io.github.jpluker.watcherlauncher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PlexPlaybackTest {
    @Test fun resumesOnlyWhenUseful() {
        assertEquals(0L, PlexPlayback.resumePosition(0L, 3_600_000L))
        assertEquals(0L, PlexPlayback.resumePosition(59_999L, 3_600_000L))
        assertEquals(900_000L, PlexPlayback.resumePosition(900_000L, 3_600_000L))
        assertEquals(0L, PlexPlayback.resumePosition(3_580_000L, 3_600_000L))
        assertEquals(0L, PlexPlayback.resumePosition(900_000L, 0L))
    }

    @Test fun timelineUsesValidatedIdentifiersAndPosition() {
        val path = PlexPlayback.timelinePath("1234", "playing", 66_000L, 300_000L)
        assertTrue(path.startsWith("/:/timeline?ratingKey=1234&"))
        assertTrue(path.contains("state=playing"))
        assertTrue(path.contains("time=66000"))
        assertTrue(path.contains("duration=300000"))
        assertTrue(path.contains("key=%2Flibrary%2Fmetadata%2F1234"))
    }

    @Test fun invalidTimelineStateAndIdsAreRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            PlexPlayback.timelinePath("../12", "playing", 0L, 100L)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PlexPlayback.timelinePath("12", "rewound", 0L, 100L)
        }
    }

    @Test fun negativeTimesAreClamped() {
        val path = PlexPlayback.timelinePath("42", "stopped", -1L, -100L)
        assertTrue(path.contains("time=0"))
        assertTrue(path.contains("duration=0"))
    }
}
