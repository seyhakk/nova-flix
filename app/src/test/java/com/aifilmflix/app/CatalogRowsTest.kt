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
            ),
            Film(
                "111-ep02", "JY Story — EP.02", "黄果短剧", listOf("AI Anime"),
                provider = VideoProvider.JY987,
                canonicalUrl = "https://jy987.com/aimanjuDetail/111.html",
                thumbnailUrl = "https://img.example/poster.jpg"
            ),
            Film(
                "111-ep01", "JY Story — EP.01", "黄果短剧", listOf("AI Anime"),
                provider = VideoProvider.JY987,
                canonicalUrl = "https://jy987.com/aimanjuDetail/111.html",
                thumbnailUrl = "https://img.example/poster.jpg",
                views = 5000L
            )
        ),
        source = "test",
        generatedAt = "2026-12-25T00:00:00Z"
    )

    @Test fun smartRowsSortFilterAndLimit() {
        assertEquals(listOf("yt-top", "yt-viewed", "yt-low"), topRated(catalog).map { it.videoId })
        assertEquals(listOf("yt-viewed", "yt-low", "yt-top", "111-ep01"), mostViewed(catalog).map { it.videoId })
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

    @Test fun jy987SeriesGroupsAndOrdersEpisodes() {
        val episodeTwo = catalog.films.first { it.videoId == "111-ep02" }
        assertEquals(listOf("111-ep01", "111-ep02"), cliffEpisodes(catalog, episodeTwo).map { it.videoId })
        assertEquals("JY Story", episodeTwo.seriesTitle)
        assertEquals(2, episodeTwo.episodeNumber)
        assertEquals("EP.02", episodeTwo.episodeLabel)
        assertEquals(listOf("111-ep01"), jy987SeriesPicks(catalog).map { it.videoId })
    }

    @Test fun similarFilmsPreferSharedGenresAndExcludeSameSeries() {
        val top = catalog.films.first { it.videoId == "yt-top" }
        val similar = similarFilms(catalog, top)
        assertTrue(similar.none { it.bookmarkId == top.bookmarkId })
        assertEquals("yt-low", similar.first().videoId)
    }

    @Test fun collapsesSeriesEpisodesForDiscovery() {
        val collapsed = collapseSeriesEpisodes(catalog.films)
        assertEquals(
            listOf("yt-low", "yt-top", "yt-viewed", "ep-1", "other-1", "111-ep01"),
            collapsed.map { it.videoId }
        )
        val demo = catalog.films.first { it.videoId == "ep-1" }
        assertEquals(2, seriesEpisodeCount(catalog, demo))
        assertEquals(1, seriesEpisodeCount(catalog, catalog.films.first { it.videoId == "yt-top" }))
    }
}
