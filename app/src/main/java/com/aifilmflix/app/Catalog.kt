package com.aifilmflix.app

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

internal enum class VideoProvider(val label: String) { YOUTUBE("YouTube"), VIMEO("Vimeo"), BILIBILI("Bilibili") }

internal data class KhmerDub(
    val audioUrl: String,
    val subtitlesUrl: String? = null,
    val manifestUrl: String? = null,
    val durationMs: Long? = null,
    val language: String = "km"
)

internal data class Film(
    val videoId: String,
    val title: String,
    val channel: String,
    val genres: List<String>,
    val provider: VideoProvider = VideoProvider.YOUTUBE,
    val thumbnailUrl: String? = when (provider) {
        VideoProvider.YOUTUBE -> "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        else -> null
    },
    val canonicalUrl: String? = null,
    val description: String? = null,
    val score: Double? = null,
    val views: Long? = null,
    val sourceUrlOverride: String? = null,
    val embedUrlOverride: String? = null,
    val khmer: KhmerDub? = null
) {
    val bookmarkId = "${provider.name}:$videoId"
    val genre = genres.joinToString(" · ")
    val sourceUrl = sourceUrlOverride ?: when (provider) {
        VideoProvider.YOUTUBE -> "https://www.youtube.com/watch?v=$videoId"
        VideoProvider.VIMEO -> "https://vimeo.com/$videoId"
        VideoProvider.BILIBILI -> "https://www.bilibili.com/video/$videoId"
    }
    val embedUrl = embedUrlOverride ?: when (provider) {
        VideoProvider.YOUTUBE -> "https://www.youtube.com/embed/$videoId?playsinline=1&rel=0"
        VideoProvider.VIMEO -> "https://player.vimeo.com/video/$videoId?playsinline=1"
        VideoProvider.BILIBILI -> "https://player.bilibili.com/player.html?bvid=$videoId&autoplay=0"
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
                film.khmer?.let { khmer ->
                    put("khmer", JSONObject().apply {
                        put("language", khmer.language)
                        put("audioUrl", khmer.audioUrl)
                        khmer.subtitlesUrl?.let { put("subtitlesUrl", it) }
                        khmer.manifestUrl?.let { put("manifestUrl", it) }
                        khmer.durationMs?.let { put("durationMs", it) }
                    })
                }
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
                "bilibili" -> VideoProvider.BILIBILI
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
            val khmer = item.optJSONObject("khmer")?.let { obj ->
                val audio = obj.optString("audioUrl").takeIf { it.startsWith("https://") }
                if (audio == null) null else KhmerDub(
                    audioUrl = audio,
                    subtitlesUrl = obj.optString("subtitlesUrl").takeIf { it.startsWith("https://") },
                    manifestUrl = obj.optString("manifestUrl").takeIf { it.startsWith("https://") },
                    durationMs = if (obj.isNull("durationMs")) null else obj.optLong("durationMs").takeIf { it > 0 },
                    language = obj.optString("language").ifBlank { "km" }
                )
            }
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
                views = if (item.isNull("views")) null else item.optLong("views"),
                sourceUrlOverride = item.optString("sourceUrl").takeIf { it.isNotBlank() && it != "null" },
                embedUrlOverride = item.optString("embedUrl").takeIf { it.isNotBlank() && it != "null" },
                khmer = khmer
            ))
        }
    }.distinctBy { it.bookmarkId }
    return CatalogFeed(films, root.optString("source"), root.optString("generatedAt").takeIf { it.isNotBlank() })
}

internal val seedCatalog = CatalogFeed(
    films = listOf(
        Film("nwfqf2VP7Eo", "NOMADS", "D4 - Studios", listOf("Sci-fi")),
        Film("cO4s9ebGDOo", "The Last Sun-Eater: A Story of Betrayal and the Dying Light", "MP Entertainment", listOf("Sci-fi")),
        Film("FskY7GVzwkQ", "AFTERFALL", "FaintLight Films", listOf("Sci-fi")),
        Film("3wAKPwTqoIA", "The Phone", "The Dread Tapes", listOf("Horror")),
        Film("P0IBbSaTj68", "The Merman Who Loved A Human", "Cinema Fictions", listOf("Fantasy")),
        Film("Y86JZtNnZPM", "ICE PLANET", "AiO Films", listOf("Sci-fi")),
        Film("agSrdYQwp2g", "THE OPERATOR", "EpicFrame Studios", listOf("Sci-fi")),
        Film("6N1-LUBrWIY", "The Last Viking: Army of the Dead", "Epic AI Films", listOf("Horror")),
        Film("gLy44nVSleo", "The Sentient", "Ad Astra Production", listOf("Sci-fi"))
    ),
    source = "https://aifilmflix.com/",
    generatedAt = null
)

// Title keys saved by older builds (before bookmark IDs were provider-prefixed).
private val legacyBookmarkTitles = mapOf(
    "Reborn Mech Beast" to "YOUTUBE:3eYnXsVlSt0",
    "Dackalti" to "YOUTUBE:Y-MMGe3wRhE",
    "Daring Rakhwala" to "YOUTUBE:spSE0TwrlAE",
    "Youth" to "YOUTUBE:wZIwOFP3G0I",
    "The Real Don Return" to "YOUTUBE:r4Af3HJfHXI",
    "Shivam" to "YOUTUBE:kL1yJ2Ai18Y",
    "Love Action Dhamaka" to "YOUTUBE:O-P5cn-UEZA",
    "Mahaveer No.1" to "YOUTUBE:OqkIlpCMGrs",
    "Nafrat Ki Aandhi" to "YOUTUBE:XQBO9wGKJU8"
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
        legacyBookmarkTitles +
        ("Age of Kingdoms: The Last King of Men" to "YOUTUBE:3eYnXsVlSt0")
    return keys.mapTo(mutableSetOf()) { oldTitles[it] ?: it }
}

internal fun toggleBookmark(keys: Set<String>, film: Film): Set<String> =
    if (film.bookmarkId in keys) keys - film.bookmarkId else keys + film.bookmarkId

