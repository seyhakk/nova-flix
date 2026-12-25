package com.aifilmflix.app

import java.time.LocalDate
import org.junit.Assert.*
import org.junit.Test

class CatalogTest {
    @Test fun oldBookmarksKeepTheSameVideos() {
        val keys = setOf("Age of Kingdoms: The Last King of Men", "Youth", "YOUTUBE:wZIwOFP3G0I", "unknown")
        val migrated = migrateBookmarks(keys)
        assertEquals(setOf("YOUTUBE:3eYnXsVlSt0", "YOUTUBE:wZIwOFP3G0I", "unknown"), migrated)
        assertEquals(migrated, migrateBookmarks(migrated))
        assertEquals(
            setOf("YOUTUBE:3eYnXsVlSt0", "YOUTUBE:nwfqf2VP7Eo", "YOUTUBE:wZIwOFP3G0I", "unknown"),
            toggleBookmark(migrated, seedCatalog.films.first())
        )
    }

    @Test fun bookmarksSurviveTitleChangesAndDistinguishProviders() {
        assertEquals(seedCatalog.films.size, seedCatalog.films.map { it.bookmarkId }.distinct().size)
        val youtube = seedCatalog.films.first().copy(videoId = "12345678901")
        val vimeo = Film(youtube.videoId, youtube.title, youtube.channel, youtube.genres, VideoProvider.VIMEO)
        val saved = toggleBookmark(toggleBookmark(emptySet(), youtube), vimeo)
        assertEquals(setOf(vimeo.bookmarkId), toggleBookmark(saved, youtube.copy(title = "Corrected")))
        assertEquals(
            "https://player.vimeo.com/video/12345678901" +
                "?playsinline=1&title=0&byline=0&portrait=0&badge=0&vimeo_logo=0&dnt=1&pip=0&controls=1",
            vimeo.embedUrl
        )
        val override = vimeo.copy(
            embedUrlOverride = "https://player.vimeo.com/video/12345678901?h=abc123&title=1&byline=1&playsinline=1"
        )
        assertEquals(
            "https://player.vimeo.com/video/12345678901" +
                "?h=abc123&playsinline=1&title=0&byline=0&portrait=0&badge=0&vimeo_logo=0&dnt=1&pip=0&controls=1",
            override.embedUrl
        )
    }

    @Test fun discoverIncludesFeaturedAndSupportsCombinedSearch() {
        assertEquals(seedCatalog.films, discover(seedCatalog, "", null))
        assertEquals("NOMADS", discover(seedCatalog, "  d4 - studios ", "Sci-Fi").single().title)
        assertEquals(seedCatalog.films.first(), discover(seedCatalog, "nomads", null).single())
        assertEquals("The Merman Who Loved A Human", discover(seedCatalog, "merman", "Fantasy").single().title)
        assertTrue(discover(seedCatalog, "NOMADS", "Horror").isEmpty())
        assertTrue(seedCatalog.genres.all { discover(seedCatalog, "", it).isNotEmpty() })
    }

    @Test fun recommendationRotatesOncePerDay() {
        val start = LocalDate.of(2026, 12, 31)
        val picks = seedCatalog.films.indices.map { dailyPick(seedCatalog, start.plusDays(it.toLong())) }
        assertEquals(seedCatalog.films.toSet(), picks.toSet())
        assertEquals(dailyPick(seedCatalog, start), dailyPick(seedCatalog, start.plusDays(seedCatalog.films.size.toLong())))
    }

    @Test fun parserMergesAndTranslatesGenres() {
        val json = """
            {"source":"test","films":[
              {"title":"A","creator":"C","platform":"youtube","videoId":"aaaaaaaaaaa",
               "genres":["sci-fi","Sci-Fi","脑洞悬疑","剧情","Drama","爱情","Romance","反转"],
               "sourceUrl":"https://www.youtube.com/watch?v=aaaaaaaaaaa",
               "embedUrl":"https://www.youtube.com/embed/aaaaaaaaaaa"},
              {"title":"B","creator":"C","platform":"youtube","videoId":"bbbbbbbbbbb",
               "genres":["古装仙侠","AI漫剧","其他","未知分类"],
               "sourceUrl":"https://www.youtube.com/watch?v=bbbbbbbbbbb",
               "embedUrl":"https://www.youtube.com/embed/bbbbbbbbbbb"}
            ]}
        """.trimIndent()
        val feed = parseCatalogFeed(json)
        assertEquals(listOf("Sci-Fi", "Sci-Fi Mystery", "Drama", "Romance", "Twist"), feed.films[0].genres)
        assertEquals(listOf("Costume Fantasy", "AI Anime", "Other"), feed.films[1].genres)
        assertEquals(listOf("AI Anime", "Costume Fantasy", "Drama", "Other", "Romance", "Sci-Fi", "Sci-Fi Mystery", "Twist"), feed.genres)
        assertEquals(1, discover(feed, "", "Drama").size)
        assertEquals(1, discover(feed, "", "Romance").size)
        assertTrue(feed.genres.none { genre -> genre.any { it in '一'..'鿿' } })
    }

    @Test fun parserReadsScrapedFeed() {
        val json = """
            {"source":"https://aifilmflix.com","generatedAt":"2026-12-24T00:00:00Z","films":[
              {"id":"aifilmflix:demo","title":"Demo Film","creator":"Creator","platform":"youtube",
               "videoId":"abcdefghijk","genres":["action","drama"],
               "thumbnail":"https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg",
               "sourceUrl":"https://www.youtube.com/watch?v=abcdefghijk",
               "embedUrl":"https://www.youtube.com/embed/abcdefghijk?playsinline=1&rel=0",
               "canonicalUrl":"https://aifilmflix.com/watch/demo","description":"A test description",
               "score":9.1,"views":1200000}
            ]}
        """.trimIndent()
        val feed = parseCatalogFeed(json)
        assertEquals(1, feed.films.size)
        val film = feed.films.single()
        assertEquals("Demo Film", film.title)
        assertEquals("Creator", film.channel)
        assertEquals(listOf("Action", "Drama"), film.genres)
        assertEquals(1_200_000L, film.views)
        assertEquals(9.1, film.score!!, 0.001)
        assertEquals("YOUTUBE:abcdefghijk", film.bookmarkId)
    }

    @Test fun parserReadsKhmerDubOnYoutubeAndVimeo() {
        val json = """
            {"source":"https://aifilmflix.com","films":[
              {"id":"aifilmflix:demo","title":"Demo Film","creator":"Creator","platform":"youtube",
               "videoId":"abcdefghijk","genres":["sci-fi"],
               "thumbnail":"https://i.ytimg.com/vi/abcdefghijk/hqdefault.jpg",
               "sourceUrl":"https://www.youtube.com/watch?v=abcdefghijk",
               "embedUrl":"https://www.youtube.com/embed/abcdefghijk?playsinline=1&rel=0",
               "khmer":{"language":"km",
                 "audioUrl":"https://seyhakk.github.io/nova-flix/khmer/youtube-abcdefghijk.wav",
                 "subtitlesUrl":"https://seyhakk.github.io/nova-flix/khmer/youtube-abcdefghijk.km.vtt",
                 "manifestUrl":"https://seyhakk.github.io/nova-flix/khmer/youtube-abcdefghijk.json",
                 "durationMs":8958}}
            ]}
        """.trimIndent()
        val film = parseCatalogFeed(json).films.single()
        val khmer = film.khmer
        assertNotNull(khmer)
        assertEquals("km", khmer!!.language)
        assertEquals("https://seyhakk.github.io/nova-flix/khmer/youtube-abcdefghijk.wav", khmer.audioUrl)
        assertEquals(8958L, khmer.durationMs)
        assertTrue(film.khmer!!.audioUrl.startsWith("https://"))
    }

    @Test fun parserReadsCliffEpisodes() {
        val json = """
            {"source":"https://watchcliff.com/","films":[
              {"id":"cliff:ep-1","title":"Demo Work — EP.01","creator":"Demo Channel","platform":"cliff",
               "videoId":"ep-1","genres":["BL"],
               "thumbnail":"https://watchcliff.com/api/assets/ep1",
               "sourceUrl":"https://watchcliff.com/en/watch/ep-1",
               "embedUrl":"https://watchcliff.com/en/watch/ep-1",
               "canonicalUrl":"https://watchcliff.com/en/work/demo-work"}
            ]}
        """.trimIndent()
        val film = parseCatalogFeed(json).films.single()
        assertEquals(VideoProvider.CLIFF, film.provider)
        assertEquals("https://watchcliff.com/en/watch/ep-1", film.sourceUrl)
        assertEquals("https://watchcliff.com/en/watch/ep-1", film.embedUrl)
        assertEquals("CLIFF:ep-1", film.bookmarkId)
    }

    @Test fun parserReadsJy987Episodes() {
        val json = """
            {"source":"https://jy987.com/","films":[
              {"id":"jy987:111-ep01","title":"Demo Story — EP.01","creator":"黄果短剧","platform":"jy987",
               "videoId":"111-ep01","genres":["AI Anime","AI漫剧"],
               "thumbnail":"https://img.example/poster.jpg",
               "sourceUrl":"https://jy987.com/aimanju/111/episode01.html",
               "embedUrl":"https://jy987.com/aimanju/111.html/embed?episode=%E7%AC%AC-1-%E9%9B%86",
               "canonicalUrl":"https://jy987.com/aimanjuDetail/111.html"}
            ]}
        """.trimIndent()
        val film = parseCatalogFeed(json).films.single()
        assertEquals(VideoProvider.JY987, film.provider)
        assertEquals("JY987:111-ep01", film.bookmarkId)
        assertEquals("https://jy987.com/aimanju/111/episode01.html", film.sourceUrl)
        assertEquals(
            "https://jy987.com/aimanju/111.html/embed?episode=%E7%AC%AC-1-%E9%9B%86",
            film.embedUrl
        )
    }

    @Test fun parserIgnoresInsecureKhmerAudioUrl() {
        val json = """
            {"source":"test","films":[
              {"title":"Demo","creator":"Creator","platform":"youtube","videoId":"abcdefghijk",
               "genres":["sci-fi"],"sourceUrl":"https://www.youtube.com/watch?v=abcdefghijk",
               "embedUrl":"https://www.youtube.com/embed/abcdefghijk",
               "khmer":{"audioUrl":"http://insecure.example/audio.wav"}}
            ]}
        """.trimIndent()
        assertNull(parseCatalogFeed(json).films.single().khmer)
    }

    @Test fun parserReadsCardHtml() {
        val html = """
            <html><body><a class="card" href="/watch/dackalti" data-slug="dackalti"
              data-genres="comedy" data-embed="https://www.youtube.com/embed/Y-MMGe3wRhE"
              data-platform="youtube" data-title="Dackalti" data-creator="South Ki Cinema">
              <div class="card-media"><img src="https://i.ytimg.com/vi/Y-MMGe3wRhE/hqdefault.jpg">
              <span class="badge">Feature</span><span class="score">9.7</span></div>
              <div class="card-body"><h3 class="card-title">Dackalti</h3>
              <p class="card-meta">South Ki Cinema · Comedy</p>
              <p class="card-log">Starring &amp; more</p>
              <p class="card-foot"><span class="card-views">78M views</span></p></div>
            </a></body></html>
        """.trimIndent()
        val films = parseCatalogHtml(html)
        assertEquals(1, films.size)
        val film = films.single()
        assertEquals("Dackalti", film.title)
        assertEquals("South Ki Cinema", film.channel)
        assertEquals(listOf("Comedy"), film.genres)
        assertEquals("Y-MMGe3wRhE", film.videoId)
        assertEquals("Starring & more", film.description)
        assertEquals(78_000_000L, film.views)
        assertEquals(9.7, film.score!!, 0.001)
    }
}
