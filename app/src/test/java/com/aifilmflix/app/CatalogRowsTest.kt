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

    @Test fun discoverFiltersByProviderTypeKhmerAndScore() {
        val khmerCliff = discoverByGenre(
            catalog, "", 0L,
            DiscoverFilters(provider = VideoProvider.CLIFF, type = DiscoverType.SERIES, khmerOnly = true)
        )
        assertTrue(khmerCliff[null].orEmpty().isEmpty())

        val seriesOnly = discoverByGenre(catalog, "", 0L, DiscoverFilters(type = DiscoverType.SERIES))
        assertEquals(3, seriesOnly[null]?.size)
        assertTrue(seriesOnly[null]!!.all { it.provider == VideoProvider.CLIFF || it.provider == VideoProvider.JY987 })

        val moviesOnly = discoverByGenre(catalog, "", 0L, DiscoverFilters(type = DiscoverType.MOVIES))
        assertEquals(listOf("yt-low", "yt-top", "yt-viewed"), moviesOnly[null]?.map { it.videoId }?.sorted())

        val topRatedOnly = discoverByGenre(catalog, "", 0L, DiscoverFilters(minScore = 9.0))
        assertEquals(listOf("yt-top"), topRatedOnly[null]?.map { it.videoId })

        val sorted = discoverByGenre(catalog, "", 0L, DiscoverFilters(sort = DiscoverSort.TOP_RATED))
        assertEquals(listOf("yt-top", "yt-viewed", "yt-low"), sorted[null]?.take(3)?.map { it.videoId })
    }

    @Test fun personalizedPicksFollowHistoryAndSavedGenresWithoutAccount() {
        assertTrue(personalizedPicks(catalog, emptyMap(), emptySet()).isEmpty())

        val history = mapOf(
            "YOUTUBE:yt-top" to WatchHistoryEntry(12_000L, 60_000L, 10L, completed = false)
        )
        val picked = personalizedPicks(catalog, history, emptySet(), limit = 1)
        assertEquals(listOf("yt-low"), picked.map { it.videoId })

        val saved = setOf("YOUTUBE:yt-low")
        val savedPick = personalizedPicks(catalog, emptyMap(), saved, limit = 1)
        assertEquals(listOf("yt-top"), savedPick.map { it.videoId })
        assertTrue(savedPick.none { it.bookmarkId in saved })
    }

    @Test fun nextEpisodeAndResumeEpisodeFollowSeriesOrder() {
        val episodeOne = catalog.films.first { it.videoId == "ep-1" }
        val episodeTwo = catalog.films.first { it.videoId == "ep-2" }
        assertEquals(episodeTwo, nextEpisode(catalog, episodeOne))
        assertNull(nextEpisode(catalog, episodeTwo))

        val episodes = cliffEpisodes(catalog, episodeTwo)
        val history = mapOf(
            "CLIFF:ep-1" to WatchHistoryEntry(12_000L, 60_000L, 10L, completed = false),
            "CLIFF:ep-2" to WatchHistoryEntry(60_000L, 60_000L, 20L, completed = true)
        )
        assertEquals(episodeOne, seriesResumeEpisode(episodes, history))
        assertNull(seriesResumeEpisode(episodes, mapOf("CLIFF:ep-2" to history.getValue("CLIFF:ep-2"))))
    }
}
