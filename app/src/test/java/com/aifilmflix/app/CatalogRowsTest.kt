package com.aifilmflix.app

import org.junit.Assert.*
import org.junit.Test

class CatalogRowsTest {
    private val khmer = KhmerDub("https://example.test/dub.wav")

    private val catalog = CatalogFeed(
        films = listOf(
            Film("yt-low", "Low Rated", "A", listOf("Drama"), score = 6.0, views = 900_000L),
            Film("yt-top", "Top Rated", "B", listOf("Sci-fi", "Drama"), score = 9.2, views = 100_000L),
            Film("yt-viewed", "Most Watched", "C", listOf("Action"), score = 7.5, views = 2_000_000L),
            Film(
                "ep-2", "Demo Work — EP.02 — Second", "CLIFF Creator", listOf("BL"),
                provider = VideoProvider.CLIFF,
                canonicalUrl = "https://watchcliff.com/en/work/demo-work",
                thumbnailUrl = "https://watchcliff.com/thumb2"
            ),
            Film(
                "ep-1", "Demo Work — EP.01 — First", "CLIFF Creator", listOf("BL"),
                provider = VideoProvider.CLIFF,
                canonicalUrl = "https://watchcliff.com/en/work/demo-work",
                thumbnailUrl = "https://watchcliff.com/thumb1",
                khmer = khmer
            ),
            Film(
                "other-1", "Other Work — EP.01 — Start", "Other", listOf("Comedy"),
                provider = VideoProvider.CLIFF,
                canonicalUrl = "https://watchcliff.com/en/work/other-work"
            )
        ),
        source = "test",
        generatedAt = "2026-12-25T00:00:00Z"
    )

    @Test fun smartRowsSortFilterAndLimit() {
        assertEquals(listOf("yt-top", "yt-viewed", "yt-low"), topRated(catalog).map { it.videoId })
        assertEquals(listOf("yt-viewed", "yt-low", "yt-top"), mostViewed(catalog).map { it.videoId })
        assertEquals(listOf("ep-1"), filmsWithKhmer(catalog).map { it.videoId })
    }

    @Test fun cliffSeriesGroupsAndOrdersEpisodes() {
        val episodeTwo = catalog.films.first { it.videoId == "ep-2" }
        val episodes = cliffEpisodes(catalog, episodeTwo)
        assertEquals(listOf("ep-1", "ep-2"), episodes.map { it.videoId })
        assertEquals("Demo Work", episodeTwo.seriesTitle)
        assertEquals(2, episodeTwo.episodeNumber)
        assertEquals("EP.02", episodeTwo.episodeLabel)
        assertEquals("EP.02 — Second", episodeTwo.episodeDisplayTitle)
        val picks = cliffSeriesPicks(catalog)
        assertEquals(setOf("ep-1", "other-1"), picks.map { it.videoId }.toSet())
    }

    @Test fun similarFilmsPreferSharedGenresAndExcludeSameSeries() {
        val top = catalog.films.first { it.videoId == "yt-top" }
        val similar = similarFilms(catalog, top)
        assertTrue(similar.none { it.bookmarkId == top.bookmarkId })
        assertEquals("yt-low", similar.first().videoId)
    }
}
