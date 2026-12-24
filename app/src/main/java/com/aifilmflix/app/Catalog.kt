package com.aifilmflix.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal enum class VideoProvider(val label: String) { YOUTUBE("YouTube"), VIMEO("Vimeo") }

internal data class Film(
    val videoId: String,
    val title: String,
    val channel: String,
    val genres: List<String>,
    val provider: VideoProvider = VideoProvider.YOUTUBE,
    val thumbnailUrl: String? = when (provider) {
        VideoProvider.YOUTUBE -> "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        VideoProvider.VIMEO -> null
    },
    val canonicalUrl: String? = null,
    val description: String? = null,
    val score: Double? = null,
    val views: Long? = null
) {
    val bookmarkId = "${provider.name}:$videoId"
    val genre = genres.joinToString(" · ")
    val sourceUrl = when (provider) {
        VideoProvider.YOUTUBE -> "https://www.youtube.com/watch?v=$videoId"
        VideoProvider.VIMEO -> "https://vimeo.com/$videoId"
    }
    val embedUrl = when (provider) {
        VideoProvider.YOUTUBE -> "https://www.youtube.com/embed/$videoId?playsinline=1&rel=0"
        VideoProvider.VIMEO -> "https://player.vimeo.com/video/$videoId?playsinline=1"
    }
}

internal data class CatalogFeed(
    val films: List<Film>,
    val source: String,
    val generatedAt: String?
) {
    val featured: Film? get() = films.firstOrNull()
    val genres: List<String> get() = films.flatMap { it.genres }.distinct().sorted()
    val discoverable: List<Film> get() = films

    internal fun toJson(): String {
        val root = JSONObject()
        root.put("source", source)
        root.put("generatedAt", generatedAt ?: JSONObject.NULL)
        root.put("count", films.size)
        val list = JSONArray()
        films.forEach { film ->
            list.put(JSONObject().apply {
                put("id", film.bookmarkId)
                put("title", film.title)
                put("creator", film.channel)
                put("platform", film.provider.name.lowercase())
                put("videoId", film.videoId)
                put("genres", JSONArray(film.genres))
                put("thumbnail", film.thumbnailUrl ?: JSONObject.NULL)
                put("sourceUrl", film.sourceUrl)
                put("embedUrl", film.embedUrl)
                put("canonicalUrl", film.canonicalUrl ?: JSONObject.NULL)
                put("description", film.description ?: JSONObject.NULL)
                put("score", film.score ?: JSONObject.NULL)
                put("views", film.views ?: JSONObject.NULL)
            })
        }
        root.put("films", list)
        return root.toString()
    }
}

internal fun parseCatalogFeed(json: String): CatalogFeed {
    val root = JSONObject(json)
    val array = root.optJSONArray("films") ?: error("Catalog feed has no films")
    val films = buildList {
        for (index in 0 until array.length()) {
            val item = array.getJSONObject(index)
            val videoId = item.optString("videoId").takeIf { it.isNotBlank() } ?: continue
            val title = item.optString("title").takeIf { it.isNotBlank() } ?: continue
            val provider = when (item.optString("platform").lowercase()) {
                "vimeo" -> VideoProvider.VIMEO
                else -> VideoProvider.YOUTUBE
            }
            val genres = buildList {
                val values = item.optJSONArray("genres")
                if (values != null) {
                    for (i in 0 until values.length()) add(values.optString(i))
                } else {
                    item.optString("genres").split(",").forEach { add(it.trim()) }
                }
            }.filter { it.isNotBlank() }.distinct()
            val thumbnail = item.optString("thumbnail").takeIf { it.isNotBlank() && it != "null" }
                ?: if (provider == VideoProvider.YOUTUBE) {
                    "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
                } else null
            add(Film(
                videoId = videoId,
                title = title,
                channel = item.optString("creator").ifBlank { "Unknown creator" },
                genres = genres,
                provider = provider,
                thumbnailUrl = thumbnail,
                canonicalUrl = item.optString("canonicalUrl").takeIf { it.isNotBlank() },
                description = item.optString("description").takeIf { it.isNotBlank() && it != "null" },
                score = if (item.isNull("score")) null else item.optDouble("score"),
                views = if (item.isNull("views")) null else item.optLong("views")
            ))
        }
    }.distinctBy { it.bookmarkId }
    return CatalogFeed(films, root.optString("source"), root.optString("generatedAt").takeIf { it.isNotBlank() })
}

internal val seedCatalog = CatalogFeed(
    films = listOf(
        Film("3eYnXsVlSt0", "Reborn Mech Beast", "Cine Drop", listOf("Sci-fi")),
        Film("Y-MMGe3wRhE", "Dackalti", "South Ki Cinema", listOf("Comedy", "Drama")),
        Film("spSE0TwrlAE", "Daring Rakhwala", "South Ki Cinema", listOf("Action", "Drama")),
        Film("wZIwOFP3G0I", "Youth", "South Ki Cinema", listOf("Action", "Drama")),
        Film("r4Af3HJfHXI", "The Real Don Return", "South Ki Cinema", listOf("Action", "Crime", "Drama")),
        Film("kL1yJ2Ai18Y", "Shivam", "South Ki Cinema", listOf("Action", "Drama")),
        Film("O-P5cn-UEZA", "Love Action Dhamaka", "South Ki Cinema", listOf("Romance", "Action")),
        Film("OqkIlpCMGrs", "Mahaveer No.1", "South Ki Cinema", listOf("Action", "Drama")),
        Film("XQBO9wGKJU8", "Nafrat Ki Aandhi", "South Ki Cinema", listOf("Action", "Thriller"))
    ),
    source = "https://aifilmflix.com/",
    generatedAt = null
)

internal fun discover(catalog: CatalogFeed, query: String, genre: String?): List<Film> {
    val term = query.trim()
    return catalog.films.filter { film ->
        (genre == null || genre in film.genres) &&
            (term.isBlank() || film.title.contains(term, true) ||
                film.channel.contains(term, true) || film.genre.contains(term, true))
    }
}

internal fun dailyPick(catalog: CatalogFeed, date: LocalDate): Film {
    val pool = catalog.films.ifEmpty { seedCatalog.films }
    return pool[Math.floorMod(date.toEpochDay(), pool.size.toLong()).toInt()]
}

internal fun migrateBookmarks(keys: Set<String>, catalog: CatalogFeed = seedCatalog): Set<String> {
    val oldTitles = (catalog.films + seedCatalog.films).associate { it.title to it.bookmarkId } +
        ("Age of Kingdoms: The Last King of Men" to "YOUTUBE:3eYnXsVlSt0")
    return keys.mapTo(mutableSetOf()) { oldTitles[it] ?: it }
}

internal fun toggleBookmark(keys: Set<String>, film: Film): Set<String> =
    if (film.bookmarkId in keys) keys - film.bookmarkId else keys + film.bookmarkId

