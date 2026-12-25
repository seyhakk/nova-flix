package com.aifilmflix.app

import org.junit.Assert.*
import org.junit.Test

class PlaybackProgressTest {
    @Test fun progressIsStoredOnlyWhileMeaningful() {
        var map = emptyMap<String, PlaybackProgress>()
        map = recordPlaybackProgress(map, "CLIFF:ep-1", 1_000L, 60_000L, 100L)
        assertTrue(map.isEmpty())

        map = recordPlaybackProgress(map, "CLIFF:ep-1", 12_000L, 60_000L, 200L)
        assertEquals(12_000L, map.getValue("CLIFF:ep-1").timeMs)
        assertEquals(0.2f, map.getValue("CLIFF:ep-1").fraction, 0.001f)

        map = recordPlaybackProgress(map, "CLIFF:ep-1", 58_000L, 60_000L, 300L)
        assertTrue(map.isEmpty())
    }

    @Test fun progressRoundTripsAndKeepsMostRecentFirst() {
        val catalog = CatalogFeed(
            films = listOf(
                Film("a", "A", "Creator", listOf("Drama")),
                Film("b", "B", "Creator", listOf("Drama")),
                Film("c", "C", "Creator", listOf("Drama"))
            ),
            source = "test",
            generatedAt = null
        )
        val map = mapOf(
            "YOUTUBE:a" to PlaybackProgress(10_000L, 60_000L, 100L),
            "YOUTUBE:b" to PlaybackProgress(30_000L, 60_000L, 300L),
            "YOUTUBE:missing" to PlaybackProgress(20_000L, 60_000L, 200L)
        )
        val decoded = decodePlaybackProgress(encodePlaybackProgress(map))
        assertEquals(map, decoded)
        assertEquals(listOf("b", "a"), continueWatching(catalog, decoded).map { it.videoId })
        assertEquals("0:30", formatDuration(30_000L))
        assertEquals("1:01:01", formatDuration(3_661_000L))
    }
}
